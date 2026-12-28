package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*

@Composable
fun AgentKeyPage(
    channel: AgentChannel, backend: String, s: L10n, current: () -> Boolean,
    defaults: AgentModeDefaults? = null, back: () -> Unit,
) {
    // Do not reuse a dialog, draft or read result after navigation to another Host or backend.
    key(channel, backend, defaults) {
        val active by rememberUpdatedState(current)
        AgentKeyList(channel, backend, s, defaults, current = { active() }, back = back)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentKeyList(
    channel: AgentChannel, backend: String, s: L10n, defaults: AgentModeDefaults?, current: () -> Boolean, back: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val store = remember(channel, backend) { AgentKeyStore(channel, backend, defaults) { scope.isActive && current() } }
    val endpoint = backend == "acp:pi"
    val backendName = when (backend) {
        "claude" -> "Claude Code"
        "codex" -> "Codex"
        "acp:agy" -> "Antigravity"
        "acp:pi" -> "pi"
        else -> backend
    }
    var refresh by remember { mutableIntStateOf(0) }
    var snapshot by remember { mutableStateOf<AgentKeys?>(null) }
    var selected by remember { mutableStateOf<AgentKeyRow?>(null) }
    var remove by remember { mutableStateOf<AgentKeyRow?>(null) }
    var editor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<AgentKeyRow?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var unsupported by remember { mutableStateOf(backend !in agentKeyBackends) }
    fun act(reading: Boolean = false, change: suspend () -> AgentKeys) {
        if (!current() || busy || unsupported || !scope.isActive) return
        error = null
        busy = true
        scope.launch {
            try {
                val result = change()
                if (isActive && current()) snapshot = result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                if (isActive && current()) {
                    unsupported = failed is DshRemoteException &&
                        failed.code in setOf("agent-backends/unknown-op", "agent-backends/unsupported")
                    error = if (reading) s.agentApiKeysLoadFailed else s.commonSaveFailedRetry
                }
            } finally { busy = false }
        }
    }
    LaunchedEffect(refresh) { act(reading = true) { store.load() } }
    fun leave() { if (!busy || snapshot == null) back() }
    BackHandler(onBack = ::leave)
    val keys = snapshot
    if (keys != null && editor) {
        AgentKeyForm(store, keys, backend, editing, s, current = { current() && editor && snapshot === keys },
            close = { editor = false }, saved = { snapshot = it; editor = false })
        return
    }
    fun valid() = scope.isActive && current() && !busy && !editor && keys === snapshot
    val row = selected
    if (keys != null && row != null) {
        fun owns() = valid() && row === selected && keys.owns(row)
        DshBottomSheet(title = row.name, subtitle = row.keyLabel, closeContentDescription = s.commonClose,
            onDismissRequest = { if (row === selected) selected = null }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!endpoint && keys.active != row.id) DshSettingsRow(s.agentApiKeysUses(row.name),
                    Modifier.testTag("agent-key-use"), onClick = {
                        if (owns()) {
                            selected = null
                            act { store.use(keys, row) }
                        }
                    })
                DshSettingsRow(s.commonEdit, Modifier.testTag("agent-key-edit"), onClick = {
                    if (owns()) {
                        selected = null
                        editing = row
                        editor = true
                    }
                })
                DshSettingsRow(s.commonDelete, Modifier.testTag("agent-key-remove"), danger = true, onClick = {
                    if (owns()) {
                        selected = null
                        remove = row
                    }
                })
                val protocol = if (endpoint) row.api?.let { endpointProtocols[it] } else null
                val details = listOfNotNull(protocol, row.endpointHost, row.model.takeIf { it.isNotBlank() })
                if (details.isNotEmpty()) Text(details.joinToString("\n"),
                    Modifier.padding(16.dp).testTag("agent-key-details"), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    val deleting = remove
    if (keys != null && deleting != null) DshConfirmDialog(
        title = s.agentApiKeyRemoveTitle(deleting.name), message = s.agentApiKeyRemoveBody,
        confirmLabel = s.commonDelete, dismissLabel = s.commonCancel, destructive = true,
        onDismiss = { remove = null }, onConfirm = {
            if (valid() && remove === deleting && keys.owns(deleting)) {
                remove = null
                act { store.remove(keys, deleting) }
            }
        })
    DshSettingsScaffold(if (endpoint) s.agentEndpointsTitle else s.agentSettingsApi, onNavigateBack = ::leave,
        backContentDescription = s.commonBack, listState = list) {
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (unsupported) {
            item { DshSettingsRow(backendName, subtitle = s.agentApiKeysUnsupported) }
            return@DshSettingsScaffold
        }
        error?.let { failure -> item { DshSettingsRow(s.commonRetry, subtitle = failure,
            enabled = !busy, onClick = { if (valid()) refresh++ }) } }
        if (keys != null) {
            item {
                val summary = when {
                    endpoint -> s.agentEndpointsHint
                    keys.active == null -> s.agentSignInBackToAccountHint(backendName)
                    else -> keys.activeRow?.let { s.agentApiKeysUses(it.name) } ?: s.agentApiKeysLoadFailed
                }
                DshSettingsRow(backendName, Modifier.testTag("agent-key-summary"), subtitle = summary,
                    leading = { AgentMark(backend, backendName) })
            }
            item {
                DshSettingsSection(
                    title = when {
                        keys.rows.isEmpty() -> null
                        endpoint -> s.agentEndpointsSaved
                        else -> s.agentApiKeysSaved
                    },
                    footer = if (endpoint) s.agentEndpointsNote else s.agentApiKeyNewChatsOnly,
                ) {
                    keys.rows.forEachIndexed { index, key ->
                        val checked = !endpoint && key === keys.activeRow
                        val protocol = if (endpoint) key.api?.let { endpointProtocols[it] } else null
                        DshSettingsRow(key.name, Modifier.testTag("agent-key-$index").semantics { this.selected = checked },
                            subtitle = listOfNotNull(protocol, key.detail).joinToString(" · "),
                            enabled = !busy && keys.owns(key), value = "✓".takeIf { checked },
                            onClick = { if (valid() && keys.owns(key)) selected = key })
                        DshSettingsDivider()
                    }
                    DshSettingsRow(if (endpoint) s.agentEndpointsAdd else s.agentApiKeysAdd,
                        Modifier.testTag("agent-key-add"), subtitle = if (keys.rows.isNotEmpty()) null else when (backend) {
                            "claude" -> s.agentApiKeyClaudeHint
                            "codex" -> s.agentApiKeyCodexHint
                            "acp:agy" -> s.agentApiKeyGeminiHint
                            else -> null
                        }, enabled = !busy, onClick = {
                            if (valid()) {
                                editing = null
                                editor = true
                            }
                        })
                }
            }
            if (!endpoint && keys.active != null) item {
                DshSettingsSection {
                    DshSettingsRow(s.agentSignInBackToAccount, Modifier.testTag("agent-key-account"),
                        subtitle = s.agentSignInBackToAccountHint(backendName), enabled = !busy,
                        onClick = { if (valid()) act { store.use(keys, null) } })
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
    val initial = remember { presets.initialPreset(existing) }
    val fieldShape = DshThemeTokens.style.cardShape()
    var preset by remember { mutableStateOf(initial) }
    var label by remember { mutableStateOf(existing?.name.orEmpty()) }
    var url by remember { mutableStateOf(existing?.url ?: preset?.url.orEmpty()) }
    var model by remember { mutableStateOf(existing?.model ?: preset?.model.orEmpty()) }
    var api by remember { mutableStateOf(existing?.api ?: endpointProtocols.keys.first()) }
    var secret by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val name = agentKeyName(preset?.name ?: label, url, keyOnly)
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
            endpoint && model.split(',').none { it.isNotBlank() } -> s.agentEndpointModelsMissing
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
        shape = DshThemeTokens.style.groupShape(),
        confirmButton = { TextButton({ secret = ""; close() }) { Text(s.pluginConfigDiscard) } },
        dismissButton = { TextButton({ discard = false }) { Text(s.commonCancel) } })
    DshSettingsScaffold(title, onNavigateBack = ::back, backContentDescription = s.commonBack,
        listModifier = Modifier.testTag("agent-key-form"), actions = {
        TextButton(::save, enabled = !saving) { Text(if (saving) s.agentApiKeySaving else s.commonSave) }
    }, bottomBar = {
        error?.let { reason ->
            Text(reason, Modifier.navigationBarsPadding().imePadding().padding(16.dp), color = MaterialTheme.colorScheme.error)
        }
    }) {
        if (saving) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (endpoint) {
            item {
                DshSettingsSection(title = s.engineProviderBasicInfo) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(label, { label = it }, Modifier.fillMaxWidth().testTag("agent-key-name"),
                            enabled = !saving, shape = fieldShape,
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
                    DshSettingsRow(option?.name ?: s.agentApiKeyCustom, subtitle = when {
                        option == null && backend == "codex" -> s.agentApiKeyCustomCodexHint
                        option == null -> s.agentApiKeyCustomClaudeHint
                        index == 0 -> s.agentApiKeyOfficial
                        else -> null
                    },
                        value = "✓".takeIf { option === preset }, enabled = !saving, showChevron = false,
                        onClick = {
                            if (preset !== option && !saving) {
                                preset = option
                                url = if (option === initial && existing != null) existing.url else option?.url.orEmpty()
                                model = if (option === initial && existing != null) existing.model else option?.model.orEmpty()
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
                    if (!endpoint && !keyOnly && preset == null) OutlinedTextField(label, { label = it },
                        Modifier.fillMaxWidth().testTag("agent-key-name"), enabled = !saving, singleLine = true,
                        shape = fieldShape, label = { Text(s.commonName) })
                    if (!keyOnly) OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth().testTag("agent-key-url"),
                        shape = fieldShape, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        label = { Text("Base URL") }, enabled = !saving, readOnly = preset != null, singleLine = true)
                    OutlinedTextField(secret, { secret = it }, Modifier.fillMaxWidth().testTag("agent-key-secret"),
                        enabled = !saving, singleLine = true, shape = fieldShape, label = { Text("API Key") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(), supportingText = {
                            Text(replaced?.let { s.agentApiKeyReplaces("…$it") } ?: if (keyOnly) s.agentApiKeyGeminiHelper else s.agentApiKeyStaysOnHost)
                        })
                    if (!keyOnly) OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth().testTag("agent-key-model"),
                        label = { Text(if (endpoint) s.agentEndpointModels else s.agentApiKeyModel) },
                        enabled = !saving, shape = fieldShape, singleLine = !endpoint, maxLines = if (endpoint) 4 else 1,
                        supportingText = {
                            Text(if (endpoint) s.agentEndpointModelsHint else s.agentApiKeyModelHint)
                        })
                }
            }
        }
    }
}
