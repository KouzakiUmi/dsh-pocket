package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** DSH 0.2 supplies the team as a bundle. 0.3 has a per-session switch on its projection. */
internal const val TEAM_PROFILE = "@deepseek-ai/dsh-experimental-agent-team-profile"

internal suspend fun PluginSettingsGateway.teamProfile(): PluginBundle? =
    if (capabilities().canListBundles) listBundles().singleOrNull { it.name == TEAM_PROFILE } else null

internal fun PluginSettingsGateway.canEnableTeam(row: PluginBundle, safeMode: Boolean) =
    !safeMode && !row.enabled && row.name == TEAM_PROFILE && row.readOnlyReason == null &&
        capabilities().canToggleBundles

internal suspend fun PluginSettingsGateway.enableTeam(
    row: PluginBundle, safeMode: Boolean, current: () -> Boolean,
): PluginOperationResult {
    check(current() && canEnableTeam(row, safeMode))
    check(teamProfile() == row && current() && canEnableTeam(row, safeMode))
    val result = setBundleEnabled(TEAM_PROFILE, true)
    check(result.succeeded && result.enabled != false && current())
    if (!result.needsRestart) check(teamProfile()?.enabled == true)
    return result
}

@Composable
fun TeamPlugin(
    carrier: DshCarrier, strings: L10n, local: Boolean, safeMode: Boolean, failed: Boolean,
    current: () -> Boolean, refresh: () -> Unit,
) = key(PresetOwnerKey(carrier), safeMode) {
    val scope = rememberCoroutineScope()
    val active by rememberUpdatedState(current)
    val gateway = remember { CarrierPluginSettingsGateway(carrier) { active() } }
    var loading by remember { mutableStateOf(true) }
    var enabling by remember { mutableStateOf(false) }
    var readFailed by remember { mutableStateOf(false) }
    var bundle by remember { mutableStateOf<PluginBundle?>(null) }
    var restart by remember { mutableStateOf(false) }
    var enableFailed by remember { mutableStateOf(false) }
    LaunchedEffect(gateway) {
        try {
            bundle = gateway.teamProfile()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            readFailed = true
        } finally {
            loading = false
        }
    }
    val row = bundle
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            loading -> CircularProgressIndicator()
            restart -> Text(
                if (local) strings.pluginsEnabledRestartLocal else strings.pluginsEnabledRestartRemote(strings.commonRemoteHost),
                textAlign = TextAlign.Center, modifier = Modifier.testTag("team-plugin-restart"),
            )
            readFailed || enableFailed || failed && (row == null || row.enabled) -> {
                Text(if (enableFailed) strings.pluginsEnableFailed else strings.botsTeamReadFailed, textAlign = TextAlign.Center)
                TextButton(refresh, Modifier.testTag("team-plugin-retry")) { Text(strings.commonRetry) }
            }
            row?.enabled == true -> {
                Text(strings.pluginsEnabled, style = MaterialTheme.typography.titleMedium)
                Text(strings.botsTeamCreateHint, textAlign = TextAlign.Center)
            }
            row == null -> Text(strings.botsNoTeamOnHost, textAlign = TextAlign.Center)
            else -> {
                Text(strings.botsTeamNotEnabled, style = MaterialTheme.typography.titleMedium)
                Text(strings.botsTeamDescription, textAlign = TextAlign.Center)
                if (gateway.canEnableTeam(row, safeMode)) Button(
                    onClick = {
                        if (active() && !enabling && !enableFailed && !restart && row === bundle) {
                            enabling = true
                            scope.launch {
                                try {
                                    val result = gateway.enableTeam(row, safeMode) { active() && row === bundle }
                                    if (active()) {
                                        restart = result.needsRestart
                                        if (!restart) {
                                            bundle = row.copy(enabled = true)
                                            refresh()
                                        }
                                    }
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: Exception) {
                                    if (active()) enableFailed = true
                                } finally {
                                    enabling = false
                                }
                            }
                        }
                    },
                    enabled = !enabling, modifier = Modifier.heightIn(min = 44.dp).testTag("team-plugin-enable"),
                ) { Text(if (enabling) strings.botsTeamEnabling else strings.botsTeamEnable) }
            }
        }
    }
}
