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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/** The surrounding route supplies its existing login and key screens. No credentials pass through settings. */
class AgentAuthentication internal constructor(
    val channel: AgentChannel,
    val backend: AgentBackendInfo,
    val keys: Boolean,
    val onChoose: (() -> Unit)?,
    val onChannels: (() -> Unit)?,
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

@Composable
internal fun AgentBackendSettings(
    controller: AgentSettingsController,
    state: AgentSettingsState,
    s: L10n,
    current: () -> Boolean,
    canChoose: () -> Boolean,
    authentication: (@Composable (AgentAuthentication) -> Unit)?,
    onChannels: ((String) -> Unit)?,
    onUse: ((String) -> Unit)?,
    onLoginChoice: ((String) -> Unit)?,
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
    val active by rememberUpdatedState(current)
    fun owns() = active() && controller.state.value.let {
        it.owns(backend, state.detection) && it.detail == id && it.maintenance == null &&
            it.saving == null && it.toggling == null && it.disabled == state.disabled
    }
    val visit = state.authentication
    if (visit != null && authentication != null && verified) {
        key(visit) {
            val scope = rememberCoroutineScope()
            val use by rememberUpdatedState(onLoginChoice ?: onUse)
            val allowed by rememberUpdatedState(canChoose)
            fun visible() = scope.isActive && controller.state.value.authentication === visit && active()
            fun currentVisit() = visible() && owns() && (visit.page != AgentAuthPage.Choose || allowed())
            fun choose() {
                val select = use ?: return
                if (visit.page != AgentAuthPage.Choose || disabled || !currentVisit()) return
                // Consume before navigating. A second tap or a late success belongs to the old visit.
                controller.authentication(null)
                select(id)
            }
            val choosing = visit.page == AgentAuthPage.Choose && onUse != null && !disabled
            fun leave() {
                if (!visible()) return
                controller.authentication(null)
                if (visit.direct) back() else refresh()
            }
            if (choosing && visit.awaitingChannel) {
                // A second login must not start while a returning channel assignment is still being read.
                val owner = LocalLifecycleOwner.current
                LaunchedEffect(visit, owner) {
                    owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        if (currentVisit()) {
                            val result = readAgentChannels(controller.channel)
                            ensureActive()
                            if (currentVisit()) {
                                val directory = (result as? AgentChannels.Ready)?.data
                                if (directory != null && directory.hasAgentRoute(id)) choose()
                                else controller.checkingChannel(visit, false)
                            }
                        }
                    }
                }
                BackHandler(onBack = ::leave)
                DshSettingsScaffold(s.agentLoginTitle(backend.label), onNavigateBack = ::leave,
                    backContentDescription = s.commonBack) {
                    item { DshSettingsRow(s.agentLoginChecking, trailing = { CircularProgressIndicator() }) }
                }
            } else authentication(AgentAuthentication(controller.channel, backend, visit.page == AgentAuthPage.Keys,
                onChoose = if (choosing) ::choose else null,
                onChannels = if (onChannels == null) null else ({
                    if (currentVisit()) {
                        if (choosing) controller.checkingChannel(visit, true)
                        onChannels(id)
                    }
                }),
                current = ::currentVisit, back = ::leave))
        }
        return
    }
    val channel = if (verified && onChannels != null) {
        rememberAgentChannelStatus(controller.channel, id, s, state.detection)
    } else null
    val account = authentication != null && backend.supportsAccountManagement
    val prompt = backend.offerSignIn && channel?.assigned != true
    var remove by remember(controller, id, state.detection) { mutableStateOf(false) }
    var manual by remember(controller, id, state.detection) { mutableStateOf(false) }
    val command = manualAgentInstall(id)
    fun maintain(action: AgentMaintenance, confirmed: Boolean = false) {
        if (owns() && controller.state.value.authentication == null) controller.maintain(backend, state.detection, action, confirmed) {
            active() && controller.state.value.authentication == null
        }
    }
    if (remove && idle && backend.canUninstall) {
        DshConfirmDialog(
            title = s.agentUninstallTitle,
            message = s.agentUninstallBody,
            confirmLabel = s.commonConfirm,
            dismissLabel = s.commonCancel,
            destructive = true,
            confirmModifier = Modifier.testTag("agent-uninstall-confirm"),
            dismissModifier = Modifier.testTag("agent-uninstall-cancel"),
            onConfirm = {
                if (remove) {
                    remove = false
                    maintain(AgentMaintenance.Uninstall, confirmed = true)
                }
            },
            onDismiss = { remove = false },
        )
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
            if (result != null) {
                DshSettingsDivider()
                DshSettingsRow(result, Modifier.testTag("agent-maintenance-result"))
            }
            state.notice?.let {
                DshSettingsDivider()
                DshSettingsRow(noticeText(s, it), onClick = controller::dismissNotice)
            }
            if (verified && onUse != null) {
                DshSettingsDivider()
                DshSettingsRow(s.agentsUse, Modifier.testTag("agent-settings-use"),
                    enabled = idle && !disabled && (!backend.signInMissing || authentication != null),
                    onClick = {
                        if (owns() && canChoose() && !disabled && controller.state.value.authentication == null) {
                            if (backend.signInMissing) controller.authentication(AgentAuthPage.Choose) else onUse(id)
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
        } } else if (backend.installed && (id in updateableAgents || !backend.installVersion.isNullOrBlank())) item {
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
                        subtitle = backend.hint?.takeIf { command == null && it.isNotBlank() }?.let { agentHostPrompt(it, s) })
                }
                if (command != null && (backend.detectionTimedOut || backend.installVersion == null)) {
                    DshSettingsRow(s.agentManualSetup, Modifier.testTag("agent-manual-setup"),
                        subtitle = if (backend.detectionTimedOut) s.agentManualSetupHint else command, enabled = idle,
                        onClick = { if (owns()) manual = true })
                }
            }
        }
        if (verified && (account || channel != null)) item { DshSettingsSection(title = s.agentSettingsSignInGroup) {
            if (account) DshSettingsRow(if (prompt) s.agentSettingsSignIn else s.agentControlAccount,
                Modifier.testTag(if (prompt) "agent-settings-sign-in" else "agent-settings-account"),
                subtitle = if (channel?.assigned == true) channel.label else agentSignIn(s, backend) ?: s.agentSignInUnknown,
                enabled = idle, onClick = {
                    if (owns() && controller.state.value.authentication == null) controller.authentication(AgentAuthPage.Login)
                })
            if (onChannels != null && channel != null) {
                if (account) DshSettingsDivider()
                DshSettingsRow(s.agentSettingsChannels, Modifier.testTag("agent-settings-channels"),
                    subtitle = channel.label,
                    enabled = idle, onClick = { if (owns() && controller.state.value.authentication == null) onChannels(id) })
            } else if (account && id in updateableAgents) {
                DshSettingsDivider()
                DshSettingsRow(if (id == "acp:pi") s.agentProvidersCustom else s.agentSettingsApi,
                    Modifier.testTag("agent-settings-keys"), enabled = idle, onClick = { if (owns()) controller.authentication(AgentAuthPage.Keys) })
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
