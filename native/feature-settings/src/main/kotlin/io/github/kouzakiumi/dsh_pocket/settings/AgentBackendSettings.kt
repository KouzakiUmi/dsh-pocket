package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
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
import io.github.kouzakiumi.dsh_pocket.chat.AgentModelRoute
import io.github.kouzakiumi.dsh_pocket.chat.agentKnownModes
import io.github.kouzakiumi.dsh_pocket.chat.agyOrchestratorChoices
import io.github.kouzakiumi.dsh_pocket.chat.modelRoute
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
    val piTransport = backend.piTransport?.let { listed ->
        state.limits?.takeIf { it.piTransportReported }?.piTransport ?: listed
    } ?: "acp"
    fun transportLabel(value: String) = if (value == "rpc") s.agentBackendPiTransportRpc else s.agentBackendPiTransportAcp
    val disabled = state.disabled?.contains(id) == true
    val grant = agentChannelGrant(controller.channel)
    fun ownsGrant() = grant != null && grant === agentChannelGrant(controller.channel)
    val idle = grant != null && !state.refreshing && state.loadError == null && state.maintenance == null &&
        state.saving == null && state.toggling == null
    val active by rememberUpdatedState(current)
    fun owns() = active() && ownsGrant() && controller.state.value.let {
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
                            val result = loadAgentChannels(controller.channel, force = true, current = ::currentVisit)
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
            } else authentication(AgentAuthentication(controller.channel,
                if (onChannels == null) backend else backend.accountFor(displayedAgentChannels(controller.channel).statusFor(id, s)),
                visit.page == AgentAuthPage.Keys,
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
    val signIn = backend.accountFor(channel)
    val prompt = signIn.offerSignIn && channel?.assigned != true
    val assigned = channel?.assigned == true && channel.check == ChannelCheck.Verified
    val pairingSignInMissing = if (id == "acp:agy") signIn.signInMissing && !assigned else backend.signInMissing
    var confirmation by remember(controller, id, state.detection) { mutableStateOf<AgentMaintenance?>(null) }
    var manual by remember(controller, id, state.detection) { mutableStateOf(false) }
    val defaultsStore = controller.defaultsStore
    val scope = rememberCoroutineScope()
    fun detailCurrent() = scope.isActive && active() && controller.state.value.detail == id
    DisposableEffect(controller, id) {
        onDispose { if (id == "acp:agy") controller.leaveAgyDetail() }
    }
    val route = channel?.route ?: backend.modelRoute()
    val latestRoute by rememberUpdatedState(route)
    val verifiedRoute = route != AgentModelRoute.Unknown && (channel == null || channel.check == ChannelCheck.Verified)
    fun ownsRoute(): Boolean {
        if (!verifiedRoute || route != latestRoute || !ownsGrant()) return false
        if (onChannels == null || id in setOf("dsh", "acp:dsh", "acp:gemini")) return true
        return when (val currentDirectory = peekAgentChannels(controller.channel)) {
            AgentChannels.Unsupported -> channel == null
            is AgentChannels.Ready -> if (channel == null) id !in currentDirectory.data.targets
                else currentDirectory.data.modelRoute(id) == route
            else -> false
        }
    }
    var defaults by remember(controller, grant, id, route) {
        val previous = grant?.preview?.takeIf { it.matches(controller, id) }
        mutableStateOf(if (previous != null && previous.route == route) previous.value else
            AgentChatDefaults(mode = previous?.value?.mode, modes = previous?.value?.modes.orEmpty(), busySend = previous?.value?.busySend))
    }
    var defaultsPicker by remember(controller, id, grant, state.detection) { mutableStateOf<String?>(null) }
    var defaultsSaving by remember(controller, id, grant, state.detection) { mutableStateOf(false) }
    var defaultsFailed by remember(controller, id, grant, state.detection) { mutableStateOf(false) }
    var defaultsRevision by remember(controller, id, grant) { mutableIntStateOf(0) }
    var agyPicker by remember(controller, id, state.detection) { mutableStateOf<String?>(null) }
    fun displayDefaults(read: AgentChatDefaults) {
        if (!ownsGrant() || route != latestRoute) return
        defaults = if (read.unreadable) defaults.copy(unreadable = true) else read
        grant?.preview = DefaultsPreview(controller, id, route, defaults)
    }
    LaunchedEffect(defaultsStore, id, verified, grant, route, state.detection, defaultsRevision) {
        if (verified && ownsGrant() && defaultsStore != null && defaultsStore.supports(id)) {
            val revision = defaultsRevision
            val read = defaultsStore.load(id, route)
            ensureActive()
            if (detailCurrent() && revision == defaultsRevision && !defaultsSaving) displayDefaults(read)
        }
    }
    LaunchedEffect(route, verifiedRoute) {
        if (!verifiedRoute && defaultsPicker in setOf("model", "effort", "pair")) defaultsPicker = null
    }
    LaunchedEffect(controller, id, verified, state.detection, state.agySettingsSaving, pairingSignInMissing) {
        if (verified && id == "acp:agy" && !pairingSignInMissing && state.detection > 0 &&
            controller.needsAgyLoad(state.detection)
        ) {
            controller.loadAgyConfig(reloadCatalog = state.agyCatalogFailed, detection = state.detection,
                current = ::detailCurrent)
        }
    }
    val catalog = state.agyCatalog.takeIf { verifiedRoute && !state.agyCatalogFailed && !state.agyCatalogLoading }
    val modelOptions = remember(defaults, backend, route, pairingSignInMissing, catalog) {
        modelPreferences(backend, defaults, catalog,
            signInMissing = pairingSignInMissing, allowOrdinaryCatalogModels = route == AgentModelRoute.Official)
    }
    val pairOptions = modelOptions.filter { it.isPair(id) }
    val modeOptions = defaults.modes.ifEmpty { agentKnownModes(id, s) }
    val agyPair = id == "acp:agy" && (defaults.model?.contains("orchestrator", true) == true ||
        pairOptions.any { it.id == defaults.model })
    val effortOptions = when {
        agyPair -> emptyList()
        id == "acp:agy" && route == AgentModelRoute.Official -> state.agyCatalog?.models?.firstOrNull { it.id == defaults.model }?.efforts
            ?.map { AgentOption(it, it.replaceFirstChar { ch -> ch.titlecase() }) }
            .orEmpty().ifEmpty { defaults.efforts }
        else -> defaults.efforts
    }
    val command = manualAgentInstall(id)
    fun maintain(action: AgentMaintenance, confirmed: Boolean = false) {
        if (!scope.isActive || !owns() || controller.state.value.authentication != null) return
        controller.maintain(backend, state.detection, action, confirmed) {
            scope.isActive && active() && controller.state.value.authentication == null
        }
    }
    val pending = confirmation
    if (pending != null && idle && backend.supports(pending)) {
        val removing = pending == AgentMaintenance.Uninstall
        val tag = if (removing) "agent-uninstall" else "agent-verify-install"
        DshConfirmDialog(
            title = if (removing) s.agentUninstallTitle else s.agentVerifyInstallTitle,
            message = if (removing) s.agentUninstallBody else s.agentVerifyInstallBody,
            confirmLabel = s.commonConfirm,
            dismissLabel = s.commonCancel,
            destructive = removing,
            confirmModifier = Modifier.testTag("$tag-confirm"),
            dismissModifier = Modifier.testTag("$tag-cancel"),
            onConfirm = {
                if (confirmation == pending) {
                    confirmation = null
                    maintain(pending, confirmed = true)
                }
            },
            onDismiss = { confirmation = null },
        )
    }
    if (manual && command != null && idle) ManualInstallSheet(s, command, { active() && owns() && manual }) { manual = false }
    defaultsPicker?.let { kind ->
        val routeSpecific = kind == "model" || kind == "pair" || kind == "effort"
        fun ownsDefaults() = scope.isActive && owns() && (!routeSpecific || ownsRoute())
        val (title, options, selected) = when (kind) {
            "model" -> Triple(s.agentControlModel, modelOptions, defaults.model)
            "pair" -> Triple(if (id == "acp:agy") s.agentAgyOrchestratorGroup else "Devin Fusion", pairOptions, defaults.model)
            "effort" -> Triple(s.viewModelEffort, effortOptions, defaults.effort)
            "busySend" -> Triple(
                s.engineGeneralBusySend,
                listOf(
                    AgentOption("steer", s.engineGeneralSteerSend),
                    AgentOption("queue", s.engineGeneralQueueSend),
                ),
                defaults.busySend,
            )
            else -> Triple(s.agentControlMode, modeOptions, defaults.mode)
        }
        OptionPickerSheet(
            title = title,
            defaultLabel = if (kind == "busySend") s.commonDefault else s.agentSettingsDefaultChoice(backend.label),
            options = options,
            selectedId = selected,
            onPick = { picked ->
                defaultsPicker = null
                val store = defaultsStore ?: return@OptionPickerSheet
                if (defaultsSaving || !ownsDefaults() || (picked != null && options.none { it.id == picked })) return@OptionPickerSheet
                defaultsSaving = true
                defaultsFailed = false
                scope.launch {
                    try {
                        val ok = when (kind) {
                            "model", "pair" -> if (pairOptions.any { it.id == picked }) {
                                store.savePick(id, model = picked, effort = null, route = route, current = ::ownsDefaults)
                            } else store.savePick(id, model = picked, route = route, current = ::ownsDefaults)
                            "effort" -> store.savePick(id, effort = picked, route = route, current = ::ownsDefaults)
                            "busySend" -> store.savePick(id, busySend = picked, current = ::ownsDefaults)
                            else -> store.savePick(id, mode = picked, current = ::ownsDefaults)
                        }
                        val read = if (ok && ownsDefaults()) store.load(id, route) else null
                        if (read != null && ownsDefaults()) displayDefaults(read)
                        defaultsFailed = read == null || read.unreadable || when (kind) {
                            "model", "pair" -> read.model != picked
                            "effort" -> read.effort != picked
                            "busySend" -> read.busySend != picked
                            else -> read.mode != picked
                        }
                    } finally {
                        defaultsSaving = false
                        if (route != latestRoute) defaultsRevision++
                    }
                }
            },
            onDismiss = { defaultsPicker = null },
        )
    }
    agyPicker?.takeUnless { pairingSignInMissing }?.let { role ->
        val currentValue = if (role == "planner") state.agySettings?.planner.orEmpty() else state.agySettings?.executor.orEmpty()
        val options = remember(state.agyCatalog, role, currentValue) {
            agyOrchestratorChoices(state.agyCatalog, role, currentValue)
        }
        OptionPickerSheet(
            title = if (role == "planner") s.agentAgyPlannerModel else s.agentAgyExecutorModel,
            defaultLabel = s.agentSettingsDefaultChoice(backend.label),
            options = options,
            selectedId = agyRoleSelection(options, currentValue)?.id ?: currentValue.takeIf { it.isNotBlank() },
            loading = state.agyCatalogLoading,
            loadFailed = state.agyCatalogFailed,
            refreshLabel = s.commonRetry,
            onRefresh = { if (owns()) controller.loadAgyConfig(reloadCatalog = true, current = ::detailCurrent) },
            onPick = { picked ->
                agyPicker = null
                val latest = controller.state.value
                if (!owns() || latest.agySettings == null || latest.agyCatalogLoading || latest.agyCatalogFailed ||
                    state.agyCatalog !== latest.agyCatalog || !latest.agyCatalog.offersOrchestrator() ||
                    picked != null && options.none { it.id == picked }
                ) return@OptionPickerSheet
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
        state.maintenance == AgentMaintenance.Uninstall || state.maintenance == AgentMaintenance.VerifyInstall -> s.commonInProgress
        state.maintenance == AgentMaintenance.Update -> s.agentSettingsUpdating
        state.maintenance != null -> s.agentBackendInstalling
        else -> agentBackendDetail(s, backend, disabled, channel)
    }
    val result = when (state.outcome) {
        AgentMaintenanceResult.Installed -> s.agentBackendInstalled(backend.label)
        AgentMaintenanceResult.Uninstalled -> s.agentUninstallDone
        AgentMaintenanceResult.UninstallFailed -> s.agentUninstallFailed
        AgentMaintenanceResult.InstallFailed -> s.agentBackendInstallFailed(s.commonFailedTryAgain)
        AgentMaintenanceResult.InUse -> s.agentUninstallBusy
        AgentMaintenanceResult.Unmanaged -> s.agentUninstallUnmanaged
        AgentMaintenanceResult.Verified -> s.agentVerifyInstallDone
        AgentMaintenanceResult.VerifyFailed -> s.agentVerifyInstallFailed
        null -> null
    }
    DshSettingsScaffold(backend.label, Modifier.testTag("agent-backend-detail"),
        onNavigateBack = back, backContentDescription = s.commonBack) {
        if (state.refreshing) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        item { DshSettingsSection {
            DshSettingsRow(status, Modifier.testTag("agent-settings-status"), subtitle = when {
                verified && id == "acp:pi" -> transportLabel(piTransport)
                backend.acp -> s.agentBackendAcp
                else -> null
            })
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
                    enabled = idle && !disabled && (!signIn.signInMissing || assigned || authentication != null),
                    onClick = {
                        if (owns() && canChoose() && !disabled && controller.state.value.authentication == null) {
                            val latest = if (onChannels == null) null else displayedAgentChannels(controller.channel).statusFor(id, s)
                            val activeChannel = latest?.assigned == true && latest.check == ChannelCheck.Verified
                            if (!backend.accountFor(latest).signInMissing || activeChannel) onUse(id)
                            else if (authentication != null) controller.authentication(AgentAuthPage.Choose)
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
                enabled = idle, onClick = { if (owns()) confirmation = AgentMaintenance.Uninstall })
        } } else if (backend.supports(AgentMaintenance.VerifyInstall)) item { DshSettingsSection {
            DshSettingsRow(s.agentVerifyInstallTitle, Modifier.testTag("agent-settings-verify-install"),
                subtitle = s.agentVerifyInstallHint, enabled = idle,
                onClick = { if (owns()) confirmation = AgentMaintenance.VerifyInstall })
        } }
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
                subtitle = if (channel?.assigned == true) channel.label else agentSignIn(s, signIn) ?: s.agentSignInUnknown,
                enabled = idle, onClick = {
                    if (owns() && controller.state.value.authentication == null) controller.authentication(AgentAuthPage.Login)
                })
            if (onChannels != null && channel != null) {
                if (account) DshSettingsDivider()
                DshSettingsRow(s.agentSettingsChannels, Modifier.testTag("agent-settings-channels"),
                    subtitle = channel.label,
                    trailing = if (channel.check == ChannelCheck.Failed && grant != null) ({
                        TextButton(
                            modifier = Modifier.testTag("agent-settings-channels-retry"),
                            enabled = idle,
                            onClick = {
                                if (owns() && controller.state.value.authentication == null)
                                    invalidateAgentChannels(controller.channel)
                            },
                        ) { Text(s.commonRetry) }
                    }) else null,
                    enabled = idle, onClick = { if (owns() && controller.state.value.authentication == null) onChannels(id) })
            } else if (account && id in updateableAgents) {
                DshSettingsDivider()
                DshSettingsRow(if (id == "acp:pi") s.agentProvidersCustom else s.agentSettingsApi,
                    Modifier.testTag("agent-settings-keys"), enabled = idle, onClick = { if (owns()) controller.authentication(AgentAuthPage.Keys) })
            }
        } }
        if (verified && defaultsStore != null && defaultsStore.supports(id)) {
            val canPickModel = modelOptions.isNotEmpty() || defaults.model != null
            val showModel = canPickModel || route is AgentModelRoute.Channel
            val showEffort = !agyPair && (effortOptions.isNotEmpty() || defaults.effort != null)
            val showMode = modeOptions.isNotEmpty() || defaults.mode != null
            item {
                DshSettingsSection(
                    title = s.agentSettingsDefaults,
                    footer = if (showModel || showEffort || showMode) s.agentSettingsDefaultsHint(backend.label)
                        else s.engineGeneralBusySendHint,
                ) {
                    if (defaultsSaving) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (defaultsFailed || defaults.unreadable) DshSettingsRow(
                        s.commonSaveFailedRetry,
                        Modifier.testTag("agent-defaults-retry"),
                        value = s.commonRetry,
                        enabled = !defaultsSaving,
                        onClick = {
                            defaultsFailed = false
                            defaultsRevision++
                        },
                    )
                    var first = true
                    if (showModel) {
                        val label = modelOptions.firstOrNull { it.id == defaults.model }?.label ?: defaults.model ?: s.commonDefault
                        DshSettingsRow(s.agentControlModel, Modifier.testTag("agent-default-model"),
                            subtitle = if (!canPickModel) s.agentSettingsDefaultsLater else channel?.takeIf { it.assigned }?.label,
                            value = label, enabled = idle && !defaultsSaving && canPickModel && verifiedRoute && !defaults.unreadable,
                            onClick = { if (ownsRoute()) defaultsPicker = "model" })
                        first = false
                    }
                    if (showEffort) {
                        if (!first) DshSettingsDivider()
                        val label = effortOptions.firstOrNull { it.id == defaults.effort }?.label ?: defaults.effort ?: s.commonDefault
                        DshSettingsRow(s.viewModelEffort, Modifier.testTag("agent-default-effort"),
                            value = label, enabled = idle && !defaultsSaving && verifiedRoute && !defaults.unreadable,
                            onClick = { if (ownsRoute()) defaultsPicker = "effort" })
                        first = false
                    }
                    if (showMode) {
                        if (!first) DshSettingsDivider()
                        val label = modeOptions.firstOrNull { it.id == defaults.mode }?.label ?: defaults.mode ?: s.commonDefault
                        DshSettingsRow(s.agentControlMode, Modifier.testTag("agent-default-mode"),
                            value = label, enabled = idle && !defaultsSaving, onClick = { defaultsPicker = "mode" })
                        first = false
                    }
                    if (!first) DshSettingsDivider()
                    val busyLabel = when (defaults.busySend) {
                        "steer" -> s.engineGeneralSteerSend
                        "queue" -> s.engineGeneralQueueSend
                        else -> s.commonDefault
                    }
                    DshSettingsRow(
                        s.engineGeneralBusySend,
                        Modifier.testTag("agent-default-busy-send"),
                        subtitle = if (showModel || showEffort || showMode) s.engineGeneralBusySendHint else null,
                        value = busyLabel,
                        enabled = idle && !defaultsSaving,
                        onClick = { defaultsPicker = "busySend" },
                    )
                }
            }
        }
        if (verified && (id == "acp:agy" || id == "acp:devin")) item {
            AgentPairingSettings(
                s, backend, state, pairOptions, defaults.model,
                enabled = idle && !defaultsSaving,
                signInMissing = pairingSignInMissing,
                canSaveDefault = defaultsStore?.supports(id) == true && !defaults.unreadable && verifiedRoute,
                onDefault = { if (owns() && ownsRoute()) defaultsPicker = "pair" },
                onRole = { if (owns()) agyPicker = it },
                onCredits = { if (owns()) controller.saveAgySettings(useG1Credits = it) },
                onReload = { if (owns()) controller.loadAgyConfig(reloadCatalog = true, current = ::detailCurrent) },
            )
        }
        if (verified && id == "acp:pi") item {
            val enabled = idle && !disabled && backend.piTransport != null && state.limits?.piTransportReported == true
            var picking by remember(controller, state.detection, enabled, piTransport) { mutableStateOf(false) }
            DshSettingsSection {
                DshSettingsRow(s.agentBackendPiTransport, Modifier.testTag(AgentSettingsTags.PiTransport),
                    subtitle = s.agentBackendPiTransportNote, subtitleMaxLines = Int.MAX_VALUE,
                    value = transportLabel(piTransport), enabled = enabled,
                    onClick = { if (enabled && owns()) picking = true })
            }
            if (picking && enabled) {
                ChoiceDialog(s.agentBackendPiTransport, listOf("acp", "rpc"), piTransport, ::transportLabel,
                    AgentSettingsTags::piTransportChoice, s.commonCancel,
                    onPick = { value ->
                        picking = false
                        if (owns() && controller.state.value.limits === state.limits) controller.setPiTransport(value)
                    },
                    onDismiss = { picking = false })
            }
        }
        if (verified && id == "codex") state.limits?.codexLaunch?.let { launch ->
            item(key = "codex-launch") {
                CodexLaunchSection(s, launch, idle) { shown, patch ->
                    if (owns()) controller.setCodexLaunch(shown, patch)
                }
            }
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
                    Modifier.fillMaxWidth().selectable(selected = selectedId == null, role = Role.RadioButton) { onPick(null) }
                        .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selectedId == null, onClick = null)
                    Text(defaultLabel, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
            items(options.distinctBy { it.id }, key = { "option-${it.id}" }) { option ->
                Row(
                    Modifier.fillMaxWidth().selectable(selected = selectedId == option.id, role = Role.RadioButton) { onPick(option.id) }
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
