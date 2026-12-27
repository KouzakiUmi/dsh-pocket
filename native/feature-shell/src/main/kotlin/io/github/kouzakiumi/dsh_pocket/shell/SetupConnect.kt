package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

internal enum class SetupConnection { Account, Provider, ApiKey, Skip }

internal fun normalizeSetupKey(input: String) = input.filterNot(Char::isWhitespace)

@Suppress("DEPRECATION")
@Composable
internal fun SetupConnect(
    s: L10n, busy: Boolean, failed: Boolean, connect: (SetupConnection, String?) -> Unit,
) {
    var keyForm by rememberSaveable { mutableStateOf(false) }
    val browser = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    BackHandler(keyForm && !busy) { keyForm = false }
    if (keyForm) {
        // Keep the clear text out of saved instance state, including on rotation.
        var raw by remember { mutableStateOf(TextFieldValue()) }
        var visible by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        val key = normalizeSetupKey(raw.text)
        fun save() { if (!busy && key.isNotEmpty()) connect(SetupConnection.ApiKey, key) }
        SetupHeader(0xe081, s.shellEnterApiKey, s.shellApiKeyBilling)
        OutlinedTextField(raw, { raw = it }, enabled = !busy, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("setup-key"), placeholder = { Text("sk-…") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                Row {
                    if (key.isEmpty()) TextButton(enabled = !busy, onClick = {
                        val text = runCatching { normalizeSetupKey(clipboard.getText()?.text.orEmpty()) }.getOrDefault("")
                        if (text.isNotEmpty()) raw = TextFieldValue(text, TextRange(text.length))
                    }, modifier = Modifier.testTag("setup-key-paste")) { Text(s.commonPaste) }
                    else IconButton(enabled = !busy, onClick = { raw = TextFieldValue(); visible = false },
                        modifier = Modifier.testTag("setup-key-clear")) { ChatGlyph(0xe002, s.shellClearField) }
                    IconButton(enabled = !busy, onClick = { visible = !visible },
                        modifier = Modifier.testTag("setup-key-visible")) {
                        if (visible) ChatGlyph(0xe03e, s.commonHide) else ChatGlyph(0xe02e, s.shellShow)
                    }
                }
            },
            supportingText = {
                Text(when {
                    key.isNotEmpty() && !key.startsWith("sk-") -> s.shellApiKeyPrefixWarning
                    key.isNotEmpty() && key.length < 20 -> s.shellApiKeyIncompleteWarning
                    else -> s.shellApiKeyEncrypted
                })
            })
        TextButton(onClick = {
            val site = "https://platform.deepseek.com/api_keys"
            message = if (runCatching { browser.openUri(site) }.isSuccess) null
                else if (runCatching { clipboard.setText(AnnotatedString(site)) }.isSuccess) s.shellBrowserUrlCopied
                else s.commonFailed
        }) { Text(s.shellGetApiKey) }
        message?.let { Text(it) }
        Spacer(Modifier.height(24.dp))
        SetupButton(if (busy) s.shellSaving else s.commonSave, "setup-key-save", !busy && key.isNotEmpty(), ::save)
        TextButton(onClick = { connect(SetupConnection.Skip, null) }, enabled = !busy,
            modifier = Modifier.testTag("setup-key-later")) {
            Text(s.shellSetUpLater)
        }
        TextButton(onClick = { keyForm = false }, enabled = !busy) { Text(s.commonBack) }
    } else {
        SetupHeader(0xe0b9, s.shellConnectDeepSeek, s.shellConnectDeepSeekMessage)
        for ((icon, fact) in listOf(0xe0bc to s.engineAccountUsageFact, 0xe00d to s.engineAccountBrowserFact,
            0xe081 to s.engineAccountCredentialsFact)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                ChatGlyph(icon, size = 20, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(fact, modifier = Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(Modifier.height(24.dp))
        SetupButton(s.shellSignInDeepSeek, "setup-account", !busy) { connect(SetupConnection.Account, null) }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = { keyForm = true }, enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("setup-key-open")) { Text(s.shellUseApiKey) }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            TextButton(onClick = { connect(SetupConnection.Provider, null) }, enabled = !busy,
                modifier = Modifier.weight(1f).testTag("setup-provider")) { Text(s.shellOtherProviders) }
            TextButton(onClick = { connect(SetupConnection.Skip, null) }, enabled = !busy,
                modifier = Modifier.weight(1f).testTag("setup-later")) { Text(s.shellSetUpLater) }
        }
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
