package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSwitchRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsValueRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshSwitch
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentBackendDsh
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentBackendDshSubtitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentBackendMore
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentsNote
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentBackendDetectFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentBackendDetecting
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentBackendInstallComponent
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentBackendNeedsLogin
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentBackendNotInstalled
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentBackendReady
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentBackendRunning
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentBackendStale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentCliConfigured
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentCodexExtendedContextHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentCodexExtendedContextTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentDetectionTimeout
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLimitsFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLimitsIdle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLimitsIdleMinutes
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLimitsIdleNow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLimitsMax
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLimitsNote
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLimitsTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLiveEnd
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLiveEndAll
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLiveEndAllTitle
import io.github.kouzakiumi.dsh_pocket.chat.agentEndMessage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLiveEndFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLiveEndTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLiveIdle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLiveIdleFor
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLiveNote
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLiveTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLiveWaiting
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentMcpDisabled
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentCustomTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentCustomEntryHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentNotChecked
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentSettingsUnavailable
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentSignInAccount
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentSignInMissing
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentsTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonNewChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSaveFailedRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hostCardUnconfirmed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelsRunsOn
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsRefresh
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.CodexLaunchPatch
import io.github.kouzakiumi.dsh_pocket.core.protocol.CodexLaunchSettings
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSocketChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

object AgentSettingsTags {
    const val Unsupported = "agent-settings-unsupported"
    const val Loading = "agent-settings-loading"
    const val Retry = "agent-settings-retry"
    const val Refresh = "agent-settings-refresh"
    const val Notice = "agent-settings-notice"
    const val Idle = "agent-settings-idle"
    const val MaxLive = "agent-settings-max-live"
    const val CodexContext = "agent-settings-codex-context"
    const val EndAll = "agent-settings-end-all"
    const val EndConfirm = "agent-settings-end-confirm"

    fun backend(id: String): String = "agent-settings-backend:$id"
    fun end(key: String): String = "agent-settings-end:$key"
    fun choice(value: Int): String = "agent-settings-choice:$value"
}

/** One carrier's channel and controller. Closing releases the channel; the carrier stays open. */
private class AgentSettingsBinding(
    val carrier: DshCarrier,
    val lang: String,
    val availability: AgentAvailability?,
    parent: CoroutineScope,
) {
    private val channel = AgentSocketChannel(carrier)
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    val controller = AgentSettingsController(channel, lang, availability, scope)

    fun close() {
        scope.cancel()
        // Outlives the view model so the Host observers are released.
        CoroutineScope(Dispatchers.Default).launch { channel.close() }
    }
}

internal class AgentSettingsModel : ViewModel() {
    private var binding: AgentSettingsBinding? = null
    private var entered = false

    /** A replacement Host or a return from another page cannot inherit a one-shot selection. */
    fun firstEntry(controller: AgentSettingsController): Boolean {
        if (entered || !owns(controller)) return false
        entered = true
        return true
    }

    fun bind(carrier: DshCarrier, lang: String, availability: AgentAvailability?): AgentSettingsController {
        binding?.let {
            if (it.carrier === carrier && it.lang == lang && it.availability?.key == availability?.key) {
                return it.controller
            }
            it.close()
        }
        return AgentSettingsBinding(carrier, lang, availability, viewModelScope).also { binding = it }.controller
    }

    fun release() {
        binding?.close()
        binding = null
    }

    fun owns(controller: AgentSettingsController) = binding?.controller === controller

    override fun onCleared() = release()
}

/**
 * Agent settings of the Host behind [carrier]: installed agents and their state, running
 * sessions, idle and concurrency limits, and Codex extended context. Without [availability]
 * the per-Host enable switches are not shown. The caller keeps owning the carrier.
 */
@Composable
fun AgentSettings(
    carrier: DshCarrier,
    strings: L10n,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    availability: AgentAvailability? = null,
    customPage: (@Composable (AgentChannel, () -> Boolean, () -> Unit) -> Unit)? = null,
    onDetected: ((List<AgentBackendInfo>) -> Unit)? = null,
    current: () -> Boolean = { true },
    initialBackend: String? = null,
    initialChoose: Boolean = false,
    onLoginChoice: ((String) -> Unit)? = null,
    authentication: (@Composable (AgentAuthentication) -> Unit)? = null,
    onChannels: ((String) -> Unit)? = null,
    onUse: ((String) -> Unit)? = null,
    onLive: ((AgentLiveSession) -> Unit)? = null,
    onAllChannels: (() -> Unit)? = null,
    onProviders: (() -> Unit)? = null,
    hiveEntry: (@Composable () -> Unit)? = null,
    initialBackends: List<AgentBackendInfo>? = null,
) {
    val model: AgentSettingsModel = viewModel { AgentSettingsModel() }
    val lang = if (strings.locale.tag.startsWith("zh")) "zh" else "en"
    val controller = model.bind(carrier, lang, availability)
    val state by key(controller) { controller.state.collectAsState() }
    val active by rememberUpdatedState(current)
    val providers by rememberUpdatedState(onProviders)
    val requested by rememberUpdatedState(initialBackend?.takeIf { initialChoose && it.isNotBlank() })
    val select by rememberUpdatedState(onUse)
    val canOpenLogin by rememberUpdatedState(authentication != null)
    fun manageChannels(open: () -> Unit) {
        controller.channelVisit = agentChannelGrant(controller.channel)
        open()
    }
    LaunchedEffect(controller) {
        if (!initialBackends.isNullOrEmpty()) controller.seedBackends(initialBackends)
        val first = model.firstEntry(controller)
        val visit = controller.channelVisit
        controller.channelVisit = null
        if (controller.state.value.phase == AgentSettingsPhase.Loading) controller.select(initialBackend)
        if (controller.state.value.authentication != null) return@LaunchedEffect
        // The manager has already handed its verified directory back or scheduled
        // a single directory read. Re-probing every CLI here would disable unrelated rows.
        if (!first && visit != null && visit === agentChannelGrant(controller.channel) &&
            controller.state.value.let { it.phase == AgentSettingsPhase.Ready && it.loadError == null }
        ) return@LaunchedEffect
        val id = requested
        fun ownsChoice() = model.owns(controller) && active() && carrier.allowsEndpoint("agentBackends/call") &&
            requested == id && select != null
        if (!first || id == null || !ownsChoice()) {
            controller.load()
            return@LaunchedEffect
        }
        val item = controller.detectInitialChoice(id) ?: return@LaunchedEffect
        if (!ownsChoice()) return@LaunchedEffect
        if (item.signInMissing) {
            if (canOpenLogin) controller.authentication(AgentAuthPage.Choose, direct = true)
        } else select?.invoke(id)
    }
    LaunchedEffect(controller, state.detection) {
        val latest = controller.state.value
        if (latest.detection != 0 && latest.detection == state.detection && !latest.refreshing &&
            latest.loadError == null && latest.phase == AgentSettingsPhase.Ready) onDetected?.invoke(latest.backends)
    }
    val leave = {
        model.release()
        onBack()
    }
    BackHandler(onBack = leave)
    var custom by remember(controller) { mutableStateOf(false) }
    if (custom && customPage != null) {
        customPage(controller.channel, { custom && active() }) {
            custom = false
            controller.load(refresh = true)
        }
        return
    }
    if (state.detail != null) {
        AgentBackendSettings(controller, state, strings,
            current = { active() && model.owns(controller) && !custom && controller.state.value.detail == state.detail },
            canChoose = { carrier.allowsEndpoint("agentBackends/call") &&
                (state.authentication?.direct != true || requested == state.detail) },
            authentication = authentication,
            onChannels = onChannels?.let { open -> { id -> manageChannels { open(id) } } },
            onUse = onUse, onLoginChoice = onLoginChoice,
            onCustom = if (customPage == null) null else ({ custom = true }),
            back = { if (active() && !custom) {
                if (initialBackend != null) leave() else controller.select(null)
            } })
        return
    }
    fun listCurrent() = active() && model.owns(controller) && !custom && controller.state.value.detail == null &&
        controller.state.value.phase == AgentSettingsPhase.Ready
    // Keep a single subscription even if the channels row is outside the visible list.
    val directory = if (state.phase == AgentSettingsPhase.Ready && (onAllChannels != null || onChannels != null)) {
        rememberAgentChannels(controller.channel, state.detection)
    } else null
    AgentSettingsScreen(
        state,
        strings,
        AgentSettingsActions(
            onBack = leave,
            hiveEntry = hiveEntry,
            directory = directory,
            channels = if (onAllChannels == null || directory == null) null else ({
                AgentChannelEntry(directory, strings, { if (listCurrent()) manageChannels(onAllChannels) })
            }),
            onProviders = if (onProviders == null) null else ({ if (listCurrent()) providers?.invoke() }),
            onReload = { controller.load(refresh = false) },
            onRefresh = { controller.load(refresh = true) },
            onEnabled = controller::setEnabled,
            onRequestEnd = controller::requestEnd,
            onConfirmEnd = controller::confirmEnd,
            onCancelEnd = controller::cancelEnd,
            onIdleMinutes = controller::setIdleMinutes,
            onMaxLive = controller::setMaxLive,
            onCodexExtendedContext = controller::setCodexExtendedContext,
            onCodexLaunch = { shown, patch -> if (listCurrent()) controller.setCodexLaunch(shown, patch) },
            onDismissNotice = controller::dismissNotice,
            onCustom = if (customPage == null) null else ({ custom = true }),
            onDetails = { item ->
                if (active() && !custom && controller.state.value.owns(item, state.detection)) controller.select(item.id)
            },
            onLive = if (onLive == null) null else ({ row ->
                val latest = controller.state.value
                if (active() && !custom && latest.detail == null && !latest.refreshing && latest.loadError == null &&
                    latest.ending.isEmpty() && latest.live.singleOrNull { it.key == row.key } === row) onLive(row)
            }),
        ),
        modifier,
    )
}

internal class AgentSettingsActions(
    val onBack: () -> Unit,
    val onReload: () -> Unit,
    val onRefresh: () -> Unit,
    val onEnabled: (String, Boolean) -> Unit,
    val onRequestEnd: (List<AgentLiveSession>) -> Unit,
    val onConfirmEnd: () -> Unit,
    val onCancelEnd: () -> Unit,
    val onIdleMinutes: (Int) -> Unit,
    val onMaxLive: (Int) -> Unit,
    val onCodexExtendedContext: (Boolean) -> Unit,
    val onCodexLaunch: (CodexLaunchSettings, CodexLaunchPatch) -> Unit,
    val onDismissNotice: () -> Unit,
    val onCustom: (() -> Unit)? = null,
    val onDetails: ((AgentBackendInfo) -> Unit)? = null,
    val onLive: ((AgentLiveSession) -> Unit)? = null,
    val channels: (@Composable () -> Unit)? = null,
    val hiveEntry: (@Composable () -> Unit)? = null,
    val onProviders: (() -> Unit)? = null,
    val directory: AgentChannels? = null,
)

private enum class AgentPicker { Idle, MaxLive }

@Composable
internal fun AgentSettingsScreen(
    state: AgentSettingsState,
    strings: L10n,
    actions: AgentSettingsActions,
    modifier: Modifier = Modifier,
    now: Instant = Instant.now(),
) {
    var picker by remember { mutableStateOf<AgentPicker?>(null) }
    // Featured engines and anything present come first; other ACP agents follow.
    val visible = if (actions.onProviders == null) state.backends else state.backends.filterNot { it.id == "acp:dsh" }
    val (main, more) = visible.partition {
        !it.acp || it.installed || it.unchecked || it.detectionTimedOut || it.installVersion != null || it.id in alwaysListedAgents
    }

    DshSettingsScaffold(
        title = strings.agentsTitle,
        modifier = modifier,
        onNavigateBack = actions.onBack,
        backContentDescription = strings.commonBack,
        actions = {
            TextButton(
                onClick = actions.onRefresh,
                enabled = !state.refreshing && state.phase != AgentSettingsPhase.Unsupported,
                modifier = Modifier.testTag(AgentSettingsTags.Refresh),
            ) { Text(strings.pluginsRefresh) }
        },
    ) {
        when (state.phase) {
            AgentSettingsPhase.Unsupported -> item {
                Message(strings.agentSettingsUnavailable, Modifier.testTag(AgentSettingsTags.Unsupported))
            }
            AgentSettingsPhase.Loading -> item {
                Column(
                    Modifier.fillMaxWidth().padding(DshSpace.xl).testTag(AgentSettingsTags.Loading),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Message(strings.agentBackendDetecting)
                }
            }
            AgentSettingsPhase.Failed -> item {
                DshSettingsSection {
                    DshSettingsRow(
                        title = strings.agentBackendDetectFailed,
                        subtitle = state.loadError?.takeIf { it.isNotEmpty() },
                        value = strings.commonRetry,
                        onClick = actions.onReload,
                        modifier = Modifier.testTag(AgentSettingsTags.Retry),
                    )
                }
            }
            AgentSettingsPhase.Ready -> {
                state.notice?.let { notice ->
                    item(key = "notice") {
                        Message(
                            noticeText(strings, notice),
                            Modifier.testTag(AgentSettingsTags.Notice).clickable(onClick = actions.onDismissNotice),
                            MaterialTheme.colorScheme.error,
                        )
                    }
                }
                if (state.loadError != null) {
                    item(key = "stale") {
                        DshSettingsSection {
                            DshSettingsRow(
                                title = strings.agentBackendDetectFailed,
                                subtitle = state.loadError.takeIf { it.isNotEmpty() },
                                value = strings.commonRetry,
                                onClick = actions.onReload,
                                modifier = Modifier.testTag(AgentSettingsTags.Retry),
                            )
                        }
                    }
                }
                actions.hiveEntry?.let { entry -> item(key = "hive") { entry() } }
                if (state.live.isNotEmpty()) {
                    item(key = "live") {
                        DshSettingsSection(title = strings.agentLiveTitle, footer = strings.agentLiveNote) {
                            state.live.forEachIndexed { index, session ->
                                if (index > 0) DshSettingsDivider()
                                LiveRow(state, session, strings, actions, now)
                            }
                            if (state.live.size > 1) {
                                DshSettingsDivider()
                                DshSettingsRow(
                                    title = strings.agentLiveEndAll,
                                    enabled = state.ending.isEmpty(),
                                    onClick = { actions.onRequestEnd(state.live.toList()) },
                                    showChevron = false,
                                    modifier = Modifier.testTag(AgentSettingsTags.EndAll),
                                )
                            }
                        }
                    }
                }
                actions.channels?.let { entry -> item(key = "channels") { entry() } }
                if (main.isNotEmpty() || actions.onProviders != null) item(key = "backends") {
                    DshSettingsSection {
                        actions.onProviders?.let { providers ->
                            DshSettingsRow(strings.agentBackendDsh, Modifier.testTag("agents-dsh"),
                                subtitle = strings.agentBackendDshSubtitle, onClick = providers)
                        }
                        main.forEachIndexed { index, backend ->
                            if (index > 0 || actions.onProviders != null) DshSettingsDivider()
                            BackendRow(state, backend, strings, actions)
                        }
                    }
                }
                if (more.isNotEmpty() || actions.onCustom != null) item(key = "more") {
                    DshSettingsSection(title = strings.agentBackendMore, footer = strings.agentsNote) {
                        more.forEachIndexed { index, backend ->
                            if (index > 0) DshSettingsDivider()
                            BackendRow(state, backend, strings, actions)
                        }
                        actions.onCustom?.let { custom ->
                            if (more.isNotEmpty()) DshSettingsDivider()
                            DshSettingsRow(strings.agentCustomTitle, Modifier.testTag("agent-settings-custom"),
                                subtitle = strings.agentCustomEntryHint, enabled = state.loadError == null && !state.refreshing,
                                onClick = custom)
                        }
                    }
                }
                state.limits?.let { limits ->
                    val editable = state.saving == null
                    item(key = "limits") {
                        DshSettingsSection(title = strings.agentLimitsTitle, footer = strings.agentLimitsNote) {
                            DshSettingsValueRow(
                                title = strings.agentLimitsIdle,
                                value = idleLabel(strings, limits.idleMinutes),
                                enabled = editable,
                                onClick = { picker = AgentPicker.Idle },
                                modifier = Modifier.testTag(AgentSettingsTags.Idle),
                            )
                            DshSettingsDivider()
                            DshSettingsValueRow(
                                title = strings.agentLimitsMax,
                                value = limits.maxLive.toString(),
                                enabled = editable,
                                onClick = { picker = AgentPicker.MaxLive },
                                modifier = Modifier.testTag(AgentSettingsTags.MaxLive),
                            )
                        }
                    }
                    limits.codexLaunch?.let { launch ->
                        item(key = "codex-launch") {
                            CodexLaunchSection(strings, launch, editable && !state.refreshing && state.loadError == null,
                                actions.onCodexLaunch)
                        }
                    }
                    limits.codexExtendedContext?.let { extended ->
                        item(key = "codex-context") {
                            DshSettingsSection(footer = strings.agentCodexExtendedContextHint) {
                                DshSettingsSwitchRow(
                                    title = strings.agentCodexExtendedContextTitle,
                                    checked = extended,
                                    onCheckedChange = actions.onCodexExtendedContext,
                                    enabled = editable,
                                    modifier = Modifier.testTag(AgentSettingsTags.CodexContext),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val limits = state.limits
    if (limits != null) {
        when (picker) {
            AgentPicker.Idle -> ChoiceDialog(
                strings.agentLimitsIdle,
                AGENT_IDLE_CHOICES,
                limits.idleMinutes,
                { idleLabel(strings, it) },
                strings.commonCancel,
                onPick = { picker = null; actions.onIdleMinutes(it) },
                onDismiss = { picker = null },
            )
            AgentPicker.MaxLive -> ChoiceDialog(
                strings.agentLimitsMax,
                AGENT_MAX_LIVE_CHOICES,
                limits.maxLive,
                Int::toString,
                strings.commonCancel,
                onPick = { picker = null; actions.onMaxLive(it) },
                onDismiss = { picker = null },
            )
            null -> Unit
        }
    }

    state.confirmEnd?.let { targets ->
        DshConfirmDialog(
            title = if (targets.size == 1) strings.agentLiveEndTitle
            else strings.agentLiveEndAllTitle(targets.size.toLong()),
            message = agentEndMessage(strings, targets),
            confirmLabel = strings.agentLiveEnd,
            dismissLabel = strings.commonCancel,
            onConfirm = actions.onConfirmEnd,
            onDismiss = actions.onCancelEnd,
            destructive = true,
            confirmModifier = Modifier.testTag(AgentSettingsTags.EndConfirm),
        )
    }
}

@Composable
private fun Message(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Text(
        text,
        modifier = modifier.fillMaxWidth().padding(horizontal = DshSpace.xl, vertical = DshSpace.md),
        style = MaterialTheme.typography.bodyMedium,
        color = color,
    )
}

@Composable
private fun BackendRow(state: AgentSettingsState, backend: AgentBackendInfo, strings: L10n, actions: AgentSettingsActions) {
    val disabled = state.disabled?.contains(backend.id) == true
    val detail = agentBackendDetail(strings, backend, disabled, actions.directory?.statusFor(backend.id, strings))
    val tag = Modifier.testTag(AgentSettingsTags.backend(backend.id))
    if (actions.onDetails != null) {
        DshSettingsRow(backend.label, tag, subtitle = detail,
            enabled = !state.refreshing && state.loadError == null && state.toggling == null,
            onClick = { actions.onDetails.invoke(backend) },
            trailing = if (!state.canToggle(backend)) null else ({
                DshSwitch(!disabled, { actions.onEnabled(backend.id, it) },
                    modifier = Modifier.testTag("agent-settings-switch-" + backend.id),
                    enabled = state.toggling == null)
            }))
    } else if (state.canToggle(backend)) {
        DshSettingsSwitchRow(
            title = backend.label,
            subtitle = detail,
            checked = !disabled,
            onCheckedChange = { actions.onEnabled(backend.id, it) },
            enabled = state.toggling == null,
            modifier = tag,
        )
    } else {
        DshSettingsRow(title = backend.label, subtitle = detail, modifier = tag)
    }
}

@Composable
private fun LiveRow(
    state: AgentSettingsState,
    session: AgentLiveSession,
    strings: L10n,
    actions: AgentSettingsActions,
    now: Instant,
) {
    val label = state.backends.firstOrNull { it.id == session.backendId }?.label ?: session.backendId
    DshSettingsRow(
        title = session.title?.takeIf { it.isNotEmpty() } ?: strings.commonNewChat,
        subtitle = listOfNotNull(label, folderName(session.cwd), agentLiveStatus(strings, session, now))
            .joinToString(" · "),
        modifier = Modifier.testTag("agent-settings-live-" + session.key),
        onClick = if (actions.onLive == null || state.refreshing || state.loadError != null || state.ending.isNotEmpty())
            null else ({ actions.onLive.invoke(session) }),
        trailing = {
            TextButton(
                onClick = { actions.onRequestEnd(listOf(session)) },
                enabled = state.ending.isEmpty(),
                modifier = Modifier.testTag(AgentSettingsTags.end(session.key)),
            ) { Text(strings.agentLiveEnd) }
        },
    )
}

@Composable
private fun ChoiceDialog(
    title: String,
    choices: List<Int>,
    selected: Int,
    label: (Int) -> String,
    cancel: String,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (choice in choices) {
                    Row(
                        Modifier.fillMaxWidth()
                            .testTag(AgentSettingsTags.choice(choice))
                            .selectable(selected = choice == selected, role = Role.RadioButton) { onPick(choice) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choice == selected, onClick = null)
                        Text(label(choice), modifier = Modifier.padding(start = DshSpace.md))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(cancel) } },
    )
}

private fun idleLabel(strings: L10n, minutes: Int): String =
    if (minutes == 0) strings.agentLimitsIdleNow else strings.agentLimitsIdleMinutes(minutes.toLong())

internal fun noticeText(strings: L10n, notice: AgentNotice): String = when (notice) {
    is AgentNotice.LimitFailed ->
        if (notice.detail.isEmpty()) strings.commonSaveFailedRetry else strings.agentLimitsFailed(notice.detail)
    is AgentNotice.EndFailed -> strings.agentLiveEndFailed(notice.detail)
    AgentNotice.SaveFailed -> strings.commonSaveFailedRetry
    AgentNotice.Unconfirmed -> strings.hostCardUnconfirmed
}

/** Keep the live picker and its details consistent when more than one condition applies. */
internal fun agentBackendProblem(strings: L10n, backend: AgentBackendInfo, assigned: Boolean = false): String? = when {
    backend.unchecked -> strings.agentNotChecked
    backend.detectionTimedOut -> strings.agentDetectionTimeout
    !backend.installed -> strings.agentBackendNotInstalled
    backend.installVersion != null -> strings.agentBackendInstallComponent
    backend.stale -> strings.agentBackendStale
    !assigned && backend.signInMissing -> strings.agentBackendNeedsLogin
    else -> null
}

/** An earlier list probe may describe the key which the manager just deactivated.
 * Keep the original row for identity checks and use the independent sign-in probe for display and login. */
internal fun AgentBackendInfo.accountFor(channel: AgentChannelStatus?): AgentBackendInfo {
    if (channel == null) return this
    val target = channel.target?.takeIf { channel.check == ChannelCheck.Verified }
    val previousKey = activeChannel != null || apiKey != null
    val status = target?.oauth ?: oauth
    val account = when {
        status == "ok" -> "ok"
        previousKey || target?.oauth != null && id in setOf("claude", "codex") ->
            status ?: auth?.takeIf { it == "missing" } ?: "unknown"
        else -> auth
    }
    return copy(activeChannel = null, apiKey = null, oauth = status, auth = account,
        cliConfigured = target?.cliConfigured ?: (cliConfigured && target?.oauth == null && !previousKey))
}

/** The version, then what stands in the way or how a ready agent signs in. */
internal fun agentBackendDetail(
    strings: L10n, backend: AgentBackendInfo, disabled: Boolean, channel: AgentChannelStatus? = null,
): String {
    if (disabled && backend.installed) return strings.agentMcpDisabled
    val account = backend.accountFor(channel)
    val problem = agentBackendProblem(strings, account, channel?.assigned == true)
    if (!backend.installed) return problem ?: strings.agentBackendNotInstalled
    val about = problem ?: when {
        channel?.assigned != true -> agentSignIn(strings, account)
        channel.check != ChannelCheck.Verified || channel.assignedName == null -> channel.label
        else -> strings.modelChannelsRunsOn(channel.assignedName)
    }
    return listOfNotNull(backend.version, about).joinToString(" · ").ifEmpty { strings.agentBackendReady }
}

/** What new chats sign in with; null when detection cannot tell. */
internal fun agentSignIn(strings: L10n, backend: AgentBackendInfo): String? {
    backend.activeChannel?.let { return strings.modelChannelsRunsOn(it.text("name").orEmpty()) }
    if (backend.apiKey != null) {
        return listOfNotNull("API Key", (backend.apiKey as? JsonObject)?.text("name")).joinToString(" · ")
    }
    if (backend.localCliReady && backend.oauth != "ok" && backend.auth != "ok") return strings.agentCliConfigured
    // AGY and Kiro probes supersede generic ACP detection.
    val auth = if ((backend.id == "acp:agy" || backend.id == "acp:kiro") && backend.oauth != null) backend.oauth else backend.auth
    return when {
        backend.oauth == "ok" || auth == "ok" -> strings.agentSignInAccount
        auth == "missing" -> strings.agentSignInMissing
        else -> null
    }
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

internal fun agentLiveStatus(strings: L10n, session: AgentLiveSession, now: Instant): String = when (session.status) {
    "running" -> strings.agentBackendRunning
    "requires-action" -> strings.agentLiveWaiting
    else -> {
        val minutes = session.lastActive?.let { java.time.Duration.between(it, now).toMinutes() } ?: 0
        if (minutes >= 1) strings.agentLiveIdleFor(minutes) else strings.agentLiveIdle
    }
}

/** The last folder of a Host path, POSIX or Windows. */
internal fun folderName(path: String): String? =
    path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { null }
