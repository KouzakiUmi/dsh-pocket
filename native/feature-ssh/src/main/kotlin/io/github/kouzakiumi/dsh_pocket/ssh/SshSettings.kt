package io.github.kouzakiumi.dsh_pocket.ssh

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import io.github.kouzakiumi.dsh_pocket.core.design.DshSwitch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.inputText
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

@Composable
fun SshSettings(strings: L10n, onBack: () -> Unit, initialHost: String? = null, editHost: Boolean = false, onConnected: (SshForward) -> Boolean) {
    val app = LocalContext.current.applicationContext
    SshSettingsContent(
        remember(app) { SshBook(app) }, remember { SshConnector() }, strings, onBack, onConnected, initialHost, editHost,
    )
}

@Composable
internal fun SshSettingsContent(
    book: SshBook,
    connector: SshConnector,
    strings: L10n,
    onBack: () -> Unit,
    onConnected: (SshForward) -> Boolean,
    initialHost: String? = null,
    editHost: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val connected by rememberUpdatedState(onConnected)
    val page = remember(book, connector) { SshPage(scope, book, connector) { connected(it) } }
    LaunchedEffect(page) { page.load() }
    var entered by remember(page) { mutableStateOf(false) }
    LaunchedEffect(page, page.hosts, page.busy) {
        val rows = page.hosts
        if (!entered && rows != null && !page.busy) {
            entered = true
            val match = rows.singleOrNull { it.id == initialHost }
            if (editHost && (initialHost == null || match != null)) page.edit(match)
            else if (match != null) page.connect(match)
        }
    }
    BackHandler { page.back(onBack) }
    val editor = page.draft
    DshSettingsScaffold(
        title = when {
            editor == null -> strings.remoteSshHosts
            editor.original == null -> strings.remoteAddSshHost
            else -> strings.remoteEditHost
        },
        modifier = Modifier.imePadding(),
        onNavigateBack = { page.back(onBack) },
        backContentDescription = strings.commonBack,
        actions = {
            if (editor == null) {
                TextButton(onClick = page::load, enabled = !page.busy) { Text(strings.webRefresh) }
            } else {
                TextButton(
                    modifier = Modifier.testTag("ssh-save"),
                    onClick = page::save,
                    enabled = !page.busy,
                ) { Text(strings.commonSave) }
            }
        },
        bottomBar = { Feedback(page, strings) },
    ) {
        if (editor == null) {
            val hosts = page.hosts
            item(key = "add") {
                DshSettingsSection(footer = strings.remoteSshRequirements) {
                    DshSettingsRow(
                        strings.remoteAddSshHost, Modifier.testTag("ssh-add"),
                        subtitle = strings.remoteSshDirect,
                        enabled = hosts != null && !page.busy,
                        onClick = { page.edit(null) },
                    )
                    if (hosts?.isEmpty() == true) DshSettingsRow(strings.remoteNoHosts)
                }
            }
            if (hosts != null) items(hosts.size, key = { "saved-" + hosts[it].id }) { index ->
                val host = hosts[index]
                DshSettingsSection {
                    DshSettingsRow(
                        host.name, Modifier.testTag("ssh-connect-" + host.id),
                        subtitle = host.address, value = strings.phoneDndConnect,
                        enabled = !page.busy,
                        onClick = { page.connect(host) },
                    )
                    DshSettingsDivider()
                    DshSettingsRow(
                        strings.commonEdit, Modifier.testTag("ssh-edit-" + host.id),
                        subtitle = if (host.attachOnly) strings.remoteAttachOnly else strings.remoteManaged,
                        enabled = !page.busy,
                        onClick = { page.edit(host) },
                    )
                }
            }
        } else {
            item(key = "edit") { HostForm(page, editor, strings) }
        }
    }

    page.trust?.let { request ->
        val type = when {
            "rsa" in request.key.type -> "rsa"
            "ecdsa" in request.key.type -> "ecdsa"
            else -> "ed25519"
        }
        val hint = strings.remoteHostKeyVerifyCommand("ssh-keygen -lf /etc/ssh/ssh_host_" + type + "_key.pub")
        DshConfirmDialog(
            title = strings.remoteHostKeyTrustTitle,
            message = strings.remoteHostKeyFirstConnection(request.host.name, request.host.address) +
                "\n\n" + request.key.type + "\n" + request.key.fingerprint + "\n\n" + hint,
            confirmLabel = strings.remoteHostKeyTrustConnect,
            dismissLabel = strings.commonCancel,
            onConfirm = { request.answer.complete(true) },
            onDismiss = { request.answer.complete(false) },
            modifier = Modifier.testTag("ssh-trust"),
        )
    }

    page.confirm?.let { action ->
        val (title, body, button) = when (action) {
            Confirm.RESET -> Triple(strings.remoteHostKeyResetTitle, strings.remoteHostKeyResetBody, strings.remoteReset)
            Confirm.RESTART -> Triple(
                strings.remoteRestartManaged, strings.remoteRestartManagedWarning, strings.remoteRestartManaged,
            )
            Confirm.DELETE -> Triple(
                strings.remoteDeleteHostTitle(editor?.original?.name.orEmpty()), strings.remoteDeleteHostBody, strings.commonDelete,
            )
            Confirm.DISCARD -> Triple(strings.botsDiscardTitle, strings.pluginConfigUnsaved, strings.botsDiscard)
        }
        DshConfirmDialog(
            title = title, message = body,
            confirmLabel = button,
            dismissLabel = if (action == Confirm.DISCARD) strings.botsKeepEditing else strings.commonCancel,
            onConfirm = page::confirmed, onDismiss = { page.confirm = null },
            destructive = true,
        )
    }
}

@Composable
private fun Feedback(page: SshPage, strings: L10n) {
    val error = page.failureText(strings)
    val step = page.step
    if (error == null && !page.busy && !page.tested && page.draft == null) return
    Surface(tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            if (page.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error != null) Text(
                error, Modifier.testTag("ssh-error").padding(horizontal = 16.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                val status = when (step) {
                    SshStep.CONNECT -> strings.remoteStepConnect
                    SshStep.START -> strings.remoteStepStartDsh
                    SshStep.TUNNEL -> strings.remoteStepTunnel
                    SshStep.LOGIN -> strings.commonSignIn
                    null -> when {
                        page.busy -> strings.commonInProgress
                        page.tested -> strings.remoteConnected
                        else -> ""
                    }
                }
                Text(status, Modifier.weight(1f).testTag("ssh-status"), style = MaterialTheme.typography.bodySmall)
                when {
                    step != null -> TextButton(onClick = page::cancel, modifier = Modifier.testTag("ssh-cancel")) {
                        Text(strings.commonCancel)
                    }
                    page.canRetry -> TextButton(onClick = page::retry) { Text(strings.commonRetry) }
                    page.draft != null -> TextButton(
                        onClick = { page.test() }, enabled = !page.busy, modifier = Modifier.testTag("ssh-test"),
                    ) { Text(strings.remoteTestConnection) }
                }
            }
        }
    }
}

@Composable
private fun HostForm(page: SshPage, draft: SshDraft, strings: L10n) = with(draft) {
    val app = LocalContext.current.applicationContext
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) page.importKey(draft) { app.contentResolver.openInputStream(uri) }
    }
    val enabled = !page.busy
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        DshSettingsSection(title = strings.remoteHostBasicInfo) {
            Field(page, name, "name", strings.commonName, hint = strings.remoteHostNameHint) { name = it }
            Field(page, host, "host", strings.remoteHost, hint = strings.remoteHostAddressHint) { host = it }
            Field(page, user, "user", strings.remoteUsername) { user = it }
            Field(page, port, "port", strings.remotePort, number = true) { port = it }
        }
        DshSettingsSection(
            title = strings.remoteAuthentication,
            footer = if (useKey) strings.remoteKeyStorageHelp else strings.remotePasswordStorageHelp,
        ) {
            Toggle(page, strings.remotePrivateKey, "key-mode", useKey) { useKey = it }
            if (useKey) {
                Field(page, key, "key", strings.remotePrivateKey, secret = true, keep = strings.engineProviderKeepStoredKey.takeIf { keepKey }) { key = it }
                DshSettingsRow(
                    strings.remoteImportKeyFile, Modifier.testTag("ssh-import"), enabled = enabled,
                    onClick = {
                        runCatching { importer.launch(arrayOf("*/*")) }
                            .onFailure { page.importKey(draft) { null } }
                    },
                )
                Field(
                    page, passphrase, "passphrase", strings.remotePrivateKeyPassword, secret = true, keep = strings.engineProviderKeepStoredKey.takeIf { keepPassphrase },
                ) { passphrase = it }
            } else {
                Field(page, password, "password", strings.remotePassword, secret = true, keep = strings.engineProviderKeepStoredKey.takeIf { keepPassword }) {
                    password = it
                }
            }
        }
        DshSettingsSection(
            title = strings.remoteDshMode,
            footer = if (attachOnly) strings.remoteAttachWorkingDirectoryHelp else strings.remoteWorkingDirectoryHelp,
        ) {
            Toggle(
                page, strings.remoteAttachOnly, "attach", attachOnly,
                if (attachOnly) strings.remoteAttachOnlyHelp else strings.remoteManagedHelp,
            ) { attachOnly = it }
            if (attachOnly) {
                Field(page, remotePort, "remote-port", strings.remoteDshPort, number = true) { remotePort = it }
                Field(page, token, "token", strings.remoteDshToken, secret = true, keep = strings.engineProviderKeepStoredKey.takeIf { keepToken }) { token = it }
                Text(
                    strings.remoteDshTokenHelp, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Field(page, command, "command", strings.remoteStartCommand, hint = strings.remoteStartCommandHelp) {
                    command = it
                }
            }
            Field(page, directory, "directory", strings.remoteWorkingDirectory) { directory = it }
            Toggle(page, strings.remoteSshCompression, "compression", compression, strings.remoteSshCompressionHelp) {
                compression = it
            }
        }
        DshSettingsSection(title = strings.remoteHostFingerprint) {
            val stored = pin
            if (stored == null) {
                DshSettingsRow(strings.remoteHostKeyNotConfirmed, subtitle = strings.remoteHostKeyFirstCheck)
            } else {
                Text(stored.type + "\n" + stored.fingerprint, Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
                DshSettingsRow(
                    strings.remoteReset, Modifier.testTag("ssh-reset"), danger = true, enabled = enabled,
                    onClick = { page.confirm = Confirm.RESET },
                )
            }
        }
        if (original != null) DshSettingsSection {
            if (!attachOnly) DshSettingsRow(
                strings.remoteRestartManaged, Modifier.testTag("ssh-restart"),
                danger = true, enabled = enabled, onClick = { page.confirm = Confirm.RESTART },
            )
            DshSettingsRow(
                strings.remoteDeleteHost, Modifier.testTag("ssh-remove"),
                danger = true, enabled = enabled, onClick = { page.confirm = Confirm.DELETE },
            )
        }
    }
}

@Composable
private fun Toggle(
    page: SshPage, title: String, tag: String, value: Boolean, hint: String? = null, change: (Boolean) -> Unit,
) {
    DshSettingsRow(
        title, Modifier.testTag("ssh-$tag"), subtitle = hint, enabled = !page.busy,
        trailing = { DshSwitch(checked = value, onCheckedChange = null) },
        onClick = { page.change { change(!value) } },
    )
}

@Composable
private fun Field(
    page: SshPage,
    value: String,
    tag: String,
    label: String,
    hint: String? = null,
    number: Boolean = false,
    secret: Boolean = false,
    keep: String? = null,
    change: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { next -> page.change { change(next) } },
        label = { Text(label) },
        placeholder = if (hint != null) { { Text(hint) } } else null,
        supportingText = if (keep != null && value.isEmpty()) { { Text(keep) } } else null,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("ssh-$tag")
            .then(if (secret) Modifier.semantics {
                // VisualTransformation masks EditableText only. Exclude the original InputText too.
                password()
                inputText = AnnotatedString("•".repeat(value.length))
            } else Modifier),
        enabled = !page.busy,
        singleLine = tag != "key",
        maxLines = if (tag == "key") 3 else 1,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = when {
                secret -> KeyboardType.Password
                number -> KeyboardType.Number
                else -> KeyboardType.Text
            },
            autoCorrectEnabled = false,
        ),
    )
}
