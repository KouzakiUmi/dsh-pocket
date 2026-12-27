package io.github.kouzakiumi.dsh_pocket.chat

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGutter
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** A login outlives workspace/follow. Android may stop that feed while DocumentsUI is in front.
 * Never move the picker below the feed's key, or a returned ZIP could be lost or retargeted. */
@Composable
fun WorkspaceImportHost(
    carrier: DshCarrier?,
    strings: L10n,
    managing: Boolean,
    workspaces: List<Workspace>?,
    current: () -> Boolean,
    onAuthRequired: () -> Unit,
    onImported: () -> Unit,
    canOpen: (String) -> Boolean,
    onOpen: (Workspace, String) -> Unit,
): ((Workspace) -> Unit)? {
    if (carrier !is HttpWsCarrier) return null
    return key(carrier) {
        ActiveWorkspaceImport(carrier, strings, managing, workspaces, current, onAuthRequired,
            onImported, canOpen, onOpen)
    }
}

@Composable
private fun ActiveWorkspaceImport(
    carrier: HttpWsCarrier,
    strings: L10n,
    managing: Boolean,
    workspaces: List<Workspace>?,
    current: () -> Boolean,
    onAuthRequired: () -> Unit,
    onImported: () -> Unit,
    canOpen: (String) -> Boolean,
    onOpen: (Workspace, String) -> Unit,
): ((Workspace) -> Unit)? {
    val scope = rememberCoroutineScope()
    val owns by rememberUpdatedState(current)
    val rows by rememberUpdatedState(workspaces)
    var target by remember { mutableStateOf<Workspace?>(null) }
    var source by remember { mutableStateOf<WorkspaceImport?>(null) }
    val visible = managing || target != null
    LaunchedEffect(visible) {
        source = if (visible && owns()) {
            try { WorkspaceImport.probe(carrier) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null } // The original menu hides unadvertised capabilities.
        } else null
    }
    val api = source ?: return null
    val row = target
    if (row != null) key(row, api) {
        val active = workspaces?.importTarget(row)
        if (workspaces != null && active == null || !owns()) {
            LaunchedEffect(row) { target = null }
        } else {
            val context = LocalContext.current
            val version = remember(context) {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.1.0"
            }
            WorkspaceImportPane(
                strings, api.limits,
                ready = { scope.isActive && owns() && target === row && rows?.importTarget(row) != null },
                onDismiss = { if (target === row) target = null },
                onAuthRequired = onAuthRequired, onImported = onImported,
                canOpen = canOpen,
                onOpen = { id ->
                    rows?.importTarget(row)?.let {
                        if (owns() && target === row) {
                            target = null
                            onOpen(it, id)
                        }
                    }
                },
                execute = { archive, progress -> api.run(row.workspaceId, version, archive, progress) },
            )
        }
    }
    val show by rememberUpdatedState(managing)
    val select: (Workspace) -> Unit = { chosen ->
        if (scope.isActive && owns() && show && source === api && chosen in rows.orEmpty() && target == null) {
            target = chosen
        }
    }
    return select
}

// Newly imported session IDs and updatedAt change as the import runs. They are not folder identity.
internal fun List<Workspace>.importTarget(row: Workspace) = singleOrNull {
    it.workspaceId == row.workspaceId && it.path == row.path && it.createdAt == row.createdAt
}

private class ImportRequest(val document: Uri?)
internal class WorkspaceArchiveTooLarge : IOException()

/** DocumentsUI can return pipes, unknown sizes or stale lengths. Snapshot once in private cache,
 * enforcing the advertised bound on actual bytes before opening the Host request. */
internal suspend fun copyWorkspaceArchive(input: InputStream, file: File, limit: Long) {
    file.outputStream().use { output ->
        val buffer = ByteArray(64 * 1024)
        var remaining = limit
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            if (count > remaining) throw WorkspaceArchiveTooLarge()
            output.write(buffer, 0, count)
            remaining -= count
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkspaceImportPane(
    s: L10n,
    limits: WorkspaceImportLimits,
    ready: () -> Boolean,
    onDismiss: () -> Unit,
    onAuthRequired: () -> Unit,
    onImported: () -> Unit,
    canOpen: (String) -> Boolean,
    onOpen: (String) -> Unit,
    execute: suspend (File?, suspend (WorkspaceImportStep) -> Unit) -> WorkspaceImportResult,
) {
    val context = LocalContext.current.applicationContext
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(ready)
    val expired by rememberUpdatedState(onAuthRequired)
    val refresh by rememberUpdatedState(onImported)
    val available by rememberUpdatedState(canOpen)
    val open by rememberUpdatedState(onOpen)
    var request by remember { mutableStateOf<ImportRequest?>(null) }
    var picking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var step by remember { mutableStateOf<WorkspaceImportStep?>(null) }
    var done by remember { mutableStateOf<WorkspaceImportResult.Done?>(null) }
    fun begin(document: Uri?) {
        if (!scope.isActive || request != null || done != null || picking) return
        error = null
        step = null
        request = ImportRequest(document)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { document ->
        if (picking) {
            picking = false
            if (document != null) {
                if (document.scheme == ContentResolver.SCHEME_CONTENT) begin(document)
                else error = s.dsImportNotExport
            }
        }
    }
    val active = request
    LaunchedEffect(active) {
        if (active == null) return@LaunchedEffect
        var file: File? = null
        try {
            val archive = active.document?.let { uri ->
                withContext(Dispatchers.IO) {
                    val temp = File.createTempFile("workspace-import-", ".zip", context.cacheDir)
                    file = temp
                    val stream = context.contentResolver.openInputStream(uri) ?: throw IOException()
                    stream.use { copyWorkspaceArchive(it, temp, limits.maxUploadBytes) }
                    temp
                }
            }
            // A fresh baseline must still name this exact folder after returning from DocumentsUI.
            if (withTimeoutOrNull(30_000) { snapshotFlow { current() }.first { it } } == null) {
                error = s.dsImportUnavailable
                return@LaunchedEffect
            }
            ensureActive()
            if (request !== active || !current()) return@LaunchedEffect
            val result = execute(archive) { update ->
                withContext(Dispatchers.Main.immediate) {
                    if (request === active) step = update
                }
            }
            ensureActive()
            if (request !== active) return@LaunchedEffect
            when (result) {
                is WorkspaceImportResult.Done -> {
                    done = result
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (current()) refresh()
                }
                is WorkspaceImportResult.Failure -> error = importFailure(s, result.reason)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            ensureActive()
            if (request === active) error = when {
                failure is WorkspaceArchiveTooLarge -> s.dsImportTooLarge
                failure is WorkspaceImportInterrupted -> s.dsImportInterrupted
                failure is DshHttpException && failure.requiresSignIn -> {
                    if (current()) expired()
                    s.stateEngineAuthFailed
                }
                else -> s.dsImportFailed
            }
        } finally {
            file?.let { withContext(NonCancellable + Dispatchers.IO) { it.delete() } }
            if (request === active) request = null
        }
    }

    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || request == null && !picking })
    DshBottomSheet(
        onDismissRequest = { if (request == null && !picking) onDismiss() },
        sheetState = state, title = s.dsImportTitle,
        modifier = Modifier.testTag("workspace-import-pane"),
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).animateContentSize()
            .padding(horizontal = DshSheetGutter), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val result = done
            when {
                result != null -> {
                    val first = result.sessionIds.firstOrNull()
                    Box(Modifier.size(56.dp).align(Alignment.CenterHorizontally)
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape), Alignment.Center) {
                        Text("✓", style = MaterialTheme.typography.headlineMedium)
                    }
                    Text(s.dsImportDone(result.sessionIds.size.toLong()), Modifier.align(Alignment.CenterHorizontally),
                        style = MaterialTheme.typography.titleMedium)
                    if (result.skipped.isNotEmpty()) Text(s.dsImportSkipped(result.skipped.size.toLong()),
                        Modifier.align(Alignment.CenterHorizontally), style = MaterialTheme.typography.bodySmall)
                    if (result.omittedByLimit > 0) Text(s.dsImportOmitted(result.omittedByLimit),
                        Modifier.align(Alignment.CenterHorizontally), style = MaterialTheme.typography.bodySmall)
                    if (first != null) Button(
                        onClick = {
                            if (scope.isActive && current() && done === result) {
                                if (available(first)) open(first) else refresh()
                            }
                        }, enabled = ready(),
                        modifier = Modifier.fillMaxWidth().testTag("workspace-import-open"),
                    ) { Text(if (canOpen(first)) s.dsImportOpen else s.commonRetry) }
                }
                active != null -> ImportRunning(s, active.document == null, step) {
                    if (scope.isActive && request === active) {
                        request = null
                        error = s.dsImportCancelled
                    }
                }
                else -> {
                    Text(s.dsImportHint(limits.maxSessions), style = MaterialTheme.typography.bodySmall)
                    error?.let {
                        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer) {
                            Text(it, Modifier.fillMaxWidth().padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite })
                        }
                    }
                    if (limits.account) ImportChoice(s.dsImportFromAccount, s.dsImportFromAccountHint,
                        "account", !picking && ready()) { if (current()) begin(null) }
                    ImportChoice(s.dsImportFromArchive, s.dsImportFromArchiveHint, "archive", !picking && ready()) {
                        if (scope.isActive && !picking && request == null && done == null && current()) {
                            picking = true
                            try { picker.launch(arrayOf("*/*")) }
                            catch (_: Exception) { picking = false; error = s.dsImportFailed }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportChoice(title: String, subtitle: String, tag: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().testTag("workspace-import-$tag").clickable(enabled = enabled, onClick = onClick)
            .padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ColumnScope.ImportRunning(s: L10n, account: Boolean, step: WorkspaceImportStep?, cancel: () -> Unit) {
    val phase = when (step) {
        is WorkspaceImportStep.Download -> 1
        is WorkspaceImportStep.Write -> 2
        else -> 0
    }
    if (account) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val colors = MaterialTheme.colorScheme
        listOf(s.dsImportPhaseExport, s.dsImportPhaseDownload, s.dsImportPhaseWrite).forEachIndexed { index, label ->
            val color = if (index <= phase) colors.primary else colors.outlineVariant
            if (index > 0) HorizontalDivider(Modifier.weight(1f).padding(horizontal = 6.dp), color = color)
            Box(Modifier.size(18.dp).border(1.dp, color, CircleShape)
                .background(if (index < phase) colors.primary else colors.surface, CircleShape), Alignment.Center) {
                if (index < phase) Text("✓", style = MaterialTheme.typography.labelSmall, color = colors.onPrimary)
                if (index == phase) Box(Modifier.size(8.dp).background(color, CircleShape))
            }
            Text(label, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelMedium)
        }
    }
    fun mb(bytes: Long) = String.format(Locale.ROOT, "%.1f", bytes / 1048576.0)
    val fraction = when (step) {
        is WorkspaceImportStep.Download -> step.total?.takeIf { it > 0 }?.let { step.received.toFloat() / it }
        is WorkspaceImportStep.Write -> step.total.takeIf { it > 0 }?.let { step.done.toFloat() / it }
        else -> null
    }
    when (step) {
        null -> Text(s.dsImportStarting)
        is WorkspaceImportStep.Export -> Text(s.dsImportExporting)
        is WorkspaceImportStep.Download -> Text(s.dsImportDownloading(mb(step.received), step.total?.let(::mb) ?: "?"))
        is WorkspaceImportStep.Write -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.dsImportWriting, Modifier.weight(1f))
            Text(step.done.toString() + " / " + step.total, style = MaterialTheme.typography.titleMedium)
        }
    }
    if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else {
        val value by animateFloatAsState(fraction.coerceIn(0f, 1f), label = "import")
        LinearProgressIndicator(progress = { value }, modifier = Modifier.fillMaxWidth())
    }
    Text(s.dsImportKeepsWritten, style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = cancel, modifier = Modifier.align(Alignment.CenterHorizontally)
        .testTag("workspace-import-cancel")) { Text(s.commonCancel) }
}

internal fun importFailure(s: L10n, reason: String) = when (reason) {
    "busy" -> s.dsImportBusy
    "signed-out", "no-chat-account", "no-chat-user" -> s.dsImportSignedOut
    "export-timeout" -> s.dsImportExportTimeout
    "account-request-failed", "export-failed", "download-failed" -> s.dsImportExportFailed
    "too-large" -> s.dsImportTooLarge
    "unreadable-archive", "missing-index", "unsupported-version" -> s.dsImportNotExport
    "no-conversations" -> s.dsImportEmpty
    "workspace-not-found" -> s.dsImportNoWorkspace
    else -> s.dsImportFailed
}
