package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.WorkspaceEdit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One workspace/follow baseline owns these main-thread actions. A unary reply can precede or
 * follow the matching stream update. Never replace the stream's newer order or pins with it.
 */
internal class WorkspaceActions(
    private val directory: SessionDirectory,
    initial: WorkspaceSnapshot,
    private val onAuthRequired: () -> Unit,
    private val confirmationMs: Long = 5_000L,
    private val onRefreshNeeded: () -> Unit = {},
) {
    private val live = MutableStateFlow<WorkspaceSnapshot?>(initial)
    private var writer: Job? = null

    fun update(snapshot: WorkspaceSnapshot) {
        if (live.value != null) live.value = snapshot
    }

    fun retire() {
        live.value = null
        writer?.cancel()
    }

    fun authenticationFailed() {
        if (live.value != null) onAuthRequired()
    }

    suspend fun edit(
        shown: WorkspaceSnapshot,
        edit: WorkspaceEdit,
        strings: L10n,
        onAdded: (String) -> Unit,
    ): String? {
        val fallback = when (edit) {
            is WorkspaceEdit.Add -> strings.remoteWorkspaceErrAdd
            is WorkspaceEdit.Rename -> strings.remoteWorkspaceErrRename
            is WorkspaceEdit.Remove -> strings.remoteWorkspaceErrRemove
            is WorkspaceEdit.Move -> strings.commonSaveFailed
        }
        return write(strings, fallback) { current ->
            when (edit) {
                is WorkspaceEdit.Add -> {
                    val path = edit.path
                    if (!isAbsoluteHostDirectory(path)) return@write strings.remoteWorkspaceErrInvalidPath
                    val added = directory.createWorkspace(path).workspace
                    if (!confirmed { it.workspaces.any { w -> w.workspaceId == added.workspaceId && w.path == added.path } }) {
                        return@write unconfirmed(strings)
                    }
                    onAdded(added.workspaceId)
                }
                is WorkspaceEdit.Rename -> {
                    val row = edit.workspace
                    if (row !in current.workspaces) return@write strings.remoteWorkspaceErrNotFound
                    val title = edit.title.trim()
                    if (title.isEmpty()) return@write strings.remoteWorkspaceNameRequired
                    if (row.title == title) return@write null
                    val reply = directory.renameWorkspace(row.workspaceId, title)
                    if (reply.workspaceId != row.workspaceId || reply.title != title) return@write unconfirmed(strings)
                    if (!confirmed { it.workspaces.any { w -> w.workspaceId == row.workspaceId && w.title == title } }) {
                        return@write unconfirmed(strings)
                    }
                }
                is WorkspaceEdit.Remove -> {
                    val row = edit.workspace
                    if (row !in current.workspaces) return@write strings.remoteWorkspaceErrNotFound
                    directory.deleteWorkspace(row.workspaceId)
                    if (!confirmed { it.workspaces.none { w -> w.workspaceId == row.workspaceId } }) {
                        return@write unconfirmed(strings)
                    }
                }
                is WorkspaceEdit.Move -> {
                    // Bind the anchor to the order shown when the user tapped the arrow.
                    if (current.workspaces != shown.workspaces) return@write fallback
                    val index = shown.workspaces.indexOf(edit.workspace)
                    val target = if (edit.up) index - 1 else index + 1
                    if (index < 0 || target !in shown.workspaces.indices) return@write fallback
                    val order = shown.workspaces.map { it.workspaceId }.toMutableList()
                    val id = order.removeAt(index)
                    val before = order.getOrNull(target)
                    order.add(target, id)
                    val reply = directory.moveWorkspace(id, before)
                    if (reply != order || !confirmed { it.workspaces.map(Workspace::workspaceId) == order }) {
                        return@write unconfirmed(strings)
                    }
                }
            }
            null
        }
    }

    suspend fun archive(id: String, strings: L10n): String? = write(strings, strings.shellArchiveFailed) { current ->
        if (id.isBlank() || id in current.archivedIds) return@write strings.shellArchiveFailed
        val reply = directory.archiveSession(id, stopActivity = true)
        if (id in reply && confirmed { id in it.archivedIds }) null else unconfirmed(strings)
    }

    suspend fun pin(id: String, pinned: Boolean, strings: L10n): String? {
        val fallback = if (pinned) strings.shellPinFailed else strings.shellUnpinFailed
        return write(strings, fallback) { current ->
            if (id.isBlank() || id in current.archivedIds || (id in current.pinnedIds) == pinned) return@write fallback
            val reply = if (pinned) directory.pinSession(id) else directory.unpinSession(id)
            if ((id in reply) == pinned && confirmed { id !in it.archivedIds && (id in it.pinnedIds) == pinned }) {
                null
            } else unconfirmed(strings)
        }
    }

    // A lost reply, or a re-registration using a previously removed ID, may require
    // a new authoritative baseline. Offer a read-only refresh, never replay the write.
    private fun unconfirmed(strings: L10n): String {
        if (live.value != null) onRefreshNeeded()
        return strings.hostCardUnconfirmed
    }

    private suspend fun confirmed(matches: (WorkspaceSnapshot) -> Boolean): Boolean {
        currentCoroutineContext().ensureActive()
        return withTimeoutOrNull(confirmationMs) {
            live.first { it == null || matches(it) }
        } != null
    }

    private suspend fun write(
        strings: L10n,
        fallback: String,
        operation: suspend (WorkspaceSnapshot) -> String?,
    ): String? = coroutineScope {
        ensureActive()
        val current = live.value ?: return@coroutineScope strings.remoteWorkspaceErrLoad
        if (writer != null) return@coroutineScope fallback
        writer = coroutineContext.job
        try {
            operation(current)
        } catch (e: CancellationException) {
            throw e
        } catch (e: DshHttpException) {
            ensureActive()
            if (e.requiresSignIn) {
                authenticationFailed()
                strings.stateEngineAuthFailed
            } else fallback
        } catch (e: DshRemoteException) {
            when (e.code) {
                "workspace/invalid-path" -> strings.remoteWorkspaceErrInvalidPath
                "workspace/name-conflict" -> strings.remoteWorkspaceErrNameConflict
                "workspace/not-found" -> strings.remoteWorkspaceErrNotFound
                "gateway/method-not-found" -> strings.remoteWorkspaceErrUnsupported
                else -> fallback
            }
        } catch (_: Exception) {
            ensureActive()
            unconfirmed(strings)
        } finally {
            writer = null
        }
    }
}
