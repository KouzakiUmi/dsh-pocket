package io.github.kouzakiumi.dsh_pocket.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*

internal fun PermissionChoice.label(s: L10n) =
    io.github.kouzakiumi.dsh_pocket.chat.permissionDisplayName(id, s, name)

internal fun PermissionChoice.description(s: L10n) = when (id) {
    "read-only" -> s.featuresPermissionReadOnlyHint
    "workspace-write" -> s.featuresPermissionWorkspaceWriteHint
    "danger-full-access" -> s.featuresPermissionFullAccessHint
    "auto" -> s.featuresPermissionAutoReviewHint
    else -> hint
}

private class PermissionRequest(val state: PermissionSnapshot, val action: PermissionAction)

/** Remember no permission consent across host switches, recreation or process death. */
@Composable
fun PermissionSettings(
    carrier: DshCarrier,
    sessionId: String?,
    strings: L10n,
    local: PermissionLocalHost?,
    isCurrent: () -> Boolean,
    onPhoneControl: () -> Unit,
    onEngine: () -> Unit,
    onBack: () -> Unit,
) = key(PresetOwnerKey(carrier, local), sessionId) {
    val current by rememberUpdatedState(isCurrent)
    val host = remember { PresetHost(carrier) { current() } }
    val api = remember { PermissionSettingsApi(host, sessionId, local) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val s = strings
    var value by remember { mutableStateOf<PermissionSnapshot?>(null) }
    var issue by remember { mutableStateOf<PresetIssue?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var restart by remember { mutableStateOf(false) }
    var storageDenied by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<PermissionRequest?>(null) }
    var authorization by remember { mutableStateOf<PermissionRequest?>(null) }
    val enabled = !busy && authorization == null && host.live()

    fun submit(request: PermissionRequest? = null) {
        if (busy || !host.live() || request != null && request.state !== value) return
        busy = true
        confirmation = null
        authorization = null
        issue = null
        saved = false
        storageDenied = false
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (request == null) api.read() else api.apply(request.state, request.action)
                }
                host.verify()
                value = result
                saved = request != null
                if (request?.action is PermissionAction.PhoneFiles || request?.action == PermissionAction.Repair) {
                    restart = true
                }
            } catch (failure: Exception) {
                val why = failure.presetIssue()
                if (host.live()) {
                    issue = why
                    // Retire stale choices after a failed write or lost login, keeping
                    // loaded choices visible across transient read refreshes.
                    if (request != null || why == PresetIssue.Changed) value = null
                }
            } finally {
                busy = false
            }
        }
    }

    DisposableEffect(host) { onDispose { host.retire() } }
    LaunchedEffect(host) { submit() }

    fun finishAuthorization() {
        val request = authorization ?: return
        authorization = null
        if (local == null || !host.live() || request.state !== value) return
        // Never trust an Activity result code as a storage grant.
        scope.launch {
            busy = true
            val granted = try {
                withContext(Dispatchers.IO) { local.read().granted }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                false
            } finally { busy = false }
            if (!host.live() || request.state !== value) return@launch
            if (granted) submit(request) else storageDenied = true
        }
    }

    val allFiles = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        finishAuthorization()
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (host.live() && authorization != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && local?.canOpenAllFilesSettings() == true) {
                try {
                    allFiles.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:${context.packageName}")))
                } catch (_: Exception) { finishAuthorization() }
            } else finishAuthorization()
        }
    }

    fun accept(request: PermissionRequest) {
        if (confirmation !== request || request.state !== value || !host.live() || busy) return
        confirmation = null
        val action = request.action
        if (action is PermissionAction.PhoneFiles && action.enabled && request.state.device?.granted != true) {
            if (local == null) return
            authorization = request
            try {
                permissions.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
            } catch (_: Exception) { finishAuthorization() }
        } else submit(request)
    }

    fun choose(page: PermissionSnapshot, action: PermissionAction) {
        if (!enabled || page !== value || !host.live()) return
        val request = PermissionRequest(page, action)
        val hold = when (action) {
            is PermissionAction.Session -> action.choice.requiresHold
            is PermissionAction.Default -> action.choice.requiresHold
            is PermissionAction.PhoneFiles -> action.enabled
            PermissionAction.Repair, PermissionAction.Reset -> true
            PermissionAction.ClearLegacy -> false
        }
        if (hold) confirmation = request else submit(request)
    }

    DshSettingsScaffold(
        title = s.featuresPermissions,
        onNavigateBack = onBack,
        backContentDescription = s.commonBack,
        actions = {
            AskGuideButton(GuideTopic.FullAccess, s.askAiTooltip, enabled)
            TextButton(enabled = enabled, onClick = { submit() }, modifier = Modifier.testTag("permission-refresh")) {
                Text(s.engineAccountRefresh)
            }
        },
        modifier = Modifier.testTag("permission-screen"),
    ) {
        if (busy || authorization != null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        val page = value
        if (!host.live()) {
            item { Text(s.engineSettingsHostChanged, Modifier.padding(16.dp)) }
            return@DshSettingsScaffold
        }
        val failure = issue
        if (failure != null || storageDenied || page?.partial == true) item {
            val reason = if (storageDenied) s.hubSettingsStorageDenied else when (failure) {
                PresetIssue.Changed -> s.engineSettingsHostChanged
                PresetIssue.Unconfirmed -> s.hostCardUnconfirmed
                PresetIssue.Unavailable -> s.engineSettingsReadOnly
                PresetIssue.Denied -> s.stateSettingsRejected
                PresetIssue.Conflict -> s.pluginsSettingsChanged
                else -> s.featuresPermissionsReadFailed
            }
            DshSettingsSection {
                DshSettingsRow(s.commonRetry, subtitle = reason, danger = true, enabled = enabled,
                    onClick = { submit() }, modifier = Modifier.testTag("permission-retry"))
            }
        } else if (saved) item { Text(s.commonSaved, Modifier.padding(horizontal = 16.dp)) }
        if (restart) item {
            DshSettingsSection {
                DshSettingsRow(s.hubSettingsEngine, subtitle = s.hubSettingsRestartRequired,
                    onClick = onEngine, enabled = enabled, modifier = Modifier.testTag("permission-restart"))
            }
        }
        if (page == null) return@DshSettingsScaffold
        if (page.reset || page.device?.repairVersion != null) item {
            val repairFile = page.device?.repairVersion != null
            DshSettingsSection {
                DshSettingsRow(s.featuresPermissionResetDefault, subtitle = s.featuresPermissionResetHint,
                    enabled = enabled && (repairFile || page.revision != null),
                    onClick = { choose(page, if (repairFile) PermissionAction.Repair else PermissionAction.Reset) },
                    modifier = Modifier.testTag("permission-reset"))
            }
        }
        if (sessionId != null && page.options.isNotEmpty()) item {
            DshSettingsSection(title = s.featuresCurrentChat,
                footer = when {
                    !page.sessionWritable -> s.engineSettingsReadOnly
                    page.selected == "custom" -> s.featuresPermissionCustomHint
                    else -> null
                }) {
                for (option in page.options) PermissionRow(option, s, option.id == page.selected,
                    enabled && page.sessionWritable, "current") { choose(page, PermissionAction.Session(option)) }
            }
        }
        if (page.defaults.isNotEmpty()) item {
            DshSettingsSection(title = s.featuresNewChatDefault,
                footer = if (page.revision == null) s.engineSettingsReadOnly else s.featuresPermissionsSubtitle) {
                for (option in page.defaults) PermissionRow(option, s, option.id == page.defaultId,
                    enabled && page.revision != null, "default") { choose(page, PermissionAction.Default(option)) }
            }
        }
        val phone = page.device
        if (local != null && phone != null) item {
            DshSettingsSection(title = s.hubPermissionPhone) {
                if (phone.legacyOverride) {
                    DshSettingsRow(s.chatAutoApproveCommands, value = s.featuresPermissionResetDefault,
                        enabled = enabled, onClick = { choose(page, PermissionAction.ClearLegacy) },
                        modifier = Modifier.testTag("permission-clear-legacy"))
                }
                DshSettingsSwitchRow(s.hubSettingsPhoneFiles, phone.phoneStorage,
                    { choose(page, PermissionAction.PhoneFiles(it)) },
                    subtitle = if (phone.phoneStorage && !phone.granted) s.hubSettingsStorageDenied
                        else s.hubSettingsPhoneFilesHint,
                    enabled = enabled, modifier = Modifier.testTag("permission-files"))
                DshSettingsRow(s.hubPermissionPhoneConfirm, enabled = enabled, onClick = onPhoneControl)
            }
        }
    }

    val request = confirmation
    if (request != null && host.live()) key(request) {
        PermissionConfirmation(s, request.action, enabled, { accept(request) }, { confirmation = null })
    }
    Unit
}

@Composable
internal fun PermissionConfirmation(
    s: L10n, action: PermissionAction, enabled: Boolean, accept: () -> Unit, dismiss: () -> Unit,
) {
    val target = when (action) {
        is PermissionAction.Session -> action.choice
        is PermissionAction.Default -> action.choice
        else -> null
    }
    val (title, body, label) = when {
        action is PermissionAction.PhoneFiles -> Triple(
            s.hubSettingsStorageTitle, s.accessFilesRiskBody + "\n" + s.hubSettingsRestartRequired, s.hubSettingsStorageAllow)
        action == PermissionAction.Repair || action == PermissionAction.Reset -> Triple(
            s.featuresPermissionResetDefault, s.featuresPermissionResetHint +
                if (action == PermissionAction.Repair) "\n" + s.hubSettingsRestartRequired else "", s.commonConfirm)
        target?.id == "auto" -> Triple(
            s.featuresPermissionAutoTitle, s.featuresPermissionAutoWarning, s.riskAutoReviewAction)
        target?.id == "danger-full-access" -> Triple(
            s.hubSettingsFullAccessTitle, s.hubSettingsFullAccessBody, s.riskFullAccessAction)
        else -> Triple(target?.label(s) ?: s.featuresPermissions,
            target?.description(s) ?: s.featuresPermissionsSubtitle, s.commonConfirm)
    }
    val scopeLabel = if (action is PermissionAction.Session) s.featuresCurrentChat
        else if (action is PermissionAction.Default) s.featuresNewChatDefault else null
    DshHoldToConfirmDialog(
        title, listOfNotNull(scopeLabel, body, s.phoneUnlockHoldHint).joinToString("\n\n"),
        label, label, s.commonCancel, onConfirm = accept, onDismiss = dismiss,
        holdDurationMs = 1500L, enabled = enabled, confirmButtonTag = "permission-hold",
        guide = when {
            action is PermissionAction.PhoneFiles -> GuideTopic.PhoneFiles to s.riskAskAi
            target?.id == "danger-full-access" -> GuideTopic.FullAccess to s.riskAskAi
            else -> null
        },
    )
}

@Composable
private fun PermissionRow(
    option: PermissionChoice, strings: L10n, checked: Boolean, enabled: Boolean, scope: String, pick: () -> Unit,
) {
    DshSettingsRow(
        option.label(strings), subtitle = option.description(strings),
        trailing = { RadioButton(checked, onClick = null, enabled = enabled) },
        onClick = { if (!checked) pick() }, enabled = enabled,
        modifier = Modifier.testTag("permission-$scope-${option.id}"),
    )
}
