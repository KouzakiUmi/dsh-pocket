package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*

@Composable
internal fun ProviderEditor(
    state: ProviderState, controller: ProviderController, s: L10n, back: () -> Unit,
) {
    val draft = state.draft ?: return
    val previous = state.current
    var secret by remember { mutableStateOf(false) }
    var modelIndex by remember { mutableStateOf<Int?>(null) }
    var headerIndex by remember { mutableStateOf<Int?>(null) }
    var headersOpen by remember { mutableStateOf(false) }
    val enabled = !state.busy
    val writableKey = previous?.credential?.writable != false
    DshSettingsScaffold(
        title = if (previous == null) s.engineProviderAdd else s.engineProviderEdit,
        modifier = Modifier.imePadding().testTag("provider-editor"),
        onNavigateBack = back, backContentDescription = s.commonBack,
        actions = {
            TextButton(controller::save, Modifier.testTag("provider-save"), enabled = enabled) {
                Text(if (state.task == ProviderTask.Save) s.engineProviderSaving else s.commonSave)
            }
        },
        bottomBar = { ProviderNotice(state, s) },
    ) {
        item("basic") {
            DshSettingsSection(title = s.engineProviderBasicInfo) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        draft.name, { controller.update(draft.copy(name = it)) },
                        modifier = Modifier.fillMaxWidth().testTag("provider-name"),
                        singleLine = true, enabled = enabled, label = { Text(s.commonName) },
                        placeholder = { Text(s.engineProviderNameHint) },
                    )
                    OutlinedTextField(
                        draft.baseUrl, { controller.update(draft.copy(baseUrl = it)) },
                        modifier = Modifier.fillMaxWidth().testTag("provider-url"),
                        singleLine = true, enabled = enabled, label = { Text("Base URL") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        placeholder = { Text(when (draft.protocol) {
                            ProviderProtocol.Anthropic -> "https://api.example.com"
                            ProviderProtocol.Gemini -> "https://generativelanguage.googleapis.com/v1beta"
                            else -> "https://api.example.com/v1"
                        }) },
                    )
                }
                DshSettingsRow(
                    title = s.agentAccountViaKey, subtitle = when {
                        !writableKey -> s.stateCredentialFromEnvironment
                        draft.key.isNotEmpty() -> "••••••••"
                        previous?.credential?.configured == true -> s.engineProviderKeepStoredKey
                        else -> s.engineProviderEnterKey
                    },
                    enabled = enabled && writableKey, onClick = { secret = true },
                    modifier = Modifier.testTag("provider-key"),
                )
                if (draft.key.isNotEmpty()) DshSettingsRow(
                    s.commonClear, enabled = enabled, modifier = Modifier.testTag("provider-key-clear"),
                    onClick = { controller.update(draft.copy(key = "")) },
                )
            }
        }
        item("protocol") {
            DshSettingsSection(title = s.engineProviderCompatibleProtocol) {
                for (protocol in ProviderProtocol.entries) {
                    if (protocol == ProviderProtocol.Gemini && state.snapshot?.supportsGemini != true) continue
                    DshSettingsRow(
                        s.providerProtocol(protocol), enabled = enabled,
                        modifier = Modifier.testTag("provider-protocol-${protocol.id}"),
                        trailing = { RadioButton(draft.protocol == protocol, null) },
                        onClick = {
                            controller.update(draft.copy(protocol = protocol, models = draft.models.map { it.forProtocol(protocol) }))
                        },
                    )
                }
            }
        }
        item("headers") {
            DshSettingsSection(footer = if (headersOpen) s.engineProviderHeadersWarning else null) {
                DshSettingsRow(
                    s.engineProviderHeaders, value = draft.headers.size.toString(), enabled = enabled,
                    modifier = Modifier.testTag("provider-headers"), onClick = { headersOpen = !headersOpen },
                )
                if (headersOpen) {
                    draft.headers.forEachIndexed { index, header ->
                        DshSettingsRow(
                            header.name, enabled = enabled && !header.locked,
                            subtitle = if (header.locked) s.engineProviderHeaderLocked else "••••••••",
                            onClick = { headerIndex = index },
                            trailing = if (header.locked) null else ({
                                TextButton(onClick = {
                                    controller.update(draft.copy(headers = draft.headers.toMutableList().apply { removeAt(index) }))
                                }, enabled = enabled) { Text(s.engineFieldRemove) }
                            }),
                        )
                    }
                    DshSettingsRow(
                        s.engineProviderHeaderAdd, enabled = enabled, modifier = Modifier.testTag("provider-header-add"),
                        onClick = { headerIndex = -1 },
                    )
                }
            }
        }
        item("models") {
            DshSettingsSection(title = s.engineProviderModelCount(draft.models.size.toLong())) {
                DshSettingsRow(
                    if (state.task == ProviderTask.Discover) s.engineProviderFetchingModels else s.engineProviderFetchModels,
                    modifier = Modifier.testTag("provider-discover"), enabled = enabled, onClick = controller::discover,
                )
                DshSettingsRow(s.engineProviderAddManually, enabled = enabled, onClick = { modelIndex = -1 },
                    modifier = Modifier.testTag("provider-model-add"))
            }
        }
        items(draft.models, key = { "model-${it.id}" }, contentType = { "model" }) { model ->
            DshSettingsSection {
                DshSettingsRow(
                    model.label, subtitle = model.summary(s, previous), enabled = enabled,
                    modifier = Modifier.testTag("provider-model-${model.id}"),
                    onClick = { modelIndex = draft.models.indexOf(model) },
                    trailing = {
                        TextButton(
                            onClick = { controller.update(draft.copy(models = draft.models - model)) },
                            enabled = enabled, modifier = Modifier.testTag("provider-model-remove-${model.id}"),
                        ) { Text(s.engineFieldRemove) }
                    },
                )
            }
        }
    }

    if (secret) ProviderSecret(s, s.engineProviderEnterKey, draft.baseUrl, { secret = false }) {
        secret = false
        controller.update(draft.copy(key = it))
    }
    headerIndex?.let { index ->
        ProviderHeaderDialog(s, draft.headers.getOrNull(index), { headerIndex = null }) { header ->
            val next = draft.headers.toMutableList().apply { if (index == -1) add(header) else set(index, header) }
            controller.update(draft.copy(headers = next))
            headerIndex = null
        }
    }
    modelIndex?.let { index ->
        ProviderModelDialog(
            s, previous, draft.models.getOrNull(index), draft.models, { modelIndex = null },
            protocol = draft.protocol,
        ) { model ->
            val next = draft.models.toMutableList().apply { if (index == -1) add(model) else set(index, model) }
            controller.update(draft.copy(models = next))
            modelIndex = null
        }
    }
}

@Composable
private fun ProviderHeaderDialog(
    s: L10n, current: ProviderHeader?, dismiss: () -> Unit, onApply: (ProviderHeader) -> Unit,
) {
    var name by remember { mutableStateOf(current?.name.orEmpty()) }
    var value by remember { mutableStateOf("") }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = dismiss,
        title = { Text(s.engineProviderHeaders) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.engineProviderHeadersWarning, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    name, { name = it }, singleLine = true, label = { Text(s.engineProviderHeaderName) },
                    modifier = Modifier.testTag("provider-header-name"),
                )
                OutlinedTextField(
                    value, { value = it }, singleLine = true, label = { Text(s.engineProviderHeaderValue) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.testTag("provider-header-value"),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onApply(ProviderHeader(name.trim(), value)) },
                enabled = name.isNotBlank() && !name.trim().equals("user-agent", true),
            ) { Text(s.commonConfirm) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(s.commonCancel) } },
    )
}

@Composable
internal fun ProviderModelDialog(
    s: L10n,
    profile: ProviderProfile?,
    model: ProviderModel?,
    models: List<ProviderModel>,
    dismiss: () -> Unit,
    protocol: ProviderProtocol = profile?.protocol ?: ProviderProtocol.Completions,
    onApply: (ProviderModel) -> Unit,
) {
    var id by remember { mutableStateOf(model?.id.orEmpty()) }
    var name by remember { mutableStateOf(model?.name.orEmpty()) }
    var context by remember { mutableStateOf(model?.contextWindow?.toString().orEmpty()) }
    var output by remember { mutableStateOf(model?.maxTokens?.toString().orEmpty()) }
    val originalImages = if (model?.input.isNullOrEmpty()) profile?.acceptsImages == true else "image" in model?.input.orEmpty()
    var images by remember { mutableStateOf(originalImages) }
    val allowed = protocol.levels
    val configured = model?.efforts.orEmpty().intersect(allowed)
    var thinking by remember(protocol) { mutableStateOf(configured.isNotEmpty()) }
    var levels by remember(protocol) {
        mutableStateOf(configured.ifEmpty { setOf("off", "low", "medium", "high").intersect(allowed) })
    }
    var issue by remember { mutableStateOf<String?>(null) }
    fun apply() {
        val clean = id.trim()
        when {
            clean.isBlank() -> issue = s.stateProviderModelRequired
            model == null && models.any { it.id == clean } -> issue = s.stateProviderAlreadyAdded
            thinking && levels.none { it != "off" } -> issue = s.engineModelNeedLevel
            else -> try {
                val input = when {
                    images == originalImages -> model?.input
                    images -> listOf("text", "image")
                    else -> listOf("text")
                }
                onApply(ProviderModel(
                    clean, name.trim().ifBlank { null }, providerTokenCount(context), providerTokenCount(output),
                    input, if (thinking) levels else emptySet(),
                ))
            } catch (error: ProviderFailure) {
                issue = s.providerIssue(error.issue)
            }
        }
    }
    AlertDialog(
        title = { Text(if (model == null) s.engineProviderManualModel else s.engineModelTitle) },
        onDismissRequest = dismiss,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FormGroupSection(title = s.engineProviderBasicInfo, tag = "provider-model-group-basic") {
                    OutlinedTextField(id, { id = it }, singleLine = true, readOnly = model != null,
                        label = { Text(s.engineProviderModelId) }, modifier = Modifier.testTag("provider-model-id"))
                    OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(s.commonName) },
                        modifier = Modifier.testTag("provider-model-name"))
                }
                FormGroupSection(title = s.engineModelTokenLimits, tag = "provider-model-group-limits") {
                    OutlinedTextField(context, { context = it }, singleLine = true, label = { Text(s.engineModelContextLength) },
                        placeholder = { Text(s.engineModelDefaultSize((profile?.contextWindow ?: 1_000_000).toString())) },
                        modifier = Modifier.testTag("provider-model-context"))
                    OutlinedTextField(output, { output = it }, singleLine = true, label = { Text(s.engineModelMaxOutput) },
                        placeholder = { Text(s.engineModelDefaultSize((profile?.maxTokens ?: 128_000).toString())) },
                        modifier = Modifier.testTag("provider-model-output"))
                }
                FormGroupSection(title = s.engineModelCapabilities, tag = "provider-model-group-capabilities") {
                    DshSettingsSwitchRow(s.engineModelVision, images, { images = it },
                        modifier = Modifier.testTag("provider-model-images"))
                    DshSettingsSwitchRow(s.engineModelThinking, thinking, { thinking = it },
                        modifier = Modifier.testTag("provider-model-thinking"))
                    if (thinking) for (level in allowed) {
                        DshSettingsRow(s.providerEffort(level),
                            trailing = { Checkbox(level in levels, onCheckedChange = null) },
                            onClick = { levels = if (level in levels) levels - level else levels + level },
                            modifier = Modifier.testTag("provider-model-level-$level"))
                    }
                }
            }
        },
        confirmButton = {
            Column {
                issue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = ::apply, modifier = Modifier.testTag("provider-model-apply")) { Text(s.commonConfirm) }
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(s.commonCancel) } },
    )
}
