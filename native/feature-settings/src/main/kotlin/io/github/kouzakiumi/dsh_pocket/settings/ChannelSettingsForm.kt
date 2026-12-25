package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentAccountViaKey
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentApiKeyMissing
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentApiKeyStaysOnHost
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentEndpointModels
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentEndpointModelsHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelAdvanced
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelAuthAuto
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelAuthHeader
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelEndpointOf
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelKeyLost
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelEndpoints
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigReadOnly
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelModelsFetch
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelNeedsAddressAndKey
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelNote
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelNoteHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelProbeFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelTransport
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelTransportDirect
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelTransportDirectHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelTransportGateway
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelTransportGatewayHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonEdit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonInProgress
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonName
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSave
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelGeminiUrlHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelModelsManual
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelOfficial
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelsAdd
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private val CHANNEL_PROTOCOLS = listOf("openai", "anthropic", "responses", "gemini")
private val CHANNEL_TRANSPORTS = listOf("gateway", "direct")
private val CHANNEL_AUTH_HEADERS = listOf("auto", "bearer", "x-api-key", "x-goog-api-key")

private fun parseChannelModels(raw: String): List<String> =
    raw.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChannelSettingsForm(
    old: ChannelSummary?,
    routes: ModelRoutes,
    strings: L10n,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        endpoints: Map<String, String>,
        models: List<String>,
        key: String,
        note: String,
        transport: String,
        authHeader: String,
    ) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var endpoints by remember { mutableStateOf(old?.endpoints ?: emptyMap()) }
    var models by remember { mutableStateOf(old?.models?.joinToString("\n").orEmpty()) }
    var secret by remember { mutableStateOf("") }
    var note by remember { mutableStateOf(old?.note.orEmpty()) }
    var transport by remember {
        mutableStateOf(old?.transport?.takeIf { it in CHANNEL_TRANSPORTS } ?: "direct")
    }
    var authHeader by remember {
        mutableStateOf(old?.authHeader?.takeIf { it in CHANNEL_AUTH_HEADERS } ?: "auto")
    }
    var fetchingModels by remember { mutableStateOf(false) }
    var modelsError by remember { mutableStateOf<String?>(null) }

    // Changing endpoints must never forward a saved credential to a different origin.
    val needsKey = old == null || !old.hasKey || endpoints != old.endpoints
    val parsedModels = parseChannelModels(models)
    val canSave = !busy && !fetchingModels &&
        name.isNotBlank() &&
        parsedModels.isNotEmpty() &&
        endpoints.isNotEmpty() &&
        (!needsKey || secret.isNotBlank())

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
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth().testTag("channel-name"),
                    enabled = !busy,
                    label = { Text(strings.commonName) },
                    singleLine = true,
                )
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
                            modelsError = null
                        },
                        modifier = Modifier.fillMaxWidth().testTag("channel-endpoint-$protocol"),
                        enabled = !busy && old?.hasPrivateOptions != true,
                        label = { Text(strings.channelEndpointOf(protocol)) },
                        placeholder = {
                            Text(
                                if (protocol == "gemini") {
                                    strings.modelChannelGeminiUrlHint
                                } else {
                                    strings.modelChannelOfficial
                                },
                            )
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        singleLine = true,
                    )
                }
                OutlinedTextField(
                    value = models,
                    onValueChange = {
                        models = it
                        modelsError = null
                    },
                    modifier = Modifier.fillMaxWidth().testTag("channel-models"),
                    enabled = !busy,
                    label = { Text(strings.agentEndpointModels) },
                    supportingText = { Text(strings.agentEndpointModelsHint) },
                    minLines = 2,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        modifier = Modifier.testTag("channel-fetch"),
                        enabled = !busy && !fetchingModels,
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
                            val requestModels = models
                            fun stillCurrent() = endpoints == requestEndpoints && secret == requestKey &&
                                authHeader == requestAuth && models == requestModels
                            scope.launch {
                                try {
                                    val fetched = routes.models(
                                        old = old,
                                        endpoints = requestEndpoints,
                                        key = requestKey,
                                        authHeader = requestAuth,
                                    )
                                    ensureActive()
                                    if (stillCurrent()) models = fetched.joinToString("\n")
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    // Never display a provider response or a URL that could contain a secret.
                                    if (stillCurrent()) {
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
                OutlinedTextField(
                    value = secret,
                    onValueChange = {
                        secret = it
                        modelsError = null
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
                OutlinedTextField(
                    value = note,
                    onValueChange = { if (it.length <= 500) note = it },
                    modifier = Modifier.fillMaxWidth().testTag("channel-note"),
                    enabled = !busy,
                    label = { Text(strings.channelNote) },
                    placeholder = { Text(strings.channelNoteHint) },
                )
                Text(strings.channelAdvanced, style = MaterialTheme.typography.titleSmall)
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
                                modelsError = null
                            },
                            enabled = !busy,
                            label = { Text(if (option == "auto") strings.channelAuthAuto else option) },
                            modifier = Modifier.testTag("channel-auth-$option"),
                        )
                    }
                }
                if (busy || fetchingModels) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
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
                    val key = secret
                    secret = ""
                    onSave(name, endpoints, parsedModels, key, note.trim(), transport, authHeader)
                },
            ) {
                Text(strings.commonSave)
            }
        },
    )
}
