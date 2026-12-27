package io.github.kouzakiumi.dsh_pocket.relay

import androidx.compose.runtime.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.IOException
import kotlinx.coroutines.*

internal data class BackupDirectory(val workspaces: List<Workspace>, val sessions: List<SessionSummary>) {
    fun eligible(workspace: Workspace?) = sessions.filter {
        !it.isSubagent && it.parentSessionId == null && !it.blank &&
            workspace != null && it.sessionId in workspace.sessionIds
    }
    fun contains(row: Workspace) = workspaces.singleOrNull { it.workspaceId == row.workspaceId }?.let {
        it.path == row.path && it.createdAt == row.createdAt
    } == true
}

internal fun BackupRestore.explanation(s: L10n) = when {
    sessionId != null && workspaceAttached == true -> s.backupRestored(sessionId)
    sessionId != null -> s.backupRestoredDetached(sessionId)
    partialSessionId != null -> s.backupPartial(partialSessionId)
    else -> s.backupUnknown
}

/** The caller keys this state and its coroutine scope to the current route and login.
 * All mutations, including local acknowledgements, are serialized with the visible confirmation. */
internal class WorkspaceBackupActions(
    private val scope: CoroutineScope,
    private val s: L10n,
    val transfer: WorkspaceBackupTransfer?,
    private val current: () -> Boolean,
    private val changed: () -> Unit,
    private val openStore: suspend () -> WorkspaceBackupStore,
    private val directory: suspend () -> BackupDirectory,
) {
    var loading by mutableStateOf(true)
        private set
    var store by mutableStateOf<WorkspaceBackupStore?>(null)
        private set
    var list by mutableStateOf<BackupDirectory?>(null)
        private set
    var loadingList by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var committing by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var cancelled by mutableStateOf(false)
        private set
    private var owner: Any? = null
    private var task: Job? = null

    fun available() = scope.isActive && current() && !busy

    fun reload() {
        if (!available() || task?.isActive == true) return
        loading = true
        store = null
        list = null
        loadingList = transfer != null
        task = scope.launch {
            try { store = openStore() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { store = null }
            finally { loading = false }
            if (transfer != null) {
                try { list = directory() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { list = null }
                finally { loadingList = false }
            }
        }
    }

    fun cancel() {
        if (scope.isActive && current() && busy && !committing) cancelled = true
    }

    private fun live() = scope.isActive && current() && !cancelled
    private fun requireLive() { if (!live()) throw BackupCancelled() }
    private suspend fun liveFromIo() = withContext(Dispatchers.Main.immediate) { live() }

    private fun update(action: suspend (WorkspaceBackupStore) -> Unit) {
        val storage = store ?: return
        if (!available()) return
        val ticket = Any()
        owner = ticket
        busy = true
        committing = false
        cancelled = false
        message = null
        scope.launch {
            try {
                requireLive()
                action(storage)
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                if (scope.isActive && current()) message = when (error) {
                    is BackupCancelled -> s.backupCancelled
                    is BackupUnknown -> s.backupUnknown
                    is DshRemoteException -> s.backupFailed(error.code.takeIf {
                        it.matches(Regex("[A-Z0-9_]{1,80}"))
                    } ?: "BACKUP_UNREADABLE")
                    is IOException -> s.backupFailed("BACKUP_STORAGE_ERROR")
                    else -> s.backupFailed("BACKUP_UNREADABLE")
                }
            } finally {
                if (owner === ticket) {
                    owner = null
                    committing = false
                    busy = false
                }
            }
        }
    }

    fun export(workspace: Workspace, sessionId: String?) {
        val link = transfer?.takeIf { it.canExport } ?: return
        update { storage ->
            val fresh = directory()
            requireLive()
            list = fresh
            check(fresh.contains(workspace) && (sessionId == null ||
                fresh.eligible(fresh.workspaces.single { it.workspaceId == workspace.workspaceId })
                    .any { it.sessionId == sessionId }))
            val titles = fresh.sessions.associate { it.sessionId to it.title }
            var saved = 0L
            val closed = withContext(Dispatchers.IO) {
                link.export(workspace.workspaceId, sessionId, ::liveFromIo) { entry, bytes, hash ->
                    storage.add(SessionBackup(link.peer, workspace.workspaceId, entry.sessionId,
                        titles[entry.sessionId] ?: entry.sessionId, entry.throughSeq, bytes.size.toLong(), hash), bytes)
                    withContext(Dispatchers.Main.immediate) {
                        saved++
                        if (live()) message = s.backupSaved(saved)
                    }
                }
            }
            requireLive()
            message = if (closed) s.backupSaved(saved) else s.backupSavedCloseFailed(saved)
        }
    }

    fun restore(workspace: Workspace, backup: SessionBackup) {
        val link = transfer?.takeIf { it.canImport } ?: return
        update { storage ->
            val unresolved = storage.unresolved(backup, link.peer)
            if (unresolved != null) {
                message = unresolved.explanation(s)
            } else {
                val fresh = directory()
                requireLive()
                list = fresh
                check(fresh.contains(workspace))
                val data = storage.read(backup)
                requireLive()
                val pending = BackupRestore(backup.id, link.peer, workspace.workspaceId)
                var recorded = false
                val result = try {
                    withContext(Dispatchers.IO) {
                        link.restore(backup, data, pending, ::liveFromIo) {
                            if (!liveFromIo()) throw BackupCancelled()
                            storage.record(pending)
                            withContext(Dispatchers.Main.immediate) {
                                recorded = true
                                if (cancelled && current()) storage.forget(pending)
                                requireLive()
                                committing = true
                            }
                        }
                    }
                } catch (failure: DshRemoteException) {
                    if (!recorded || !live()) throw failure
                    val partial = pending.partial(failure)
                    if (partial == null) {
                        // Only an explicit Host refusal can retire a pending commit without checking status.
                        storage.forget(pending)
                        throw failure
                    }
                    record(storage, partial)
                    return@update
                }
                record(storage, pending.completed(result))
                if (live()) changed()
            }
        }
    }

    fun query(item: BackupRestore) {
        val link = transfer?.takeIf { it.canImport } ?: return
        update { storage ->
            check(item in storage.restores && item.pending)
            if (!link.peer.sameDevice(item.target)) {
                message = s.backupOriginalDevice
            } else {
                val result = try { link.status(item)?.let(item::completed) }
                catch (failure: DshRemoteException) { item.partial(failure) ?: throw failure }
                requireLive()
                if (result == null) message = s.backupUnknown else record(storage, result)
            }
        }
    }

    private suspend fun record(storage: WorkspaceBackupStore, item: BackupRestore) {
        requireLive()
        val result = item.explanation(s)
        try {
            storage.record(item)
            if (live()) message = result
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (live()) message = result + "\n" + s.backupRecordFailed
        }
    }

    fun acknowledge(item: BackupRestore) = update { it.forget(item) }
    fun delete(row: SessionBackup) = update { it.delete(row) }
}
