package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal class McpHostEditor(val before: McpHostSnapshot, val row: McpHostServer?) {
    val initial = McpHostDraft.from(row)
    var draft by mutableStateOf(initial)
    var needsReload by mutableStateOf(false)
}

internal class McpHostPage(private val host: PresetHost, private val scope: CoroutineScope) {
    private val api = McpHostSettings(host)
    var snapshot by mutableStateOf<McpHostSnapshot?>(null)
        private set
    var editor by mutableStateOf<McpHostEditor?>(null)
        private set
    var issue by mutableStateOf<PresetIssue?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    fun open(row: McpHostServer?) {
        val shown = snapshot ?: return
        if (busy || editor != null || !host.live() || !scope.isActive ||
            (row == null && shown.revision == null) || (row != null && row !in shown.rows)) return
        issue = null
        editor = McpHostEditor(shown, row)
    }

    fun back() {
        if (busy) return
        editor = null
        refresh()
    }

    fun dispose() { host.retire() }

    fun refresh() {
        if (editor == null) update { api.read() }
    }

    fun toggle(row: McpHostServer, on: Boolean) {
        val before = snapshot ?: return
        if (editor != null || row !in before.rows || before.revision == null || row.enabled == on) return
        update { api.write(before, row.name, JsonPrimitive(on)) }
    }

    fun save(form: McpHostEditor, value: JsonObject?) {
        if (editor !== form || form.before.revision == null || value == null && form.row?.own != true ||
            form.needsReload || issue == PresetIssue.Unconfirmed || issue == PresetIssue.Conflict) return
        val name = form.row?.name ?: form.draft.name.trim()
        update { api.write(form.before, name, value) }
    }

    fun reloadEditor(form: McpHostEditor) {
        if (busy || editor !== form || !scope.isActive || !host.live()) return
        busy = true
        issue = null
        scope.launch {
            try {
                val loaded = api.read()
                host.verify()
                snapshot = loaded
                val freshRow = form.row?.let { original -> loaded?.rows?.singleOrNull { it.name == original.name } }
                if (loaded != null && (form.row == null || freshRow != null)) {
                    editor = McpHostEditor(loaded, freshRow).apply { draft = form.draft }
                } else {
                    editor = null
                }
            } catch (error: Exception) {
                val failure = error.presetIssue()
                if (host.live()) issue = failure
            } finally { busy = false }
        }
    }

    private fun update(block: suspend () -> McpHostSnapshot?) {
        if (busy || !scope.isActive || !host.live()) return
        busy = true
        issue = null
        scope.launch {
            try {
                val loaded = block()
                host.verify()
                snapshot = loaded
                editor = null
            } catch (error: Exception) {
                val failure = error.presetIssue()
                if (host.live()) {
                    if (failure in setOf(PresetIssue.Conflict, PresetIssue.Unconfirmed)) {
                        editor?.needsReload = true
                    }
                    if (editor == null && failure == PresetIssue.Changed) snapshot = null
                    if (failure != PresetIssue.Unavailable || editor != null) issue = failure
                }
            } finally { busy = false }
        }
    }
}

@Composable
internal fun McpHostRow(page: McpHostPage, row: McpHostServer, running: McpManagedServer?, s: L10n) {
    DshSettingsRow(row.name, Modifier.testTag("mcp-host-${row.name}"),
        subtitle = if (!row.enabled) s.mcpOff else running?.description(s) ?: s.connectorsStateConnecting,
        enabled = !page.busy, onClick = { page.open(row) }, trailing = {
            DshSwitch(row.enabled, onCheckedChange = { page.toggle(row, it) },
                enabled = !page.busy && page.snapshot?.revision != null)
        })
}

@Composable
internal fun McpHostForm(
    page: McpHostPage, editor: McpHostEditor, runtime: McpRuntime, names: Collection<String>,
    s: L10n, modifier: Modifier, accounts: ConnectorAccounts,
) {
    val original = editor.row
    val draft = editor.draft
    val writable = editor.before.revision != null && original?.supported != false
    val busy = page.busy || original != null && original.name in runtime.busy
    val needsReload = editor.needsReload || page.issue in setOf(PresetIssue.Conflict, PresetIssue.Unconfirmed)
    val enabled = writable && !busy && !needsReload
    var deleting by remember(editor) { mutableStateOf(false) }
    var discard by remember(editor) { mutableStateOf(false) }
    var problem by remember(editor) { mutableStateOf<String?>(null) }
    var confirm by remember(editor) { mutableStateOf<JsonObject?>(null) }
    fun back() {
        if (!busy) {
            if (draft != editor.initial) discard = true else page.back()
        }
    }
    fun save() {
        if (!enabled || editor.draft != draft) return
        problem = null
        try {
            val entry = draft.build(original, names, s)
            if (!draft.http) confirm = entry else page.save(editor, entry)
        } catch (error: McpHostProblem) { problem = error.text }
    }
    BackHandler { back() }
    DshSettingsScaffold(
        title = original?.name ?: s.mcpHostAdd,
        modifier = modifier.imePadding().testTag("mcp-host-form"),
        onNavigateBack = ::back,
        backEnabled = !busy,
        backContentDescription = s.commonBack,
        actions = {
            if (writable) TextButton(::save, Modifier.testTag("mcp-host-save"), enabled = enabled) { Text(s.commonSave) }
        },
        contentPadding = PaddingValues(16.dp),
    ) {
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(s.mcpHostHint)
                Text(s.mcpHostPlainValues, style = MaterialTheme.typography.bodySmall)
                if (original?.own == false) Text(s.mcpHostInherited)
                if (!writable) Text(s.mcpAdvancedReadOnly)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                val error = problem ?: when (page.issue) {
                    PresetIssue.Conflict -> s.mcpChangedElsewhere
                    PresetIssue.Unconfirmed -> s.hostCardUnconfirmed
                    PresetIssue.Denied, PresetIssue.Malformed -> s.stateSettingsInvalidValue
                    null -> if (needsReload) s.mcpChangedElsewhere else null
                    else -> s.connectorsFailed
                }
                error?.let { message ->
                    if (needsReload) Surface(
                        Modifier.fillMaxWidth(),
                        shape = DshThemeTokens.style.cardShape(),
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall)
                            TextButton({ page.reloadEditor(editor) }, enabled = !busy,
                                modifier = Modifier.testTag("mcp-host-reload")) { Text(s.commonRetry) }
                        }
                    } else Text(message, color = MaterialTheme.colorScheme.error)
                }
                if (original == null) OutlinedTextField(draft.name, { editor.draft = draft.copy(name = it) },
                    Modifier.fillMaxWidth().testTag("mcp-host-name"), enabled = enabled, singleLine = true,
                    label = { Text(s.mcpNameHint) })
                DshSettingsSwitchRow(s.commonEnable, draft.enabled, { editor.draft = draft.copy(enabled = it) },
                    modifier = Modifier.testTag("mcp-host-enabled"), enabled = enabled)
                McpChoice(s.mcpTransportHttp, s.mcpTransportStdio, draft.http, enabled) {
                    editor.draft = draft.copy(http = it)
                }
                val update: (String, String) -> Unit = { key, value -> editor.draft = editor.draft.text(key, value) }
                if (draft.http) {
                    McpInput(draft, "url", s.mcpUrl, enabled, update)
                    McpInput(draft, "headers", s.mcpHeaders, enabled, update, s.mcpHeaderLines, multiline = true, masked = true)
                    DshSettingsSwitchRow(s.mcpUseOAuth, draft.oauth, { editor.draft = draft.copy(oauth = it) },
                        enabled = enabled)
                    if (draft.oauth) {
                        Text(s.mcpHostOAuthHelp, style = MaterialTheme.typography.bodySmall)
                        McpInput(draft, "clientId", s.mcpClientId, enabled, update)
                        McpInput(draft, "scope", s.mcpScope, enabled, update)
                        McpInput(draft, "requestTimeoutMs", s.mcpOAuthRequestTimeout, enabled, update, "10")
                        McpInput(draft, "authorizationTimeoutMs", s.mcpOAuthWait, enabled, update, "600")
                    }
                } else {
                    McpInput(draft, "command", s.mcpCommand, enabled, update)
                    McpInput(draft, "args", s.mcpArgs, enabled, update, s.mcpArgLines, multiline = true)
                    McpInput(draft, "env", s.mcpEnv, enabled, update, s.mcpEnvLines, multiline = true, masked = true)
                    McpInput(draft, "cwd", s.mcpCwd, enabled, update, s.mcpCwdHint)
                }
                val managed = original?.name?.let { runtime.rows[it] }
                if (original != null) {
                    ConnectorSection(accounts, listOfNotNull(accounts.rows["mcp:${original.name}"]), s,
                        hint = true, title = s.mcpSignIn,
                        showRetry = accounts.retryForMcp(original.name,
                            oauth = original.enabled && original.entry["oauth"] is JsonObject))
                    if (original.enabled && managed != null && managed.authorization?.url != null) {
                        var failed by remember(editor, managed.authorization) { mutableStateOf(false) }
                        FilledTonalButton(onClick = {
                            if (page.editor === editor && runtime.canAuthorize(managed, accounts)) {
                                failed = !runtime.openAuthorization(managed, accounts)
                            }
                        }, enabled = runtime.canAuthorize(managed, accounts),
                            modifier = Modifier.testTag("mcp-host-authorize")) { Text(s.mcpOpenAuthorization) }
                        if (failed) Text(s.stateLinkOpenFailed, color = MaterialTheme.colorScheme.error)
                    }
                }
                McpOptions(draft, enabled, s) { editor.draft = it }
                if (managed != null && original?.enabled == true) {
                    McpEditorActions(runtime, managed, s, !busy && draft == editor.initial)
                }
                if (original?.own == true && writable) {
                    TextButton({ deleting = true }, enabled = enabled, modifier = Modifier.testTag("mcp-host-delete")) {
                        Text(s.commonDelete, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (deleting || discard || confirm != null) {
        fun dismiss() { deleting = false; discard = false; confirm = null }
        AlertDialog(onDismissRequest = ::dismiss,
            title = { Text(when { deleting -> s.mcpDeleteTitle(draft.name); discard -> s.botsDiscardTitle; else -> s.mcpTransportStdio }) },
            text = { Text(when { deleting -> s.mcpHostDeleteBody; discard -> s.pluginConfigUnsaved; else -> s.mcpCommandHelp }) },
            dismissButton = { TextButton(::dismiss) { Text(s.commonCancel) } },
            confirmButton = {
                TextButton({
                    if (discard) page.back()
                    else if (enabled && editor.draft == draft) {
                        if (deleting) page.save(editor, null) else confirm?.let { page.save(editor, it) }
                    }
                    dismiss()
                }) { Text(when { deleting -> s.commonDelete; discard -> s.pluginConfigDiscard; else -> s.commonConfirm }) }
            })
    }
}

@Composable
internal fun McpOptions(draft: McpHostDraft, enabled: Boolean, s: L10n, change: (McpHostDraft) -> Unit) {
    val update: (String, String) -> Unit = { key, text -> change(draft.text(key, text)) }
    Text(s.mcpToolLoading, style = MaterialTheme.typography.titleSmall)
    McpChoice(s.mcpToolLoadingEager, s.mcpToolLoadingOnDemand, !draft.onDemand, enabled) {
        change(draft.copy(onDemand = !it))
    }
    Text(s.mcpToolLoadingHint, style = MaterialTheme.typography.bodySmall)
    Text(s.mcpTimeouts, style = MaterialTheme.typography.titleSmall)
    McpInput(draft, "toolCallTimeoutMs", s.mcpTimeoutToolCall, enabled, update, "60")
    McpInput(draft, "startupTimeoutMs", s.mcpTimeoutStartup, enabled, update, "30")
    McpInput(draft, "closeTimeoutMs", s.mcpTimeoutClose, enabled, update, "5")
    Text(s.mcpDefaultsHint, style = MaterialTheme.typography.bodySmall)
    DshSettingsSwitchRow(s.mcpReconnectOn, draft.reconnect, { change(draft.copy(reconnect = it)) }, enabled = enabled)
    if (draft.reconnect) {
        McpInput(draft, "maxAttempts", s.mcpReconnectAttempts, enabled, update, "10")
        McpInput(draft, "initialDelayMs", s.mcpReconnectFirst, enabled, update, "0.5")
        McpInput(draft, "maxDelayMs", s.mcpReconnectLongest, enabled, update, "30")
    }
}

@Composable
private fun McpChoice(left: String, right: String, first: Boolean, enabled: Boolean, choose: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(first, { choose(true) }, { Text(left) }, Modifier.weight(1f), enabled = enabled)
        FilterChip(!first, { choose(false) }, { Text(right) }, Modifier.weight(1f), enabled = enabled)
    }
}

@Composable
internal fun McpInput(
    draft: McpHostDraft, key: String, label: String, enabled: Boolean,
    update: (String, String) -> Unit, hint: String = "", multiline: Boolean = false, masked: Boolean = false,
) {
    val type = when {
        key.endsWith("Ms") -> KeyboardType.Decimal
        key == "maxAttempts" -> KeyboardType.Number
        masked -> KeyboardType.Password
        else -> KeyboardType.Text
    }
    OutlinedTextField(draft[key], { update(key, it) }, Modifier.fillMaxWidth().testTag("mcp-host-$key"),
        label = { Text(label) }, placeholder = { Text(hint) }, enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = type), singleLine = !multiline,
        visualTransformation = if (masked) PasswordVisualTransformation() else VisualTransformation.None)
}
