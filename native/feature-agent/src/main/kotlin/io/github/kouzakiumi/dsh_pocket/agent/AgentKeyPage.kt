package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentKeyPage(
    channel: AgentChannel, backend: String, s: L10n, current: () -> Boolean, back: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val store = remember(channel, backend) { AgentKeyStore(channel, backend) { scope.isActive && current() } }
    val endpoint = backend == "acp:pi"
    var refresh by remember { mutableIntStateOf(0) }
    var snapshot by remember { mutableStateOf<AgentKeys?>(null) }
    var selected by remember { mutableStateOf<AgentKeyRow?>(null) }
    var remove by remember { mutableStateOf<AgentKeyRow?>(null) }
    var editor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<AgentKeyRow?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun act(change: suspend () -> AgentKeys) {
        if (!current() || busy || !scope.isActive) return
        error = null
        busy = true
        scope.launch {
            try {
                val result = change()
                if (isActive && current()) snapshot = result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                error = when {
                    failed is DshRemoteException && failed.code in setOf("agent-backends/unknown-op", "agent-backends/unsupported") ->
                        s.agentApiKeysUnsupported
                    snapshot == null -> s.agentApiKeysLoadFailed
                    else -> s.commonSaveFailedRetry
                }
            } finally { busy = false }
        }
    }
    LaunchedEffect(refresh) { act { store.load() } }
    fun leave() { if (!busy) back() }
    BackHandler(onBack = ::leave)
    val keys = snapshot
    if (keys != null && editor) {
        AgentKeyForm(store, keys, backend, editing, s, current = { current() && editor && snapshot === keys },
            close = { editor = false }, saved = { snapshot = it; editor = false })
        return
    }
    fun valid() = current() && !busy && !editor && keys === snapshot
    val row = selected
    if (keys != null && row != null) {
        fun owns() = valid() && row === selected && keys.owns(row)
        DshBottomSheet(title = row.name, closeContentDescription = s.commonClose,
            onDismissRequest = { if (row === selected) selected = null }) {
            if (!endpoint && keys.active != row.id) DshSettingsRow(s.agentApiKeyUse, onClick = {
                if (owns()) {
                    selected = null
                    act { store.use(keys, row) }
                }
            })
            DshSettingsRow(s.commonEdit, onClick = {
                if (owns()) {
                    selected = null
                    editing = row
                    editor = true
                }
            })
            DshSettingsRow(s.commonDelete, danger = true, onClick = {
                if (owns()) {
                    selected = null
                    remove = row
                }
            })
        }
    }
    val deleting = remove
    if (keys != null && deleting != null) AlertDialog(onDismissRequest = { remove = null },
        title = { Text(s.agentApiKeyRemoveTitle(deleting.name)) },
        text = { Text(s.agentApiKeyRemoveBody) },
        dismissButton = { TextButton({ remove = null }) { Text(s.commonCancel) } },
        confirmButton = { TextButton({
            if (valid() && remove === deleting && keys.owns(deleting)) {
                remove = null
                act { store.remove(keys, deleting) }
            }
        }) { Text(s.commonDelete) } })
    DshSettingsScaffold(if (endpoint) s.agentEndpointsTitle else s.agentSettingsApi, onNavigateBack = ::leave,
        backContentDescription = s.commonBack) {
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        error?.let { failure -> item { DshSettingsRow(s.commonRetry, subtitle = failure,
            enabled = !busy, onClick = { if (valid()) refresh++ }) } }
        if (keys != null) {
            if (keys.rows.isNotEmpty()) item {
                DshSettingsSection(
                    title = if (endpoint) s.agentEndpointsSaved else s.agentApiKeysSaved,
                    footer = if (endpoint) s.agentEndpointsNote else s.agentApiKeyNewChatsOnly,
                ) {
                    keys.rows.forEachIndexed { index, key ->
                        if (index > 0) DshSettingsDivider()
                        DshSettingsRow(key.name, Modifier.testTag("agent-key-$index"), subtitle = key.detail,
                            enabled = !busy && keys.owns(key), value = "✓".takeIf { key.id == keys.active },
                            onClick = { if (valid()) selected = key })
                    }
                }
            }
            item {
                DshSettingsSection(
                    footer = if (keys.rows.isEmpty()) (if (endpoint) s.agentEndpointsNote else s.agentApiKeyNewChatsOnly) else null,
                ) {
                    if (!endpoint && keys.active != null) {
                        DshSettingsRow(s.agentApiKeyUseAccount, enabled = !busy,
                            onClick = { if (valid()) act { store.use(keys, null) } })
                        DshSettingsDivider()
                    }
                    DshSettingsRow(if (endpoint) s.agentEndpointsAdd else s.agentApiKeysAdd,
                        Modifier.testTag("agent-key-add"), enabled = !busy, onClick = {
                            if (valid()) {
                                editing = null
                                editor = true
                            }
                        })
                }
            }
        }
    }
}

@Composable
private fun AgentKeyForm(
    store: AgentKeyStore, keys: AgentKeys, backend: String, existing: AgentKeyRow?, s: L10n,
    current: () -> Boolean, close: () -> Unit, saved: (AgentKeys) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val presets = remember { agentKeyPresets(backend) }
    val endpoint = backend == "acp:pi"
    val keyOnly = backend == "acp:agy"
    val initial = remember { if (existing == null || keyOnly) presets.firstOrNull() else presets.firstOrNull { it.url == existing.url } }
    var preset by remember { mutableStateOf(initial) }
    var label by remember { mutableStateOf(existing?.name.orEmpty()) }
    var url by remember { mutableStateOf(existing?.url ?: preset?.url.orEmpty()) }
    var model by remember { mutableStateOf(existing?.model ?: preset?.model.orEmpty()) }
    var api by remember { mutableStateOf(existing?.api ?: endpointProtocols.keys.first()) }
    var secret by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val name = preset?.name ?: label
    val replaced = keys.rows.firstOrNull { it.name == name }?.tail
    val title = when {
        endpoint -> if (existing == null) s.agentEndpointsAdd else s.agentEndpointsEdit
        else -> if (existing == null) s.agentApiKeysAdd else s.agentApiKeysEdit
    }
    fun back() {
        if (saving) return
        if (secret.isNotEmpty() || preset !== initial || label != existing?.name.orEmpty() ||
            url != (existing?.url ?: initial?.url.orEmpty()) || model != (existing?.model ?: initial?.model.orEmpty()) ||
            api != (existing?.api ?: endpointProtocols.keys.first())
        ) discard = true else close()
    }
    fun save() {
        if (!current() || saving || discard) return
        error = when {
            secret.isBlank() -> s.agentApiKeyMissing
            !keyOnly && url.isBlank() -> s.agentApiKeyUrlInvalid
            endpoint && model.isBlank() -> s.agentEndpointModelsMissing
            else -> null
        }
        if (error != null) return
        saving = true
        scope.launch {
            try {
                val result = store.save(keys, name, url, secret, model, api)
                secret = ""
                if (isActive && current()) saved(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ProviderFailure) {
                error = if (failure.issue in setOf(ProviderIssue.UrlInvalid, ProviderIssue.UrlRequired, ProviderIssue.UrlSuffix))
                    s.agentApiKeyUrlInvalid else s.agentApiKeyInvalid
            } catch (_: Exception) {
                error = s.commonSaveFailedRetry
            } finally { saving = false }
        }
    }
    BackHandler(onBack = ::back)
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text(s.pluginConfigUnsaved) },
        confirmButton = { TextButton({ secret = ""; close() }) { Text(s.pluginConfigDiscard) } },
        dismissButton = { TextButton({ discard = false }) { Text(s.commonCancel) } })
    DshSettingsScaffold(title, onNavigateBack = ::back, backContentDescription = s.commonBack, actions = {
        TextButton(::save, enabled = !saving) { Text(if (saving) s.agentApiKeySaving else s.commonSave) }
    }) {
        if (saving) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        error?.let { reason -> item { Text(reason, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) } }
        if (endpoint) {
            item {
                DshSettingsSection(title = s.engineProviderBasicInfo) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(label, { label = it }, Modifier.fillMaxWidth(), enabled = !saving,
                            label = { Text(s.agentEndpointName) }, singleLine = true)
                    }
                }
            }
            item {
                DshSettingsSection(title = s.agentEndpointProtocol) {
                    endpointProtocols.entries.forEachIndexed { index, (id, title) ->
                        if (index > 0) DshSettingsDivider()
                        DshSettingsRow(title, value = "✓".takeIf { id == api }, enabled = !saving,
                            showChevron = false, onClick = { api = id })
                    }
                }
            }
        } else if (!keyOnly) item {
            DshSettingsSection(title = s.agentApiKeyProvider) {
                val options = presets + listOf(null)
                options.forEachIndexed { index, option ->
                    if (index > 0) DshSettingsDivider()
                    DshSettingsRow(option?.name ?: s.agentApiKeyCustom,
                        value = "✓".takeIf { option === preset }, enabled = !saving, showChevron = false,
                        onClick = {
                            if (preset !== option && !saving) {
                                preset = option
                                url = option?.url.orEmpty()
                                model = option?.model.orEmpty()
                                secret = ""
                                error = null
                            }
                        })
                }
            }
        }
        item {
            DshSettingsSection(title = s.engineProviderConnection) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!keyOnly) OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth().testTag("agent-key-url"),
                        label = { Text("Base URL") }, enabled = !saving, readOnly = preset != null, singleLine = true)
                    OutlinedTextField(secret, { secret = it }, Modifier.fillMaxWidth().testTag("agent-key-secret"),
                        enabled = !saving, singleLine = true, label = { Text("API Key") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(), supportingText = {
                            Text(replaced?.let { s.agentApiKeyReplaces("…$it") } ?: if (keyOnly) s.agentApiKeyGeminiHelper else s.agentApiKeyStaysOnHost)
                        })
                    if (!keyOnly) OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth().testTag("agent-key-model"),
                        label = { Text(if (endpoint) s.agentEndpointModels else s.agentApiKeyModel) },
                        enabled = !saving, singleLine = true, supportingText = {
                            Text(if (endpoint) s.agentEndpointModelsHint else s.agentApiKeyModelHint)
                        })
                }
            }
        }
    }
}
