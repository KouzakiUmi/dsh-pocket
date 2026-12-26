package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

internal enum class SetupConnection { Account, Provider, ApiKey, Skip }

internal fun normalizeSetupKey(input: String) = input.filterNot(Char::isWhitespace)

@Composable
internal fun SetupConnect(
    s: L10n, busy: Boolean, failed: Boolean, connect: (SetupConnection, String?) -> Unit,
) {
    var keyForm by rememberSaveable { mutableStateOf(false) }
    val browser = LocalUriHandler.current
    var cannotOpen by remember { mutableStateOf(false) }
    BackHandler(keyForm && !busy) { keyForm = false }
    if (keyForm) {
        // Keep the clear text out of saved instance state, including on rotation.
        var raw by remember { mutableStateOf("") }
        val key = normalizeSetupKey(raw)
        SetupHeader(0xe081, s.shellEnterApiKey, s.shellApiKeyBilling)
        OutlinedTextField(raw, { raw = it }, enabled = !busy, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("setup-key"), placeholder = { Text("sk-…") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = PasswordVisualTransformation(),
            supportingText = {
                Text(when {
                    key.isNotEmpty() && !key.startsWith("sk-") -> s.shellApiKeyPrefixWarning
                    key.isNotEmpty() && key.length < 20 -> s.shellApiKeyIncompleteWarning
                    else -> s.shellApiKeyEncrypted
                })
            })
        TextButton(onClick = { cannotOpen = runCatching {
            browser.openUri("https://platform.deepseek.com/api_keys")
        }.isFailure }) { Text(s.shellGetApiKey) }
        if (cannotOpen) Text(s.commonFailed)
        Spacer(Modifier.height(24.dp))
        SetupButton(if (busy) s.shellSaving else s.commonSave, "setup-key-save", !busy && key.isNotEmpty()) {
            connect(SetupConnection.ApiKey, key)
        }
        TextButton(onClick = { keyForm = false }, enabled = !busy) { Text(s.commonBack) }
    } else {
        SetupHeader(0xe0b9, s.shellConnectDeepSeek, s.shellConnectDeepSeekMessage)
        SetupButton(s.shellSignInDeepSeek, "setup-account", !busy) { connect(SetupConnection.Account, null) }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = { keyForm = true }, enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("setup-key-open")) { Text(s.shellUseApiKey) }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { connect(SetupConnection.Provider, null) }, enabled = !busy,
            modifier = Modifier.testTag("setup-provider")) { Text(s.shellOtherProviders) }
        TextButton(onClick = { connect(SetupConnection.Skip, null) }, enabled = !busy,
            modifier = Modifier.testTag("setup-later")) { Text(s.shellSetUpLater) }
    }
    if (failed) Text(s.shellSaveTryAgain, color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun RuntimeChoice(s: L10n, footprint: SetupFootprint?, light: Boolean, enabled: Boolean,
    local: () -> Unit, remote: () -> Unit) {
    var chosen by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val recommendRemote = light || footprint?.suggestRemote == true
    val useRemote = chosen ?: recommendRemote
    SetupHeader(0xe07b, s.localEnvChooseTitle, s.localEnvChooseMessage)
    val required = footprint?.roundedRequired
    val size = footprint?.roundedSize
    val detail = when {
        footprint?.lowStorage == true && required != null -> s.localEnvLowStorage(required)
        size != null -> s.localEnvThisPhoneDetail(size, 300)
        else -> s.localEnvThisPhoneDetailShort(300)
    }
    SetupOption("runtime-option-local", s.commonThisPhone, detail, 0xe085, !useRemote,
        s.localEnvRecommended.takeUnless { recommendRemote }, enabled) { chosen = false }
    SetupOption("runtime-option-remote", s.commonRemoteHost,
        if (light) s.performanceRemoteHint else s.localEnvRemoteDetail, 0xe07b, useRemote,
        s.localEnvRecommended.takeIf { recommendRemote }, enabled) { chosen = true }
    Spacer(Modifier.height(24.dp))
    SetupButton(s.commonContinue, "runtime-continue", enabled) { if (useRemote) remote() else local() }
}
