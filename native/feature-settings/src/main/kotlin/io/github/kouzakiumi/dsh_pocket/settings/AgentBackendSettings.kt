package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.AgentChatDefaults
import io.github.kouzakiumi.dsh_pocket.chat.agentKnownModes
import io.github.kouzakiumi.dsh_pocket.chat.agyOrchestratorChoices
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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
    val defaultsStore = controller.defaultsStore
    val scope = rememberCoroutineScope()
    var defaults by remember(defaultsStore, id) { mutableStateOf(AgentChatDefaults()) }
    var defaultsPicker by remember(controller, id) { mutableStateOf<String?>(null) }
    var agyPicker by remember(controller, id) { mutableStateOf<String?>(null) }
    LaunchedEffect(defaultsStore, id, verified) {
        if (verified && defaultsStore != null && defaultsStore.supports(id)) {
            defaults = defaultsStore.load(id)
        }
    }
    LaunchedEffect(controller, id, verified) {
        if (verified && id == "acp:agy") controller.loadAgyConfig()
    }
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
    defaultsPicker?.let { kind ->
        val agyModels = if (id == "acp:agy") state.agyCatalog?.models.orEmpty().map { AgentOption(it.id, it.label) } else emptyList()
        val modelOptions = defaults.models.ifEmpty { agyModels }
        val modeOptions = defaults.modes.ifEmpty { agentKnownModes(id, s) }
        val effortOptions = if (id == "acp:agy") {
            val selectedModel = defaults.model
            state.agyCatalog?.models?.firstOrNull { it.id == selectedModel }?.efforts
                ?.map { AgentOption(it, it.replaceFirstChar { ch -> ch.titlecase() }) }
                .orEmpty().ifEmpty { defaults.efforts }
        } else defaults.efforts
        val (title, options, selected) = when (kind) {
            "model" -> Triple(s.agentControlModel, modelOptions, defaults.model)
            "effort" -> Triple(s.viewModelEffort, effortOptions, defaults.effort)
            else -> Triple(s.agentControlMode, modeOptions, defaults.mode)
        }
        OptionPickerSheet(
            title = title,
            defaultLabel = s.agentSettingsDefaultChoice(backend.label),
            options = options,
            selectedId = selected,
            onPick = { picked ->
                defaultsPicker = null
                val store = defaultsStore ?: return@OptionPickerSheet
                scope.launch {
                    val ok = when (kind) {
                        "model" -> store.savePick(id, model = picked, current = active)
                        "effort" -> store.savePick(id, effort = picked, current = active)
                        else -> store.savePick(id, mode = picked, current = active)
                    }
                    if (ok && active()) defaults = store.load(id)
                }
            },
            onDismiss = { defaultsPicker = null },
        )
    }
    agyPicker?.let { role ->
        val currentValue = if (role == "planner") state.agySettings?.planner.orEmpty() else state.agySettings?.executor.orEmpty()
        val options = remember(state.agyCatalog, role, currentValue) {
            agyOrchestratorChoices(state.agyCatalog, role, currentValue)
        }
        OptionPickerSheet(
            title = if (role == "planner") s.agentAgyPlannerModel else s.agentAgyExecutorModel,
            defaultLabel = s.agentSettingsDefaultChoice(backend.label),
            options = options,
            selectedId = currentValue.takeIf { it.isNotBlank() },
            loading = state.agyCatalogLoading,
            loadFailed = state.agyCatalogFailed,
            refreshLabel = s.commonRetry,
            onRefresh = { controller.loadAgyConfig(reloadCatalog = true) },
            onPick = { picked ->
                agyPicker = null
                val next = picked.orEmpty()
                if (role == "planner") controller.saveAgySettings(planner = next)
                else controller.saveAgySettings(executor = next)
            },
            onDismiss = { agyPicker = null },
        )
    }
    val status = when {
        state.loadError != null -> s.agentBackendDetectFailed
        state.refreshing && state.phase != AgentSettingsPhase.Ready -> s.agentBackendDetecting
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
        if (state.refreshing) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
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
        if (verified && defaultsStore != null && defaultsStore.supports(id)) {
            val agyModels = if (id == "acp:agy") state.agyCatalog?.models.orEmpty().map { AgentOption(it.id, it.label) } else emptyList()
            val modelOptions = defaults.models.ifEmpty { agyModels }
            val modeOptions = defaults.modes.ifEmpty { agentKnownModes(id, s) }
            val effortOptions = if (id == "acp:agy") {
                val selectedModel = defaults.model
                state.agyCatalog?.models?.firstOrNull { it.id == selectedModel }?.efforts
                    ?.map { AgentOption(it, it.replaceFirstChar { ch -> ch.titlecase() }) }
                    .orEmpty().ifEmpty { defaults.efforts }
            } else defaults.efforts
            val showModel = modelOptions.isNotEmpty() || defaults.model != null
            val showEffort = effortOptions.isNotEmpty() || defaults.effort != null
            val showMode = modeOptions.isNotEmpty() || defaults.mode != null
            item {
                DshSettingsSection(
                    title = s.agentSettingsDefaults,
                    footer = if (showModel || showEffort || showMode) s.agentSettingsDefaultsHint(backend.label) else null,
                ) {
                    if (!showModel && !showEffort && !showMode) {
                        DshSettingsRow(s.agentSettingsDefaultsUnknown, subtitle = s.agentSettingsDefaultsLater)
                    } else {
                        var first = true
                        if (showModel) {
                            val label = modelOptions.firstOrNull { it.id == defaults.model }?.label ?: defaults.model ?: s.commonDefault
                            DshSettingsRow(s.agentControlModel, Modifier.testTag("agent-default-model"),
                                value = label, onClick = { defaultsPicker = "model" })
                            first = false
                        }
                        if (showEffort) {
                            if (!first) DshSettingsDivider()
                            val label = effortOptions.firstOrNull { it.id == defaults.effort }?.label ?: defaults.effort ?: s.commonDefault
                            DshSettingsRow(s.viewModelEffort, Modifier.testTag("agent-default-effort"),
                                value = label, onClick = { defaultsPicker = "effort" })
                            first = false
                        }
                        if (showMode) {
                            if (!first) DshSettingsDivider()
                            val label = modeOptions.firstOrNull { it.id == defaults.mode }?.label ?: defaults.mode ?: s.commonDefault
                            DshSettingsRow(s.agentControlMode, Modifier.testTag("agent-default-mode"),
                                value = label, onClick = { defaultsPicker = "mode" })
                        }
                    }
                }
            }
        }
        if (verified && id == "acp:agy" &&
            (state.agySettings != null || state.agySettingsLoading || state.agySettingsFailed)
        ) {
            val agy = state.agySettings
            val plannerValue = agy?.planner.orEmpty()
            val executorValue = agy?.executor.orEmpty()
            val plannerLabel = agyOrchestratorChoices(state.agyCatalog, "planner", plannerValue)
                .firstOrNull { it.id == plannerValue }?.label ?: plannerValue.ifBlank { s.commonDefault }
            val executorLabel = agyOrchestratorChoices(state.agyCatalog, "executor", executorValue)
                .firstOrNull { it.id == executorValue }?.label ?: executorValue.ifBlank { s.commonDefault }
            item {
                DshSettingsSection(title = s.agentAgyOrchestratorGroup, footer = s.agentAgyOrchestratorHint) {
                    if (state.agySettingsLoading && agy == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    if (state.agySettingsFailed && agy == null) {
                        DshSettingsRow(s.agentAgySettingsLoadFailed, value = s.commonRetry,
                            onClick = { controller.loadAgyConfig(reloadCatalog = true) })
                    } else {
                        DshSettingsRow(s.agentAgyPlannerModel, Modifier.testTag("agy-orchestrator-planner"),
                            value = plannerLabel, enabled = !state.agySettingsSaving,
                            onClick = { agyPicker = "planner" })
                        DshSettingsDivider()
                        DshSettingsRow(s.agentAgyExecutorModel, Modifier.testTag("agy-orchestrator-executor"),
                            value = executorLabel, enabled = !state.agySettingsSaving,
                            onClick = { agyPicker = "executor" })
                        DshSettingsDivider()
                        DshSettingsSwitchRow(s.agentAgyUseG1Credits, agy?.useG1Credits == true, { enabled ->
                            controller.saveAgySettings(useG1Credits = enabled)
                        }, Modifier.testTag("agy-use-g1-credits"), subtitle = s.agentAgyUseG1CreditsHint,
                            enabled = !state.agySettingsSaving)
                    }
                }
            }
        }
        if (verified && id == "codex") state.limits?.codexLaunch?.let { launch ->
            item(key = "codex-launch") {
                CodexLaunchSection(s, launch, idle) { shown, patch ->
                    if (owns()) controller.setCodexLaunch(shown, patch)
                }
            }
        }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OptionPickerSheet(
    title: String,
    defaultLabel: String,
    options: List<AgentOption>,
    selectedId: String?,
    loading: Boolean = false,
    loadFailed: Boolean = false,
    refreshLabel: String? = null,
    onRefresh: (() -> Unit)? = null,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    DshBottomSheet(onDismissRequest = onDismiss, title = title) {
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (loadFailed && refreshLabel != null && onRefresh != null) {
            TextButton(onRefresh, Modifier.padding(horizontal = 16.dp)) { Text(refreshLabel) }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
            item(key = "__default__") {
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { onPick(null) }
                        .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selectedId == null, onClick = null)
                    Text(defaultLabel, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
            items(options, key = { it.id }) { option ->
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { onPick(option.id) }
                        .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selectedId == option.id, onClick = null)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(option.label, style = MaterialTheme.typography.bodyLarge)
                        option.description?.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.textTertiary)
                        }
                    }
                }
            }
        }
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
