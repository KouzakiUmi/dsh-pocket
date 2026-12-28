package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.isActive
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAttachmentSheet
import io.github.kouzakiumi.dsh_pocket.chat.ChatChromeFrame
import io.github.kouzakiumi.dsh_pocket.chat.ChatPanelGesture
import io.github.kouzakiumi.dsh_pocket.chat.rememberChatPanelSlide
import io.github.kouzakiumi.dsh_pocket.chat.DetailPresentation
import io.github.kouzakiumi.dsh_pocket.chat.detailPresentation
import io.github.kouzakiumi.dsh_pocket.chat.panelWidth
import io.github.kouzakiumi.dsh_pocket.chat.chatBackdrop
import androidx.compose.runtime.CompositionLocalProvider
import io.github.kouzakiumi.dsh_pocket.chat.ChatSecondLook
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatSecondLook
import io.github.kouzakiumi.dsh_pocket.chat.SecondLookAgent
import io.github.kouzakiumi.dsh_pocket.chat.SecondLookSheet
import io.github.kouzakiumi.dsh_pocket.chat.secondLookAgents
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposer
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerActions
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerLabels
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerStatus
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.ChatRequestLogic
import io.github.kouzakiumi.dsh_pocket.chat.ChatJumpToBottom
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdownParser
import io.github.kouzakiumi.dsh_pocket.chat.ChatReaderSource
import io.github.kouzakiumi.dsh_pocket.chat.ChatReplyMenu
import io.github.kouzakiumi.dsh_pocket.chat.settledReply
import io.github.kouzakiumi.dsh_pocket.chat.ChatSendMenu
import io.github.kouzakiumi.dsh_pocket.chat.chatScrollEdges
import io.github.kouzakiumi.dsh_pocket.chat.ChatTimeline
import io.github.kouzakiumi.dsh_pocket.chat.TurnAction
import io.github.kouzakiumi.dsh_pocket.chat.ChatTopBar
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatPreferences
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatTurnLayout
import io.github.kouzakiumi.dsh_pocket.chat.buildChatTimelineLabels
import io.github.kouzakiumi.dsh_pocket.chat.rememberAgentTurnLayout
import io.github.kouzakiumi.dsh_pocket.chat.rememberChatImageInput
import io.github.kouzakiumi.dsh_pocket.chat.rememberChatTimelineState
import io.github.kouzakiumi.dsh_pocket.chat.shouldClearDraftAfterAccept
import io.github.kouzakiumi.dsh_pocket.chat.shouldClearQuoteAfterAccept
import io.github.kouzakiumi.dsh_pocket.chat.slashQuery
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.AskGuideLink
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.GuideTopic
import io.github.kouzakiumi.dsh_pocket.chat.withChatQuote
import io.github.kouzakiumi.dsh_pocket.chat.ChatFileDraft
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPermissionDecision
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentQuestionAnswer
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.PromptImage
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeProgressTodo

/** Switches of the open session's model, effort and permission mode. */
@Immutable
data class AgentControlActions(
    val onRefresh: () -> Unit = {},
    val onModel: (String) -> Unit = {},
    val onEffort: (String?) -> Unit = {},
    /** The flag says the person confirmed the risk of skipping permission prompts. */
    val onMode: (String, Boolean) -> Unit = { _, _ -> },
    /** Saves the current permission choice for future conversations only. */
    val onDefaultMode: (String, Boolean) -> Unit = { _, _ -> },
    /** Open using the current snapshot. Explicit refresh is a separate action. */
    val onOpen: () -> Unit = {},
)

class AgentChannelActions(
    val backend: String, val current: () -> Boolean, val switched: () -> Unit,
    val restart: (List<AgentLiveSession>, String) -> Unit, val login: (() -> Unit)?, val dismiss: () -> Unit,
)

typealias AgentChannelPicker = @Composable (AgentChannelActions) -> Unit

@Immutable
data class AgentScreenActions(
    /** No default: a route that forgets to wire it must not compile. */
    val controls: AgentControlActions,
    val activity: AgentActivityController,
    val onBack: () -> Unit = {},
    val onOpenDrawer: (() -> Unit)? = null,
    val onRefresh: () -> Unit = {},
    val onNew: (backendId: String) -> Unit = {},
    val onHistory: (backendId: String) -> Unit = {},
    val onCloseHistory: () -> Unit = {},
    val onResume: (AgentSessionSummary, String) -> Unit = { _, _ -> },
    val onAttach: (AgentLiveSession) -> Unit = {},
    val onLeaveChat: () -> Unit = {},
    val onReconnect: () -> Unit = {},
    val onSend: (String, List<PromptImage>) -> Unit = { _, _ -> },
    val onSendMode: ((AgentWorkId, Boolean, String, List<PromptImage>) -> Unit)? = null,
    val onStop: () -> Unit = {},
    val onRespond: (String, AgentPermissionDecision, String?) -> Unit = { _, _, _ -> },
    val onAnswer: (String, List<AgentQuestionAnswer>?) -> Unit = { _, _ -> },
    val onDismissNotice: () -> Unit = {},
    val loadImage: (suspend (ImageAttachment) -> ByteArray)? = null,
    val onComposerAnswer: ((AgentQuestionRequest, String, () -> Unit) -> Unit)? = null,
    val onHandoff: ((AgentChat, String, String) -> Boolean)? = null,
    val onReview: ((AgentChat, List<SecondLookAgent>, String) -> Unit)? = null,
    val onSendAttachments: ((AgentWorkId?, Boolean, String, List<PromptImage>, List<ChatFileDraft>) -> Unit)? = null,
    val ownsRequest: (AgentWorkId) -> Boolean = { true },
    val palette: AgentPalette? = null,
    val onInit: (AgentChat) -> Unit = {},
    val onGoal: ((AgentChat, AgentGoalAction, String?) -> Unit)? = null,
    val checklist: (@Composable (List<NativeProgressTodo>, Boolean) -> Unit)? = null,
    val onSignIn: ((AgentBackendInfo) -> Unit)? = null,
    val ownsComposer: (AgentChat) -> Boolean = { true },
    val channelPicker: AgentChannelPicker? = null,
    val onRestart: ((AgentChat, List<AgentLiveSession>, String) -> Unit)? = null,
    val keyPage: (@Composable (String, () -> Boolean, () -> Unit) -> Unit)? = null,
    val onInterrupt: ((AgentWorkId, String, List<PromptImage>, List<ChatFileDraft>) -> Unit)? = null,
    val busySteer: Boolean = false,
    val onAllowForSession: ((AgentChat, AgentPermissionRequest, Boolean) -> Unit)? = null,
    val onCustom: (() -> Unit)? = null,
    val onBackendSettings: ((AgentBackendInfo) -> Unit)? = null,
    val hive: (@Composable (String?) -> Unit)? = null,
    val hiveEntry: (@Composable () -> Unit)? = null,
    val onChannels: (() -> Unit)? = null,
    val channelEntry: (@Composable (() -> Unit) -> Unit)? = null,
    val onProviders: (() -> Unit)? = null,
    val onFilterHistory: ((AgentHistory, Boolean) -> Unit)? = null,
    val workspacePicker: AgentWorkspacePicker? = null,
    val onWorkspace: ((AgentChat, String?) -> Unit)? = null,
    val shareReply: AgentShareReply? = null,
    val replyReader: (@Composable (Any, () -> Boolean) -> AgentReplyReader)? = null,
    val ownsReply: (AgentChat, AssistantChatItem) -> Boolean = { _, _ -> false },
    val onPickEngine: (() -> Unit)? = null,
    val quickPanelEnabled: Boolean = true,
    val quickLinks: List<AgentQuickLink> = emptyList(),
    val hostLabel: String? = null,
)

object AgentTags {
    const val Back = "agent-back"
    const val Notice = "agent-notice"
    const val Requests = "agent-requests"
    const val Details = "agent-details"
    const val PickEngine = "agent-pick-engine"
    const val WelcomeSignIn = "agent-welcome-sign-in"
    const val Workspace = "agent-workspace"
    const val HistoryWorkspace = "agent-history-workspace"
    const val HistoryAll = "agent-history-all"
    fun backend(id: String) = "agent-backend-$id"
    fun newChat(id: String) = "agent-new-$id"
    fun history(id: String) = "agent-history-$id"
    fun live(key: String) = "agent-live-$key"
    fun saved(id: String) = "agent-saved-$id"
}

/** The stateless pages of [AgentRoute]. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AgentScreen(
    state: AgentUiState, strings: L10n, actions: AgentScreenActions, modifier: Modifier = Modifier,
    drafts: AgentDrafts? = null,
) {
    val chat = state.chat
    val history = state.history
    val backendName: (String) -> String = { id -> state.backends.firstOrNull { it.id == id }?.label ?: id }
    if (chat != null) {
        BoxWithConstraints(modifier.fillMaxSize()) {
            key(drafts, chat.draftKey) {
                ChatPage(chat, backendName(chat.backendId), state, strings, actions, drafts ?: remember { AgentDrafts() })
                if (history != null) DshBottomSheet(
                    title = strings.agentBackendHistoryTitle(backendName(history.backendId)),
                    closeContentDescription = strings.commonClose, onDismissRequest = actions.onCloseHistory,
                ) { HistoryPage(history, strings, actions) }
            }
        }
        return
    }
    Column(
        modifier
            .fillMaxSize()
            .chatBackdrop()
            .safeDrawingPadding(),
    ) {
        when {
            history != null -> Header(
                title = strings.agentBackendHistoryTitle(backendName(history.backendId)),
                back = strings.commonBack,
                onBack = actions.onCloseHistory,
            )
            else -> Header(
                title = strings.agentsTitle,
                back = strings.commonBack,
                onBack = actions.onBack,
                onOpenDrawer = actions.onOpenDrawer,
                drawerLabel = strings.chatChats,
                action = strings.pluginsRefresh to actions.onRefresh,
            )
        }
        NoticeBar(state.notice, strings, actions.onDismissNotice)
        if (history != null) HistoryPage(history, strings, actions) else ListPage(state, strings, actions)
    }
}

@Composable
private fun Header(
    title: String,
    back: String,
    onBack: () -> Unit,
    onOpenDrawer: (() -> Unit)? = null,
    drawerLabel: String = back,
    action: Pair<String, () -> Unit>? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onOpenDrawer != null) {
            IconButton(onClick = onOpenDrawer, modifier = Modifier.testTag("open-session-list")) {
                ChatGlyph(0xe003, drawerLabel)
            }
        } else {
            TextButton(onBack, Modifier.testTag(AgentTags.Back)) { Text(back) }
        }
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(
                title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (action != null) TextButton(action.second) { Text(action.first) }
    }
    HorizontalDivider()
}

/** Localize connection failures only. Tool output and messages may quote the same diagnostics. */
internal fun agentFailureText(message: String, strings: L10n): String = when (message) {
    "agent watch exceeded its buffered byte limit; attach again to reconcile" -> when (strings.locale) {
        L10nLocale.Zh -> "会话接收缓冲区已满，请重试。若每次打开都失败，请确认主机端已更新。"
        L10nLocale.En -> "The session buffer filled up. Retry the connection. If this keeps happening, check for a host update."
        L10nLocale.Ja -> "会話の受信バッファがいっぱいです。再接続してください。繰り返す場合はホストの更新を確認してください。"
        L10nLocale.Ko -> "대화 수신 버퍼가 가득 찼습니다. 다시 연결하세요. 계속되면 호스트 업데이트를 확인하세요."
        L10nLocale.Ru -> "Буфер сеанса заполнен. Повторите подключение. Если ошибка повторяется, проверьте обновления хоста."
        L10nLocale.Es -> "El búfer de la sesión está lleno. Vuelve a conectarte. Si el problema persiste, comprueba si hay actualizaciones del host."
    }
    "an agent history event exceeds 16 MiB", "agent history exceeds 64 MiB",
    "Agent history event exceeds 16 MiB", "Agent history exceeds 20,000 events or 64 MiB" -> when (strings.locale) {
        L10nLocale.Zh -> "历史过大，无法完整载入。单条上限为 16 MiB，整段上限为 64 MiB 或 2 万条。可新建会话继续。"
        L10nLocale.En -> "History is too large to load. The limits are 16 MiB per event and 64 MiB or 20,000 events in total. You can start a new chat."
        L10nLocale.Ja -> "履歴が大きすぎます。上限は 1 件 16 MiB、全体で 64 MiB または 2 万件です。新しい会話を開始できます。"
        L10nLocale.Ko -> "기록이 너무 큽니다. 한 건당 16 MiB, 전체 64 MiB 또는 2만 건까지 불러올 수 있습니다. 새 대화를 시작할 수 있습니다."
        L10nLocale.Ru -> "История слишком велика. Предел — 16 МиБ на событие, всего 64 МиБ или 20 000 событий. Можно начать новый чат."
        L10nLocale.Es -> "El historial es demasiado grande. El límite es de 16 MiB por evento y de 64 MiB o 20 000 eventos en total. Puedes iniciar otro chat."
    }
    else -> agentHostPrompt(message, strings).ifBlank { strings.chatReadFailed }
}

@Composable
private fun NoticeBar(notice: AgentNotice?, strings: L10n, onDismiss: () -> Unit, onRetry: (() -> Unit)? = null) {
    if (notice == null) return
    val text = when (notice) {
        is AgentNotice.Failed -> agentFailureText(notice.message, strings)
        AgentNotice.SubmitUnsure -> strings.agentSubmitUnsure
        AgentNotice.Busy -> strings.agentBackendBusy
        AgentNotice.ImagesTooLarge -> strings.agentImagesTooLarge
        AgentNotice.ImageReadFailed -> strings.chatReadImageFailed
        AgentNotice.UploadFailed -> strings.stateAttachmentUploadFailed
        AgentNotice.LoginFailed -> strings.agentLoginFailed
        is AgentNotice.ImagesUnsupported -> strings.agentImagesUnsupported(notice.backend)
        is AgentNotice.ImageLimit -> strings.chatAttachmentLimit(notice.count.toLong())
        AgentNotice.SessionChanged -> strings.chatCommandHistoryChanged
        is AgentNotice.ChannelRestarted -> strings.channelRestarted(notice.name)
        AgentNotice.ChannelRestartFailed -> strings.agentLiveEndFailed(strings.chatCommandHistoryChanged)
        AgentNotice.ModelRefused -> strings.stateChatModelSwitchFailed
        AgentNotice.ConfigReadFailed -> strings.featuresLoadFailed
        is AgentNotice.ConfigUnconfirmed -> when {
            notice.setting == AgentSetting.MODE -> strings.agentControlMode + " · " + strings.hostCardUnconfirmed
            notice.backendId == "acp:pi" -> strings.piConfigUnconfirmed
            notice.setting == AgentSetting.EFFORT -> strings.agentEffortUnconfirmed
            else -> strings.sessionModelMismatch
        }
        is AgentNotice.AlreadyAnswered ->
            if (notice.allowed) strings.agentAlreadyAllowed else strings.agentAlreadyRefused
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(start = 16.dp)
            .testTag(AgentTags.Notice),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
        if (onRetry != null) {
            TextButton(onRetry, Modifier.testTag(AgentActivityTags.Retry)) { Text(strings.commonRetry) }
        }
        TextButton(onDismiss) { Text(strings.commonClose) }
    }
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun ListPage(state: AgentUiState, strings: L10n, actions: AgentScreenActions) {
    LazyColumn(Modifier.fillMaxSize()) {
        actions.hiveEntry?.let { entry -> item(key = "hive-entry") { entry() } }
        if (state.loading) item { Loading() }
        if (state.listFailed) {
            item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(strings.featuresLoadFailed, Modifier.weight(1f))
                    TextButton(actions.onRefresh) { Text(strings.commonRetry) }
                }
            }
        }
        items(state.live, key = { "live:${it.key}" }) { session ->
            val status = when (session.status) {
                "running" -> strings.commonRunning
                "requires-action" -> strings.activityWaitingApproval
                else -> strings.agentLiveIdle
            }
            val backend = state.backends.firstOrNull { it.id == session.backendId }?.label ?: session.backendId
            SessionLine(
                title = session.title?.ifBlank { null } ?: strings.commonUntitledChat,
                detail = "$backend · $status",
                tag = AgentTags.live(session.key),
                onClick = { actions.onAttach(session) },
            )
        }
        actions.onChannels?.let { open ->
            item(key = "channels") {
                val entry = actions.channelEntry
                if (entry != null) entry(open)
                else DshSettingsRow(strings.modelChannelsTitle, Modifier.testTag("agents-channels"),
                    subtitle = strings.modelChannelsSubtitle, onClick = open)
            }
        }
        actions.onProviders?.let { open ->
            item(key = "dsh") {
                DshSettingsRow(strings.agentBackendDsh, Modifier.testTag("agents-dsh"),
                    subtitle = strings.agentBackendDshSubtitle, onClick = open)
            }
        }
        val backends = if (actions.onProviders == null) state.backends else state.backends.filterNot { it.id == "acp:dsh" }
        if (!state.loading && !state.listFailed && backends.isEmpty() && actions.onProviders == null) {
            item { Text(strings.hiveNoAgents, Modifier.padding(16.dp)) }
        }
        items(backends, key = { "backend:${it.id}" }) { backend -> BackendCard(backend, strings, actions) }
        if (!state.listFailed && !state.loading && actions.onCustom != null) item {
            DshSettingsRow(strings.agentCustomTitle, Modifier.testTag("agent-custom-open"),
                subtitle = strings.agentCustomEntryHint, onClick = actions.onCustom)
        }
    }
}

@Composable
private fun BackendCard(backend: AgentBackendInfo, strings: L10n, actions: AgentScreenActions) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag(AgentTags.backend(backend.id))) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgentMark(backend.id, backend.label)
                Text(backend.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                actions.onBackendSettings?.let { open ->
                    IconButton({ open(backend) }, Modifier.testTag("agent-settings-" + backend.id)) {
                        ChatGlyph(0xe03c, strings.agentSettingsTitle)
                    }
                }
            }
            val problem = when {
                !backend.installed && !backend.unchecked -> strings.agentBackendNotInstalled
                backend.signInMissing -> strings.agentBackendNeedsLogin
                else -> null
            }
            Text(
                problem ?: strings.agentBackendEmptyHint(backend.label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (backend.installed || backend.unchecked) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Some agents sign in from inside their first session.
                    Button(
                        { actions.onNew(backend.id) },
                        Modifier.testTag(AgentTags.newChat(backend.id)),
                        enabled = !backend.signInMissing || backend.loginInSession,
                    ) { Text(strings.commonNewChat) }
                    if (actions.onSignIn != null && backend.offerSignIn) {
                        OutlinedButton({ actions.onSignIn.invoke(backend) }, Modifier.testTag("agent-sign-in-${backend.id}")) {
                            Text(strings.commonSignIn)
                        }
                    }
                    if (backend.resumable) {
                        OutlinedButton(
                            { actions.onHistory(backend.id) },
                            Modifier.testTag(AgentTags.history(backend.id)),
                        ) { Text(strings.agentBackendHistory) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionLine(title: String, detail: String, tag: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            detail,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HistoryPage(history: AgentHistory, strings: L10n, actions: AgentScreenActions) {
    val filter = actions.onFilterHistory?.takeIf { history.workspace != null }
    if (filter != null) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(history.allFolders, { if (!history.allFolders) filter(history, true) },
                label = { Text(strings.remoteWorkspaceAllChats) }, modifier = Modifier.testTag(AgentTags.HistoryAll))
            FilterChip(!history.allFolders, { if (history.allFolders) filter(history, false) },
                label = { Text(history.workspace.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.widthIn(max = 260.dp).testTag(AgentTags.HistoryWorkspace))
        }
    }
    when {
        history.loading -> Loading()
        history.failed -> AgentReadError(strings.agentBackendHistoryFailed, strings) {
            if (filter == null) actions.onHistory(history.backendId) else filter(history, history.allFolders)
        }
        history.sessions.isEmpty() -> Text(strings.agentBackendHistoryEmpty, Modifier.padding(16.dp))
        else -> LazyColumn(Modifier.fillMaxSize()) {
            items(history.sessions, key = { it.id }) { session ->
                SessionLine(
                    title = session.title.ifBlank { strings.commonUntitledChat },
                    detail = session.cwd,
                    tag = AgentTags.saved(session.id),
                    onClick = { actions.onResume(session, history.backendId) },
                )
            }
        }
    }
}

private class AgentSendMenu(val turn: AgentWorkId, val text: String, val images: List<String>, val quote: String?)

@Composable
private fun BoxWithConstraintsScope.ChatPage(
    chat: AgentChat, backend: String, page: AgentUiState, strings: L10n, actions: AgentScreenActions, drafts: AgentDrafts,
) {
    val notice = page.notice
    val destination = chat.storageKey
    val editor = remember(drafts, chat.draftKey, destination) {
        drafts.editor(chat).also { drafts.move(it, destination) }
    }
    val draft = editor.field
    var quote by editor.quote
    DisposableEffect(editor) { onDispose { drafts.save(editor) } }
    LaunchedEffect(editor) {
        snapshotFlow { draft.text.toString() to quote }.collectLatest {
            delay(350)
            drafts.save(editor)
        }
    }
    val focus = remember { FocusRequester() }
    val timeline = rememberChatTimelineState()
    var attachFailed by remember { mutableStateOf(false) }
    val images = rememberChatImageInput("agent:${chat.draftKey}", drafts.media, destination) { attachFailed = true }

    var menu by remember { mutableStateOf<AgentSendMenu?>(null) }
    val turn = if (actions.onInterrupt != null) chat.interruptOwner else chat.sendModeOwner
    val canSelect = actions.onSendMode != null && chat.sendModeOwner != null
    val answer = chat.timeline.composerQuestion?.takeIf {
        actions.onComposerAnswer != null && images.attachments.isEmpty() && quote == null &&
            chat.connection == AgentConnection.Connected
    }

    var expanded by remember { mutableStateOf(false) }
    val palette = actions.palette?.takeIf {
        !expanded && answer == null && quote == null && images.attachments.isEmpty() &&
            !images.busy && !chat.sending && !chat.stopping && !chat.configuring && page.history == null &&
            chat.connection == AgentConnection.Connected && chat.activity.panel == null
    }
    fun send(choice: AgentSendMenu? = null, steer: Boolean = false, interrupt: Boolean = false, picked: Boolean = false) {
        if (!actions.ownsComposer(chat)) return
        val text = draft.text.toString()
        if (choice == null && !picked && palette?.pick() == true) return
        if (answer != null && choice == null && quote == null && images.attachments.isEmpty()) {
            actions.onComposerAnswer?.invoke(answer, text) {
                if (draft.text.toString() == text) draft.clearText()
            }
            return
        }
        editor.submitted = text
        editor.submittedQuote = quote
        editor.submittedImages = images.attachments.map { it.id }
        val message = withChatQuote(quote, text)
        val hostSteer = choice == null && actions.busySteer && chat.timeline.running
        val owner = if (hostSteer) turn ?: return else choice?.turn
        if (interrupt || hostSteer && !chat.steers) {
            actions.onInterrupt?.invoke(owner ?: return, message, images.images, images.files)
        } else if (images.files.isNotEmpty()) {
            actions.onSendAttachments?.invoke(owner, steer || hostSteer, message, images.images, images.files)
        } else if (owner == null) actions.onSend(message, images.images)
        else actions.onSendMode?.invoke(owner, steer || hostSteer, message, images.images)
    }

    val sendMenu = menu?.let { choice ->
        fun current() = actions.ownsComposer(chat) && choice.turn === turn && !images.busy && draft.text.toString() == choice.text &&
            images.attachments.map { it.id } == choice.images && quote == choice.quote
        fun dismiss() { if (menu === choice) menu = null }
        if (!current()) {
            SideEffect { dismiss() }
            null
        } else {
            DisposableEffect(choice) { onDispose { dismiss() } }
            fun choose(steer: Boolean = false, interrupt: Boolean = false) {
                if (menu !== choice) return
                dismiss()
                if (current()) send(choice, steer, interrupt)
            }
            ChatSendMenu(strings, ::dismiss,
                onSteer = if (canSelect && chat.steers) ({ choose(steer = true) }) else null,
                onInterrupt = if (actions.onInterrupt != null) ({ choose(interrupt = true) }) else null,
                onQueue = if (canSelect) ({ choose() }) else null)
        }
    }

    // Only what the Host accepted leaves the editor; edits made meanwhile stay.
    LaunchedEffect(chat.acceptedCount) {
        val previous = editor.accepted
        editor.accepted = chat.acceptedCount
        if (previous == chat.acceptedCount) return@LaunchedEffect
        if (shouldClearDraftAfterAccept(previous, chat.acceptedCount, draft.text.toString(), editor.submitted)) {
            draft.clearText()
        }
        if (shouldClearQuoteAfterAccept(previous, chat.acceptedCount, quote, editor.submittedQuote)) quote = null
        editor.submittedImages.forEach(images::remove)
        editor.submitted = null
        editor.submittedQuote = null
        editor.submittedImages = emptyList()
        drafts.save(editor)
        timeline.scrollToBottom()
    }

    val log = chat.timeline
    var sharing by remember(chat.activity.attachment) { mutableStateOf<AssistantChatItem?>(null) }
    val selected = sharing
    val share = actions.shareReply
    if (selected != null && share != null) {
        if (log.items.any { it === selected }) {
            share(log.items, chat.title?.ifBlank { null } ?: backend, selected.key,
                { sharing === selected && actions.ownsReply(chat, selected) },
                { if (sharing === selected) sharing = null })
            return
        }
        LaunchedEffect(selected) { sharing = null }
    }
    var inventory by remember(chat.activity.attachment) { mutableStateOf<InventoryPart?>(null) }
    val section = inventory
    if (section != null) {
        AgentInventoryPage(chat, page.backends.firstOrNull { it.id == chat.backendId }, section, strings, actions) {
            inventory = null
        }
        return
    }
    var goalEditor by remember(chat.activity.visit, log.goal?.ticket) { mutableStateOf(false) }
    if (goalEditor && chat.capabilities.goals) AgentGoalEditor(log.goal, strings, dismiss = { goalEditor = false }) {
        if (goalEditor) {
            goalEditor = false
            actions.onGoal?.invoke(chat, AgentGoalAction.Set, it)
        }
    }
    val pending = log.permissions.size + log.questions.size
    val peers = remember(page.backends, chat.backendId) { secondLookAgents(chat.backendId, page.backends) }
    val lastAnswer = log.items.lastOrNull { it is AssistantChatItem } as? AssistantChatItem
    val availableAnswer = lastAnswer?.takeIf {
        !log.running && pending == 0 && !chat.sending && !chat.stopping && !chat.configuring &&
            chat.connection == AgentConnection.Connected && actions.onReview != null && peers.isNotEmpty()
    }
    var reviewing by remember(chat.activity.visit, chat.activity.attachment, availableAnswer, peers) { mutableStateOf(false) }
    val review = availableAnswer?.let { answer ->
        ChatSecondLook(canReview = { it === answer }) {
            if (it === answer && actions.ownsComposer(chat)) reviewing = true
        }
    }
    if (reviewing && availableAnswer != null) {
        SecondLookSheet(peers, strings, onDismiss = { reviewing = false }) { ask ->
            if (reviewing && actions.ownsComposer(chat)) {
                reviewing = false
                actions.onReview?.invoke(chat, peers, ask)
            }
        }
    }
    val welcome = log.items.isEmpty() && !log.running && pending == 0 && log.queue.isEmpty() &&
        !chat.awaitingHistory && chat.connection != AgentConnection.Ended
    val pickerDirectory = actions.workspacePicker
    val canChoose = welcome && chat.canChooseWorkspace && !images.busy && actions.onWorkspace != null && pickerDirectory != null
    var pickingDirectory by remember(chat.activity.attachment, canChoose) { mutableStateOf(false) }
    val config = LocalConfiguration.current
    var details by remember(chat.activity.attachment) { mutableStateOf(false) }
    val pane = remember(chat.activity.attachment) { mutableStateOf(AgentPane.Info) }
    val presentation = detailPresentation(maxWidth.value, maxHeight.value)
    val beside = details && presentation == DetailPresentation.Panel
    val detailWidth = if (beside) panelWidth(maxWidth.value).dp else 0.dp
    val narrow = maxWidth - detailWidth < 540.dp
    val keyboard = with(LocalDensity.current) { WindowInsets.ime.getBottom(this).toDp() }
    val typingLandscape = keyboard > 0.dp && config.screenHeightDp < 480
    val modelInHeader = !typingLandscape && (!narrow || welcome)
    val uris = LocalUriHandler.current
    fun openWebPage(url: String) {
        if ((url.startsWith("https://") || url.startsWith("http://")) && ChatMarkdownParser.isSafeLinkUrl(url)) {
            runCatching { uris.openUri(url) }
        }
    }
    var handoff by remember(chat.activity.visit) { mutableStateOf<AgentWorkId?>(null) }
    handoff?.let { owner ->
        key(owner) {
            AgentHandoffSheet(chat, backend, page, strings, actions, current = { handoff === owner },
                dismiss = { if (handoff === owner) handoff = null })
        }
    }
    // The composer footer may fold away as the sheet takes focus. The dialog belongs to the visit.
    var controls by remember(chat.connection, chat.activity.attachment) { mutableStateOf(false) }
    var permissionsFirst by remember(chat.activity.attachment) { mutableStateOf(false) }
    fun resetMode() {
        if (actions.ownsComposer(chat) && isBypassMode(chat.capabilities.mode)) {
            actions.controls.onMode(chat.safeDefaultMode, false)
        }
    }
    fun openControls(permissions: Boolean = false) {
        details = false
        permissionsFirst = permissions
        controls = true
        actions.controls.onOpen()
    }
    val info = page.backends.singleOrNull { it.id == chat.backendId }
    val routes = info?.hasSharedChannels == true && actions.channelPicker != null
    var choosingChannel by remember(chat.activity.attachment) { mutableStateOf(false) }
    fun current() = actions.ownsComposer(chat) && actions.activity.canRunCommand(chat)
    fun chooseChannel() {
        if (!routes || !current()) return
        controls = false
        choosingChannel = true
    }
    val picker = actions.channelPicker
    if (choosingChannel && routes && picker != null) {
        fun valid() = choosingChannel && current()
        picker(AgentChannelActions(chat.backendId, ::valid, switched = {
            if (valid()) {
                choosingChannel = false
                actions.onRefresh()
                actions.controls.onRefresh()
            }
        }, restart = { sessions, name ->
            if (valid()) {
                choosingChannel = false
                actions.onRestart?.invoke(chat, sessions, name)
            }
        }, login = if (info == null || actions.onSignIn == null) null else ({
            if (valid()) {
                choosingChannel = false
                actions.onSignIn.invoke(info)
            }
        }), dismiss = { choosingChannel = false }))
    }
    if (controls) {
        val live = page.live.singleOrNull { it.backendId == chat.backendId && it.key == chat.key }
        val name = if (live != null) live.activeChannel?.text("name")
            else chat.channelName ?: info?.activeChannel?.text("name")
        ControlsDialog(chat, strings, actions.controls, channel = name, backend = backend,
            permissionsFirst = permissionsFirst,
            feedback = {
                NoticeBar(notice, strings, actions.onDismissNotice,
                    onRetry = actions.controls.onRefresh.takeIf { notice == AgentNotice.ConfigReadFailed && !chat.configuring })
            },
            onChannel = if (routes) ::chooseChannel else null,
            onSettings = if (info == null) null else ({
                if (controls && current()) {
                    controls = false
                    inventory = InventoryPart.Settings
                }
            })) { controls = false }
    }
    val modelPicker: (@Composable () -> Unit)? = if (chat.hasModelPicker || routes) ({
        AgentControlChip(chat, strings, mode = false, channelAvailable = routes, onOpen = { openControls() })
    }) else null

    val available = (config.screenHeightDp.dp - keyboard).coerceAtLeast(0.dp)
    val takesImages = chat.capabilities.imageLimits != null
    val takesFiles = actions.onSendAttachments != null
    var picking by remember(takesImages, takesFiles) { mutableStateOf(false) }
    if (picking) ChatAttachmentSheet(strings, images, includeFiles = takesFiles, onDismiss = { picking = false },
        tools = {
            TextButton(onClick = {
                picking = false
                actions.activity.open(chat, AgentPanel.Usage)
            }, modifier = Modifier.fillMaxWidth().testTag("agent-attachment-usage")) {
                val usage = chat.timeline.usage
                val progress = agentContextFraction(usage.used, usage.max)
                Text(if (progress == null) strings.activityUsageContext
                    else strings.activityUsageContext + " · " + (progress * 100).toInt() + "%")
            }
        },
        current = { actions.ownsComposer(chat) && picking && (takesImages || takesFiles) && !chat.sending && !chat.configuring })

    val turnLayout = rememberAgentTurnLayout(log.items, log.turns, log.running)
    val veiled = !welcome && turnLayout.items.isNotEmpty()
    val slideEnabled = actions.quickPanelEnabled && page.history == null && chat.activity.panel == null &&
        chat.activity.confirmation == null && !details && !controls && !picking && !pickingDirectory &&
        handoff == null && !choosingChannel && !reviewing && !goalEditor && sharing == null && inventory == null
    val slide = rememberChatPanelSlide(chat.activity.attachment, slideEnabled)
    ChatChromeFrame(
        modifier = Modifier.padding(end = detailWidth).then(ChatPanelGesture(slide, slideEnabled)),
        timelineState = timeline,
        veiled = veiled,
        hideHeader = typingLandscape,
        sessionKey = chat.draftKey,
        showJump = !timeline.pinned && turnLayout.items.isNotEmpty(),
        jumpContent = { jumpModifier ->
            ChatJumpToBottom(timeline, strings, pending, jumpModifier)
        },
        header = {
            ChatTopBar(
                state = chat.header(strings, backend, narrow),
                strings = strings,
                onNavigateBack = if (actions.onOpenDrawer != null) null else actions.onLeaveChat,
                onOpenDrawer = actions.onOpenDrawer,
                menuTag = if (actions.onOpenDrawer != null) "open-session-list" else "chat-drawer",
                onTitle = { details = !beside },
                modelPicker = if (modelInHeader) modelPicker else null,
                headerActions = actions.hive?.let { button -> { button(chat.key) } },
            )
        },
        body = { contentPadding ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when {
                    log.items.isEmpty() && chat.awaitingHistory -> Box(Modifier.padding(contentPadding)) { Loading() }
                    welcome -> Box(Modifier.fillMaxSize().padding(contentPadding)) {
                        // Empty history alone does not make a resumed or attached session a new chat.
                        val fresh = chat.canChooseWorkspace && !images.busy && page.history == null && chat.activity.panel == null
                        val login = info?.takeIf { !page.loading && !page.listFailed && !it.unchecked && it.offerSignIn }
                        val visit = key(chat.activity.attachment, fresh, page.detection, login) { rememberCoroutineScope() }
                        val pick by rememberUpdatedState(actions.onPickEngine)
                        val signIn by rememberUpdatedState(actions.onSignIn)
                        fun canOpen() = visit.isActive && fresh && current() && !details && !controls && !picking &&
                            !pickingDirectory && !choosingChannel && !expanded && !goalEditor && handoff == null
                        AgentWelcome(chat, backend, strings, onSuggestion = {
                            if (visit.isActive && actions.ownsComposer(chat)) {
                                draft.setTextAndPlaceCursorAtEnd(it)
                                focus.requestFocus()
                            }
                        }, onControls = { openControls(permissions = true) }, onResetMode = ::resetMode,
                            onWorkspace = if (!canChoose) null else ({ if (current()) pickingDirectory = true }),
                            onPickEngine = if (!fresh || pick == null) null else ({ if (canOpen()) pick?.invoke() }),
                            onSignIn = if (!fresh || login == null || signIn == null) null else ({
                                if (canOpen()) signIn?.invoke(login)
                            }))
                    }
                    turnLayout.items.isEmpty() && log.running && pending == 0 ->
                        Text(strings.chatReplying, Modifier.padding(contentPadding))
                    else -> CompositionLocalProvider(
                        LocalChatSecondLook provides review,
                        LocalChatTurnLayout provides turnLayout,
                    ) {
                        val labels = remember(strings) { buildChatTimelineLabels(strings) }
                        val stall = log.stall
                        val liveLabels = if (stall != null && log.running && !chat.stopping && chat.key != null &&
                            chat.connection == AgentConnection.Connected && page.history == null && chat.activity.panel == null) {
                            val visit = key(chat.activity.attachment, chat.activity.inputTurn, stall) { rememberCoroutineScope() }
                            labels.copy(turnAction = { row ->
                                var used = false
                                if (row !== stall) null else TurnAction(strings.chatStopGenerating, true) {
                                    if (!used && visit.isActive && actions.ownsComposer(chat) && actions.activity.ownsStall(chat)) {
                                        used = true
                                        actions.onStop()
                                    }
                                }
                            })
                        } else labels
                        ChatTimeline(
                            turnLayout.items, liveLabels,
                            Modifier.fillMaxSize().chatScrollEdges(timeline),
                            state = timeline,
                            contentPadding = contentPadding,
                            peerSelf = chat.backendId,
                            replyMenu = agentReplyMenu(chat, actions) { sharing = it },
                            reader = ChatReaderSource(
                                owner = Triple(chat.draftKey, chat.key, chat.activity.attachment),
                                running = log.running, agent = true,
                                waiting = when {
                                    log.permissions.isNotEmpty() -> strings.activityWaitingApproval
                                    log.questions.isNotEmpty() -> strings.activityWaitingAnswer
                                    else -> null
                                },
                                current = { actions.ownsComposer(chat) },
                            ),
                            onQuote = { passage ->
                                if (passage.isNotBlank() && actions.ownsComposer(chat)) {
                                    quote = passage
                                    focus.requestFocus()
                                }
                            },
                            onLink = ::openWebPage,
                            onImage = ::openWebPage,
                            onTool = { openAgentTool(chat, it, actions.activity) },
                            loadImage = actions.loadImage,
                        )
                    }
                }
            }
        },
        bottom = {
            Column(Modifier.fillMaxWidth()) {
                val disconnected = chat.connection == AgentConnection.Disconnected
                if (!controls) NoticeBar(notice, strings, actions.onDismissNotice,
                    onRetry = when {
                        disconnected && notice is AgentNotice.Failed -> actions.onReconnect
                        notice == AgentNotice.ConfigReadFailed && !chat.configuring -> actions.controls.onRefresh
                        else -> null
                    })
                if (disconnected && notice !is AgentNotice.Failed) {
                    AgentReadError(strings.agentBackendOffline, strings, actions.onReconnect)
                }
                if (!typingLandscape && log.todos.isNotEmpty()) actions.checklist?.invoke(log.todos, log.running)
                if (!typingLandscape && log.goal != null) AgentGoalStrip(chat, log.goal, strings, actions) { goalEditor = true }
                Requests(chat, strings, actions, minOf(320.dp, available * 0.45f))
                if (attachFailed) {
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(strings.agentImagesTooLarge, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton({ attachFailed = false }) { Text(strings.commonClose) }
                    }
                }
                ChatComposerActions(leading = {
                    if (!typingLandscape && !welcome && chat.showsMode) {
                        Box(Modifier.widthIn(max = 160.dp)) {
                            AgentControlChip(chat, strings, mode = true, channelAvailable = routes,
                                onReset = ::resetMode, onOpen = { openControls(permissions = true) })
                        }
                    }
                }) {
                    if (!details && (!typingLandscape || chat.activity.panel != null)) {
                        AgentActivityBar(chat, strings, actions.activity, actions.loadImage)
                    }
                }
                val query = if (palette != null && draft.selection.collapsed) slashQuery(draft.text) else null
                if (query != null && palette != null) {
                    palette.Candidates(chat, info, draft, query, current = {
                        actions.activity.canRunCommand(chat) && !expanded && quote == null &&
                            images.attachments.isEmpty() && !images.busy && draft.selection.collapsed
                    }) { name, app ->
                        if (!app || name == "login" && chat.capabilities.login) {
                            draft.setTextAndPlaceCursorAtEnd("/$name")
                            send(picked = true)
                        } else {
                            draft.clearText()
                            when (name) {
                                "new" -> actions.onNew(chat.backendId)
                                "channel" -> chooseChannel()
                                "login" -> if (info != null) actions.onSignIn?.invoke(info)
                                "model" -> openControls()
                                "mode", "permissions", "approvals" -> openControls(permissions = true)
                                "context", "usage", "cost" -> actions.activity.open(chat, AgentPanel.Usage)
                                "agents" -> actions.activity.open(chat, AgentPanel.Lanes)
                                "mcp" -> inventory = InventoryPart.Mcp
                                "settings" -> inventory = InventoryPart.Settings
                                "compact" -> actions.activity.askCompact(chat)
                                "goal" -> goalEditor = true
                                "init" -> actions.onInit(chat)
                                "status" -> details = true
                                "resume" -> actions.onHistory(chat.backendId)
                            }
                        }
                    }
                }
                Box(
                    Modifier.fillMaxWidth().padding(
                        start = io.github.kouzakiumi.dsh_pocket.core.design.DshSpace.floatInset,
                        end = io.github.kouzakiumi.dsh_pocket.core.design.DshSpace.floatInset,
                        top = io.github.kouzakiumi.dsh_pocket.core.design.DshSpace.xs,
                        bottom = io.github.kouzakiumi.dsh_pocket.core.design.DshSpace.sm,
                    ),
                ) {
                    ChatComposer(
                        draft = draft,
                        onExpand = { expanded = it },
                        onPreviewKey = palette?.let { it::key },
                        labels = remember(strings) { ChatComposerLabels.from(strings) },
                        focusRequester = focus,
                        placeholder = strings.agentBackendPlaceholder(backend),
                        waitHint = when {
                            log.permissions.isNotEmpty() -> null
                            answer != null -> strings.chatAnswerHint
                            log.questions.isNotEmpty() -> strings.commonWaitingAnswer
                            else -> null
                        },
                        runningHint = when {
                            actions.busySteer && chat.steers -> null
                            actions.busySteer && actions.onInterrupt != null -> strings.agentRunningHintInterrupt
                            chat.takesInputNow -> strings.agentRunningHintQueue
                            actions.onInterrupt != null -> strings.agentRunningHintBusy
                            else -> strings.agentBackendBusy
                        },
                        onSend = { send() },
                        sendMenu = sendMenu,
                        onSendOptions = if (turn != null && (canSelect || actions.onInterrupt != null) && !images.busy) {
                            { menu = AgentSendMenu(turn, draft.text.toString(), images.attachments.map { it.id }, quote) }
                        } else null,
                        onStop = { if (actions.ownsComposer(chat)) actions.onStop() },
                        status = ChatComposerStatus(
                            // An ended session takes the next message by resuming first.
                            connected = chat.connection == AgentConnection.Connected || chat.connection == AgentConnection.Ended,
                            sessionReady = chat.connection != AgentConnection.Opening,
                            running = chat.timeline.running,
                            busy = chat.sending || chat.configuring || images.busy ||
                                (answer != null && answer.requestId in chat.answering),
                            stopping = chat.stopping,
                            waiting = chat.timeline.permissions.isNotEmpty() || chat.timeline.questions.isNotEmpty(),
                        ),
                        attachments = images.attachments,
                        onRemoveAttachment = { if (actions.ownsComposer(chat)) images.remove(it) },
                        quote = quote,
                        onRemoveQuote = { if (actions.ownsComposer(chat)) quote = null },
                        footer = if (modelInHeader) null else modelPicker,
                        onPlus = if (takesImages || takesFiles) ({ if (actions.ownsComposer(chat)) picking = true }) else null,
                        onReceiveImages = if (takesImages) ({ if (actions.ownsComposer(chat)) images.receive(it) }) else null,
                    )
                }
            }
        },
    )
    val transfer: (() -> Unit)? = if (actions.onHandoff == null) null else ({ handoff = AgentWorkId() })
    AgentConversationPanel(slide, chat, backend, strings, actions, ::openControls, transfer, pane)
    if (details) {
        // A lane or usage action opens the activity surface hosted by the composer.
        if (chat.activity.panel != null || page.history != null) {
            LaunchedEffect(chat.activity.panel, page.history) { details = false }
        } else {
            AgentDetails(presentation, Modifier.align(Alignment.CenterEnd).width(detailWidth),
                chat, backend, strings, actions, ::openControls, transfer, pane) { details = false }
        }
    }
    if (pickingDirectory && pickerDirectory != null) {
        pickerDirectory(chat.cwd.ifBlank { null }, { path ->
            if (pickingDirectory && actions.ownsComposer(chat) && !images.busy) {
                pickingDirectory = false
                actions.onWorkspace?.invoke(chat, path)
            }
        }, { pickingDirectory = false })
    }
}

/** Share only the selected Agent transcript. A rendered row, unlike its id or
 * attempt key, cannot be reused by a later visit after a reset or reconnect. */
@Composable
private fun agentReplyMenu(
    chat: AgentChat, actions: AgentScreenActions, onShare: (AssistantChatItem) -> Unit,
): ChatReplyMenu? {
    val reader = actions.replyReader ?: return null
    if (actions.shareReply == null) return null
    val owner = chat.activity.attachment
    val voice = reader(owner) { actions.ownsComposer(chat) }
    var reading by remember(owner) { mutableStateOf<String?>(null) }
    fun toggle(id: String, text: String) {
        if (text.isBlank() || !actions.ownsComposer(chat)) return
        if (voice.reading && reading == id) {
            reading = null
            voice.stop()
        } else {
            reading = id
            voice.read(text)
        }
    }
    return ChatReplyMenu(
        reading = reading.takeIf { voice.reading },
        onShare = { if (it.settledReply && actions.ownsReply(chat, it)) onShare(it) },
        onRead = { reply, text -> if (!reply.streaming && actions.ownsReply(chat, reply)) toggle(reply.id, text) },
        onReadSelection = { text -> toggle("selection:$text", text) },
    )
}

@Composable
private fun Requests(chat: AgentChat, strings: L10n, actions: AgentScreenActions, maxHeight: Dp) {
    val permissions = chat.timeline.permissions
    val questions = chat.timeline.questions
    if (permissions.isEmpty() && questions.isEmpty()) return
    val connected = chat.connection == AgentConnection.Connected
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState())
            .testTag(AgentTags.Requests),
    ) {
        for (request in permissions) {
            key(request.ticket) {
                PermissionCard(chat, request, strings, connected && !chat.configuring && request.requestId !in chat.answering, actions)
            }
        }
        for (request in questions) {
            key(request.ticket) {
                val enabled = connected && request.requestId !in chat.answering
                fun answer(values: List<AgentQuestionAnswer>?) {
                    if (enabled && actions.ownsRequest(request.ticket)) actions.onAnswer(request.requestId, values)
                }
                when {
                    request.planReview != null -> AgentPlanReviewCard(request, request.planReview, strings, enabled, ::answer)
                    request.dedicated || request.secret || request.link != null ->
                        AgentAuthCard(request, strings, enabled, { actions.ownsRequest(request.ticket) }, ::answer)
                    else -> QuestionCard(request, strings, enabled, ::answer)
                }
            }
        }
    }
}

internal fun formatAllowAlwaysLabel(strings: L10n, raw: String?): String =
    io.github.kouzakiumi.dsh_pocket.chat.formatAllowAlwaysLabel(strings, raw)

@Composable
private fun PermissionCard(
    chat: AgentChat,
    request: AgentPermissionRequest,
    strings: L10n,
    enabled: Boolean,
    actions: AgentScreenActions,
) {
    val colors = DshThemeTokens.colors
    val style = DshThemeTokens.style
    val approval = remember(request) {
        ApprovalRequest(request.requestId, "", request.title,
            reason = request.reason, displayReason = request.displayReason)
    }
    val reason = ChatRequestLogic.approvalReason(approval, strings.locale.tag)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = style.cardShape(),
        color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled),
        border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.65f)),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChatGlyph(0xe082, size = 20, color = colors.warning)
                Text(ChatRequestLogic.approvalTitle(approval, strings), style = MaterialTheme.typography.titleMedium)
            }
            request.description?.takeIf { it.isNotBlank() && it != reason && it != request.detail }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            request.detail?.takeIf(String::isNotBlank)?.let { detail ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = DshShapeTokens.radiusSm, color = colors.codeWellBg,
                    border = BorderStroke(style.borderWidth, colors.codeWellBorder),
                ) {
                    SelectionContainer(Modifier.heightIn(max = 148.dp).verticalScroll(rememberScrollState())) {
                        Text(detail, Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            color = colors.codeWellFg, style = style.codeTextStyle(MaterialTheme.typography.bodySmall))
                    }
                }
            }
            if (reason != null && reason != request.detail) {
                Text(reason, style = MaterialTheme.typography.bodySmall, color = colors.textTertiary,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            val choices = permissionChoices(request)
            fun respond(choice: Pair<AgentPermissionDecision, String?>) {
                if (enabled && actions.ownsRequest(request.ticket)) {
                    actions.onRespond(request.requestId, choice.first, choice.second)
                }
            }
            fun option(choice: Pair<AgentPermissionDecision, String?>) =
                request.choices.firstOrNull { it.id == choice.second }?.label
            val reject = choices.filter { it.first == AgentPermissionDecision.REJECT }
            val once = choices.filter { it.first == AgentPermissionDecision.ALLOW_ONCE }
            if (reject.size == 1 && once.size == 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton({ respond(reject.single()) }, Modifier.weight(1f), enabled = enabled) {
                        Text(strings.chatDecline)
                    }
                    Button({ respond(once.single()) }, Modifier.weight(1f), enabled = enabled) {
                        Text(strings.chatAllowOnce)
                    }
                }
            } else {
                // A backend can offer multiple choices of one kind, each with its own scope.
                for (choice in reject) OutlinedButton({ respond(choice) }, Modifier.fillMaxWidth(), enabled = enabled) {
                    Text(if (reject.size > 1) option(choice) ?: strings.chatDecline else strings.chatDecline)
                }
                for (choice in once) Button({ respond(choice) }, Modifier.fillMaxWidth(), enabled = enabled) {
                    Text(if (once.size > 1) option(choice) ?: strings.chatAllowOnce else strings.chatAllowOnce)
                }
            }
            for (choice in choices.filter { it.first == AgentPermissionDecision.ALLOW_ALWAYS }) {
                FilledTonalButton({ respond(choice) }, Modifier.fillMaxWidth().testTag("approval-allow-always"),
                    enabled = enabled) {
                    Text(formatAllowAlwaysLabel(strings, option(choice)))
                }
            }
            val allow = actions.onAllowForSession
            val grant = chat.sessionGrant(request)
            if (allow != null && grant != null) {
                val ready = enabled && !chat.sending && !chat.stopping && chat.answering.isEmpty()
                var confirm by remember(ready, chat.activity.attachment, chat.capabilities.mode, grant) {
                    mutableStateOf(false)
                }
                TextButton({ confirm = true }, Modifier.align(Alignment.CenterHorizontally)
                    .testTag("approval-allow-session"), enabled = ready) {
                    Text(strings.chatAllowSessionBypass, color = if (ready) DshThemeTokens.colors.warning else Color.Unspecified)
                }
                if (confirm) AlertDialog(
                    onDismissRequest = { confirm = false },
                    title = { Text(strings.riskAllowForChatTitle) },
                    text = {
                        Column {
                            Text(strings.riskAllowForChatBody)
                            AskGuideLink(GuideTopic.AllowForChat, strings.riskAskAi) { confirm = false }
                        }
                    },
                    confirmButton = {
                        TextButton({
                            if (ready && confirm && actions.ownsRequest(request.ticket)) {
                                confirm = false
                                allow(chat, request, true)
                            }
                        }, Modifier.testTag("risk-confirm")) { Text(strings.riskAllowForChatAction) }
                    },
                    dismissButton = {
                        TextButton({ confirm = false }) { Text(strings.commonCancel) }
                    },
                )
            }
        }
    }
}

@Composable
private fun QuestionCard(
    request: AgentQuestionRequest,
    strings: L10n,
    enabled: Boolean,
    answer: (List<AgentQuestionAnswer>?) -> Unit,
) {
    var selected by remember { mutableStateOf(List(request.questions.size) { emptyList<String>() }) }
    var custom by remember { mutableStateOf(List(request.questions.size) { "" }) }
    val complete = request.questions.indices.all { selected[it].isNotEmpty() || custom[it].isNotBlank() }
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            request.questions.forEachIndexed { index, item ->
                item.header?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                Text(item.question, style = MaterialTheme.typography.titleSmall)
                item.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                for (option in item.options) {
                    val chosen = option.label in selected[index]
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(
                                selected = chosen,
                                enabled = enabled,
                                role = if (item.multiSelect) Role.Checkbox else Role.RadioButton,
                            ) {
                                val next = when {
                                    !item.multiSelect -> listOf(option.label)
                                    chosen -> selected[index] - option.label
                                    else -> selected[index] + option.label
                                }
                                selected = selected.mapIndexed { i, old -> if (i == index) next else old }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.multiSelect) {
                            Checkbox(chosen, null, enabled = enabled)
                        } else {
                            RadioButton(chosen, null, enabled = enabled)
                        }
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(option.label)
                            option.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
                if (request.allowsFreeText || item.options.isEmpty()) {
                    OutlinedTextField(
                        value = custom[index],
                        onValueChange = { text ->
                            custom = custom.mapIndexed { i, old -> if (i == index) text else old }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = enabled,
                        label = { Text(strings.commonOther) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    {
                        answer(
                            request.questions.indices.map {
                                AgentQuestionAnswer(selected[it], custom[it].ifBlank { null })
                            },
                        )
                    },
                    enabled = enabled && complete,
                ) { Text(strings.chatSubmit) }
                TextButton({ answer(null) }, enabled = enabled) {
                    Text(strings.commonCancel)
                }
            }
        }
    }
}
