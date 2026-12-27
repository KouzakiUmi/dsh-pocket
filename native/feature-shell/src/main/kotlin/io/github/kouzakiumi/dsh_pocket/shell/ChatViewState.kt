package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.chat.ChatFolderLayout
import io.github.kouzakiumi.dsh_pocket.chat.ChatFolderStore
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeSeen
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.ChatViewPrefs
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceSnapshot
import io.github.kouzakiumi.dsh_pocket.core.protocol.isAbsoluteHostDirectory
import io.github.kouzakiumi.dsh_pocket.core.protocol.preferenceHostId
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import org.json.JSONObject

/** One phone view per authenticated login. Only identifiers and drawer preferences survive it. */
internal class ChatViewState(
    initial: WorkspacePrefs,
    private var selected: String?,
    private val saveWorkspace: (WorkspacePrefs) -> Unit,
    private val saveSelection: (previous: String?, next: String?) -> Unit,
) {
    var prefs by mutableStateOf(initial)
        private set
    // The two choices belong to this login, including when switching chats. Neither is persisted.
    var overviewPlugins = false
    var lastDetailTab = DetailTab.Trajectory
    private var resumeAllowed = true

    private fun update(edit: (WorkspacePrefs) -> WorkspacePrefs) {
        val next = edit(prefs)
        if (prefs == next) return
        prefs = next
        saveWorkspace(next)
    }

    fun filter(id: String?) {
        cancelRestore()
        update { it.copy(selected = id) }
    }

    fun pin(id: String, pinned: Boolean) = update { it.setPinned(id, pinned) }
    fun group(id: String, name: String?) = update { it.setGroup(id, name) }
    fun forget(id: String) = update { it.forget(id) }

    fun added(id: String, path: String) {
        cancelRestore()
        val parent = parentFolder(path)
        update { current ->
            val next = current.copy(selected = id)
            if (parent == null) next else next.remember(parent)
        }
    }

    fun cancelRestore() {
        resumeAllowed = false
    }

    /** A web-to-native handoff still passes through the fresh list and workspace baseline. */
    fun resumeFromWeb() {
        resumeAllowed = true
    }

    fun select(id: String?) {
        cancelRestore()
        val previous = selected
        selected = id
        if (id != null || previous != null) saveSelection(previous, id)
    }

    fun signOut() {
        overviewPlugins = false
        lastDetailTab = DetailTab.Trajectory
        // An unrelated login with no selection must not clear another host's record.
        if (selected != null) select(null)
    }

    /** Null input means still waiting for this foreground visit, distinct from an empty list. */
    fun takeRestore(
        rows: List<SessionSummary>?, registry: WorkspaceSnapshot?, pendingDraft: (String) -> Boolean = { false },
    ): String? {
        if (!resumeAllowed || rows == null || registry == null) return null
        resumeAllowed = false
        val id = selected ?: return null
        if (!canOpenSavedChat(id, rows, registry, pendingDraft(id))) {
            select(null)
            return null
        }
        return id
    }
}

internal fun canOpenSavedChat(
    id: String, rows: List<SessionSummary>, registry: WorkspaceSnapshot, pendingDraft: Boolean = false,
): Boolean {
    val row = rows.singleOrNull { it.sessionId == id } ?: return false
    return id.isNotBlank() && !row.isSubagent && (!row.blank || pendingDraft) && id !in registry.archivedIds
}

/** Remember the containing folder, not the workspace itself. Never combine it with a phone path. */
internal fun parentFolder(path: String): String? {
    if (!isAbsoluteHostDirectory(path)) return null
    val windows = !path.startsWith('/')
    val separator = if (windows) path[2] else '/'
    val rootLength = if (windows) 3 else 1
    val trimmed = path.trimEnd(separator)
    if (trimmed.length <= rootLength) return null
    val cut = trimmed.lastIndexOf(separator)
    return path.take(maxOf(rootLength, cut))
}

// Queue in user-action order before dispatching IO. A new login reads behind any already
// accepted sign-out, even if the previous Navigation entry has since been destroyed.
internal val viewPrefsLock = Mutex()

internal class ChatViewPersistence private constructor(
    private val owner: ChatViewPrefs?,
    private val scope: CoroutineScope,
    workspace: WorkspacePrefs,
    sessionId: String?,
    val hostId: String? = null,
    draftTexts: Map<String, String> = emptyMap(),
    replies: ReplyIndex = ReplyIndex(),
    layout: ChatFolderLayout = ChatFolderLayout(),
    times: Map<String, Instant> = emptyMap(),
    seenJson: String? = null,
    val pendingSetup: PendingChatSetups = PendingChatSetups(),
    writeDrawer: (String, String) -> Boolean = { _, _ -> true },
    writeReplies: (ReplyIndex) -> Boolean = { true },
) {
    val seen = ChatHomeSeen(seenJson) { value -> save { writeDrawer("seen", value) } }
    private var writeTimes: Job? = null
    val folders = ChatFolderStore(layout, times,
        writeLayout = { value -> save { writeDrawer("view", value.encode()) } },
        writeCreated = { value ->
            writeTimes?.cancel()
            writeTimes = scope.launch {
                delay(400)
                save { writeDrawer("created", JSONObject(value.mapValues { it.value.toEpochMilli() }).toString()) }
            }
        },
    )
    // The selected destination belongs to this login's empty draft, never to a restored session.
    var pendingFolder by mutableStateOf<String?>(null)
    val versions = ReplyVersions(replies) { index -> save { writeReplies(index) } }
    val attachmentDrafts = io.github.kouzakiumi.dsh_pocket.chat.ChatDraftMedia()
    private var featureVisit: FeatureVisit? = null
    fun featuresFor(id: String?): FeatureVisit = featureVisit?.takeIf { it.conversation == id }
        ?: FeatureVisit(id).also { featureVisit = it }

    val drafts = SessionDrafts(draftTexts) { id, text -> save { saveDraft(id, text) } }
    // Creation moves the first prompt before the first frame arrives. The user may
    // have kept the defaults or the host may already have applied the initial picks.
    fun takeChatRestore(rows: List<SessionSummary>?, registry: WorkspaceSnapshot?): String? =
        state.takeRestore(rows, registry) { id -> id != NEW_DRAFT && drafts.hasText(id) }

    val state = ChatViewState(
        workspace, sessionId,
        saveWorkspace = { value -> save { saveWorkspace(value) } },
        saveSelection = { previous, next ->
            save { if (next == null) clearSelectionIfCurrent(previous) else saveSelection(next) }
        },
    )
    var failed by mutableStateOf(false)
        private set

    companion object {
        /** Resolve the optional profile before exposing its drawer or accepting any user choice. */
        suspend fun load(
            store: PrefsStore, carrier: DshCarrier, scope: CoroutineScope, run: ManagedEngineRun? = null,
        ): ChatViewPersistence {
            if (run != null) {
                check(run.current())
                return loadProfile(store, scope, "local").also { check(run.current()) }
            }
            val id = try {
                carrier.preferenceHostId()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            currentCoroutineContext().ensureActive()
            if (id == null) return ChatViewPersistence(null, scope, WorkspacePrefs(), null)
            // Manual loopback login is not proof of ownership of the app's local runtime.
            return loadProfile(store, scope, "engine-$id")
        }

        suspend fun remote(store: PrefsStore, scope: CoroutineScope, remote: RemoteProfile) =
            loadProfile(store, scope, remote.id, remote.kind)

        private suspend fun loadProfile(
            store: PrefsStore, scope: CoroutineScope, profile: String, kind: String = "local",
        ): ChatViewPersistence {
            val target = ChatViewPrefs(store, kind, profile)
            val repliesKey = "reply.versions.$kind.$profile"
            return viewPrefsLock.withLock {
                withContext(Dispatchers.IO) {
                    val replies = try {
                        ReplyIndex.decode(store.string(repliesKey))
                    } catch (_: ClassCastException) {
                        ReplyIndex()
                    }
                    fun readDrawer(key: String) = runCatching { store.string("drawer.$key.$kind.$profile") }.getOrNull()
                    val created = readDrawer("created")?.let { runCatching { JSONObject(it) }.getOrNull() }
                    val times = buildMap {
                        if (created != null) for (id in created.keys()) {
                            val time = (created.opt(id) as? Number)?.toLong() ?: continue
                            if (time > 0) put(id, Instant.ofEpochMilli(time))
                        }
                    }
                    ChatViewPersistence(target, scope, target.loadWorkspace(), target.loadSelection(),
                        "$kind:$profile", target.loadDrafts(), replies,
                        ChatFolderLayout.decode(readDrawer("view")), times, readDrawer("seen"),
                        pendingSetup = PendingChatSetups.load(store, kind, profile), writeDrawer = { key, value ->
                            runCatching { store.putString("drawer.$key.$kind.$profile", value) }.getOrDefault(false)
                        }) { index ->
                        try {
                            store.putString(repliesKey, index.encode())
                        } catch (_: RuntimeException) {
                            false
                        }
                    }
                }
            }
        }
    }

    private fun save(write: ChatViewPrefs.() -> Boolean) {
        val target = owner ?: return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val committed = withContext(NonCancellable) {
                viewPrefsLock.withLock { withContext(Dispatchers.IO) { target.write() } }
            }
            if (!committed) failed = true
        }
    }

    fun dismissFailure() {
        failed = false
    }
}
