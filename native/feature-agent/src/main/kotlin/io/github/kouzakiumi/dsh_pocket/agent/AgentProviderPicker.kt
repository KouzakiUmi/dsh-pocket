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
        connected.forEachIndexed { index, row ->
            if (index > 0) DshSettingsDivider()
            val how = when {
                row.via == "oauth" -> s.agentProvidersViaAccount
                !row.source.isNullOrBlank() && row.source != "stored" -> s.agentProvidersFromHost(row.source)
                row.via == "api_key" -> s.agentAccountViaKey
                else -> s.agentProvidersViaHost
            }
            DshSettingsRow(row.name, Modifier.testTag("agent-connected-${row.id}"), subtitle = how, enabled = enabled,
                onClick = if (row.removable) ({ remove = row }) else null)
        }
    }
    if (accounts.isNotEmpty()) DshSettingsSection(title = s.agentProvidersAccounts, footer = s.agentProvidersPlan) {
        accounts.forEachIndexed { index, row ->
            if (index > 0) DshSettingsDivider()
            ProviderChoice(row, "oauth", enabled, connect)
        }
    }
    DshSettingsSection(title = s.agentProvidersKeys, footer = s.agentProvidersNote) {
        var hasRow = false
        common.forEach { row ->
            if (hasRow) DshSettingsDivider()
            ProviderChoice(row, "api_key", enabled, connect)
            hasRow = true
        }
        if (more.isNotEmpty()) {
            if (hasRow) DshSettingsDivider()
            DshSettingsRow(s.agentProvidersAll(more.size.toLong()), onClick = { all = !all })
            hasRow = true
            if (all) more.forEach { row ->
                DshSettingsDivider()
                ProviderChoice(row, "api_key", enabled, connect)
            }
        }
        if (hasRow) DshSettingsDivider()
        DshSettingsRow(s.agentProvidersCustom, subtitle = s.agentProvidersCustomHint, enabled = enabled, onClick = endpoints)
    }
    val row = remove
    if (row != null) DshConfirmDialog(
        title = s.agentProvidersDisconnectTitle(row.name),
        message = s.agentProvidersDisconnectBody,
        confirmLabel = s.commonConfirm,
        dismissLabel = s.commonCancel,
        destructive = true,
        onConfirm = {
            if (enabled && remove === row) {
                remove = null
                disconnect(row)
            }
        },
        onDismiss = { remove = null },
    )
}

@Composable
private fun ProviderChoice(
    row: AgentProvider, type: String, enabled: Boolean, connect: (AgentProvider, String) -> Unit,
) {
    val allowed = row.supports(type)
    DshSettingsRow(row.name, Modifier.testTag("agent-provider-$type-${row.id}"), enabled = enabled,
        value = "✓".takeIf { !allowed }, onClick = if (allowed) ({ connect(row, type) }) else null)
}
