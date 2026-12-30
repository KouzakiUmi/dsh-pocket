package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalFocusManager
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
) = AgentKeyPage(channel, backend, s, current, defaults, hostLabel = null, back = back)

@Composable
fun AgentKeyPage(
    channel: AgentChannel, backend: String, s: L10n, current: () -> Boolean,
    defaults: AgentModeDefaults? = null, hostLabel: String?, back: () -> Unit,
) {
    // Do not reuse a dialog, draft or read result after navigation to another Host or backend.
    key(AgentCredentialOwner(channel), backend, defaults) {
        val active by rememberUpdatedState(current)
        if (active()) AgentKeyList(channel, backend, s, defaults, agentCredentialLabel(hostLabel), current = { active() }, back = back)
        else DshSettingsScaffold(s.agentSettingsApi, onNavigateBack = back, backContentDescription = s.commonBack) {
            item { DshSettingsRow(s.engineSettingsHostChanged) }
        }
    }
}

private enum class KeyRequest { Refresh, Change }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentKeyList(
    channel: AgentChannel, backend: String, s: L10n, defaults: AgentModeDefaults?, hostLabel: String?,
    current: () -> Boolean, back: () -> Unit,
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
    var request by remember { mutableStateOf<KeyRequest?>(null) }
    val busy by remember { derivedStateOf { request != null } }
    var error by remember { mutableStateOf<String?>(null) }
    var unsupported by remember { mutableStateOf(backend !in agentKeyBackends) }
    fun act(reading: Boolean = false, failedText: String = s.agentApiKeySwitchFailed(s.hostCardUnconfirmed),
            change: suspend () -> AgentKeys) {
        if (!current() || busy || unsupported || !scope.isActive) return
        error = null
        request = if (reading) KeyRequest.Refresh else KeyRequest.Change
        scope.launch {
            try {
                val result = change()
                if (isActive && current()) {
                    snapshot = result
                    if (!reading) list.scrollToItem(0)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                if (isActive && current()) {
                    unsupported = failed is DshRemoteException &&
                        failed.code in setOf("agent-backends/unknown-op", "agent-backends/unsupported")
                    snapshot = null
                    error = if (reading) s.agentApiKeysLoadFailed else failedText
                }
            } finally { request = null }
        }
    }
    LaunchedEffect(refresh) { act(reading = true) { store.load() } }
    // Navigation can cancel a refresh. An already issued credential change must settle first.
    fun leave() { if (request != KeyRequest.Change) back() }
    BackHandler(onBack = ::leave)
    val keys = snapshot
    if (keys != null && editor) {
        AgentKeyForm(store, keys, backend, editing, s, hostLabel,
            current = { scope.isActive && current() && editor && snapshot === keys },
            close = { editor = false },
            unconfirmed = { reason ->
                snapshot = null
                error = reason
                editor = false
            },
            saved = {
                snapshot = it
                editor = false
                scope.launch { list.scrollToItem(0) }
            })
        return
    }
    fun valid() = scope.isActive && current() && !busy && !editor && keys === snapshot
    val row = selected
    if (keys != null && row != null) {
        fun owns() = valid() && row === selected && keys.owns(row)
        DshBottomSheet(title = row.displayName, subtitle = row.keyLabel, closeContentDescription = s.commonClose,
            onDismissRequest = { if (row === selected) selected = null }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!endpoint && keys.active != row.id) DshSettingsRow(s.agentApiKeysUses(row.displayName),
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
                val details = listOfNotNull(protocol, row.endpointHost, row.displayModel.takeIf { it.isNotBlank() })
                if (details.isNotEmpty()) Text(details.joinToString("\n"),
                    Modifier.padding(16.dp).testTag("agent-key-details"), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    val deleting = remove
    if (keys != null && deleting != null) DshConfirmDialog(
        title = s.agentApiKeyRemoveTitle(deleting.displayName), message = s.agentApiKeyRemoveBody,
        confirmLabel = s.commonDelete, dismissLabel = s.commonCancel, destructive = true,
        onDismiss = { remove = null }, onConfirm = {
            if (valid() && remove === deleting && keys.owns(deleting)) {
                remove = null
                act(failedText = s.agentHostChangeFailed(s.hostCardUnconfirmed)) { store.remove(keys, deleting) }
            }
        })
    DshSettingsScaffold(if (endpoint) s.agentEndpointsTitle else s.agentSettingsApi, onNavigateBack = ::leave,
        backContentDescription = s.commonBack, listState = list, listModifier = Modifier.testTag("agent-key-list"), actions = {
            if (!unsupported && keys != null) TextButton({
                if (valid() && selected == null && remove == null) act(reading = true) { store.load() }
            }, enabled = !busy, modifier = Modifier.testTag("agent-key-refresh")) {
                Box(contentAlignment = Alignment.Center) {
                    Text(s.pluginsRefresh, Modifier.alpha(if (busy) 0f else 1f))
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            }
        }) {
        if (busy && keys == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (unsupported) {
            item { DshSettingsRow(backendName, subtitle = s.agentApiKeysUnsupported) }
            return@DshSettingsScaffold
        }
        error?.let { failure -> item { DshSettingsRow(s.commonRetry, Modifier.testTag("agent-key-retry"),
            subtitle = failure, danger = true, enabled = !busy, onClick = { if (valid()) refresh++ }) } }
        if (keys != null) {
            item {
                val summary = when {
                    endpoint -> s.agentEndpointsHint
                    keys.active == null -> s.agentApiKeysUses(s.cliDefaultCredentials)
                    else -> keys.activeRow?.let { s.agentApiKeysUses(it.displayName) } ?: s.agentApiKeysLoadFailed
                }
                DshSettingsSection(title = hostLabel?.takeIf { it.isNotBlank() }?.let { "${s.remoteHost} · $it" },
                    footer = if (endpoint) s.agentEndpointsNote else s.agentApiKeyNewChatsOnly) {
                    DshSettingsRow(backendName, Modifier.testTag("agent-key-summary"), subtitle = summary,
                        leading = { AgentMark(backend, backendName) })
                    if (!endpoint) {
                        keys.activeRow?.let { row ->
                            Text(listOfNotNull(row.endpointHost, row.keyLabel).joinToString(" · "),
                                Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp).testTag("agent-key-destination"),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        DshSettingsDivider()
                        val account = keys.active == null
                        DshSettingsRow(if (account) s.cliDefaultCredentials else s.agentSignInBackToAccount,
                            Modifier.testTag("agent-key-account").semantics { this.selected = account },
                            subtitle = if (account) null else s.agentApiKeysUses(s.cliDefaultCredentials),
                            value = "✓".takeIf { account }, enabled = !busy,
                            onClick = if (account) null else ({ if (valid()) act { store.use(keys, null) } }))
                    }
                }
            }
            item {
                DshSettingsSection(
                    title = when {
                        keys.rows.isEmpty() -> null
                        endpoint -> s.agentEndpointsSaved
                        else -> s.agentApiKeysSaved
                    },
                ) {
                    keys.rows.forEachIndexed { index, key ->
                        val checked = !endpoint && key === keys.activeRow
                        val protocol = if (endpoint) key.api?.let { endpointProtocols[it] } else null
                        DshSettingsRow(key.displayName, Modifier.testTag("agent-key-$index").semantics { this.selected = checked },
                            subtitle = listOfNotNull(protocol, key.endpointHost, key.detail).joinToString(" · "),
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
        }
    }
}

@Composable
private fun AgentKeyForm(
    store: AgentKeyStore, keys: AgentKeys, backend: String, existing: AgentKeyRow?, s: L10n,
    hostLabel: String?, current: () -> Boolean, close: () -> Unit, unconfirmed: (String) -> Unit, saved: (AgentKeys) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val presets = remember { agentKeyPresets(backend) }
    val endpoint = backend == "acp:pi"
    val keyOnly = backend == "acp:agy"
    val initial = remember { presets.initialPreset(existing) }
    val initialLabel = remember { existing?.displayName ?: keys.newName(initial) }
    val fieldShape = DshThemeTokens.style.cardShape()
    var preset by remember { mutableStateOf(initial) }
    var label by remember { mutableStateOf(initialLabel) }
    var url by remember { mutableStateOf(existing?.url ?: preset?.url.orEmpty()) }
    var changingUrl by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(existing?.displayModel ?: preset?.model.orEmpty()) }
    var api by remember { mutableStateOf(existing?.api ?: endpointProtocols.keys.first()) }
    var secret by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var replace by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val name = agentKeyName(label, url, keyOnly)
    val invalidName = remember(name) { name.isNotEmpty() && !keys.canSave(name, existing) }
    val destination = remember(url) { agentEndpointHost(url) }
    val title = when {
        endpoint -> if (existing == null) s.agentEndpointsAdd else s.agentEndpointsEdit
        else -> if (existing == null) s.agentApiKeysAdd else s.agentApiKeysEdit
    }
    fun back() {
        if (saving) return
        if (secret.isNotEmpty() || preset !== initial || label != initialLabel ||
            url != (existing?.url ?: initial?.url.orEmpty()) || model != (existing?.displayModel ?: initial?.model.orEmpty()) ||
            api != (existing?.api ?: endpointProtocols.keys.first())
        ) discard = true else close()
    }
    fun save(confirmed: Boolean = false) {
        if (!current() || saving || discard || !scope.isActive || confirmed != replace) return
        replace = false
        error = when {
            secret.isBlank() -> s.agentApiKeyMissing
            !keyOnly && destination == null -> s.agentApiKeyUrlInvalid
            name.isBlank() || invalidName -> s.keyNameConflict
            endpoint && model.split(',').none { it.isNotBlank() } -> s.agentEndpointModelsMissing
            else -> null
        }
        if (error != null) return
        focus.clearFocus(force = true)
        if (existing != null && !confirmed) {
            replace = true
            return
        }
        saving = true
        scope.launch {
            try {
                val result = store.save(keys, name, url, secret, model, api, existing)
                secret = ""
                if (isActive && current()) saved(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ProviderFailure) {
                error = if (failure.issue in setOf(ProviderIssue.UrlInvalid, ProviderIssue.UrlRequired, ProviderIssue.UrlSuffix))
                    s.agentApiKeyUrlInvalid else s.agentApiKeyInvalid
            } catch (failure: Exception) {
                secret = ""
                if (isActive && current()) unconfirmed(when ((failure as? DshRemoteException)?.code) {
                    "agent-backends/api-key-invalid" -> s.agentApiKeyInvalid
                    "agent-backends/api-key-url-invalid" -> s.agentApiKeyUrlInvalid
                    "agent-backends/unknown-op", "agent-backends/unsupported" -> s.agentApiKeysUnsupported
                    else -> s.agentApiKeySaveFailed(s.hostCardUnconfirmed)
                })
            } finally { saving = false }
        }
    }
    BackHandler(onBack = ::back)
    if (replace && existing != null) DshConfirmDialog(
        title = existing.displayName,
        message = listOfNotNull(s.agentApiKeyReplaces(existing.keyLabel), hostLabel, destination,
            if (endpoint) s.agentEndpointsNote else s.agentApiKeyNewChatsOnly).joinToString("\n"),
        confirmLabel = s.commonSave, dismissLabel = s.commonCancel, destructive = true,
        confirmModifier = Modifier.testTag("agent-key-confirm-replace"),
        onConfirm = { save(confirmed = true) }, onDismiss = { replace = false },
    )
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text(s.pluginConfigUnsaved) },
        shape = DshThemeTokens.style.groupShape(),
        confirmButton = { TextButton({ secret = ""; close() }) { Text(s.pluginConfigDiscard) } },
        dismissButton = { TextButton({ discard = false }) { Text(s.commonCancel) } })
    DshSettingsScaffold(title, onNavigateBack = ::back, backContentDescription = s.commonBack,
        listModifier = Modifier.testTag("agent-key-form"), actions = {
        TextButton({ save() }, enabled = !saving && !invalidName, modifier = Modifier.testTag("agent-key-save")) {
            Text(if (saving) s.agentApiKeySaving else s.commonSave)
        }
    }, bottomBar = {
        (if (invalidName) s.keyNameConflict else error)?.let { reason ->
            Text(reason, Modifier.navigationBarsPadding().imePadding().padding(16.dp), color = MaterialTheme.colorScheme.error)
        }
    }) {
        hostLabel?.takeIf { it.isNotBlank() }?.let { host ->
            item { DshSettingsRow(s.remoteHost, subtitle = host) }
        }
        if (endpoint) {
            item {
                DshSettingsSection(title = s.engineProviderBasicInfo) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(label, { label = it; error = null }, Modifier.fillMaxWidth().testTag("agent-key-name"),
                            enabled = !saving, readOnly = existing != null, isError = invalidName, shape = fieldShape,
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
        } else if (!keyOnly && existing == null) item {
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
                                label = keys.newName(option)
                                changingUrl = false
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
                    if (!endpoint) OutlinedTextField(label, { label = it; error = null },
                        Modifier.fillMaxWidth().testTag("agent-key-name"), enabled = !saving, singleLine = true,
                        readOnly = existing != null, isError = invalidName, shape = fieldShape, label = { Text(s.commonName) })
                    if (!keyOnly) {
                        if (preset == null && (existing == null || changingUrl)) {
                            OutlinedTextField(url, {
                                if (url != it) secret = ""
                                url = it
                                error = null
                            }, Modifier.fillMaxWidth().testTag("agent-key-url"),
                                shape = fieldShape, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                visualTransformation = PasswordVisualTransformation(), label = { Text("Base URL") },
                                supportingText = { destination?.let { Text(it) } }, enabled = !saving, singleLine = true)
                        } else DshSettingsRow("Base URL", Modifier.testTag("agent-key-url"),
                            subtitle = destination ?: s.agentApiKeyUrlInvalid, enabled = !saving,
                            value = s.commonEdit.takeIf { preset == null },
                            onClick = if (preset != null) null else ({
                                changingUrl = true
                                url = ""
                                secret = ""
                                error = null
                            }))
                    }
                    OutlinedTextField(secret, { secret = it; error = null }, Modifier.fillMaxWidth().testTag("agent-key-secret"),
                        enabled = !saving, singleLine = true, shape = fieldShape, label = { Text("API Key") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(), supportingText = {
                            Text(existing?.let { s.agentApiKeyReplaces(it.keyLabel) }
                                ?: if (keyOnly) s.agentApiKeyGeminiHelper else s.agentApiKeyStaysOnHost)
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

private val L10n.keyNameConflict: String
    get() = when (locale) {
        L10nLocale.Zh -> "名称不可用或与已有配置冲突。请用不同的名称添加，或直接编辑已有配置。"
        L10nLocale.En -> "This name is unavailable or conflicts with an existing entry. Add a different name or edit the saved entry."
        L10nLocale.Ja -> "この名前は使用できないか、既存の設定と重複しています。別の名前で追加するか、既存の設定を編集してください。"
        L10nLocale.Ko -> "사용할 수 없거나 기존 항목과 충돌하는 이름입니다. 다른 이름으로 추가하거나 기존 항목을 편집하세요."
        L10nLocale.Ru -> "Имя недоступно или совпадает с уже сохранённым. Укажите другое имя или измените существующую запись."
        L10nLocale.Es -> "El nombre no está disponible o coincide con otra entrada. Usa otro nombre o edita la entrada existente."
    }

private val L10n.cliDefaultCredentials: String
    get() = when (locale) {
        L10nLocale.Zh -> "CLI 的账号或环境配置"
        L10nLocale.En -> "CLI sign-in or environment settings"
        L10nLocale.Ja -> "CLI のアカウントまたは環境設定"
        L10nLocale.Ko -> "CLI 계정 또는 환경 설정"
        L10nLocale.Ru -> "Аккаунт CLI или настройки среды"
        L10nLocale.Es -> "Cuenta o entorno de la CLI"
    }
