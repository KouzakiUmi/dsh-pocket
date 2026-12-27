package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.kouzakiumi.dsh_pocket.chat.ChatDrawerActions
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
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
    return remember(view, carrier, actions, strings, onArchived) {
        LoginDrawerActions(model, view, carrier, actions, strings, onArchived)
    }
}

private class LoginDrawerActions(
    val model: ChatHostModel, val view: ChatViewPersistence, val carrier: DshCarrier,
    val actions: WorkspaceActions, override val strings: L10n, override val onArchived: (() -> Unit)?,
) : ChatDrawerActions {
    override val folders get() = view.folders
    override fun group(id: String) = view.versions.index.group(id)
    override fun current() = model.workspaceActions === actions && model.chatView === view &&
        model.status == ChatHomeStatus.Ready && model.owns(carrier)

    override fun closeSelected(ids: Set<String>) {
        if (!current()) return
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
        val result = carrier.call("session/page", args) as? DshRpcResult.Ok ?: return null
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
        if (row(id) == null) strings.shellArchiveFailed else actions.archive(id, strings)

    override suspend fun deletionSupported(): Boolean {
        val http = carrier as? HttpWsCarrier ?: return false
        return current() && http.supportsSessionDeletion() && current()
    }

    override suspend fun delete(id: String): String? {
        val http = carrier as? HttpWsCarrier ?: return strings.shellDeleteUnsupported
        val target = row(id) ?: return strings.shellDeleteInventoryChanged
        if (target.running) return strings.shellDeleteRunning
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
            if (failure.requiresSignIn && current()) actions.authenticationFailed()
            return strings.shellDeleteUnavailable
        } catch (_: DshProtocolException) {
            return strings.shellDeleteProtocolError
        } catch (_: Exception) {
            return strings.shellDeleteConnectionLost
        }
        if (!current()) return strings.shellDeleteOwnerChanged
        closeSelected(setOf(id))
        view.drafts.save(id, "", null)
        folders.update(folders.layout.move(setOf(id), null))
        return null
    }
}
