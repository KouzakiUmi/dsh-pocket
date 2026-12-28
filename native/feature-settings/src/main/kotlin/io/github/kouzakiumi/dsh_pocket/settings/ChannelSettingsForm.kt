package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private val CHANNEL_PROTOCOLS = listOf("anthropic", "openai", "responses", "gemini")
private val CHANNEL_TRANSPORTS = listOf("gateway", "direct")
private val CHANNEL_AUTH_HEADERS = listOf("auto", "bearer", "x-api-key", "x-goog-api-key")

private fun ChannelProbe.description(s: L10n): String {
    if (!ok) return s.channelProbeFailed
    val action = when (method) {
        "chat" -> s.channelProbeChat
        "models" -> modelCount?.let { s.channelProbeModels(it) } ?: "/models"
        else -> s.channelProbeOk
    }
    return listOfNotNull(latencyMs?.let { "$it ms" }, action).joinToString(" · ")
}

private fun parseChannelModels(raw: String): List<String> =
    raw.split(Regex("[,，\\s]+")).filter { it.isNotEmpty() }.distinct()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChannelSettingsForm(
    old: ChannelSummary?,
    others: List<ChannelSummary>,
    targets: Map<String, ChannelTarget>,
    routes: ModelRoutes,
    strings: L10n,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (ChannelSubmission) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val initial = channelPresets.first()
    var name by remember { mutableStateOf(old?.name ?: initial.name) }
    var endpoints by remember { mutableStateOf(old?.endpoints ?: initial.endpoints) }
    var models by remember { mutableStateOf((old?.models ?: initial.models).joinToString("\n")) }
    var mapping by remember { mutableStateOf(old?.mapping ?: ChannelMapping()) }
    var options by remember { mutableStateOf(ChannelOptions(old)) }
    var advanced by remember { mutableStateOf(old?.mapping?.let {
        it.slots.isNotEmpty() || it.reasoning.isNotEmpty() || it.fallbacks.isNotEmpty()
    } == true || old?.hasPrivateOptions == true) }
    var listed by remember { mutableStateOf<List<String>?>(null) }
    var picking by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var credential by remember { mutableStateOf<String?>(null) }
    var staged by remember { mutableStateOf(emptySet<String>()) }
    var linkDsh by remember { mutableStateOf(old?.linkedToDsh == true) }
    var approval by remember { mutableStateOf<ChannelSubmission?>(null) }
    var revision by remember { mutableStateOf(0) }
    var secret by remember { mutableStateOf("") }
    var note by remember { mutableStateOf(old?.note.orEmpty()) }
    var transport by remember {
        mutableStateOf(old?.transport?.takeIf { it in CHANNEL_TRANSPORTS } ?: "gateway")
    }
    var authHeader by remember {
        mutableStateOf(old?.authHeader?.takeIf { it in CHANNEL_AUTH_HEADERS } ?: "auto")
    }
    var fetchingModels by remember { mutableStateOf(false) }
    var modelsError by remember { mutableStateOf<String?>(null) }
    var probing by remember { mutableStateOf(false) }
    var probe by remember { mutableStateOf<String?>(null) }
    fun modelChanged() {
        revision++
        probe = null
    }
    fun sourceChanged() {
        modelChanged()
        picking = false
        listed = null
        modelsError = null
    }

    // Changing endpoints must never forward a saved credential to a different origin.
    val needsKey = old == null || !old.hasKey || endpoints != old.endpoints
    val parsedModels = parseChannelModels(models)
    val preset = channelPreset(endpoints)
    val resolvedName = name.trim().ifEmpty {
        preset?.name ?: endpoints.values.firstNotNullOfOrNull { runCatching { URI(it).host }.getOrNull() }.orEmpty()
    }
    val compatible = targets.filterValues { it.accepts(endpoints, transport, parsedModels, mapping) }
    val selected = compatible.filter { (id, target) -> target.installed && id in staged }
    val canLink = routes.canLink && credential == null && channelFitsDsh(endpoints, parsedModels)
    val activeLink = canLink && linkDsh
    val dropping = routes.canLink && old?.linkedToDsh == true && !linkDsh
    val updating = activeLink && (old?.linkedToDsh != true || secret.isNotBlank() ||
        old.endpoints != endpoints || old.models != parsedModels || old.name != resolvedName)
    val requiresDshKey = updating && secret.isBlank()
    fun applyPreset(choice: ChannelPreset?) {
        if (name.isBlank() || name.trim() == preset?.name) name = choice?.name.orEmpty()
        endpoints = choice?.endpoints.orEmpty()
        models = choice?.models.orEmpty().joinToString("\n")
        mapping = mapping.copy(reasoning = emptyList())
        sourceChanged()
    }
    fun submit(draft: ChannelSubmission) {
        if (!busy) {
            approval = null
            secret = ""
            sourceChanged()
            onSave(draft)
        }
    }
    val canSave = !busy && !fetchingModels && !probing &&
        resolvedName.isNotBlank() &&
        (parsedModels.isNotEmpty() || preset != null) &&
        endpoints.isNotEmpty() &&
        !requiresDshKey && (old?.linkedToDsh != true || !routes.canLink || activeLink || dropping) &&
        (credential != null && selected.isNotEmpty() || !needsKey || secret.isNotBlank())

    AlertDialog(
        onDismissRequest = {
            if (!busy) {
                secret = ""
                onDismiss()
            }
        },
        title = { Text(if (old == null) strings.modelChannelsAdd else strings.commonEdit) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FormGroupSection(title = strings.engineProviderBasicInfo, tag = "channel-group-basic") {
                    if (old == null && routes.canImport) {
                        TextButton(
                            enabled = !busy && !fetchingModels && !probing,
                            modifier = Modifier.testTag("channel-import"),
                            onClick = { importing = true },
                        ) { Text(strings.dshCredentialImport) }
                        credential?.let { ref ->
                            Text(ref)
                            TextButton(
                                enabled = !busy, modifier = Modifier.testTag("channel-import-clear"),
                                onClick = { credential = null; staged = emptySet(); sourceChanged() },
                            ) { Text(strings.commonClear) }
                        }
                    }
                    Text(strings.channelPreset, style = MaterialTheme.typography.labelLarge)
                    Text(strings.channelPresetHint, style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (channelPresets + listOf(null)).forEach { choice ->
                            FilterChip(
                                selected = choice == preset,
                                enabled = !busy && old?.hasPrivateOptions != true,
                                label = { Text(choice?.name ?: strings.agentApiKeyCustom) },
                                modifier = Modifier.testTag("channel-preset-${choice?.id ?: "custom"}"),
                                onClick = { applyPreset(choice) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        modifier = Modifier.fillMaxWidth().testTag("channel-name"),
                        enabled = !busy,
                        label = { Text(strings.commonName) },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = note,
                        onValueChange = { if (it.length <= 500) note = it },
                        modifier = Modifier.fillMaxWidth().testTag("channel-note"),
                        enabled = !busy,
                        label = { Text(strings.channelNote) },
                        placeholder = { Text(strings.channelNoteHint) },
                    )
                }
                FormGroupSection(title = strings.channelEndpoints, tag = "channel-group-endpoints") {
                    if (old?.hasPrivateOptions == true) {
                        Text(strings.channelEndpoints + " · " + strings.pluginConfigReadOnly)
                    }
                    for (protocol in CHANNEL_PROTOCOLS) {
                        OutlinedTextField(
                            value = endpoints[protocol].orEmpty(),
                            onValueChange = { input ->
                                endpoints = if (input.isBlank()) {
                                    endpoints - protocol
                                } else {
                                    endpoints + (protocol to input.trim())
                                }
                                sourceChanged()
                            },
                            modifier = Modifier.fillMaxWidth().testTag("channel-endpoint-$protocol"),
                            enabled = !busy && old?.hasPrivateOptions != true,
                            label = { Text(strings.channelEndpointOf(protocol)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            singleLine = true,
                        )
                        if (protocol == "gemini" && endpoints[protocol].isNullOrBlank()) {
                            FilterChip(
                                selected = protocol in endpoints,
                                enabled = !busy && old?.hasPrivateOptions != true,
                                onClick = {
                                    endpoints = if (protocol in endpoints) endpoints - protocol
                                        else endpoints + (protocol to "")
                                    sourceChanged()
                                },
                                label = { Text("Gemini · " + strings.modelChannelOfficial) },
                                modifier = Modifier.testTag("channel-gemini-official"),
                            )
                        }
                    }
                    if (credential == null) OutlinedTextField(
                        value = secret,
                        onValueChange = {
                            secret = it
                            sourceChanged()
                        },
                        modifier = Modifier.fillMaxWidth().testTag("channel-secret"),
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true,
                        label = { Text(strings.agentAccountViaKey) },
                        supportingText = {
                            Text(
                                when {
                                    old != null && !old.hasKey -> strings.channelKeyLost
                                    old != null && endpoints != old.endpoints -> strings.agentApiKeyMissing
                                    else -> strings.agentApiKeyStaysOnHost
                                },
                            )
                        },
                    )
                }
                FormGroupSection(title = null, tag = "channel-group-models") {
                    OutlinedTextField(
                        value = models,
                        onValueChange = {
                            models = it
                            modelChanged()
                            modelsError = null
                        },
                        modifier = Modifier.fillMaxWidth().testTag("channel-models"),
                        enabled = !busy,
                        label = { Text(strings.agentEndpointModels) },
                        supportingText = {
                            Text(if (parsedModels.size > 1) strings.modelChannelModelsDefaultHint else strings.channelModelsHint)
                        },
                        minLines = 2,
                    )
                    if (parsedModels.isEmpty()) {
                        Text(strings.channelModelsEmpty, style = MaterialTheme.typography.bodySmall)
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            parsedModels.forEachIndexed { index, id ->
                                FilterChip(
                                    selected = index == 0,
                                    enabled = !busy,
                                    modifier = Modifier.testTag("channel-default-$index"),
                                    onClick = {
                                        models = (listOf(id) + (parsedModels - id)).joinToString("\n")
                                        modelChanged()
                                    },
                                    label = { Text(id) },
                                )
                            }
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        if (parsedModels.isNotEmpty() || listed != null) {
                            TextButton(
                                onClick = { picking = true },
                                enabled = !fetchingModels && !busy && !probing,
                                modifier = Modifier.testTag("channel-choose"),
                            ) { Text(strings.modelChannelModelsChoose) }
                        }
                        TextButton(
                            modifier = Modifier.testTag("channel-fetch"),
                            enabled = !busy && !fetchingModels && !probing && credential == null,
                            onClick = {
                                if (endpoints.isEmpty() || (needsKey && secret.isBlank())) {
                                    modelsError = strings.channelNeedsAddressAndKey
                                    return@TextButton
                                }
                                if (fetchingModels || busy) return@TextButton
                                fetchingModels = true
                                modelsError = null
                                val requestEndpoints = endpoints
                                val requestKey = secret
                                val requestAuth = authHeader
                                val requestHeaders = options.headers
                                val requestRevision = revision
                                scope.launch {
                                    try {
                                        val fetched = routes.models(
                                            old = old,
                                            endpoints = requestEndpoints,
                                            key = requestKey,
                                            authHeader = requestAuth,
                                            headers = requestHeaders,
                                        )
                                        ensureActive()
                                        if (revision == requestRevision) {
                                            listed = fetched
                                            picking = true
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        // Never display a provider response or a URL that could contain a secret.
                                        if (revision == requestRevision) {
                                            modelsError = strings.modelChannelModelsManual(strings.channelProbeFailed)
                                        }
                                    } finally {
                                        fetchingModels = false
                                    }
                                }
                            },
                        ) {
                            Text(if (fetchingModels) strings.commonInProgress else strings.channelModelsFetch)
                        }
                    }
                    modelsError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    TextButton(
                        enabled = !busy && !fetchingModels && !probing && credential == null,
                        modifier = Modifier.testTag("channel-probe"),
                        onClick = {
                            if (probing || fetchingModels || busy) return@TextButton
                            if (endpoints.isEmpty() || (needsKey && secret.isBlank())) {
                                probe = strings.channelNeedsAddressAndKey
                                return@TextButton
                            }
                            val requestRevision = revision
                            val requestEndpoints = endpoints
                            val requestKey = secret
                            val requestAuth = authHeader
                            val requestHeaders = options.headers
                            val model = parsedModels.firstOrNull() ?: mapping.slots["default"]
                            probing = true
                            scope.launch {
                                try {
                                    val result = routes.probe(old, requestEndpoints, requestKey, requestAuth, model, requestHeaders)
                                    ensureActive()
                                    if (revision == requestRevision) probe = result.description(strings)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    if (revision == requestRevision) probe = strings.channelProbeFailed
                                } finally {
                                    probing = false
                                }
                            }
                        },
                    ) { Text(strings.channelProbeTitle) }
                    Text(
                        if (probing) strings.channelProbing else probe ?: strings.channelProbeIdle,
                        modifier = Modifier.testTag("channel-probe-result"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                FormGroupSection(title = strings.channelAdvanced, tag = "channel-group-advanced") {
                    Text(strings.channelTransport, style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CHANNEL_TRANSPORTS.forEach { option ->
                            FilterChip(
                                selected = transport == option,
                                onClick = { transport = option },
                                enabled = !busy,
                                label = {
                                    Text(
                                        if (option == "gateway") {
                                            strings.channelTransportGateway
                                        } else {
                                            strings.channelTransportDirect
                                        },
                                    )
                                },
                                modifier = Modifier.testTag("channel-transport-$option"),
                            )
                        }
                    }
                    Text(
                        text = if (transport == "gateway") {
                            strings.channelTransportGatewayHint
                        } else {
                            strings.channelTransportDirectHint
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(strings.channelAuthHeader, style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CHANNEL_AUTH_HEADERS.forEach { option ->
                            FilterChip(
                                selected = authHeader == option,
                                onClick = {
                                    authHeader = option
                                    sourceChanged()
                                },
                                enabled = !busy,
                                label = { Text(if (option == "auto") strings.channelAuthAuto else option) },
                                modifier = Modifier.testTag("channel-auth-$option"),
                            )
                        }
                    }
                    TextButton(
                        enabled = !busy,
                        onClick = { advanced = !advanced },
                        modifier = Modifier.testTag("channel-advanced"),
                    ) { Text(strings.channelAdvanced) }
                    if (advanced) {
                        Text(strings.channelAdvancedHint, style = MaterialTheme.typography.bodySmall)
                        ChannelAdvancedMapping(strings, parsedModels, mapping, others, transport == "gateway", !busy) {
                            if (mapping.slots["default"] != it.slots["default"]) modelChanged()
                            mapping = it
                        }
                        ChannelOptionEditor(strings, true, options.headers, !busy) {
                            options = options.copy(headers = it)
                            sourceChanged()
                        }
                        ChannelOptionEditor(strings, false, options.environment, !busy) {
                            options = options.copy(environment = it)
                        }
                    }
                }
                FormGroupSection(title = null, tag = "channel-group-users") {
                    if (old == null) {
                        ChannelUsersEditor(strings, compatible, endpoints, transport == "gateway", staged, !busy) { staged = it }
                        if (credential != null && selected.isEmpty()) {
                            Text(strings.dshCredentialChooseAgents, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (canLink || (old?.linkedToDsh == true && routes.canLink)) {
                        FilterChip(selected = linkDsh, enabled = !busy && (linkDsh || canLink),
                            modifier = Modifier.testTag("channel-user-dsh"), label = { Text("DSH") },
                            onClick = { linkDsh = !linkDsh })
                        Text(if (requiresDshKey) strings.modelChannelDshNeedsKey else strings.modelChannelDshNote,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                FormGroupSection(title = null, tag = "channel-group-actions") {
                    if (busy || fetchingModels) LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    secret = ""
                    onDismiss()
                },
            ) {
                Text(strings.commonCancel)
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    val action = when {
                        dropping -> false
                        updating -> true
                        else -> null
                    }
                    val draft = ChannelSubmission(resolvedName, endpoints, parsedModels, secret.trim(), note.trim(), transport,
                        authHeader, mapping, options, ChannelUsers(selected, credential, action))
                    if (credential != null || dropping) approval = draft else submit(draft)
                },
            ) {
                Text(strings.commonSave)
            }
        },
    )
    if (importing) {
        ChannelCredentialPicker(routes, strings, cancel = { importing = false }) { ref, service ->
            importing = false
            credential = ref
            secret = ""
            linkDsh = false
            staged = emptySet()
            applyPreset(service)
        }
    }
    approval?.let { draft ->
        fun close() { if (approval === draft) approval = null }
        fun confirm() {
            if (approval === draft && canSave && draft.endpoints == endpoints && draft.name == resolvedName &&
                draft.users.selected == selected && draft.users.credential == credential) submit(draft) else close()
        }
        if (draft.users.credential != null) {
            ChannelCredentialConfirmation(strings, draft, ::close, ::confirm)
        } else {
            AlertDialog(
                onDismissRequest = ::close,
                title = { Text(strings.engineProviderDelete + " · " + old?.name.orEmpty()) },
                text = { Text(strings.engineProviderDeleteBody) },
                confirmButton = {
                    TextButton(modifier = Modifier.testTag("channel-unlink-confirm"), onClick = ::confirm) {
                        Text(strings.commonDelete)
                    }
                },
                dismissButton = {
                    TextButton(modifier = Modifier.testTag("channel-unlink-cancel"), onClick = ::close) {
                        Text(strings.commonCancel)
                    }
                },
            )
        }
    }
    if (picking) {
        ChannelModelPicker(
            strings, (parsedModels + listed.orEmpty()).distinct(), parsedModels,
            reasoning = false, dismiss = { picking = false },
        ) {
            models = it.joinToString("\n")
            modelChanged()
            modelsError = null
            picking = false
        }
    }
}

/** Shared titled group inside the channel, MCP, provider-model, and voice forms. */
@Composable
internal fun FormGroupSection(
    title: String?,
    tag: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag(tag),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        content()
    }
}
