package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

private val commonServices = listOf(
    "deepseek", "openai", "anthropic", "google", "openrouter", "kimi-coding", "moonshotai", "zai", "minimax", "xai",
)

/** The multi-service backend distinguishes provider credentials from custom model endpoints. */
@Composable
internal fun AgentProviderPicker(
    view: AgentLogin, s: L10n, enabled: Boolean, connect: (AgentProvider, String) -> Unit,
    disconnect: (AgentProvider) -> Unit, endpoints: () -> Unit,
) {
    var all by remember { mutableStateOf(false) }
    var remove by remember(view) { mutableStateOf<AgentProvider?>(null) }
    val connected = view.providers.filter { it.ready }
    val accounts = view.providers.filter { it.oauth }
    val byId = view.providers.filter { it.key }.associateBy { it.id }
    val common = commonServices.mapNotNull(byId::get)
    val more = byId.values.filterNot { it.id in commonServices }
    if (connected.isNotEmpty()) DshSettingsSection(title = s.agentProvidersConnected) {
        connected.forEach { row ->
            val how = when {
                row.via == "oauth" -> s.agentProvidersViaAccount
                !row.source.isNullOrBlank() && row.source != "stored" -> s.agentProvidersFromHost(row.source)
                row.via == "api_key" -> "API Key"
                else -> s.agentProvidersViaHost
            }
            DshSettingsRow(row.name, Modifier.testTag("agent-connected-${row.id}"), subtitle = how, enabled = enabled,
                onClick = if (row.removable) ({ remove = row }) else null)
        }
    }
    if (accounts.isNotEmpty()) DshSettingsSection(title = s.agentProvidersAccounts, footer = s.agentProvidersPlan) {
        accounts.forEach { row -> ProviderChoice(row, "oauth", enabled, connect) }
    }
    DshSettingsSection(title = s.agentProvidersKeys, footer = s.agentProvidersNote) {
        common.forEach { row -> ProviderChoice(row, "api_key", enabled, connect) }
        if (more.isNotEmpty()) {
            DshSettingsRow(s.agentProvidersAll(more.size.toLong()), onClick = { all = !all })
            if (all) more.forEach { row -> ProviderChoice(row, "api_key", enabled, connect) }
        }
        DshSettingsRow(s.agentProvidersCustom, subtitle = s.agentProvidersCustomHint, enabled = enabled, onClick = endpoints)
    }
    val row = remove
    if (row != null) AlertDialog(onDismissRequest = { remove = null },
        title = { Text(s.agentProvidersDisconnectTitle(row.name)) },
        text = { Text(s.agentProvidersDisconnectBody) },
        dismissButton = { TextButton({ remove = null }) { Text(s.commonCancel) } },
        confirmButton = { TextButton({
            if (enabled && remove === row) {
                remove = null
                disconnect(row)
            }
        }) { Text(s.commonConfirm) } })
}

@Composable
private fun ProviderChoice(
    row: AgentProvider, type: String, enabled: Boolean, connect: (AgentProvider, String) -> Unit,
) {
    val allowed = row.supports(type)
    DshSettingsRow(row.name, Modifier.testTag("agent-provider-$type-${row.id}"), enabled = enabled,
        value = "✓".takeIf { !allowed }, onClick = if (allowed) ({ connect(row, type) }) else null)
}
