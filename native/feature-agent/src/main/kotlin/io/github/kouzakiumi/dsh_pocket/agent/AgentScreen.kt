package io.github.kouzakiumi.dsh_pocket.agent

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.AgentRenameDialog
import io.github.kouzakiumi.dsh_pocket.chat.ChatAttachmentFailure
import io.github.kouzakiumi.dsh_pocket.chat.ChatAttachmentSheet
import io.github.kouzakiumi.dsh_pocket.chat.MaxChatImages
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
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerAction
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerActions
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerLabels
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerStatus
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.ChatRequestLogic
import io.github.kouzakiumi.dsh_pocket.chat.ChatToolInput
import io.github.kouzakiumi.dsh_pocket.chat.ChatJumpToBottom
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdownParser
import io.github.kouzakiumi.dsh_pocket.chat.ChatReaderSource
import io.github.kouzakiumi.dsh_pocket.chat.ChatReplyMenu
import io.github.kouzakiumi.dsh_pocket.chat.settledReply
import io.github.kouzakiumi.dsh_pocket.chat.ChatSendMenu
import io.github.kouzakiumi.dsh_pocket.chat.chatScrollEdges
import io.github.kouzakiumi.dsh_pocket.chat.ChatTimeline
import io.github.kouzakiumi.dsh_pocket.chat.ChatDraftSubmission
import io.github.kouzakiumi.dsh_pocket.chat.TurnAction
import io.github.kouzakiumi.dsh_pocket.chat.ChatTopBar
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatPreferences
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatTurnLayout
import io.github.kouzakiumi.dsh_pocket.chat.buildChatTimelineLabels
import io.github.kouzakiumi.dsh_pocket.chat.rememberAgentTurnLayout
import io.github.kouzakiumi.dsh_pocket.chat.needsAgentAuthentication
import io.github.kouzakiumi.dsh_pocket.chat.rememberChatImageInput
import io.github.kouzakiumi.dsh_pocket.chat.rememberChatTimelineState
import io.github.kouzakiumi.dsh_pocket.chat.restoreChatDraft
import io.github.kouzakiumi.dsh_pocket.chat.shouldClearDraftAfterAccept
import io.github.kouzakiumi.dsh_pocket.chat.shouldClearQuoteAfterAccept
import io.github.kouzakiumi.dsh_pocket.chat.slashQuery
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.AskGuideLink
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.GuideTopic
import io.github.kouzakiumi.dsh_pocket.core.design.dshGlassSurface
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
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem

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
    /** Keep a loaded snapshot. A missing model list may need one more Host read. */
    val onOpen: () -> Unit = {},
    val onOpenMode: () -> Unit = onOpen,
)

class AgentChannelActions(
    val backend: String, val current: () -> Boolean, val switched: () -> Unit,
    val restart: (List<AgentLiveSession>, String) -> Unit, val login: (() -> Unit)?, val dismiss: () -> Unit,
    val manage: () -> Unit,
)

typealias AgentChannelPicker = @Composable (AgentChannelActions) -> Unit

@Immutable
data class AgentScreenActions(
    /** No default: a route that forgets to wire it must not compile. */
    val controls: AgentControlActions,
    val activity: AgentActivityController,
    val onBack: () -> Unit = {},
    val onOpenDrawer: (() -> Unit)? = null,
    val hideTopBarBack: Boolean = false,
    val onRefresh: () -> Unit = {},
    val onNew: (backendId: String) -> Unit = {},
    val onHistory: (backendId: String) -> Unit = {},
    val onCloseHistory: () -> Unit = {},
    val onResume: (AgentSessionSummary, String) -> Unit = { _, _ -> },
    val onAttach: (AgentLiveSession) -> Unit = {},
    val onLeaveChat: () -> Unit = {},
    val onReconnect: () -> Unit = {},
    val onSend: (String, List<PromptImage>) -> Unit = { _, _ -> },
    val onRetrySend: ((String) -> Unit)? = null,
    val onManageLiveSessions: (() -> Unit)? = null,
    val busySendChoice: String? = null,
    val onBusySend: ((String?) -> Unit)? = null,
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
    val composerDrafts: AgentDrafts? = null,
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
    /** A chat opened over a Hive room must stay on its assigned member. */
    val sessionNavigation: Boolean = true,
    val quickPanelEnabled: Boolean = true,
    val quickLinks: List<AgentQuickLink> = emptyList(),
    val hostLabel: String? = null,
    val inventoryActions: AgentInventoryActions? = null,
    val pluginPane: (@Composable () -> (@Composable () -> Unit)?)? = null,
    val onCodexCopy: ((AgentChat, CodexCopyAction) -> Unit)? = null,
    val onDelivery: ((AgentChat, String, Boolean) -> Unit)? = null,
    val onTerminal: ((AgentChat, () -> Boolean) -> Unit)? = null,
    val onRenameChat: ((AgentChat, String) -> Unit)? = null,
    val onCloseChat: ((AgentChat) -> Unit)? = null,
    val onCloseLive: ((AgentLiveSession) -> Unit)? = null,
    val onCloseAllLive: ((List<AgentLiveSession>) -> Unit)? = null,
    val defaultBackendId: String? = null,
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
    drafts: AgentDrafts? = actions.composerDrafts,
) {
    val chat = state.chat
    val history = state.history
    val backendName: (String) -> String = { id -> state.backends.firstOrNull { it.id == id }?.label ?: id }
    if (chat != null) {
        BoxWithConstraints(modifier.fillMaxSize()) {
            key(drafts, chat.draftKey, chat.draftAccount) {
                ChatPage(chat, backendName(chat.backendId), state, strings, actions, drafts ?: remember { AgentDrafts() })
                if (history != null) DshBottomSheet(
                    title = strings.agentBackendHistoryTitle(backendName(history.backendId)),
                    closeContentDescription = strings.commonClose, onDismissRequest = actions.onCloseHistory,
                ) { HistoryPage(history, strings, actions, state.live) }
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
        if (history != null) HistoryPage(history, strings, actions, state.live) else ListPage(state, strings, actions)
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
            IconButton(onClick = onBack, modifier = Modifier.testTag(AgentTags.Back)) {
                Icon(DshIcons.ArrowBack, back)
            }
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

private fun expiredPreviewText(strings: L10n): String = when (strings.locale) {
    L10nLocale.Zh -> "预览已失效，请从当前账号的历史会话中重新打开。"
    L10nLocale.En -> "This preview expired. Reopen the chat from the current account’s history."
    L10nLocale.Ja -> "プレビューの有効期限が切れました。現在のアカウントの履歴から会話を開き直してください。"
    L10nLocale.Ko -> "미리보기가 만료됐습니다. 현재 계정의 기록에서 대화를 다시 열어 주세요."
    L10nLocale.Ru -> "Предпросмотр устарел. Снова откройте чат в истории текущего аккаунта."
    L10nLocale.Es -> "La vista previa caducó. Vuelve a abrir el chat desde el historial de la cuenta actual."
}

/** Localize connection failures only. Tool output and messages may quote the same diagnostics. */
internal fun agentFailureText(message: String, strings: L10n): String = when (message) {
    "busy", "agent-backends/busy" -> strings.stateChatAgentBusy
    "agent-backends/cwd-unavailable", "The working directory is missing or inaccessible" -> when (strings.locale) {
        L10nLocale.Zh -> "主机无法访问这条会话的工作目录。请恢复目录或访问权限后重试。"
        L10nLocale.En -> "The host can’t access this chat’s working directory. Restore the folder or access permissions and retry."
        L10nLocale.Ja -> "ホストがこの会話の作業フォルダーにアクセスできません。フォルダーまたは権限を復元して再試行してください。"
        L10nLocale.Ko -> "호스트에서 이 대화의 작업 폴더에 접근할 수 없습니다. 폴더나 권한을 복원한 후 다시 시도하세요."
        L10nLocale.Ru -> "Хост не может открыть рабочую папку чата. Восстановите папку или права доступа и повторите попытку."
        L10nLocale.Es -> "El host no puede acceder al directorio de trabajo del chat. Restaura la carpeta o sus permisos y vuelve a intentarlo."
    }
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
    else -> if (isAgentAuthenticationFailure(message)) strings.agentAuthenticationFailure
        else agentHostPrompt(message, strings).ifBlank { strings.chatReadFailed }
}

@Composable
private fun NoticeBar(
    notice: AgentNotice?, strings: L10n, onDismiss: () -> Unit,
    onRetry: (() -> Unit)? = null, retryLabel: String = strings.commonRetry,
) {
    if (notice == null) return
    val text = when (notice) {
        is AgentNotice.Failed -> agentFailureText(notice.message, strings)
        AgentNotice.SubmitUnsure -> strings.chatReceiptHint
        AgentNotice.HoldFull -> strings.chatHoldFull
        AgentNotice.AlreadyAccepted -> strings.hostCardAccepted
        is AgentNotice.WithdrawFailed -> strings.chatWithdrawFailed
        AgentNotice.Busy -> strings.agentBackendBusy
        AgentNotice.StopUnconfirmed -> strings.androidShellErrorStopFailed
        AgentNotice.ImagesTooLarge -> strings.agentImagesTooLarge
        AgentNotice.ImageReadFailed -> strings.chatReadImageFailed
        AgentNotice.UploadFailed -> strings.stateAttachmentUploadFailed
        AgentNotice.LoginFailed -> strings.agentLoginFailed
        is AgentNotice.ImagesUnsupported -> strings.agentImagesUnsupported(notice.backend)
        is AgentNotice.ImageLimit -> strings.chatAttachmentLimit(notice.count.toLong())
        AgentNotice.SessionChanged -> strings.chatCommandHistoryChanged
        AgentNotice.PreviousAccountRunning -> when (strings.locale) {
            L10nLocale.Zh -> "这条对话还在原账号或线路中运行。请到 Agent 设置的“${strings.agentLiveTitle}”查看。"
            L10nLocale.En -> "This chat is still running on the previous account or channel. Open “${strings.agentLiveTitle}” in Agent settings."
            L10nLocale.Ja -> "この会話は以前のアカウントまたは経路で実行中です。Agent 設定の「${strings.agentLiveTitle}」で確認できます。"
            L10nLocale.Ko -> "이 대화는 이전 계정 또는 채널에서 실행 중입니다. Agent 설정의 ‘${strings.agentLiveTitle}’에서 확인하세요."
            L10nLocale.Ru -> "Этот чат ещё работает с прежней учётной записью или каналом. Откройте «${strings.agentLiveTitle}» в настройках агентов."
            L10nLocale.Es -> "Este chat sigue activo en la cuenta o el canal anterior. Abre «${strings.agentLiveTitle}» en los ajustes de agentes."
        }
        is AgentNotice.ChannelRestarted -> strings.channelRestarted(notice.name)
        AgentNotice.ChannelRestartFailed -> strings.chatCommandHistoryChanged
        AgentNotice.ModelRefused -> strings.stateChatModelSwitchFailed
        AgentNotice.ModelUnavailable -> strings.chatErrModelUnsupported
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
    val surfaces = DshThemeTokens.surfaces
    val containerColor = MaterialTheme.colorScheme.errorContainer.let {
        if (surfaces.hasWallpaper) it.copy(alpha = 0.85f) else it
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag(AgentTags.Notice),
        shape = DshThemeTokens.style.cardShape(),
        color = containerColor,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            if (onRetry != null) {
                TextButton(onRetry, Modifier.testTag(AgentActivityTags.Retry)) { Text(retryLabel) }
            }
            TextButton(onDismiss) { Text(strings.commonClose) }
        }
    }
}

@Composable
private fun CodexCopyBar(
    chat: AgentChat, copy: CodexCopyState, strings: L10n, actions: AgentScreenActions, maxHeight: Dp,
) {
    val perform = actions.onCodexCopy?.takeIf { actions.sessionNavigation }
    val message = when (copy.phase) {
        CopyPhase.Expired -> strings.agentCodexCopyExpired
        CopyPhase.Unknown -> strings.agentCodexCopyUnknown
        CopyPhase.Failed -> strings.agentCodexCopyFailed
        CopyPhase.Checking -> strings.agentCodexCopyChecking
        CopyPhase.Copying -> strings.agentCodexCopyCreating
        else -> strings.agentCodexRouteMissing
    }
    val style = DshThemeTokens.style
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("agent-codex-recovery"),
        shape = style.cardShape(), color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
            if (copy.busy) {
                if (copy.phase != CopyPhase.Confirm) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(actions.onReconnect, Modifier.testTag(AgentActivityTags.Retry)) {
                        Text(strings.commonRetry)
                    }
                    if (perform != null && copy.canRequest) {
                        FilledTonalButton({ perform(chat, CodexCopyAction.Request) },
                            Modifier.testTag("agent-codex-copy-request"), shape = style.cardShape()) {
                            Text(strings.agentCodexCopy)
                        }
                    } else if (copy.phase == CopyPhase.Unknown && actions.sessionNavigation) {
                        FilledTonalButton({ actions.onHistory(chat.backendId) },
                            Modifier.testTag("agent-codex-copy-history"), shape = style.cardShape()) {
                            Text(strings.agentBackendHistory)
                        }
                    }
                }
            }
        }
    }
    val offer = copy.offer
    if (perform != null && offer != null && copy.phase == CopyPhase.Confirm) {
        val cancel = { perform(chat, CodexCopyAction.Cancel) }
        AlertDialog(
            onDismissRequest = cancel,
            shape = style.groupShape(),
            containerColor = DshThemeTokens.surfaces.sheet.fallbackFill,
            tonalElevation = 0.dp,
            title = { Text(strings.agentCodexCopy) },
            text = {
                Text(strings.agentCodexCopyExplain(offer.providerLabel),
                    Modifier.verticalScroll(rememberScrollState()).testTag("agent-codex-copy-explain"))
            },
            confirmButton = {
                Button({ perform(chat, CodexCopyAction.Confirm) }, Modifier.testTag("agent-codex-copy-confirm"),
                    shape = style.cardShape()) { Text(strings.agentCodexCopyCreate) }
            },
            dismissButton = {
                TextButton(cancel, Modifier.testTag("agent-codex-copy-cancel")) { Text(strings.commonCancel) }
            },
        )
    }
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}

private class AgentSendMenu(val turn: AgentWorkId, val text: String, val images: List<String>, val quote: String?)

private class AgentSendFollow(val submission: ChatDraftSubmission, val follow: suspend () -> Unit)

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
    // Keep the callback in this composition. Stored drafts and later visits never own a scroll.
    var pendingFollow by remember(timeline, editor) { mutableStateOf<AgentSendFollow?>(null) }
    var attachFailure by remember { mutableStateOf<ChatAttachmentFailure?>(null) }
    val images = rememberChatImageInput(
        "agent:${chat.draftKey}/${chat.draftAccount.orEmpty()}",
        drafts.media,
        destination,
        onFailure = {},
        onFailureDetail = { attachFailure = it },
    )
    val bound = drafts.outbox.linked(chat)
    LaunchedEffect(editor, bound, bound?.phase, chat.instanceId, chat.activity.attachment, images.busy) {
        val row = bound ?: return@LaunchedEffect
        val pending = pendingFollow?.takeIf { it.submission === row.input.snapshot() }
        if (pending != null && row.phase == DeliveryPhase.Unknown) pendingFollow = null
        fun unchanged() = draft.text.toString() == row.input.text && quote == row.input.quote &&
            images.attachments.map { it.id } == row.input.media?.attachments.orEmpty().map { it.id }
        // A reply may have arrived off-screen. Only consume the exact draft that
        // was left behind. A subsequent edit permanently detaches this receipt.
        if (row.linked && row.phase in listOf(DeliveryPhase.Queued, DeliveryPhase.Confirmed)) {
            if (row.matches(chat) && unchanged() && !images.busy && actions.ownsComposer(chat)) {
                draft.clearText()
                quote = null
                images.attachments.forEach { images.remove(it.id) }
                drafts.save(editor)
                row.linked = false
                if (row.phase == DeliveryPhase.Confirmed) drafts.outbox.forget(row)
                if (pending != null) {
                    pendingFollow = null
                    if (row.phase == DeliveryPhase.Queued) pending.follow()
                }
            }
        } else if (row.linked) snapshotFlow { unchanged() }.collect {
            if (!it) {
                row.linked = false
                if (pendingFollow === pending) pendingFollow = null
            }
        }
    }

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
    fun submitPrompt(choice: AgentSendMenu? = null, steer: Boolean = false, interrupt: Boolean = false, command: Boolean = false) {
        if (!actions.ownsComposer(chat)) return
        val text = draft.text.toString()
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
        val hostSteer = !command && choice == null && actions.busySteer && chat.timeline.running
        val owner = if (hostSteer) turn ?: return else choice?.turn
        val input = AgentInput(text, quote, images.completedDraft())
        pendingFollow = AgentSendFollow(input.snapshot(), timeline.followOnAcceptance())
        drafts.outbox.capture = chat.draftKey to input
        try {
            if (interrupt || hostSteer && !chat.steers) {
                actions.onInterrupt?.invoke(owner ?: return, message, images.images, images.files)
            } else if (images.files.isNotEmpty()) {
                actions.onSendAttachments?.invoke(owner, steer || hostSteer, message, images.images, images.files)
            } else if (owner == null) actions.onSend(message, images.images)
            else actions.onSendMode?.invoke(owner, steer || hostSteer, message, images.images)
        } finally {
            drafts.outbox.capture = null
        }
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
                if (current()) submitPrompt(choice, steer, interrupt)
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
        val pending = pendingFollow
        pendingFollow = null
        val confirmed = chat.acceptedDraft
        if (confirmed != null) {
            // A response can arrive after the user has already edited the next prompt.
            val ids = confirmed.attachments.map { it.id }
            if (editor.submitted == confirmed.text && draft.text.toString() == confirmed.text && quote == confirmed.quote &&
                images.attachments.map { it.id } == ids) {
                draft.clearText()
                quote = null
                ids.forEach(images::remove)
                drafts.save(editor)
                if (pending != null && pending.submission === confirmed && !images.busy) pending.follow()
            }
            return@LaunchedEffect
        }
        val clear = shouldClearDraftAfterAccept(previous, chat.acceptedCount, draft.text.toString(), editor.submitted)
        val unchanged = clear && quote == editor.submittedQuote && !images.busy &&
            images.attachments.map { it.id } == editor.submittedImages
        if (clear) draft.clearText()
        if (shouldClearQuoteAfterAccept(previous, chat.acceptedCount, quote, editor.submittedQuote)) quote = null
        editor.submittedImages.forEach(images::remove)
        editor.submitted = null
        editor.submittedQuote = null
        editor.submittedImages = emptyList()
        drafts.save(editor)
        if (unchanged && chat.acceptedCount > previous) pending?.follow?.invoke()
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
    val failedHistory = chat.connection == AgentConnection.Disconnected && chat.sessionId != null
    val welcome = !failedHistory && log.items.isEmpty() && !log.running && pending == 0 && log.queue.isEmpty() &&
        !chat.awaitingHistory && chat.connection != AgentConnection.Ended
    val pickerDirectory = actions.workspacePicker
    val canChoose = welcome && chat.canChooseWorkspace && !images.busy && actions.onWorkspace != null && pickerDirectory != null
    var pickingDirectory by remember(chat.activity.attachment, canChoose) { mutableStateOf(false) }
    val config = LocalConfiguration.current
    var details by remember(chat.activity.attachment) { mutableStateOf(false) }
    val pane = remember(chat.activity.attachment) { mutableStateOf(AgentPane.Info) }
    val presentation = detailPresentation(maxWidth.value, maxHeight.value)
    // The keyboard can recreate a details dialog or switch between page and panel.
    // Host its editor in the conversation so the first keystroke still reaches it.
    var renaming by remember(chat.activity.attachment, chat.id, chat.key, chat.instanceId) { mutableStateOf(false) }
    val canRename = actions.sessionNavigation && chat.key != null && chat.capabilities.rename &&
        actions.onRenameChat != null
    val requestRename: (() -> Unit)? = if (canRename) ({ renaming = true }) else null
    val beside = details && presentation == DetailPresentation.Panel
    val detailWidth = if (beside) panelWidth(maxWidth.value).dp else 0.dp
    val narrow = maxWidth - detailWidth < 540.dp
    val keyboard = with(LocalDensity.current) { WindowInsets.ime.getBottom(this).toDp() }
    val typingLandscape = keyboard > 0.dp && config.screenHeightDp < 480
    val modelInHeader = !typingLandscape && (!narrow || welcome)
    val context = LocalContext.current
    val uris = LocalUriHandler.current
    fun openWebPage(url: String) {
        if ((url.startsWith("https://") || url.startsWith("http://")) && ChatMarkdownParser.isSafeLinkUrl(url)) {
            runCatching { uris.openUri(url) }.onFailure {
                Toast.makeText(context, strings.stateLinkOpenFailed, Toast.LENGTH_SHORT).show()
            }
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
        if (permissions) actions.controls.onOpenMode() else actions.controls.onOpen()
    }
    val info = page.backends.singleOrNull { it.id == chat.backendId }
    // Active chats use the attachment-bound menu, including when the original
    // account differs from the current default. Roster callbacks reject chats.
    val chatSettings: (() -> Unit)? = actions.inventoryActions?.settings?.takeIf {
        page.history == null && chat.activity.panel == null
    }?.let { open -> { if (actions.ownsComposer(chat)) open() } }
    var choosingChannel by remember(chat.activity.attachment) { mutableStateOf(false) }
    val picker = actions.channelPicker
    val directory = actions.inventoryActions?.channelLabel
    val manageChannels = actions.inventoryActions?.channels
    // Only probe the directory while it is visible or needed to expose a channel-only model chip.
    val checkDirectory = picker != null && manageChannels != null && directory != null &&
        (controls || choosingChannel || !chat.hasModelPicker)
    val routeLabel = if (checkDirectory) directory?.invoke() else null
    val routes = picker != null && manageChannels != null &&
        (if (checkDirectory) routeLabel != null else info?.hasSharedChannels == true)
    val availableRoutes by rememberUpdatedState(routes)
    LaunchedEffect(routes) { if (!routes) choosingChannel = false }
    fun current() = actions.ownsComposer(chat) && actions.activity.canRunCommand(chat)
    fun chooseChannel() {
        if (!controls || !availableRoutes || !current()) return
        controls = false
        choosingChannel = true
    }
    val chatSignIn = actions.inventoryActions?.signIn
    if (choosingChannel && routes && picker != null && manageChannels != null) {
        fun valid() = choosingChannel && availableRoutes && current()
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
        }, login = if (chatSignIn == null) null else ({
            if (valid()) {
                choosingChannel = false
                chatSignIn()
            }
        }), dismiss = { choosingChannel = false }, manage = {
            if (valid()) {
                choosingChannel = false
                manageChannels()
            }
        }))
    }
    val modelChannel = chat.modelChannel(page.live)
    if (controls) {
        val name = modelChannel ?: if (chat.key == null && chat.sessionId == null && chat.backendId != "acp:pi")
            info?.activeChannel?.text("name") ?: routeLabel else null
        ControlsDialog(chat, strings, actions.controls, channel = name, backend = backend,
            permissionsFirst = permissionsFirst,
            busySendChoice = actions.busySendChoice, onBusySend = actions.onBusySend,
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
            if (chat.hasUsageInfo) {
                val usage = chat.timeline.usage
                val progress = agentContextFraction(usage.used, usage.max)
                val usageLabel = when {
                    progress != null -> strings.activityUsageContext + " · " + agentPercent(progress)
                    chat.hasContextInfo -> strings.activityUsageContext
                    else -> strings.activityUsage
                }
                DshSettingsSection(title = strings.nearbyThisChat) {
                    DshSettingsRow(
                        title = usageLabel,
                        modifier = Modifier.testTag("agent-attachment-usage"),
                        leading = { ChatGlyph(0xe0bd) },
                        onClick = {
                            picking = false
                            actions.activity.open(chat, AgentPanel.Usage)
                        },
                    )
                }
            }
        },
        current = { actions.ownsComposer(chat) && picking && (takesImages || takesFiles) && !chat.sending && !chat.configuring })

    val commandQuery = if (actions.palette != null && answer == null && quote == null && images.attachments.isEmpty())
        slashQuery(draft.text) else null
    val keyboardController = LocalSoftwareKeyboardController.current
    val commandScope = key(chat.activity.attachment, chat.activity.inputTurn, page.detection, palette) { rememberCoroutineScope() }
    var commandError by remember(commandScope, commandQuery) { mutableStateOf<String?>(null) }
    // Remember an exact command through argument edits and temporary picker
    // dismissal. A withdrawn CLI command is not a newly typed path or prompt.
    val commandName = slashQuery(draft.text)?.takeWhile { !it.isWhitespace() }?.takeIf { it.isNotEmpty() }
    val commandKind = commandName?.let { actions.palette?.resolve(chat, info, it) }
    var originalKind by remember(draft, commandName) { mutableStateOf<AgentCommandKind?>(null) }
    var withdrawn by remember(draft, commandName) { mutableStateOf(false) }
    val commandMissing = withdrawn || originalKind != null && commandKind != null && originalKind != commandKind
    SideEffect {
        if (commandMissing) withdrawn = true
        else if (commandKind != null && commandKind != AgentCommandKind.Unsupported && commandKind != AgentCommandKind.Unknown) {
            originalKind = commandKind
        }
    }
    fun commandCurrent() = commandScope.isActive && actions.ownsComposer(chat) && actions.activity.canUsePalette(chat) &&
        !expanded && !picking && !controls &&
        !choosingChannel && !goalEditor && inventory == null && !reviewing && !pickingDirectory &&
        quote == null && images.attachments.isEmpty() && !images.busy && !chat.sending && !chat.stopping &&
        !chat.configuring && answer == null && chat.timeline.permissions.isEmpty() && chat.timeline.questions.isEmpty()

    fun dispatch(name: String, selectedApp: Boolean? = null) {
        val source = actions.palette ?: return
        val query = slashQuery(draft.text) ?: return
        if (!actions.ownsComposer(chat)) return
        val picked = selectedApp != null
        val kind = source.resolve(chat, info, name)
        if (picked && (selectedApp != (kind == AgentCommandKind.App) || query != commandQuery)) return
        if (!picked && name == commandName && (commandMissing || originalKind != null && originalKind != kind)) {
            commandError = strings.stateCommandMissing
            return
        }
        val token = query.takeWhile { !it.isWhitespace() }
        val knownToken = picked && source.resolve(chat, info, token) in
            setOf(AgentCommandKind.App, AgentCommandKind.Vendor, AgentCommandKind.Argument, AgentCommandKind.OptionalArgument)
        val disposition = slashDisposition(query, kind, picked, !knownToken && draft.selection.end < draft.text.length)
        if (disposition == SlashDisposition.Ignore) return
        if (disposition == SlashDisposition.Prompt && kind == AgentCommandKind.Unknown) {
            submitPrompt()
            return
        }
        if (palette == null || !commandCurrent() || !draft.selection.collapsed ||
            disposition == SlashDisposition.Reject) {
            commandError = if (kind == AgentCommandKind.Unsupported) strings.stateCommandMissing else strings.stateCommandFailed
            return
        }
        commandError = null
        if (picked && name == commandName) {
            originalKind = kind
            withdrawn = false
        }
        if (disposition == SlashDisposition.Insert) {
            val result = agentCompletion(draft.text.toString(), draft.selection.end, name, !picked || knownToken)
            draft.edit { replace(0, length, result.text); placeCursorBeforeCharAt(result.caret) }
            focus.requestFocus()
            keyboardController?.show()
            return
        }
        val action = name.lowercase()
        if (kind != AgentCommandKind.App || action == "login" && chat.capabilities.login) {
            if (disposition == SlashDisposition.Execute) {
                draft.setTextAndPlaceCursorAtEnd("/" + if (kind == AgentCommandKind.App) action else name)
            }
            // A command must not take the busy-steer path, which can interrupt a running turn
            // or turn the dedicated /login request into an ordinary prompt.
            submitPrompt(command = true)
            return
        }
        if (action == "channel" && !availableRoutes || action == "login" && chatSignIn == null ||
            action == "goal" && actions.onGoal == null) {
            commandError = strings.stateCommandMissing
            return
        }
        val open: () -> Unit = when (action) {
            "new", "clear" -> ({ actions.onNew(chat.backendId) })
            "channel" -> ({ choosingChannel = true })
            "login" -> ({ chatSignIn?.invoke() })
            "model" -> ({ openControls() })
            "mode", "permissions", "approvals" -> ({ openControls(permissions = true) })
            "context", "usage", "cost" -> ({ actions.activity.open(chat, AgentPanel.Usage) })
            "agents" -> ({ actions.activity.open(chat, AgentPanel.Lanes) })
            "mcp" -> ({ inventory = InventoryPart.Mcp })
            "settings" -> ({ inventory = InventoryPart.Settings })
            "compact" -> ({ actions.activity.askCompact(chat) })
            "goal" -> ({ goalEditor = true })
            "init" -> ({ actions.onInit(chat) })
            "status" -> ({ details = true })
            "resume" -> ({ actions.onHistory(chat.backendId) })
            "terminal" -> ({ source.destination(chat, action, ::commandCurrent) })
            else -> { commandError = strings.stateCommandMissing; return }
        }
        draft.clearText()
        open()
    }

    fun send() {
        if (chat.stopping) return
        val query = slashQuery(draft.text)
        if (query == null || actions.palette == null || answer != null || quote != null || images.attachments.isNotEmpty()) {
            submitPrompt()
            return
        }
        // ChatComposer consumes hardware Enter during IME composition. A deliberate
        // button tap still belongs to the text currently displayed by the keyboard.
        if (query.isBlank()) return
        val token = query.takeWhile { !it.isWhitespace() }
        if (token == query && palette != null && commandCurrent() && draft.selection.collapsed && palette.pick()) return
        dispatch(token)
    }

    val turnLayout = rememberAgentTurnLayout(log.items, log.turns, log.running)
    val veiled = !welcome && turnLayout.items.isNotEmpty()
    val slideEnabled = actions.sessionNavigation && actions.quickPanelEnabled && page.history == null && chat.activity.panel == null &&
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
                onNavigateBack = if (actions.onOpenDrawer != null || actions.hideTopBarBack) null else actions.onLeaveChat,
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
                    failedHistory && log.items.isEmpty() -> Column(
                        Modifier.padding(contentPadding).padding(horizontal = 24.dp).testTag("agent-history-unavailable"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(chat.title?.takeIf { it.isNotBlank() } ?: strings.agentBackendHistoryTitle(backend),
                            style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (chat.previewExpired) {
                            Text(expiredPreviewText(strings), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (actions.sessionNavigation) {
                                TextButton({ actions.onHistory(chat.backendId) }, Modifier.testTag("agent-refresh-history")) {
                                    Text(strings.agentBackendHistory)
                                }
                            } else TextButton(actions.onLeaveChat) { Text(strings.commonBack) }
                        } else {
                            if (chat.codexCopy == null) Text(strings.agentBackendHistoryFailed, style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            actions.onOpenDrawer?.let { open ->
                                TextButton(onClick = open) { Text(strings.agentBackendHistoryTitle(backend)) }
                            }
                        }
                    }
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
                                val existing = draft.text.toString()
                                val merged = if (existing.isBlank()) it else "${existing.trimEnd()}\n\n$it"
                                draft.setTextAndPlaceCursorAtEnd(merged)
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
                        Text(if (chat.stopping) strings.chatStoppingTurn else strings.chatReplying, Modifier.padding(contentPadding))
                    else -> CompositionLocalProvider(
                        LocalChatSecondLook provides review,
                        LocalChatTurnLayout provides turnLayout,
                    ) {
                        val labels = remember(strings) { buildChatTimelineLabels(strings).copy(editAsDraft = true) }
                        val edit: ((UserChatItem) -> Unit)? = if (chat.canEditPrompt && page.history == null &&
                            !images.busy && !expanded && !details && !controls && !picking) {
                            val visit = key(editor, chat.activity.attachment) { rememberCoroutineScope() }
                            ({ item: UserChatItem ->
                                if (visit.isActive && actions.ownsComposer(chat) && actions.activity.ownsDraftEdit(chat, item) &&
                                    drafts.holdAndReplace(chat, editor, images, restoreChatDraft(item.text))) {
                                    pendingFollow = null
                                    focus.requestFocus()
                                    keyboardController?.show()
                                }
                            })
                        } else null
                        val stall = log.stall
                        val stallLabels = if (stall != null && log.running && !chat.stopping && chat.key != null &&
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
                        val liveLabels = if (chatSettings == null) stallLabels else stallLabels.copy(turnAction = { item ->
                            if (item.needsAgentAuthentication || chat.backendId == "codex" &&
                                item.kind in setOf("info", "warning") && "project_doc_max_bytes" in item.text) {
                                TurnAction(strings.commonSettings, true, chatSettings)
                            } else stallLabels.turnAction?.invoke(item)
                        })
                        ChatTimeline(
                            turnLayout.items, liveLabels,
                            Modifier.fillMaxSize().chatScrollEdges(timeline),
                            state = timeline,
                            contentPadding = contentPadding,
                            peerSelf = chat.backendId,
                            onEdit = edit,
                            replyMenu = agentReplyMenu(chat, actions) { sharing = it },
                            reader = ChatReaderSource(
                                owner = Triple(chat.draftKey, chat.key, chat.activity.attachment),
                                running = log.running, agent = true,
                                waiting = when {
                                    log.awaitingApproval -> strings.activityWaitingApproval
                                    log.awaitingAnswer -> strings.activityWaitingAnswer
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
            Column(Modifier.fillMaxWidth().testTag("agent-bottom-bar")) {
                val disconnected = chat.connection == AgentConnection.Disconnected
                if (failedHistory && log.items.isNotEmpty()) {
                    Row(
                        Modifier.padding(horizontal = DshSpace.floatInset, vertical = 4.dp)
                            .dshGlassSurface(DshThemeTokens.style.pillShape(30f), DshThemeTokens.surfaces.pill)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ChatGlyph(0xe073, size = 14, color = DshThemeTokens.colors.textTertiary)
                        Text(strings.agentBackendHistory + " · " + strings.agentModeReadOnly,
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val unknownRow = if (notice == AgentNotice.SubmitUnsure) {
                    val pending = drafts.outbox.pending(chat).filter {
                        it.id != null && it.matches(chat) && it.phase == DeliveryPhase.Unknown
                    }
                    pending.firstOrNull { it.id == chat.lastSubmissionId } ?: pending.firstOrNull()
                } else null
                val reviewSettings = notice is AgentNotice.ConfigUnconfirmed || notice == AgentNotice.ModelUnavailable ||
                    notice == AgentNotice.ModelRefused
                val reviewMode = (notice as? AgentNotice.ConfigUnconfirmed)?.setting == AgentSetting.MODE
                val authSettings = chatSettings?.takeIf {
                    notice is AgentNotice.Failed && isAgentAuthenticationFailure(notice.message)
                }
                if (!controls) NoticeBar(
                    notice.takeUnless { chat.previewExpired && it == AgentNotice.SessionChanged }, strings, actions.onDismissNotice,
                    onRetry = when {
                        authSettings != null -> authSettings
                        notice != null && bound?.id != null && actions.onRetrySend != null &&
                            bound.rejection?.notice === notice && bound.ownsRetry(chat) && !chat.sending &&
                            bound.matchesEditor(editor, images) -> ({
                            if (actions.ownsComposer(chat) && drafts.outbox.has(bound) &&
                                bound.ownsRetry(chat) && bound.matchesEditor(editor, images)) actions.onRetrySend.invoke(bound.id)
                        })
                        notice == AgentNotice.SubmitUnsure && unknownRow?.id != null &&
                            actions.onDelivery != null && !disconnected -> ({
                            actions.onDelivery.invoke(chat, unknownRow.id, false)
                        })
                        notice == AgentNotice.StopUnconfirmed && chat.connection == AgentConnection.Connected &&
                            !chat.sending && !chat.stopping && !chat.configuring -> actions.onReconnect
                        reviewSettings && chat.connection == AgentConnection.Connected &&
                            !chat.sending && !chat.stopping && !chat.configuring -> ({
                            if (current()) {
                                openControls(reviewMode)
                                if (!reviewMode && !chat.needsModelOptions) actions.controls.onRefresh()
                            }
                        })
                        (disconnected || chat.connection == AgentConnection.Ended) &&
                            (notice is AgentNotice.Failed || notice == AgentNotice.ChannelRestartFailed) -> actions.onReconnect
                        notice == AgentNotice.ConfigReadFailed && !chat.configuring -> actions.controls.onRefresh
                        else -> null
                    },
                    retryLabel = when {
                        authSettings != null -> strings.commonSettings
                        notice == AgentNotice.SubmitUnsure && unknownRow != null -> strings.chatCheckDelivery
                        notice == AgentNotice.StopUnconfirmed -> strings.androidShellRefresh
                        disconnected && chat.key != null -> strings.remoteReconnect
                        reviewSettings -> if (reviewMode) strings.agentControlMode else strings.agentControlModel
                        else -> strings.commonRetry
                    },
                )
                if (disconnected && chat.sessionId == null && chat.createTooManySessions && actions.onManageLiveSessions != null) {
                    Box(Modifier.padding(horizontal = DshSpace.floatInset, vertical = 4.dp)) {
                        ChatComposerAction(
                            strings.agentLiveTitle, 0xe0a3,
                            Modifier.testTag("agent-manage-live"),
                            onClick = actions.onManageLiveSessions,
                        )
                    }
                }
                if (disconnected && chat.codexCopy != null) {
                    CodexCopyBar(chat, chat.codexCopy, strings, actions, minOf(280.dp, available * 0.45f))
                } else if (disconnected && !chat.previewExpired && notice == AgentNotice.SessionChanged && actions.sessionNavigation) {
                    Box(Modifier.padding(horizontal = DshSpace.floatInset, vertical = 4.dp)) {
                        ChatComposerAction(
                            strings.agentBackendHistory, 0xe0ae,
                            Modifier.testTag("agent-refresh-history"),
                        ) { actions.onHistory(chat.backendId) }
                    }
                } else if (disconnected && !chat.previewExpired && notice !is AgentNotice.Failed) {
                    AgentReadError(if (failedHistory) strings.chatReadFailed else strings.agentBackendOffline, strings, actions.onReconnect)
                }
                if (!typingLandscape && log.todos.isNotEmpty()) actions.checklist?.invoke(log.todos, log.running)
                if (!typingLandscape && log.goal != null) AgentGoalStrip(chat, log.goal, strings, actions) { goalEditor = true }
                Requests(chat, strings, actions, minOf(320.dp, available * 0.45f))
                val showShelf = !expanded && !controls && !details
                attachFailure?.let { reason ->
                    val message = when (reason) {
                        ChatAttachmentFailure.CountLimit -> strings.hiveFilesTooMany(MaxChatImages.toLong())
                        ChatAttachmentFailure.SizeLimit -> strings.agentImagesTooLarge
                        ChatAttachmentFailure.CameraPermission, ChatAttachmentFailure.ReadFailed -> strings.hiveFilesFailed
                    }
                    Surface(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        shape = DshThemeTokens.style.cardShape(),
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(message, Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall)
                            TextButton({ attachFailure = null }) { Text(strings.commonClose) }
                        }
                    }
                }
                ChatComposerActions(leading = {
                    if (!typingLandscape && !welcome && chat.showsMode) {
                        AgentControlChip(chat, strings, mode = true, channelAvailable = routes,
                            onReset = ::resetMode, onOpen = { openControls(permissions = true) })
                    }
                }) {
                    if (showShelf) AgentSavedInputs(chat, strings, actions, drafts, editor, images, notice)
                    if (!details && !typingLandscape) {
                        val covered = showShelf && log.queue.isNotEmpty() && log.queue.all { item ->
                            drafts.outbox.shown(chat).any { row -> row.id == item.id && row.matches(chat) }
                        }
                        AgentActivityBar(chat, strings, actions.activity, showQueue = !covered)
                    }
                }
                (if (commandMissing) strings.stateCommandMissing else commandError)?.let { Text(it, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp).testTag("agent-command-error")) }
                if (commandQuery != null && palette != null && draft.selection.collapsed &&
                    chat.timeline.permissions.isEmpty() && chat.timeline.questions.isEmpty()) {
                    // An exact optional command already has everything it needs. Enter and Send submit
                    // it, while tapping its row or choosing a different candidate still completes the token.
                    val allowDefault = !commandMissing && commandKind != AgentCommandKind.OptionalArgument
                    palette.Candidates(chat, info, draft, commandQuery, allowDefault = allowDefault, current = {
                        commandCurrent() && draft.selection.collapsed &&
                            slashQuery(draft.text) == commandQuery
                    }) { name, app -> dispatch(name, app) }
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
                            chat.stopping -> strings.chatStoppingTurn
                            log.permissions.isNotEmpty() -> null
                            answer != null -> strings.chatAnswerHint
                            log.questions.isNotEmpty() -> strings.commonWaitingAnswer
                            else -> null
                        },
                        runningHint = when {
                            actions.busySteer && chat.steers -> strings.chatGeneratingSteerHint
                            actions.busySteer && actions.onInterrupt != null -> strings.agentRunningHintInterrupt
                            chat.takesInputNow -> strings.agentRunningHintQueue
                            actions.onInterrupt != null -> strings.agentRunningHintBusy
                            else -> strings.agentBackendBusy
                        },
                        onSend = { send() },
                        sendMenu = sendMenu,
                        onSendOptions = if (commandQuery == null && turn != null &&
                            (canSelect || actions.onInterrupt != null) && !images.busy) {
                            { menu = AgentSendMenu(turn, draft.text.toString(), images.attachments.map { it.id }, quote) }
                        } else null,
                        onStop = { if (actions.ownsComposer(chat)) actions.onStop() },
                        status = ChatComposerStatus(
                            // An ended session takes the next message by resuming first.
                            connected = chat.connection == AgentConnection.Connected || chat.connection == AgentConnection.Ended,
                            sessionReady = chat.connection != AgentConnection.Opening,
                            running = chat.timeline.running,
                            busy = chat.sending || chat.stopping || chat.configuring || images.busy ||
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
    CompositionLocalProvider(LocalAgentModelChannel provides modelChannel) {
        AgentActivityHost(chat, strings, actions.activity, actions.loadImage)
        AgentConversationPanel(slide, chat, backend, strings, actions, ::openControls, transfer, pane, requestRename)
        if (details) {
            // A lane or usage action opens the activity surface hosted by the composer.
            if (chat.activity.panel != null || page.history != null) {
                LaunchedEffect(chat.activity.panel, page.history) { details = false }
            } else {
                AgentDetails(presentation, Modifier.align(Alignment.CenterEnd).width(detailWidth),
                    chat, backend, strings, actions, ::openControls, transfer, pane, requestRename) { details = false }
            }
        }
    }
    if (renaming) {
        val rename = actions.onRenameChat
        if (canRename && rename != null && (details || slide.visible)) {
            AgentRenameDialog(chat.title.orEmpty(), strings, "agent-pane-rename", { renaming = false }) { next ->
                if (actions.ownsComposer(chat)) rename(chat, next)
            }
        } else SideEffect { renaming = false }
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
    val choices = permissionChoices(request)
    fun respond(choice: Pair<AgentPermissionDecision, String?>) {
        if (enabled && actions.ownsRequest(request.ticket)) {
            actions.onRespond(request.requestId, choice.first, choice.second)
        }
    }
    fun option(choice: Pair<AgentPermissionDecision, String?>) =
        request.choices.firstOrNull { it.id == choice.second }?.label
    if (request.piQuestion) {
        val surfaces = DshThemeTokens.surfaces
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            shape = style.cardShape(),
            color = surfaces.card.effectiveFill(surfaces.blurEnabled),
            border = BorderStroke(style.borderWidth, surfaces.card.hairline),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(request.title, style = MaterialTheme.typography.titleMedium)
                request.description?.takeIf { it != request.title }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                request.detail?.takeIf { it != request.title && it != request.description }?.let {
                    ChatToolInput(it, strings, request.command)
                }
                // Even a single choice or a negative answer has its own label and exact option id.
                for (choice in choices) {
                    OutlinedButton({ respond(choice) }, Modifier.fillMaxWidth(), enabled = enabled, shape = style.cardShape()) {
                        Text(option(choice) ?: strings.commonCancel)
                    }
                }
            }
        }
        return
    }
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
                ChatToolInput(detail, strings, request.command)
            }
            if (reason != null && reason != request.detail) {
                Text(reason, style = MaterialTheme.typography.bodySmall, color = colors.textTertiary)
            }
            val reject = choices.filter { it.first == AgentPermissionDecision.REJECT }
            val once = choices.filter { it.first == AgentPermissionDecision.ALLOW_ONCE }
            if (reject.size == 1 && once.size == 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton({ respond(reject.single()) }, Modifier.weight(1f), enabled = enabled,
                        shape = style.cardShape()) {
                        Text(strings.chatDecline)
                    }
                    Button({ respond(once.single()) }, Modifier.weight(1f), enabled = enabled, shape = style.cardShape()) {
                        Text(strings.chatAllowOnce)
                    }
                }
            } else {
                // A backend can offer multiple choices of one kind, each with its own scope.
                for (choice in reject) OutlinedButton({ respond(choice) }, Modifier.fillMaxWidth(), enabled = enabled,
                    shape = style.cardShape()) {
                    Text(if (reject.size > 1) option(choice) ?: strings.chatDecline else strings.chatDecline)
                }
                for (choice in once) Button({ respond(choice) }, Modifier.fillMaxWidth(), enabled = enabled,
                    shape = style.cardShape()) {
                    Text(if (once.size > 1) option(choice) ?: strings.chatAllowOnce else strings.chatAllowOnce)
                }
            }
            for (choice in choices.filter { it.first == AgentPermissionDecision.ALLOW_ALWAYS }) {
                FilledTonalButton({ respond(choice) }, Modifier.fillMaxWidth().testTag("approval-allow-always"),
                    enabled = enabled, shape = style.cardShape()) {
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
                    .testTag("approval-allow-session"), enabled = ready, shape = style.pillShape(40f)) {
                    Text(strings.chatAllowSessionBypass, color = if (ready) DshThemeTokens.colors.warning else Color.Unspecified)
                }
                if (confirm) AlertDialog(
                    onDismissRequest = { confirm = false },
                    shape = style.groupShape(),
                    containerColor = DshThemeTokens.surfaces.sheet.fallbackFill,
                    tonalElevation = 0.dp,
                    title = { Text(strings.riskAllowForChatTitle) },
                    text = {
                        Column {
                            Text(strings.riskAllowForChatBody)
                            AskGuideLink(GuideTopic.AllowForChat, strings.riskAskAi) { confirm = false }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                if (ready && confirm && actions.ownsRequest(request.ticket)) {
                                    confirm = false
                                    allow(chat, request, true)
                                }
                            },
                            modifier = Modifier.testTag("risk-confirm"),
                            shape = DshShapeTokens.radiusMd,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.danger,
                                contentColor = colors.onDanger,
                            ),
                        ) { Text(strings.riskAllowForChatAction) }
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
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    var selected by remember(request.requestId) { mutableStateOf(List(request.questions.size) { emptyList<String>() }) }
    var custom by remember(request.requestId) { mutableStateOf(List(request.questions.size) { "" }) }
    val complete = request.questions.indices.all { selected[it].isNotEmpty() || custom[it].isNotBlank() }
    val heading = if (request.questions.size > 1) {
        strings.chatQuestionsTitle(request.questions.size.toLong())
    } else {
        strings.chatOneQuestion
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = style.cardShape(),
        color = surfaces.card.effectiveFill(surfaces.blurEnabled),
        border = BorderStroke(style.borderWidth, surfaces.card.hairline),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChatGlyph(0xe04e, size = 20, color = MaterialTheme.colorScheme.primary)
                Text(heading, style = MaterialTheme.typography.titleMedium)
            }
            request.questions.forEachIndexed { index, item ->
                item.header?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(item.question, style = MaterialTheme.typography.titleSmall)
                item.detail?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                for (option in item.options) {
                    val chosen = option.label in selected[index]
                    val scheme = MaterialTheme.colorScheme
                    val optionShape = DshShapeTokens.radiusMd
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .background(
                                if (chosen) scheme.primaryContainer.copy(alpha = 0.55f) else Color.Transparent,
                                optionShape,
                            )
                            .border(
                                width = if (chosen) 1.dp else 0.5.dp,
                                color = if (chosen) scheme.primary else scheme.outlineVariant.copy(alpha = 0.7f),
                                shape = optionShape,
                            )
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
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.multiSelect) {
                            Checkbox(chosen, null, enabled = enabled)
                        } else {
                            RadioButton(chosen, null, enabled = enabled)
                        }
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(option.label)
                            option.description?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (request.allowsFreeText || item.options.isEmpty()) {
                    OutlinedTextField(
                        value = custom[index],
                        shape = DshShapeTokens.radiusMd,
                        onValueChange = { text ->
                            custom = custom.mapIndexed { i, old -> if (i == index) text else old }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = enabled,
                        label = { Text(strings.commonOther) },
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    { answer(null) },
                    Modifier.weight(1f),
                    enabled = enabled,
                    shape = style.cardShape(),
                ) {
                    Text(strings.commonCancel)
                }
                Button(
                    {
                        answer(
                            request.questions.indices.map {
                                AgentQuestionAnswer(selected[it], custom[it].ifBlank { null })
                            },
                        )
                    },
                    Modifier.weight(1f),
                    enabled = enabled && complete,
                    shape = style.cardShape(),
                ) { Text(strings.chatSubmit) }
            }
        }
    }
}
