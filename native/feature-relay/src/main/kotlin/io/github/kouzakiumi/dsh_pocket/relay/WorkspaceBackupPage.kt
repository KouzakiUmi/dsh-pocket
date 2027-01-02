package io.github.kouzakiumi.dsh_pocket.relay

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.File
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun WorkspaceBackupPage(
    carrier: DshCarrier?,
    strings: L10n,
    onBack: () -> Unit,
    current: () -> Boolean,
    onChanged: () -> Unit = {},
) {
    key(carrier, strings) {
        val app = LocalContext.current.applicationContext
        val scope = rememberCoroutineScope()
        val owns by rememberUpdatedState(current)
        val changed by rememberUpdatedState(onChanged)
        val relay = carrier as? RelayCarrier
        val page = remember {
            WorkspaceBackupActions(scope, strings, relay?.backup, { owns() }, { changed() },
                openStore = { WorkspaceBackupStore.open(File(app.filesDir, "session-backups"), FlutterSecureSecretStore(app)) },
                directory = {
                    val live = checkNotNull(relay)
                    val rows = withTimeoutOrNull(15_000) { workspaceFeed(live).first().workspaces }
                        ?: throw DshTransportException("WORKSPACE_TIMEOUT")
                    BackupDirectory(rows, readWhenReady({ owns() }) { SessionDirectory.from(live).listSessions() })
                })
        }
        WorkspaceBackupContent(page, strings, onBack)
    }
}

private sealed interface BackupPrompt {
    class WorkspaceChoice(val rows: List<Workspace>) : BackupPrompt
    class SessionChoice(val rows: List<SessionSummary>) : BackupPrompt
    class Actions(val row: SessionBackup) : BackupPrompt
    class Confirm(
        val title: String,
        val text: String,
        val confirmLabel: String,
        val destructive: Boolean = false,
        val accept: () -> Unit,
    ) : BackupPrompt
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkspaceBackupContent(page: WorkspaceBackupActions, s: L10n, onBack: () -> Unit) {
    LaunchedEffect(page) {
        snapshotFlow { page.available() }.first { it }
        page.reload()
    }
    val link = page.transfer
    val store = page.store
    val directory = page.list
    val workspaces = directory?.workspaces.orEmpty()
    var workspaceId by remember(page) { mutableStateOf<String?>(null) }
    var selectedSession by remember(page) { mutableStateOf<String?>(null) }
    var prompt by remember(page, store) { mutableStateOf<BackupPrompt?>(null) }
    val workspace = workspaces.firstOrNull { it.workspaceId == workspaceId } ?: workspaces.firstOrNull()
    val sessions = directory?.eligible(workspace).orEmpty()
    val session = sessions.firstOrNull { it.sessionId == selectedSession }
    val sessionTitle = session?.let { it.title ?: it.sessionId } ?: s.backupWorkspace
    val ready = !page.busy
    val pending = store?.restores.orEmpty().filter { it.pending }
    val rows = store?.backups.orEmpty()
    val context = LocalContext.current
    fun live() = page.available() && page.store === store && page.list === directory
    fun show(dialog: BackupPrompt) { if (live() && prompt == null) prompt = dialog }
    fun back() { if (!page.busy && prompt == null) onBack() }
    BackHandler(enabled = page.busy) {
        Toast.makeText(context, s.stateLoading, Toast.LENGTH_SHORT).show()
    }
    DshSettingsScaffold(title = s.backupTitle, modifier = Modifier.testTag("backup-page"),
        onNavigateBack = ::back, backContentDescription = s.commonBack, backEnabled = !page.busy) {
        item {
            Text(s.backupHint, Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (page.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth().testTag("backup-storage-loading")) }
        else if (store == null) item {
            DshSettingsSection {
                DshSettingsRow(s.backupStorageFailed, Modifier.testTag("backup-storage-retry"),
                    subtitle = s.commonRetry, onClick = { if (live()) page.reload() })
            }
        }
        item {
            DshSettingsSection(title = link?.peer?.hostName ?: s.commonRemoteHost) {
                when {
                    link == null -> DshSettingsRow(s.backupConnectHost, Modifier.testTag("backup-connect"))
                    page.loadingList -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    directory == null -> DshSettingsRow(s.commonFailedTryAgain, Modifier.testTag("backup-host-retry"),
                        subtitle = s.commonRetry, enabled = ready, onClick = { if (live()) page.reload() })
                    workspace == null -> DshSettingsRow(s.backupNoWorkspace, Modifier.testTag("backup-no-workspace"))
                    else -> {
                        DshSettingsRow(workspace.title, Modifier.testTag("backup-workspace"),
                            enabled = ready, onClick = { show(BackupPrompt.WorkspaceChoice(workspaces)) })
                        if (link.canExport) {
                            DshSettingsRow(sessionTitle, Modifier.testTag("backup-session"),
                                enabled = ready, onClick = { show(BackupPrompt.SessionChoice(sessions)) })
                            DshSettingsRow(s.backupToPhone, Modifier.testTag("backup-save"),
                                enabled = ready && store != null, onClick = {
                                    if (live() && prompt == null && workspace == (workspaces.firstOrNull {
                                            it.workspaceId == workspaceId
                                        } ?: workspaces.firstOrNull()) &&
                                        session == sessions.firstOrNull { it.sessionId == selectedSession }) {
                                        page.export(workspace, session?.sessionId)
                                    }
                                })
                        } else DshSettingsRow(s.backupExportUnsupported, Modifier.testTag("backup-export-unsupported"))
                    }
                }
            }
        }
        if (page.busy || page.message != null) item {
            DshSettingsSection {
                if (page.busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    DshSettingsRow(s.stateLoading, Modifier.testTag("backup-busy"), subtitle = page.message)
                    DshSettingsRow(s.commonCancel, Modifier.testTag("backup-cancel"),
                        enabled = !page.committing && !page.cancelled, onClick = page::cancel)
                } else page.message?.let { Text(it, Modifier.testTag("backup-message").padding(16.dp)) }
            }
        }
        itemsIndexed(pending, key = { _, entry -> "pending-" + entry.requestId }) { index, item ->
            DshSettingsSection(title = if (index == 0) s.backupPending else null) {
                DshSettingsRow(item.target.hostName, Modifier.testTag("backup-pending-$index"),
                    subtitle = item.explanation(s))
                DshSettingsRow(s.backupCheck, Modifier.testTag("backup-pending-$index-check"),
                    enabled = ready && link?.canImport == true, onClick = {
                        if (live() && prompt == null && item in store?.restores.orEmpty()) page.query(item)
                    })
                DshSettingsRow(s.backupAcknowledge, Modifier.testTag("backup-pending-$index-acknowledge"),
                    enabled = ready, onClick = {
                        show(BackupPrompt.Confirm(s.backupAcknowledge, s.backupAcknowledgeConfirm, s.commonConfirm) {
                            page.acknowledge(item)
                        })
                    })
            }
        }
        if (store != null && rows.isEmpty()) item {
            DshSettingsSection(title = s.backupOnPhone) { DshSettingsRow(s.backupEmpty, Modifier.testTag("backup-empty")) }
        }
        itemsIndexed(rows, key = { _, row -> "backup-" + row.id }) { index, row ->
            val completed = store?.restores?.firstOrNull { it.backupId == row.id && !it.pending }
            val subtitle = row.source.hostName + " · " + backupDate(row.createdAt) +
                (completed?.let { "\n" + it.explanation(s) } ?: "")
            DshSettingsSection(title = if (index == 0) s.backupOnPhone else null) {
                DshSettingsRow(row.title, Modifier.testTag("backup-item-$index"),
                    subtitle = subtitle, enabled = ready, onClick = {
                        if (row in store?.backups.orEmpty()) show(BackupPrompt.Actions(row))
                    })
            }
        }
        if (rows.isNotEmpty() && link != null && !link.canImport) item {
            DshSettingsSection {
                DshSettingsRow(s.backupImportUnsupported, Modifier.testTag("backup-import-unsupported"))
            }
        }
    }
    val dialog = prompt
    fun close() { if (prompt === dialog) prompt = null }
    fun active() = live() && prompt === dialog
    if (dialog != null) key(dialog) {
        when (dialog) {
            is BackupPrompt.Confirm -> DshConfirmDialog(
                title = dialog.title,
                message = dialog.text,
                confirmLabel = dialog.confirmLabel,
                dismissLabel = s.commonCancel,
                destructive = dialog.destructive,
                confirmModifier = Modifier.testTag("backup-confirm"),
                onConfirm = {
                    if (active()) {
                        close()
                        dialog.accept()
                    }
                },
                onDismiss = ::close,
            )
            is BackupPrompt.WorkspaceChoice -> DshBottomSheet(::close, title = workspace?.title) {
                LazyColumn {
                    itemsIndexed(dialog.rows, key = { _, row -> row.workspaceId }) { index, row ->
                        DshSettingsRow(row.title, Modifier.testTag("backup-workspace-$index")
                            .semantics { selected = row.workspaceId == workspace?.workspaceId }, subtitle = row.path,
                            onClick = {
                                if (active() && row in workspaces) {
                                    workspaceId = row.workspaceId
                                    selectedSession = null
                                    close()
                                }
                            })
                    }
                }
            }
            is BackupPrompt.SessionChoice -> DshBottomSheet(::close, title = sessionTitle) {
                LazyColumn {
                    item {
                        DshSettingsRow(s.backupWorkspace, Modifier.testTag("backup-session-all")
                            .semantics { selected = session == null }, onClick = {
                                if (active()) { selectedSession = null; close() }
                            })
                    }
                    itemsIndexed(dialog.rows, key = { _, row -> row.sessionId }) { index, row ->
                        DshSettingsRow(row.title ?: row.sessionId, Modifier.testTag("backup-session-$index")
                            .semantics { selected = row.sessionId == session?.sessionId }, onClick = {
                                if (active() && row in sessions) { selectedSession = row.sessionId; close() }
                            })
                    }
                }
            }
            is BackupPrompt.Actions -> DshBottomSheet(::close, title = dialog.row.title,
                subtitle = dialog.row.source.hostName) {
                val row = dialog.row
                DshSettingsRow(s.backupRestore, Modifier.testTag("backup-restore"),
                    enabled = workspace != null && link?.canImport == true, onClick = {
                        if (active() && workspace != null && link?.canImport == true && store != null) {
                            close()
                            if (store.unresolved(row, link.peer) != null) page.restore(workspace, row)
                            else show(BackupPrompt.Confirm(
                                s.backupRestore,
                                s.backupRestoreConfirm(row.title, workspace.title),
                                s.backupRestore,
                                destructive = true,
                            ) {
                                page.restore(workspace, row)
                            })
                        }
                    })
                DshSettingsRow(s.commonDelete, Modifier.testTag("backup-delete"), danger = true, onClick = {
                    if (active()) {
                        close()
                        show(BackupPrompt.Confirm(
                            s.commonDelete,
                            s.backupDeleteConfirm,
                            s.commonDelete,
                            destructive = true,
                        ) { page.delete(row) })
                    }
                })
            }
        }
    }
}

private fun backupDate(iso: String): String {
    val date = runCatching { Instant.parse(iso).atZone(ZoneId.systemDefault()).toLocalDate() }
        .getOrElse { runCatching { LocalDateTime.parse(iso).toLocalDate() }.getOrNull() }
    return date?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)) ?: iso
}
