package io.github.kouzakiumi.dsh_pocket.shell

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdown
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun Context.notice(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
private fun size(bytes: Long) = String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)

@Composable
internal fun PocketUpdateLaunch(
    updates: PocketUpdates, strings: L10n, mayOffer: Boolean, onPair: (() -> Unit)? = null,
) {
    if (!updates.canUpdate) return
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activity = LocalContext.current.findComponentActivity() ?: return
    val available by rememberUpdatedState(mayOffer)
    var show by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(updates, lifecycle) {
        val after = android.os.SystemClock.elapsedRealtime() + 6000
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!show || !available) updates.resumed(activity)
            delay((after - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0))
            if (!show && updates.automatic() && available && view.hasWindowFocus() &&
                ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) != true) show = true
        }
    }
    if (show && mayOffer) UpdateDialog(updates, strings, onPair) { show = false }
}

private fun PocketUpdateStatus.label(s: L10n): String? = when {
    checking -> s.commonInProgress
    task == UpdateTask.Downloading -> percent?.let { s.updateTileDownloadingPercent(it) } ?: s.updateTileDownloading
    task == UpdateTask.Verifying -> s.updateTileVerifying
    task == UpdateTask.Installing || receipt.unresolved -> s.updateTileInstalling
    task == UpdateTask.Permission || task == UpdateTask.Ready -> s.updateTileReady
    offer != null && isSkipped -> s.updateTileSkipped(offer.version)
    offer != null -> s.updateTileNewVersion(offer.version)
    rateLimited -> s.updateRateLimitedShort
    checkFailed -> s.updateTileUnavailable
    checked -> s.updateTileUpToDate
    else -> null
}

@Composable
internal fun UpdateRows(updates: PocketUpdates, strings: L10n, onPair: (() -> Unit)? = null) {
    val state by updates.state.collectAsState()
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var show by rememberSaveable { mutableStateOf(false) }
    val label = state.label(strings)
    val badge = state.offer != null && !state.checking && (state.task == UpdateTask.Ready ||
        state.task == UpdateTask.Permission || (!state.busy && !state.isSkipped))
    DshSettingsSection(title = strings.updateCheck) {
        DshSettingsRow(strings.updateCheck, modifier = settingFocus("updateCheck").testTag("update-check"),
            enabled = state.loaded && !state.checking, showChevron = !state.checking,
            trailing = if (state.checking) {
                { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) }
            } else if (badge && label != null) {
                { Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(label, Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium)
                } }
            } else null,
            value = label.takeUnless { badge || state.checking },
            onClick = {
                scope.launch {
                    val now = updates.state.value
                    if (!now.busy && now.receipt.status == "none") updates.checkNow()?.join()
                    val result = updates.state.value
                    when {
                        result.offer != null || result.receipt.status != "none" -> show = true
                        result.rateLimited -> context.notice(strings.updateRateLimited)
                        result.checkFailed -> context.notice(strings.updateCheckUnavailable)
                        result.checked -> context.notice(strings.updateUpToDate)
                    }
                }
            })
        if (updates.canUpdate) DshSettingsSwitchRow(strings.updateAutoCheck, state.auto,
            { updates.auto(it) { context.notice(strings.commonSaveFailed) } },
            modifier = settingFocus("updateAutoCheck"),
            subtitle = strings.updateAutoCheckDaily, enabled = state.loaded && !state.saving)
    }
    if (show) UpdateDialog(updates, strings, onPair) { show = false }
}

internal enum class UpdateAction { Download, Cancel, Skip, Export, Page, Install, System, Permission, Refresh,
    Authorize, Result, EndWait, Select }

@Composable
private fun UpdateDialog(updates: PocketUpdates, s: L10n, onPair: (() -> Unit)?, dismiss: () -> Unit) {
    val state by updates.state.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val activity = context.findComponentActivity()
    val offer = state.offer
    val feedback = LocalDshFeedback.current
    var previousTask by remember { mutableStateOf(state.task) }
    LaunchedEffect(state.task) {
        if (state.task == UpdateTask.Ready &&
            (previousTask == UpdateTask.Downloading || previousTask == UpdateTask.Verifying)) feedback.emit(DshBeat.Success)
        previousTask = state.task
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // About can own the foreground while the chat launch effect is stopped.
    LaunchedEffect(lifecycle, activity) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (activity != null) updates.resumed(activity)
        }
    }
    if (!state.externalPrompt) PocketUpdateSheet(state, s, updates.canUpdate, onPair, dismiss) { action, input ->
        when (action) {
            UpdateAction.Download -> offer?.let(updates::prepare)
            UpdateAction.Cancel -> updates.cancel()
            UpdateAction.Skip -> if (offer != null) {
                updates.skip(offer) { context.applicationContext.notice(s.commonSaveFailed) }
                dismiss()
            }
            UpdateAction.Export -> if (offer != null) scope.launch {
                val saved = updates.export(offer)
                context.notice(if (saved == null) s.updateExportApkFailed else s.updateExportApkDone(saved))
            }
            UpdateAction.Page -> {
                val uri = Uri.parse(if (offer == null) "$RELEASES/latest" else "$RELEASES/tag/${offer.tag}")
                if (runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }.isFailure)
                    context.notice(s.updateBrowserOpenFailed(uri.host.orEmpty(), uri.path.orEmpty()))
            }
            UpdateAction.Install, UpdateAction.System -> if (offer != null && activity != null) {
                updates.install(activity, offer, input, action == UpdateAction.System)
            }
            UpdateAction.Permission -> updates.requestPermission(context)
            UpdateAction.Refresh -> updates.refreshRoutes()
            UpdateAction.Authorize -> activity?.let(updates::authorize)
            UpdateAction.Result -> updates.reconcile()
            UpdateAction.EndWait -> if (activity != null) updates.reconcile(activity)
            UpdateAction.Select -> updates.select(UpdateRoute.valueOf(input))
        }
    }
}

private fun UpdateIssue.description(s: L10n, bytes: Long?): Pair<String, String> = when (this) {
    UpdateIssue.Network -> s.updateDownloadInterrupted to s.updateDownloadInterruptedMessage
    UpdateIssue.Unavailable -> s.updateDownloadUnavailable to s.updateDownloadUnavailableMessage
    UpdateIssue.Checksum -> s.updateChecksumFailed to s.updateChecksumFailedMessage
    UpdateIssue.Storage -> s.updateStorageWriteFailed to s.updateStorageWriteFailedMessage
    UpdateIssue.Space -> s.commonStorageFull to (bytes?.let { s.updateSpaceRequired(size(2 * it)) } ?: s.updateFreeSpaceRetry)
    UpdateIssue.Settings -> s.updateSettingsOpenFailed to s.updateSettingsOpenFailedMessage
    UpdateIssue.Cancelled -> s.updateInstallCancelled to s.updateInstallCancelledMessage
    UpdateIssue.Unconfirmed -> s.updateInstallUnconfirmed to s.updateInstallUnconfirmedMessage
    UpdateIssue.Signature -> s.updateSignatureMismatch to s.updateSignatureMismatchMessage
    UpdateIssue.Package -> s.updateWrongPackage to s.updateWrongPackageMessage
    UpdateIssue.Downgrade -> s.updateDowngradeBlocked to s.updateDowngradeBlockedMessage
    UpdateIssue.Incompatible -> s.updateIncompatible to s.updateIncompatibleMessage
    UpdateIssue.Invalid -> s.updatePackageCorrupt to s.updatePackageCorruptMessage
    UpdateIssue.Blocked -> s.updateInstallBlocked to s.updateInstallBlockedMessage
    UpdateIssue.Install -> s.updateInstallIncomplete to s.updateInstallIncompleteMessage
}

@Composable
private fun UpdateNotice(state: PocketUpdateStatus, s: L10n) {
    val receipt = state.receipt
    val progress = state.task == UpdateTask.Downloading
    val (title, detail) = when {
        receipt.status == "pending" -> s.selfUpdatePendingTitle to s.selfUpdatePendingMessage
        receipt.status == "unknown" -> s.selfUpdateUnknownTitle to s.selfUpdateUnknownMessage
        receipt.verified -> s.selfUpdateVerifiedTitle to s.selfUpdateVerifiedVersion(state.current.name, state.current.code)
        receipt.status == "failed" -> s.selfUpdateFailedTitle to s.selfUpdateFailedMessage
        state.issue != null -> state.issue.description(s, state.offer?.apk?.size)
        progress -> (state.percent?.let { s.updateDownloadingPercent(it) } ?: s.updateDownloading) to
            (s.updateDownloadSource("GitHub") + " · " + s.updateDownloadInBackgroundNote)
        state.task == UpdateTask.Verifying -> s.updateVerifyingPackage to s.updateVerifyingPackageNote
        state.task == UpdateTask.Installing -> s.updateInstalling to
            (if (state.route == UpdateRoute.System) s.updateConfirmInstallNote else s.selfUpdateNativeConfirm)
        state.task == UpdateTask.Permission -> s.updateAllowInstall to s.updateAllowInstallMessage
        state.task == UpdateTask.Ready -> s.updatePackageDownloaded to s.updateReadyToInstall
        else -> return
    }
    val scheme = MaterialTheme.colorScheme
    val fill = when {
        state.task == UpdateTask.Failed || receipt.status == "failed" -> scheme.errorContainer
        state.task == UpdateTask.Permission || receipt.unresolved -> scheme.tertiaryContainer
        else -> scheme.secondaryContainer
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = fill) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (progress) Text(listOfNotNull(size(state.received), state.total?.let(::size)).joinToString(" / "),
                    style = MaterialTheme.typography.labelSmall)
            }
            if (progress && state.total != null) {
                LinearProgressIndicator(progress = { (state.percent ?: 0L) / 100f }, modifier = Modifier.fillMaxWidth())
            } else if (state.busy && !receipt.unresolved) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(detail, style = MaterialTheme.typography.bodySmall)
            receipt.error?.let { Text(s.selfUpdateErrorCode(it), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun RoutePicker(
    state: PocketUpdateStatus, s: L10n, port: String, changePort: (String) -> Unit,
    onPair: (() -> Unit)?, action: (UpdateAction, String) -> Unit,
) {
    val route = state.route
    var expanded by remember { mutableStateOf(false) }
    val small = MaterialTheme.typography.bodySmall
    fun label(value: UpdateRoute) = when (value) {
        UpdateRoute.System -> s.selfUpdateSystem
        UpdateRoute.Shizuku -> s.selfUpdateShizuku
        UpdateRoute.Adb -> s.selfUpdateAdb
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            DshSettingsRow(s.selfUpdateTransport, value = label(route), enabled = !state.reading,
                modifier = Modifier.testTag("update-route"), onClick = { expanded = true })
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                UpdateRoute.entries.forEach { item ->
                    DropdownMenuItem(text = { Text(label(item)) }, onClick = {
                        changePort("")
                        expanded = false
                        action(UpdateAction.Select, item.name)
                    })
                }
            }
        }
        Text(s.selfUpdateSecurityNote, style = small)
        if (route != UpdateRoute.System) {
            Text(s.selfUpdateNativeConfirm, style = small)
            if (route == UpdateRoute.Shizuku) {
                val uid = state.routes.uid
                Text(s.selfUpdateShizukuStatus(when {
                    uid != null && uid != 2000L -> s.selfUpdateUnsupportedIdentity
                    state.routes.granted -> s.selfUpdateReady
                    else -> s.selfUpdatePermissionRequired
                }))
                Text("${s.androidShellUid}: ${uid?.toString() ?: s.androidShellUidUnknown}", style = small)
                TextButton({ action(UpdateAction.Authorize, "") }, enabled = !state.reading && state.routes.shizuku) {
                    Text(s.selfUpdateAuthorize)
                }
            } else {
                Text(if (state.routes.paired) s.selfUpdateAdbPaired else s.selfUpdateAdbNotPaired)
                Text(s.selfUpdateAdbHint, style = small)
                val invalid = port.isNotEmpty() && (port.toIntOrNull() ?: 0) !in 1..65535
                OutlinedTextField(port, { changePort(it.filter { c -> c in '0'..'9' }) },
                    modifier = Modifier.fillMaxWidth().testTag("update-adb-port"), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = invalid,
                    label = { Text(s.androidShellConnectPort) },
                    supportingText = { Text(if (invalid) s.androidShellErrorInvalidArguments else s.androidShellConnectPortHint) })
                if (onPair != null) TextButton(onPair, enabled = !state.reading) { Text(s.selfUpdatePairing) }
            }
            state.privilegedError?.let { Text(s.selfUpdateErrorCode(it), style = small) }
            TextButton({ action(UpdateAction.Refresh, "") }, enabled = !state.reading) { Text(s.selfUpdateRefresh) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PocketUpdateSheet(
    state: PocketUpdateStatus, s: L10n, canInstall: Boolean, onPair: (() -> Unit)?,
    dismiss: () -> Unit, action: (UpdateAction, String) -> Unit,
) {
    val offer = state.offer
    val title = when {
        offer == null -> s.updateCheck
        state.rateLimited -> s.updateRateLimitedShort
        state.checkFailed -> s.updateTileUnavailable
        else -> s.updateNewVersionFound
    }
    val systemRetry = state.issue in setOf(UpdateIssue.Cancelled, UpdateIssue.Unconfirmed, UpdateIssue.Blocked, UpdateIssue.Install)
    val controls = canInstall && !state.busy && state.ready != null &&
        (state.task == UpdateTask.Ready || state.task == UpdateTask.Permission || systemRetry)
    var port by remember(offer?.tag, state.route) { mutableStateOf("") }
    var export by remember(offer?.tag) { mutableStateOf(false) }
    DshBottomSheet(dismiss, title = title, closeContentDescription = s.commonClose,
        modifier = Modifier.testTag("update-sheet")) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (offer == null) {
                Text(s.updateCurrentVersion(state.current.toString()))
            } else {
                val context = LocalContext.current
                val icon = remember(context) {
                    runCatching {
                        val bitmap = android.graphics.Bitmap.createBitmap(128, 128, android.graphics.Bitmap.Config.ARGB_8888)
                        context.applicationInfo.loadIcon(context.packageManager).apply {
                            setBounds(0, 0, bitmap.width, bitmap.height)
                            draw(android.graphics.Canvas(bitmap))
                        }
                        bitmap.asImageBitmap()
                    }.getOrNull()
                }
                val date = remember(state.published) {
                    state.published?.let {
                        runCatching { Instant.parse(it).atZone(ZoneId.systemDefault()).toLocalDate().toString() }.getOrNull()
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (icon != null) Image(icon, null, Modifier.size(52.dp))
                    Column(Modifier.weight(1f)) {
                        Text("DSH Pocket " + offer.tag.drop(1), style = MaterialTheme.typography.titleLarge)
                        Text(listOfNotNull(s.updateCurrentVersion(state.current.toString()),
                            size(state.total ?: offer.apk.size), date).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            UpdateNotice(state, s)
            if (controls) RoutePicker(state, s, port, { port = it }, onPair, action)
            if (offer != null) {
                Text(s.updateReleaseNotes, style = MaterialTheme.typography.titleSmall)
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    val notes = remember(offer.notes, s.locale) { updateNotes(offer.notes, s.locale.tag) }
                    val block = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                    if (notes.isBlank()) Text(s.updateNoReleaseNotes, block)
                    else ChatMarkdown(notes, block, selectable = false)
                }
                if (canInstall) Text(s.updateInstallKeepsData, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.receipt.canEnd) Text(s.selfUpdateEndWaitingNote, style = MaterialTheme.typography.bodySmall)
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 16.dp)) {
            val button = Modifier.heightIn(min = 48.dp)
            @Composable
            fun pair(primary: String, event: UpdateAction?, enabled: Boolean = true, secondary: String = s.commonLater,
                cancel: () -> Unit = dismiss) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(cancel, button.weight(1f)) { Text(secondary) }
                    Button({ if (event == null) dismiss() else action(event, port) }, button.weight(1f), enabled = enabled) { Text(primary) }
                }
            }
            fun run(event: UpdateAction) = action(event, "")
            val ready = !state.reading && !state.exporting && !state.checking && state.routes.accepts(state.route, port)
            when {
                state.receipt.unresolved -> {
                    pair(s.selfUpdateReadResult, UpdateAction.Result, !state.reading, s.commonClose)
                    if (state.receipt.canEnd) TextButton({ run(UpdateAction.EndWait) }, Modifier.fillMaxWidth(),
                        enabled = !state.reading) { Text(s.selfUpdateEndWaiting) }
                }
                offer == null -> Button(dismiss, button.fillMaxWidth()) { Text(s.commonClose) }
                !canInstall -> pair(s.updateOpenReleasePage, UpdateAction.Page)
                state.task == UpdateTask.Downloading -> pair(s.updateDownloadInBackground, null,
                    secondary = s.updateCancelDownload) { run(UpdateAction.Cancel) }
                state.task == UpdateTask.Verifying || state.task == UpdateTask.Installing ->
                    Button({}, button.fillMaxWidth(), enabled = false) {
                        Text(if (state.task == UpdateTask.Verifying) s.updateVerifying else s.updateInstallingBusy)
                    }
                state.task == UpdateTask.Idle -> {
                    pair(s.updateUpdateNow, UpdateAction.Download)
                    if (!state.isSkipped) TextButton({ run(UpdateAction.Skip) }, Modifier.fillMaxWidth(),
                        enabled = !state.saving) { Text(s.updateSkipVersion) }
                }
                state.issue?.browserOnly == true -> pair(s.updateOpenReleasePage, UpdateAction.Page, secondary = s.commonClose)
                state.task == UpdateTask.Permission && state.route == UpdateRoute.System ->
                    pair(s.updateOpenPermissionSettings, UpdateAction.Permission)
                state.ready == null -> pair(s.commonRetry, UpdateAction.Download)
                else -> {
                    pair(if (state.task == UpdateTask.Failed) s.commonRetry else s.commonInstall, UpdateAction.Install, ready)
                    if (state.route == UpdateRoute.System && systemRetry) TextButton(
                        { run(UpdateAction.System) }, Modifier.fillMaxWidth(), enabled = ready,
                    ) { Text(s.updateInstallWithSystem) }
                }
            }
            if (canInstall && state.ready != null && !state.receipt.unresolved &&
                (state.task == UpdateTask.Ready || state.task == UpdateTask.Failed))
                TextButton({ export = true }, Modifier.fillMaxWidth().testTag("update-export-apk"),
                    enabled = !state.busy) { Text(s.updateExportApk) }
        }
    }
    if (export) DshConfirmDialog(s.updateExportApkTitle, s.updateExportApkMessage, s.updateExportApk, s.commonCancel,
        onConfirm = { export = false; action(UpdateAction.Export, "") }, onDismiss = { export = false })
}
