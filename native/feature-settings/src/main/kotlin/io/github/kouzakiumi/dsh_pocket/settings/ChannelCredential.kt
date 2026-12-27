package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.credentials.CredentialImports
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal interface ChannelCredentialIssuer {
    suspend fun names(): List<String>
    suspend fun approve(ref: String, name: String, endpoints: Map<String, String>): String
}

/** No key leaves the local runtime. The host consumes a one-use handoff tied to name and endpoints. */
internal class LocalChannelCredentials(private val filesDir: File) : ChannelCredentialIssuer {
    private fun issuer() = CredentialImports(File(filesDir.canonicalFile, "runtime/rootfs/root/.dsh"))
    override suspend fun names() = withContext(Dispatchers.IO) { issuer().names() }
    override suspend fun approve(ref: String, name: String, endpoints: Map<String, String>) =
        withContext(Dispatchers.IO) { issuer().approve(ref, name, endpoints) }
}

private fun Map<String, String>.describe(s: L10n) = entries.joinToString("\n") { (protocol, url) ->
    "$protocol · " + url.ifEmpty { s.dshCredentialGeminiDefault }
}

@Composable
internal fun ChannelCredentialPicker(
    routes: ModelRoutes, s: L10n, cancel: () -> Unit, choose: (String, ChannelPreset?) -> Unit,
) {
    var names by remember { mutableStateOf<List<String>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(routes) {
        try {
            names = routes.credentialNames()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val refs = names
    val ref = selected
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(if (ref == null) s.dshCredentialStepRef else s.dshCredentialStepService) },
        confirmButton = {},
        dismissButton = { TextButton(onClick = cancel) { Text(s.commonCancel) } },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    failed -> Text(s.dshCredentialFailed)
                    refs == null -> LinearProgressIndicator()
                    refs.isEmpty() -> Text(s.dshCredentialEmpty)
                    ref != null -> {
                        Text(ref)
                        LazyColumn(Modifier.heightIn(max = 360.dp)) {
                            itemsIndexed(channelPresets + listOf(null)) { _, preset ->
                                DshSettingsRow(preset?.name ?: s.agentApiKeyCustom,
                                    modifier = Modifier.testTag("channel-import-service-${preset?.id ?: "custom"}"),
                                    subtitle = preset?.endpoints?.describe(s) ?: s.dshCredentialCustomEndpoint,
                                    onClick = { choose(ref, preset) })
                            }
                        }
                    }
                    else -> {
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("channel-import-search"),
                            label = { Text(s.dshCredentialSearchHint) }, singleLine = true)
                        val matches = refs.filter { it.contains(query.trim(), ignoreCase = true) }
                        if (matches.isEmpty()) Text(s.dshCredentialNoMatches)
                        LazyColumn(Modifier.heightIn(max = 360.dp)) {
                            itemsIndexed(matches) { index, name ->
                                DshSettingsRow(name, Modifier.testTag("channel-import-ref-$index"), onClick = { selected = name })
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
internal fun ChannelCredentialConfirmation(
    s: L10n, draft: ChannelSubmission, cancel: () -> Unit, approve: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(s.dshCredentialConfirmTitle) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.dshCredentialConfirmBody)
                Text(s.dshCredentialRefLabel, style = MaterialTheme.typography.labelLarge)
                Text(draft.users.credential.orEmpty(), Modifier.testTag("channel-confirm-ref"))
                Text(s.channelEndpoints, style = MaterialTheme.typography.labelLarge)
                Text(draft.endpoints.describe(s), Modifier.testTag("channel-confirm-endpoints"))
                Text(s.dshCredentialAgentsLabel, style = MaterialTheme.typography.labelLarge)
                Text(draft.users.selected.values.joinToString("\n") { it.label }, Modifier.testTag("channel-confirm-agents"))
            }
        },
        dismissButton = {
            TextButton(modifier = Modifier.testTag("channel-confirm-cancel"), onClick = cancel) { Text(s.commonCancel) }
        },
        confirmButton = {
            Button(modifier = Modifier.testTag("channel-confirm-import"), onClick = approve) { Text(s.commonConfirm) }
        },
    )
}
