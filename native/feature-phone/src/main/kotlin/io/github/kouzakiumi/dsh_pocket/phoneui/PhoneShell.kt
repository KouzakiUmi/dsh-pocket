package io.github.kouzakiumi.dsh_pocket.phoneui

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

internal fun L10n.shellError(code: String) = when (code) {
    "disabled" -> androidShellErrorDisabled
    "stopped" -> androidShellErrorStopped
    "notConnected" -> androidShellErrorNotConnected
    "shizukuMissing" -> androidShellErrorShizukuMissing
    "shizukuStopped" -> androidShellErrorShizukuStopped
    "permissionRequired" -> androidShellErrorPermissionRequired
    "adbNotPaired" -> androidShellErrorAdbNotPaired
    "connectFailed" -> androidShellErrorConnectFailed
    "identityChanged" -> androidShellErrorIdentityChanged
    "helperStartFailed" -> androidShellErrorHelperStartFailed
    "busy" -> androidShellErrorBusy
    "invalidArguments" -> androidShellErrorInvalidArguments
    "cancelled" -> androidShellErrorCancelled
    "timeout" -> androidShellErrorTimeout
    "confirmationDenied" -> androidShellErrorConfirmationDenied
    "cleanupFailed" -> androidShellErrorCleanupFailed
    "locked" -> androidShellErrorLocked
    "confirmationUnavailable" -> androidShellErrorConfirmationUnavailable
    "transportLost" -> androidShellErrorTransportLost
    "protocolMismatch" -> androidShellErrorProtocolMismatch
    "nativeUnavailable" -> androidShellErrorNativeUnavailable
    "invalidResponse" -> androidShellErrorInvalidResponse
    "stopFailed" -> androidShellErrorStopFailed
    else -> androidShellErrorUnknown
}

/** Independent Android Shell configuration. There is deliberately no command input here. */
internal fun LazyListScope.shell(scope: PhoneScope, current: PhoneSnapshot): Unit = with(scope) {
    val shell = state.shell
    item("shell-main", "status") {
        with(strings) {
            DshSettingsSection(title = androidShellSubtitle) {
                Paragraph(androidShellConfirmationNote, danger = true)
                if (!current.status.enabled) Paragraph(androidShellMasterOff)
                if (shell != null && shell.supported) {
                    val toggle = PhoneChange.Shell(shell, !shell.enabled, shell.backend)
                    DshSettingsSwitchRow(androidShellEnable, shell.enabled, { change(toggle) },
                        Modifier.testTag("android-shell-enable"), enabled = state.canSubmit(toggle))
                    DshSettingsRow(androidShellStatus, subtitle = when {
                        shell.reasonCode != null -> shellError(shell.reasonCode)
                        !shell.enabled -> androidShellErrorDisabled
                        shell.ready -> androidShellReady
                        else -> androidShellErrorNotConnected
                    })
                } else if (state.shellFailed) {
                    Paragraph(androidShellErrorInvalidResponse, danger = true)
                } else DshSettingsRow(phoneControlReadingEllipsis)
                DshSettingsRow(androidShellRefresh, onClick = model::refresh, enabled = !state.loading)
                DshSettingsRow(androidShellStop, Modifier.testTag("android-shell-stop"),
                    subtitle = androidShellStopHint, enabled = state.canSubmit(PhoneChange.StopShell),
                    danger = true, onClick = { change(PhoneChange.StopShell) })
            }
        }
    }
    if (shell != null && shell.supported) {
        val shizuku = shell.backend == "shizuku"
        item("shell-backends", "radio") {
            with(strings) {
                DshSettingsSection(title = androidShellBackend) {
                    for (provider in listOf(PhoneChannel.Shizuku, PhoneChannel.Adb)) {
                        Choice(label(provider), shell.backend == provider.wire,
                            idle && (!shell.enabled || current.status.enabled), "android-shell-backend-${provider.wire}",
                            if (provider == PhoneChannel.Shizuku) androidShellShizukuHint else androidShellAdbHint,
                        ) { change(PhoneChange.Shell(shell, shell.enabled, provider.wire)) }
                    }
                }
            }
        }
        item("shell-setup", "setup") {
            with(strings) {
                DshSettingsSection(title = androidShellDetails) {
                    if (shizuku) {
                        Fact(androidShellInstalled, shell.shizuku.installed)
                        Fact(androidShellRunning, shell.shizuku.running)
                        Fact(androidShellGranted, shell.shizuku.granted)
                        if (!shell.shizuku.granted) DshSettingsRow(androidShellAuthorize,
                            Modifier.testTag("android-shell-authorize"), subtitle = androidShellAuthorizeHint,
                            enabled = idle && shell.shizuku.running,
                            onClick = { change(PhoneChange.Authorize(SetupTarget.Shell, PhoneChannel.Shizuku)) })
                        else if (!shell.ready) DshSettingsRow(androidShellConnectChannel,
                            Modifier.testTag("android-shell-connect-shizuku"), enabled = idle && shell.enabled,
                            onClick = { change(PhoneChange.Connect(SetupTarget.Shell, PhoneChannel.Shizuku)) })
                    } else {
                        Fact(androidShellPaired, shell.adb.paired)
                        Fact(androidShellConnected, shell.adb.connected)
                        AdbSetup(SetupTarget.Shell, shell.adb.paired, shell.enabled && !shell.ready)
                    }
                    DshSettingsDivider()
                    DshSettingsValueRow(androidShellUid, shell.uid?.toString() ?: androidShellUidUnknown)
                    shell.limits?.let { Paragraph(androidShellLimits(it.maxTimeoutMs / 1000, it.maxOutputBytes)) }
                    shell.reasonCode?.let { Paragraph(androidShellErrorCode(it)) }
                    Paragraph(androidShellEnableHint)
                }
            }
        }
    }
}

@Composable
private fun PhoneScope.Fact(title: String, value: Boolean) {
    DshSettingsValueRow(title, if (value) strings.phoneReady else strings.phoneNotReadyYet)
}

private enum class AdbInput { Pair, Connect }

@Composable
internal fun PhoneScope.AdbSetup(target: SetupTarget, paired: Boolean, canConnect: Boolean): Unit = with(strings) {
    val shell = target == SetupTarget.Shell
    val prefix = if (shell) "android-shell" else "dnd-adb"
    var input by remember(target, paired, state.resumed) { mutableStateOf<AdbInput?>(null) }
    val supported = shell || state.snapshot?.status?.background?.androidOk == true
    if (!paired || shell) {
        Paragraph(if (shell) androidShellPairingGuide else phoneDndPairNext)
        DshSettingsRow(if (shell) androidShellStartPairing else phoneDndStartPairing,
            Modifier.testTag("$prefix-start-pairing"), enabled = idle && supported,
            onClick = { change(PhoneChange.Pairing(target)) })
        DshSettingsRow(if (shell) androidShellPair else phoneDndManualEntry,
            Modifier.testTag("$prefix-pair"), enabled = idle && supported, onClick = { input = AdbInput.Pair })
    }
    if (paired && canConnect) {
        if (!shell) DshSettingsRow(phoneDndConnect, Modifier.testTag("dnd-adb-connect"), enabled = idle && supported,
            onClick = { change(PhoneChange.Connect(SetupTarget.Dnd, PhoneChannel.Adb)) })
        DshSettingsRow(if (shell) androidShellConnect else phoneDndManualConnect,
            Modifier.testTag("$prefix-connect-port"), enabled = idle && supported, onClick = { input = AdbInput.Connect })
    }
    if (state.resumed) input?.let { kind ->
        AdbDialog(target, kind == AdbInput.Pair) { input = null }
    }
}

@Composable
private fun PhoneScope.AdbDialog(target: SetupTarget, pair: Boolean, close: () -> Unit): Unit = with(strings) {
    val shell = target == SetupTarget.Shell
    // Nothing from this dialog enters saved state, a route, a notice or an action log.
    var code by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    val number = port.toIntOrNull()
    val optional = shell || pair
    val portValid = (optional && port.isEmpty()) || number != null && number in 1..65535
    val canSubmit = idle && portValid && (!pair || validPairing(code, number))
    val title = when {
        pair && shell -> androidShellPair
        pair -> phoneDndEnterCodeTitle
        shell -> androidShellConnect
        else -> phoneDndManualConnect
    }
    PhoneDialog(title, commonCancel, close, if (pair) androidShellPairSubmit else phoneDndConnect,
        unsaved = strings.takeIf { code.isNotEmpty() || port.isNotEmpty() },
        enabled = canSubmit, onConfirm = {
            val request = if (pair) PhoneChange.Pair(target, code, number)
                else PhoneChange.Connect(target, PhoneChannel.Adb, number)
            code = ""
            close()
            change(request)
        }) {
        if (pair) OutlinedTextField(code, { if (it.length <= 6 && it.all { c -> c in '0'..'9' }) code = it },
            modifier = Modifier.testTag("phone-pair-code"), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            visualTransformation = PasswordVisualTransformation(),
            label = { Text(if (shell) androidShellPairCode else phoneDndCodeLabel) })
        OutlinedTextField(port, { if (it.length <= 5 && it.all { c -> c in '0'..'9' }) port = it },
            modifier = Modifier.testTag("phone-pair-port"), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = port.isNotEmpty() && !portValid, label = {
                Text(when {
                    shell && pair -> androidShellPairPort
                    pair -> phoneDndPortLabel
                    shell -> androidShellConnectPort
                    else -> phoneDndConnectPortLabel
                })
            }, supportingText = {
                Text(when {
                    shell && pair -> androidShellPairPortHint
                    pair -> phoneDndPortHint
                    shell -> androidShellConnectPortHint
                    else -> phoneDndConnectPortHint
                })
            })
    }
}
