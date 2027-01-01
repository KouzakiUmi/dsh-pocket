package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.ChatDrawerActions
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.DrawerAttention
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import java.time.Instant

@Composable
internal fun rememberDrawerActions(
    model: ChatHostModel, view: ChatViewPersistence, actions: WorkspaceActions?, strings: L10n,
    onArchived: (() -> Unit)? = null,
): ChatDrawerActions? {
    val carrier = model.carrier ?: return null
    if (actions == null) return null
    val archived = rememberUpdatedState(onArchived)
    val owner = remember(view, carrier, actions, strings, onArchived != null) {
        LoginDrawerActions(model, view, carrier, actions, strings, if (onArchived == null) null else ({ archived.value?.invoke() }))
    }
    val chat = model.selection
    val live = if (chat == null) null else key(chat) { chat.session.hostWork.collectAsStateWithLifecycle().value }
    val registration = if (chat == null) null else key(chat) { chat.session.state.collectAsStateWithLifecycle().value.actions }
    val pending = registration?.pending?.collectAsStateWithLifecycle()?.value
    val rows = model.hostSessions
    LaunchedEffect(owner, chat, live, rows, registration, pending) {
        owner.attention = emptyMap()
        if (live == null || registration == null || chat == null) return@LaunchedEffect
        val current = pending?.mapTo(hashSetOf()) { it.eventId }
        while (model.selection === chat && model.workspaceActions === actions && model.owns(carrier)) {
            val now = System.nanoTime() / 1_000_000L
            owner.attention = live.attention(rows, now, chat.id, current).mapValues { (_, kind) ->
                when (kind) {
                    DrawerAttention.Approval -> strings.stateCordisPending
                    DrawerAttention.Plan -> strings.statePlanPending
                    DrawerAttention.Question -> strings.stateQuestionPending
                }
            }
            delay(live.nextAttentionDelay(now) ?: break)
        }
    }
    return owner
}

private class LoginDrawerActions(
    val model: ChatHostModel, val view: ChatViewPersistence, val carrier: DshCarrier,
    val actions: WorkspaceActions, override val strings: L10n, override val onArchived: (() -> Unit)?,
) : ChatDrawerActions {
    override val autoResume get() = if (current()) model.workspace?.autoResume else null
    override val folders get() = view.folders
    override val seen get() = view.seen
    override var attention by mutableStateOf(emptyMap<String, String>())
    override fun group(id: String) = view.versions.index.group(id)
    override fun current() = model.workspaceActions === actions && model.chatView === view &&
        model.status == ChatHomeStatus.Ready && model.owns(carrier)

    private var batch = ArchiveBatch(emptySet())

    override fun closeSelected(ids: Set<String>) {
        if (!current()) return
        batch = ArchiveBatch(ids)
        model.selection?.takeIf { it.id in ids }?.let { model.showNewChat(it) }
    }

    override fun newChat(folderId: String) {
        if (current() && folders.layout.folders.any { it.id == folderId }) {
            model.showNewChat(model.selection, folderId)
        }
    }

    override fun refresh() {
        if (current()) model.refresh()
    }

    private fun row(id: String) = if (!current() || id in model.workspace?.archivedIds.orEmpty()) null else
        model.sessions.singleOrNull { it.sessionId == id && !it.blank && !it.isSubagent }

    override suspend fun firstEvent(id: String): Instant? {
        if (row(id) == null) return null
        val args = buildJsonObject {
            putJsonObject("request") {
                putJsonObject("address") { put("kind", "session"); put("sessionId", id) }
                put("throughSeq", 0)
                put("maxMessages", 1)
            }
        }
        val result = carrier.sessionEvents(args) { current() } as? DshRpcResult.Ok ?: return null
        if (!current()) return null
        val records = (result.value as? JsonObject)?.get("records") as? JsonArray ?: return null
        for (record in records) {
            val event = (record as? JsonObject)?.get("event") as? JsonObject ?: continue
            if ((event["seq"] as? JsonPrimitive)?.intOrNull != 0) continue
            val time = (event["time"] as? JsonPrimitive)?.longOrNull ?: continue
            if (time > 0) return Instant.ofEpochMilli(time)
        }
        return null
    }

    override suspend fun pin(id: String, pinned: Boolean): String? =
        if (row(id) == null) strings.shellDeleteInventoryChanged else actions.pin(id, pinned, strings)

    override suspend fun archive(id: String): String? =
        if (row(id) == null) strings.shellArchiveFailed else actions.archive(id, strings, batch = batch)

    override suspend fun deletionSupported(): Boolean {
        val http = carrier as? HttpWsCarrier ?: return false
        return current() && http.supportsSessionDeletion() && current()
    }

    override suspend fun delete(id: String): String? {
        val http = carrier as? HttpWsCarrier ?: return strings.shellDeleteUnsupported
        val target = row(id) ?: return strings.shellDeleteInventoryChanged
        if (target.running) return strings.shellDeleteRunning
        val failure = view.deleteConfirmedSession(http, id, strings, ::current, actions::authenticationFailed)
        if (failure == null) closeSelected(setOf(id))
        return failure
    }
}

/** While the search route owns workspace/follow it also owns the archive membership check. */
internal fun archiveDeletion(model: ChatHostModel, carrier: DshCarrier, strings: L10n): (suspend (String) -> String?)? {
    val http = carrier as? HttpWsCarrier ?: return null
    val view = model.chatView ?: return null
    return { id ->
        view.deleteConfirmedSession(http, id, strings, { model.owns(carrier) && model.chatView === view }) {
            model.workspaceActions?.authenticationFailed()
        }
    }
}

private suspend fun ChatViewPersistence.deleteConfirmedSession(
    http: HttpWsCarrier, id: String, strings: L10n, current: () -> Boolean, authenticationFailed: () -> Unit,
): String? {
    if (!current()) return strings.shellDeleteOwnerChanged
    try {
        http.deleteSessionPermanently(id)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: DshRemoteException) {
        return when (failure.code) {
            "session-active" -> strings.shellDeleteRunning
            "session-related" -> strings.shellDeleteRelated
            "writer-held" -> strings.shellDeleteWriterHeld
            "not-found" -> strings.shellDeleteNotFound
            "unavailable" -> strings.shellDeleteUnavailable
            else -> strings.shellDeleteFailed
        }
    } catch (failure: DshHttpException) {
        if (failure.requiresSignIn && current()) authenticationFailed()
        return strings.shellDeleteUnavailable
    } catch (_: DshProtocolException) {
        return strings.shellDeleteProtocolError
    } catch (_: Exception) {
        return strings.shellDeleteConnectionLost
    }
    if (!current()) return strings.shellDeleteOwnerChanged
    drafts.save(id, "", null)
    drafts.shelf.forget(id)
    attachmentDrafts.forget("session/" + id)
    folders.update(folders.layout.move(setOf(id), null))
    return null
}
