package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSocketChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*

@Composable
fun ChannelSettings(carrier: DshCarrier, strings: L10n, onBack: () -> Unit) {
    key(carrier) {
        val channel = remember { AgentSocketChannel(carrier) }
        DisposableEffect(channel) {
            onDispose { CoroutineScope(Dispatchers.Default).launch { channel.close() } }
        }
        ModelRouteList(remember(channel) { ModelRoutes(channel) }, strings, onBack)
    }
}

@Composable
internal fun ModelRouteList(routes: ModelRoutes, strings: L10n, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<ChannelDirectory?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ChannelSummary?>(null) }
    var assignment by remember { mutableStateOf<Pair<ChannelSummary, String>?>(null) }

    fun execute(failure: String, request: suspend () -> ChannelDirectory) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val result = request()
                ensureActive()
                data = result
                editor = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Never display a provider response or a URL that could contain a secret.
                error = failure
            } finally {
                busy = false
            }
        }
    }
    fun reload() = execute(strings.modelChannelsLoadFailed) { routes.load() }
    LaunchedEffect(routes) { reload() }
    DshSettingsScaffold(
        title = strings.modelChannelsTitle, onNavigateBack = onBack, backContentDescription = strings.commonBack,
        actions = { TextButton(onClick = ::reload, enabled = !busy) { Text(strings.webRefresh) } },
    ) {
        item {
            DshSettingsSection {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { message ->
                    DshSettingsRow(strings.commonRetry, subtitle = message, onClick = ::reload)
                }
                DshSettingsRow(strings.modelChannelsAdd, modifier = Modifier.testTag("channel-add"),
                    enabled = data != null && !busy, onClick = { selected = null; error = null; editor = true })
            }
        }
        val snapshot = data ?: return@DshSettingsScaffold
        items(snapshot.rows.size, key = { snapshot.rows[it].id }) { index ->
            val row = snapshot.rows[index]
            DshSettingsSection(title = row.name) {
                DshSettingsRow(strings.commonEdit, subtitle = row.models.joinToString(), enabled = !busy,
                    onClick = { selected = row; error = null; editor = true })
                snapshot.targets.forEach { (id, label) ->
                    if ((id in row.fits || id in row.uses) && id != "dsh") {
                        DshSettingsRow(label, enabled = !busy, trailing = {
                            Switch(checked = id in row.uses, onCheckedChange = null)
                        }, onClick = { assignment = row to id })
                    }
                }
            }
        }
    }
    assignment?.let { (row, id) ->
        val turnOn = id !in row.uses
        DshConfirmDialog(
            title = data?.targets?.get(id).orEmpty() + " · " + row.name,
            message = if (turnOn) strings.modelChannelSwitches else strings.modelChannelsAccount,
            confirmLabel = strings.commonConfirm, dismissLabel = strings.commonCancel,
            onDismiss = { assignment = null },
            onConfirm = {
                assignment = null
                execute(strings.commonSaveFailed) { routes.assign(row, id, turnOn) }
            },
        )
    }
    if (editor) {
        val old = selected
        var name by remember { mutableStateOf(old?.name.orEmpty()) }
        var models by remember { mutableStateOf(old?.models?.joinToString("\n").orEmpty()) }
        var secret by remember { mutableStateOf("") }
        var endpoints by remember { mutableStateOf(old?.endpoints ?: emptyMap()) }
        AlertDialog(
            onDismissRequest = { if (!busy) editor = false },
            title = { Text(if (old == null) strings.modelChannelsAdd else strings.commonEdit) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, Modifier.testTag("channel-name"),
                        enabled = !busy, label = { Text(strings.commonName) }, singleLine = true)
                    for (protocol in listOf("openai", "anthropic", "responses", "gemini")) {
                        OutlinedTextField(endpoints[protocol].orEmpty(), { input ->
                            endpoints = if (input.isBlank()) endpoints - protocol else endpoints + (protocol to input.trim())
                        }, enabled = !busy, label = { Text(strings.channelEndpointOf(protocol)) }, singleLine = true)
                    }
                    OutlinedTextField(models, { models = it }, label = { Text(strings.agentEndpointModels) }, enabled = !busy)
                    OutlinedTextField(secret, { secret = it }, Modifier.testTag("channel-secret"), enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(), singleLine = true,
                        label = { Text(strings.agentAccountViaKey) })
                    if (busy) LinearProgressIndicator()
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { editor = false }) { Text(strings.commonCancel) } },
            confirmButton = {
                val needsKey = old == null || !old.hasKey || endpoints != old.endpoints
                TextButton(enabled = !busy && name.isNotBlank() && models.isNotBlank() &&
                    endpoints.isNotEmpty() && (!needsKey || secret.isNotBlank()), onClick = {
                    val key = secret
                    secret = ""
                    val list = models.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    execute(strings.commonSaveFailed) { routes.save(old, name, endpoints, list, key) }
                }) { Text(strings.commonSave) }
            },
        )
    }
}
