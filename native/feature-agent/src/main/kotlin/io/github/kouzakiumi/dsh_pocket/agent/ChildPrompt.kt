package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.HistoryPage
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionFollow
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionLogEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionWire
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.*
import org.json.JSONObject

internal const val CHILD_PROMPT = "subagents/prompt"
private const val CHILD_SELECT_MODEL = "subagents/selectModelByUser"

internal fun childMode(entry: JsonObject?, identity: JsonObject?): String {
    val modes = listOfNotNull(entry, identity).filter { "mode" in it }.map { it.text("mode") }
    return when {
        "external" in modes -> "external"
        "one-shot" in modes -> "one-shot"
        modes.isNotEmpty() && modes.all { it == "continuable" } -> "continuable"
        else -> "unknown"
    }
}

/** Re-read both endpoints of the address. A catalog-only child is not sufficient authority to send. */
internal fun confirmedChild(parent: String, child: String, rows: List<SessionSummary>, forModel: Boolean = false): Boolean {
    if (parent.isBlank() || child.isBlank() || child == parent) return false
    val owner = rows.singleOrNull { it.sessionId == parent } ?: return false
    val target = rows.singleOrNull { it.sessionId == child } ?: return false
    if (!target.isSubagent || target.parentSessionId != parent) return false
    val entries = (owner.projections.values["subagentCatalog"] as? JsonArray).orEmpty()
        .filterIsInstance<JsonObject>().filter { it.text("id") == child }
    if (entries.size > 1) return false
    val identity = target.projections.values["subagent"]
    if (identity != null && identity !is JsonObject) return false
    val entry = entries.singleOrNull()
    val resolved = identity as? JsonObject
    return (if (forModel) childModelMode(entry, resolved) else childMode(entry, resolved)) == "continuable"
}

/** A catalogue placeholder must not hide the mode on the child's own verified projection. */
internal fun childModelMode(entry: JsonObject?, identity: JsonObject?): String =
    childMode(entry?.takeUnless { it.text("mode") == "unknown" }, identity)

internal fun promptByChild(version: String?): Boolean = sessionReleaseAtLeast(version?.trim(), "0.2.3-alpha.4")

internal data class ChildInput(
    val text: String, val images: List<PromptImage>, val mode: PromptMode,
    val requestId: String = UUID.randomUUID().toString(),
)

internal data class ChildScreenState(
    val items: List<ChatItem>, val running: Boolean, val eligible: Boolean,
    val window: ChildWindow?, val received: Set<String>,
    val inputTurn: AgentWorkId?,
)

private sealed interface ChildChange {
    class Frame(val value: JsonObject) : ChildChange
    class Prefix(val window: ChildWindow, val page: HistoryPage) : ChildChange
}

/** One passive, explicitly addressed follow. This visit never activates a session, listens to Host
 * events or joins the parent's command path. Each fresh link starts without a grant. */
internal class ChildVisit(
    private val carrier: DshCarrier, private val parent: String, private val child: String,
    private val current: () -> Boolean,
) {
    private val disposed = AtomicBoolean()
    private val sending = AtomicBoolean()
    private val incoming = Channel<ChildChange>(128)
    @Volatile private var synchronized = false
    @Volatile private var grant: Any? = null
    private val legacyStop = "subagents/interruptByParent"
    private val userStop = "subagents/interruptByUser"
    private val stopEndpoint get() = if (carrier.allowsEndpoint(legacyStop)) legacyStop else userStop
    @Volatile private var running = false
    @Volatile private var inputTurn: AgentWorkId? = null
    fun ownsTurn(turn: AgentWorkId) = inputTurn === turn && running && live()
    val canStop get() = running && carrier.allowsEndpoint(stopEndpoint)
    val canSelectModel get() = live() && carrier.allowsEndpoint(CHILD_SELECT_MODEL) &&
        (carrier.hostVersion == null || sessionReleaseAtLeast(carrier.hostVersion, "0.2.3-alpha.3"))

    /** Re-verify both ends before writing. Never save a child selection as a global default. */
    suspend fun selectModel(selection: ModelSelection): ModelSelection {
        check(canSelectModel && sending.compareAndSet(false, true))
        try {
            require(selection.provider.isNotBlank() && selection.model.isNotBlank())
            val rows = SessionDirectory.from(carrier).listSessions()
            currentCoroutineContext().ensureActive()
            check(canSelectModel && confirmedChild(parent, child, rows, forModel = true))
            val result = carrier.call(CHILD_SELECT_MODEL, buildJsonObject {
                putJsonObject("request") {
                    put("childSessionId", child)
                    put("provider", selection.provider)
                    put("model", selection.model)
                    selection.reasoningEffort?.let { put("reasoningEffort", it) }
                }
            })
            currentCoroutineContext().ensureActive()
            check(canSelectModel)
            val value = when (result) {
                is DshRpcResult.Error -> throw result.error
                is DshRpcResult.Ok -> result.value as? JsonObject
            }
            val selected = value?.get("selected") as? JsonObject
            return selected?.let { ModelSelection.fromJson(JSONObject(it.toString())) }
                ?.takeIf { it.provider.isNotBlank() && it.model.isNotBlank() }
                ?: throw DshProtocolException("Missing child model selection receipt")
        } finally {
            sending.set(false)
        }
    }
    fun retire() { disposed.set(true); grant = null; incoming.close() }
    fun live() = !disposed.get() && synchronized && current() && carrier.allowsEndpoint("session/follow") &&
        carrier.allowsEndpoint("session/list") && carrier.allowsEndpoint(CHILD_PROMPT)

    fun toggle(previous: Any?): Any? {
        if (previous !== grant || !live()) return null
        grant = if (previous == null) Any() else null
        return grant
    }

    suspend fun loadOlder(window: ChildWindow) {
        val page = readWhenReady({ !disposed.get() && current() }) {
            childPage(carrier, parent, child, "continuable", window) { !disposed.get() && current() }
        }
        if (!disposed.get() && current()) incoming.send(ChildChange.Prefix(window, page))
    }

    fun watch() = flow {
        require(parent.isNotBlank() && child.isNotBlank() && parent != child)
        check(!disposed.get() && carrier.allowsEndpoint("session/follow"))
        val id = UUID.randomUUID().toString()
        val address = childAddress(parent, child, "continuable")
        val payload = SessionWire.follow(id, address).getJSONObject("payload")
        val follow = SessionFollow(child)
        val epoch = follow.begin()
        val link = carrier.openLink()
        try {
            link.start(onFrame = { frame ->
                if (frame.text("streamId") == id) {
                    val value = frame["value"] as? JsonObject
                    if (frame.text("type") != "item" || value == null ||
                        !incoming.trySend(ChildChange.Frame(value)).isSuccess) retire()
                }
            }, onLost = { _, _ -> retire() })
            link.open(id, "session/follow", Json.parseToJsonElement(payload.toString()).jsonObject)
            val first = withTimeoutOrNull(20_000) { incoming.receive() } as? ChildChange.Frame
                ?: error("Missing child snapshot")
            val snapshot = teamSnapshot(parent, child, first.value)
            val identity = snapshot.projections.values
            synchronized = !identity.has("subagent") ||
                identity.optJSONObject("subagent")?.opt("mode") == "continuable"
            val transcript = follow.transcript
            var received = snapshot.events.childReceipts() + transcriptReceipts(snapshot.projections.inboxMessages().values.flatten())
            var next: ChildChange = first
            while (!disposed.get()) {
                // Only this collector mutates the transcript. Network reads for a prefix may
                // overlap live frames, but a late page can never replace a newer prefix.
                val applied = when (val change = next) {
                    is ChildChange.Prefix -> {
                        if (transcript.oldestSeq == change.window.before) {
                            transcript.prependHistory(change.page)
                            received = received + change.page.events.childReceipts()
                            true
                        } else false
                    }
                    is ChildChange.Frame -> {
                        val event = change.value["event"] as? JsonObject
                        if (event?.text("type") == "subagent/descriptor") {
                            synchronized = false
                            grant = null
                        }
                        when (epoch.accept(JSONObject(change.value.toString()))) {
                            SessionFollow.Result.APPLIED -> {
                                when (event?.text("type")) {
                                    "user/message" -> received = received +
                                        listOf(SessionLogEvent.fromJson(JSONObject(event.toString()))).childReceipts()
                                    "agent/inbox/spliced" -> received = received +
                                        transcriptReceipts(transcript.inbox.map { it.message })
                                }
                                true
                            }
                            SessionFollow.Result.DUPLICATE -> false
                            else -> error("Child session lost synchronization")
                        }
                    }
                }
                if (applied) {
                    running = transcript.running
                    val frame = (next as? ChildChange.Frame)?.value
                    inputTurn = when {
                        !running -> null
                        inputTurn == null || frame?.text("type") == "snapshot" ||
                            (frame?.get("event") as? JsonObject)?.text("type") == "turn/start" -> AgentWorkId()
                        else -> inputTurn
                    }
                    emit(ChildScreenState(transcript.items, running, synchronized, transcript.olderWindow(), received, inputTurn))
                }
                next = incoming.receive()
            }
            error("Child session closed")
        } finally {
            retire()
            epoch.retire()
            incoming.cancel()
            runCatching { link.cancel(id) }
            withContext(NonCancellable) { runCatching { link.close() } }
        }
    }.flowOn(Dispatchers.Default)

    suspend fun submit(
        token: Any?, input: ChildInput?, dispatching: () -> Unit = {}, unchanged: () -> Boolean,
    ): Boolean {
        // An explicit stop of a running turn, unlike steering or queueing, does not send a message.
        fun authorized() = token === grant && (if (input == null) canStop else token != null) && live() && unchanged()
        if (!authorized() || !sending.compareAndSet(false, true)) return false
        try {
            val version = if (input != null && carrier is HttpWsCarrier) carrier.sessionRelease() else carrier.hostVersion
            currentCoroutineContext().ensureActive()
            if (!authorized()) return false
            val sessions = SessionDirectory.from(carrier).listSessions()
            currentCoroutineContext().ensureActive()
            if (!authorized() || !confirmedChild(parent, child, sessions)) return false
            val endpoint = if (input == null) stopEndpoint else CHILD_PROMPT
            val args = buildJsonObject {
                fun JsonObjectBuilder.address(short: Boolean) {
                    put("childSessionId", child)
                    if (!short) {
                        put("parentSessionId", parent)
                        put("mode", "continuable")
                    }
                }
                if (input == null) address(endpoint == userStop)
                else putJsonObject("request") {
                    require(input.text.isNotBlank() || input.images.isNotEmpty())
                    address(promptByChild(version))
                    put("requestId", input.requestId)
                    put("delivery", input.mode.wire)
                    put("clientTimeZone", ZoneId.systemDefault().id)
                    putJsonArray("content") {
                        if (input.text.isNotEmpty()) addJsonObject { put("type", "text"); put("text", input.text) }
                        for (image in input.images) addJsonObject {
                            put("type", "image")
                            put("mediaType", image.mediaType.trim().lowercase())
                            put("data", image.base64Data)
                            image.name?.let { put("name", it) }
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            if (!authorized() || !carrier.allowsEndpoint(endpoint)) return false
            dispatching()
            suspend fun call(name: String, payload: JsonObject) {
                val reply = carrier.call(name, payload)
                if (reply is DshRpcResult.Error) throw reply.error
            }
            try {
                call(endpoint, args)
            } catch (error: DshException) {
                // agents_api.dart interruptSubagent. Only an absent legacy method permits a
                // second endpoint. Never retry a refusal, an ambiguous failure, or a prompt.
                val absent = (error is DshHttpException && error.statusCode == 404) ||
                    (error is DshRemoteException && error.code == "gateway/invocation-unavailable" &&
                        error.details?.text("endpoint") == legacyStop)
                if (endpoint != legacyStop || !absent || !carrier.allowsEndpoint(userStop)) throw error
                currentCoroutineContext().ensureActive()
                if (!authorized()) return false
                call(userStop, buildJsonObject { put("childSessionId", child) })
            }
            return token === grant && live()
        } finally {
            sending.set(false)
        }
    }
}
