package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import kotlinx.coroutines.CancellationException

/** The surrounding route supplies its existing login and key screens. No credentials pass through settings. */
class AgentAuthentication internal constructor(
    val channel: AgentChannel,
    val backend: AgentBackendInfo,
    val keys: Boolean,
    val current: () -> Boolean,
    val back: () -> Unit,
)

// Like agent_setup.dart, only the exact local preset id can offer a command. Host hints are prose.
internal fun manualAgentInstall(id: String): String? = when (id) {
    "acp:opencode" -> "npm i -g opencode-ai"
    "acp:qwen" -> "npm i -g @qwen-code/qwen-code"
    "acp:kiro" -> "curl -fsSL https://cli.kiro.dev/install | bash"
    "acp:perch" -> "npm i -g perchai-cli"
    "acp:devin" -> "curl -fsSL https://cli.devin.ai/install.sh | bash"
    else -> null
}

private enum class AuthPage { Login, Keys }

@Composable
internal fun AgentBackendSettings(
    controller: AgentSettingsController,
    state: AgentSettingsState,
    s: L10n,
    current: () -> Boolean,
    authentication: (@Composable (AgentAuthentication) -> Unit)?,
    onChannels: ((String) -> Unit)?,
    onUse: ((String) -> Unit)?,
    onCustom: (() -> Unit)?,
    back: () -> Unit,
) {
    val id = state.detail ?: return
    val backend = state.backends.singleOrNull { it.id == id }
    BackHandler(onBack = back)
    fun refresh() {
        if (current() && !controller.state.value.refreshing && controller.state.value.maintenance == null) {
            controller.load(refresh = true)
        }
    }
    if (backend == null) {
        DshSettingsScaffold(s.agentSettingsTitle, onNavigateBack = back, backContentDescription = s.commonBack) {
            item { DshSettingsSection {
                DshSettingsRow(when {
                    state.refreshing || state.phase == AgentSettingsPhase.Loading -> s.agentBackendDetecting
                    state.phase == AgentSettingsPhase.Unsupported -> s.agentSettingsUnavailable
                    state.loadError != null -> s.agentBackendDetectFailed
                    else -> s.agentSettingsGone
                })
                if (!state.refreshing) DshSettingsRow(s.commonRetry, onClick = ::refresh)
            } }
        }
        return
    }
    val verified = backend.installed && !backend.unchecked
    val disabled = state.disabled?.contains(id) == true
    val idle = !state.refreshing && state.loadError == null && state.maintenance == null &&
        state.saving == null && state.toggling == null
    var auth by remember(controller, id, state.detection) { mutableStateOf<AuthPage?>(null) }
    val active by rememberUpdatedState(current)
    fun owns() = active() && controller.state.value.let {
        it.owns(backend, state.detection) && it.detail == id && it.maintenance == null &&
            it.saving == null && it.toggling == null && it.disabled == state.disabled
    }
    val page = auth
    if (page != null && authentication != null && verified) {
        authentication(AgentAuthentication(controller.channel, backend, page == AuthPage.Keys,
            current = { auth == page && owns() },
            back = { if (auth == page && active()) { auth = null; refresh() } }))
        return
    }
    var routes by remember(controller, id, state.detection) { mutableStateOf<ChannelDirectory?>(null) }
    var checkingRoutes by remember(controller, id, state.detection) { mutableStateOf(verified && onChannels != null) }
    LaunchedEffect(controller, id, state.detection, idle) {
        if (checkingRoutes && idle && owns()) {
            routes = try {
                ModelRoutes(controller.channel).load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            checkingRoutes = false
        }
    }
    var remove by remember(controller, id, state.detection) { mutableStateOf(false) }
    var manual by remember(controller, id, state.detection) { mutableStateOf(false) }
    val command = manualAgentInstall(id)
    fun maintain(action: AgentMaintenance, confirmed: Boolean = false) {
        if (owns() && auth == null) controller.maintain(backend, state.detection, action, confirmed) {
            active() && auth == null
        }
    }
    if (remove && idle && backend.canUninstall) {
        AlertDialog(onDismissRequest = { remove = false },
            title = { Text(s.agentUninstallTitle) }, text = { Text(s.agentUninstallBody) },
            confirmButton = { TextButton({
                if (remove) {
                    remove = false
                    maintain(AgentMaintenance.Uninstall, confirmed = true)
                }
            }, Modifier.testTag("agent-uninstall-confirm")) { Text(s.commonConfirm) } },
            dismissButton = { TextButton({ remove = false }, Modifier.testTag("agent-uninstall-cancel")) {
                Text(s.commonCancel)
            } })
    }
    if (manual && command != null && idle) ManualInstallSheet(s, command, { active() && owns() && manual }) { manual = false }
    val status = when {
        state.loadError != null -> s.agentBackendDetectFailed
        state.refreshing -> s.agentBackendDetecting
        state.maintenance == AgentMaintenance.Uninstall -> s.commonInProgress
        state.maintenance == AgentMaintenance.Update -> s.agentSettingsUpdating
        state.maintenance != null -> s.agentBackendInstalling
        else -> agentBackendDetail(s, backend, disabled)
    }
    val result = when (state.outcome) {
        AgentMaintenanceResult.Installed -> s.agentBackendInstalled(backend.label)
        AgentMaintenanceResult.Uninstalled -> s.agentUninstallDone
        AgentMaintenanceResult.UninstallFailed -> s.agentUninstallFailed
        AgentMaintenanceResult.InstallFailed -> s.agentBackendInstallFailed(s.commonFailedTryAgain)
        AgentMaintenanceResult.InUse -> s.agentUninstallBusy
        AgentMaintenanceResult.Unmanaged -> s.agentUninstallUnmanaged
        null -> null
    }
    DshSettingsScaffold(backend.label, Modifier.testTag("agent-backend-detail"),
        onNavigateBack = back, backContentDescription = s.commonBack) {
        item { DshSettingsSection {
            DshSettingsRow(status, subtitle = if (backend.acp) s.agentBackendAcp else null)
            if (result != null) DshSettingsRow(result, Modifier.testTag("agent-maintenance-result"))
            state.notice?.let { DshSettingsRow(noticeText(s, it), onClick = controller::dismissNotice) }
            if (verified && onUse != null) {
                DshSettingsDivider()
                DshSettingsRow(s.agentsUse, Modifier.testTag("agent-settings-use"),
                    enabled = idle && !disabled && (!backend.signInMissing || authentication != null),
                    onClick = {
                        if (owns() && !disabled) {
                            if (backend.signInMissing) auth = AuthPage.Login else onUse(id)
                        }
                    })
            }
        } }
        if (state.canToggle(backend)) item { DshSettingsSection {
            DshSettingsSwitchRow(s.engineFieldEnabled, !disabled, {
                if (owns()) controller.setEnabled(id, it)
            }, Modifier.testTag("agent-settings-enabled"), enabled = idle)
        } }
        item { DshSettingsSection {
            DshSettingsRow(if (state.loadError != null) s.commonRetry else s.agentCheckAgain,
                Modifier.testTag("agent-settings-detect"), enabled = !state.refreshing && state.maintenance == null &&
                    state.saving == null && state.toggling == null, onClick = ::refresh)
        } }
        if (backend.supports(AgentMaintenance.Repair)) item { DshSettingsSection {
            DshSettingsRow(s.agentRepairInstall, Modifier.testTag("agent-settings-repair"),
                subtitle = s.agentRepairPiHint, enabled = idle, onClick = { maintain(AgentMaintenance.Repair) })
        } }
        if (backend.canUninstall) item { DshSettingsSection {
            DshSettingsRow(s.agentUninstallTitle, Modifier.testTag("agent-settings-uninstall"), danger = true,
                enabled = idle, onClick = { if (owns()) remove = true })
        } } else if (backend.installed && id in updateableAgents) item {
            DshSettingsSection { DshSettingsRow(s.agentUninstallUnmanaged) }
        }
        if (!backend.unchecked && !backend.installed) item {
            DshSettingsSection(footer = if (backend.detectionTimedOut) null else s.agentsAfterInstall) {
                when {
                    backend.supports(AgentMaintenance.Install) -> DshSettingsRow(s.agentSettingsInstall,
                        Modifier.testTag("agent-settings-install"), subtitle = s.agentsInstallHint(backend.label),
                        enabled = idle, onClick = { maintain(AgentMaintenance.Install) })
                    backend.detectionTimedOut -> DshSettingsRow(s.agentDetectionTimeoutHint)
                    backend.installVersion == null -> DshSettingsRow(s.agentBackendHowToInstall(backend.label),
                        subtitle = backend.hint?.takeIf { command == null && it.isNotBlank() })
                }
                if (command != null && (backend.detectionTimedOut || backend.installVersion == null)) {
                    DshSettingsRow(s.agentManualSetup, Modifier.testTag("agent-manual-setup"),
                        subtitle = if (backend.detectionTimedOut) s.agentManualSetupHint else command, enabled = idle,
                        onClick = { if (owns()) manual = true })
                }
            }
        }
        if (verified && authentication != null) item { DshSettingsSection(title = s.agentSettingsSignInGroup) {
            DshSettingsRow(s.agentSettingsSignIn, Modifier.testTag("agent-settings-sign-in"),
                subtitle = agentSignIn(s, backend) ?: s.agentSignInUnknown,
                enabled = idle, onClick = { if (owns()) auth = AuthPage.Login })
            val directory = routes
            val target = directory?.targets?.get(id)
            if (directory != null && target != null && onChannels != null) {
                DshSettingsDivider()
                DshSettingsRow(s.agentSettingsChannels, Modifier.testTag("agent-settings-channels"),
                    subtitle = directory.rows.filter { target.uses(id, it) }.joinToString("、") { it.name }.ifBlank { null },
                    enabled = idle, onClick = { if (owns()) onChannels(id) })
            } else if (!checkingRoutes && id in updateableAgents) {
                DshSettingsDivider()
                DshSettingsRow(if (id == "acp:pi") s.agentProvidersCustom else s.agentSettingsApi,
                    Modifier.testTag("agent-settings-keys"), enabled = idle, onClick = { if (owns()) auth = AuthPage.Keys })
            }
        } }
        if (verified && id == "codex") state.limits?.codexExtendedContext?.let { extended ->
            item { DshSettingsSection(footer = s.agentCodexExtendedContextHint) {
                DshSettingsSwitchRow(s.agentCodexExtendedContextTitle, extended, {
                    if (owns()) controller.setCodexExtendedContext(it)
                }, Modifier.testTag("codex-extended-context"), enabled = idle)
            } }
        }
        if (verified) item { DshSettingsSection {
            DshSettingsRow(s.commonVersion, value = backend.version ?: "—")
            if (backend.supports(AgentMaintenance.Update)) {
                DshSettingsDivider()
                DshSettingsRow(s.agentSettingsUpdate, Modifier.testTag("agent-settings-update"),
                    subtitle = s.agentSettingsUpdateHint, enabled = idle, onClick = { maintain(AgentMaintenance.Update) })
            }
        } }
        if (id.startsWith("acp:custom-") && onCustom != null) item { DshSettingsSection {
            DshSettingsRow(s.agentCustomTitle, Modifier.testTag("agent-settings-custom"), subtitle = s.agentCustomEntryHint,
                enabled = idle, onClick = { if (owns()) onCustom() })
        } }
    }
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManualInstallSheet(s: L10n, command: String, current: () -> Boolean, dismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    DshBottomSheet(onDismissRequest = dismiss, title = s.agentManualSetup) {
        Text(s.agentManualSetupHint, Modifier.padding(horizontal = 16.dp))
        Text(command, Modifier.padding(16.dp))
        TextButton({
            if (current()) clipboard.setText(AnnotatedString(command))
        }, Modifier.padding(horizontal = 16.dp)) { Text(s.commonCopy) }
    }
}
