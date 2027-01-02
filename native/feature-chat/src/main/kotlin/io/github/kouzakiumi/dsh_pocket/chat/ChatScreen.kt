package io.github.kouzakiumi.dsh_pocket.chat

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.desktopAgents
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewScheduleTitle
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.dshGlassSurface
import io.github.kouzakiumi.dsh_pocket.core.design.dshShadows
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelSelect
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatViewChatDetails
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.speechCallTile
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatBackToBottom
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatChats
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatWaitingBackToBottom
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatWaitingCount
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAnswerMode
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatMessageMode
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClose
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonNewChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hubSessionLoadEarlier
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.remoteSignInAgain
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateChatEarlierHistoryFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateLoading
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.core.protocol.PromptMode
import io.github.kouzakiumi.dsh_pocket.core.protocol.ContinuedQuestion
import io.github.kouzakiumi.dsh_pocket.core.protocol.QuestionAnswer
import io.github.kouzakiumi.dsh_pocket.core.protocol.QuestionTimeoutListener
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.FileAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.NoticeChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Event callbacks owned by the integrator layer (no network, ViewModel, or Activity inside). */
@Immutable
data class ChatScreenCallbacks(
    val onSend: (ChatDraftSubmission) -> Unit,
    val onQuestionEdit: (PendingHostRequest) -> Unit = {},
    val onDraftAnswer: ((PendingHostRequest, ChatDraftSubmission) -> Unit)? = null,
    val onHoldQuestion: (suspend (PendingHostRequest) -> Boolean)? = null,
    val onWatchQuestionTimeout: ((PendingHostRequest, QuestionTimeoutListener) -> Closeable?)? = null,
    val onClaimQuestionWait: ((PendingHostRequest, QuestionTimeoutListener) -> Closeable?)? = null,
    val onAnswerContinued: (ContinuedQuestion, List<QuestionAnswer>) -> Unit = { _, _ -> },
    val onDraftChanged: (String) -> Unit = {},
    val onStop: () -> Unit = {},
    val onRespond: (PendingHostRequest, HostOutcome) -> Unit = { _, _ -> },
    val onAllowForChat: ((PendingHostRequest) -> Unit)? = null,
    val turnAction: ((NoticeChatItem) -> TurnAction?)? = null,
    val onRetry: (() -> Unit)? = null,
    val onReconnect: (() -> Unit)? = null,
    val onSignInAgain: (() -> Unit)? = null,
    val onLoadHistory: (() -> Unit)? = null,
    val onOpenDrawer: (() -> Unit)? = null,
    val onNavigateBack: (() -> Unit)? = null,
    val onNewChat: (() -> Unit)? = null,
    val onAddAttachment: (() -> Unit)? = null,
    val onRemoveAttachment: (String) -> Unit = {},
    val onReceiveImages: ((List<Uri>) -> Unit)? = null,
    val onQuote: ((String) -> Unit)? = null,
    val onRemoveQuote: (() -> Unit)? = null,
    val onFork: ((AssistantChatItem) -> Unit)? = null,
    val onEdit: ((UserChatItem) -> Unit)? = null,
    val onLink: (String) -> Unit = {},
    val onImage: (String) -> Unit = {},
    val onTool: ((ToolChatItem) -> Unit)? = null,
    val onNotice: ((NoticeChatItem) -> Unit)? = null,
    val onFileChange: ((ChatFileChange) -> Unit)? = null,
    val onImageAttachment: ((ImageAttachment) -> Unit)? = null,
    val onFileAttachment: ((FileAttachment) -> Unit)? = null,
    val loadImage: (suspend (ImageAttachment) -> ByteArray)? = null,
    /** Stable for one live registration so a menu cannot submit to a replacement host. */
    val onSendOptions: ((ChatDraftSubmission, PromptMode) -> Unit)? = null,
    val onSlashQuery: ((String?) -> Unit)? = null,
    val voice: ChatComposerVoice? = null,
    val onDismissError: (() -> Unit)? = null,
    val replyActions: (@Composable (AssistantChatItem) -> Unit)? = null,
    val onOpenDetails: (() -> Unit)? = null,
    val onCall: (() -> Unit)? = null,
    val onHive: (() -> Unit)? = null,
    val headerActions: (@Composable () -> Unit)? = null,
    val schedule: (@Composable () -> Unit)? = null,
    val compactHeaderModel: Boolean = false,
    val modelPicker: (@Composable () -> Unit)? = null,
    val progressDock: (@Composable () -> Unit)? = null,
    val queuedPrompts: (@Composable () -> Unit)? = null,
    val workspaceCwd: String? = null,
    val onWorkspaceFile: ((String) -> Unit)? = null,
    val showRequests: Boolean = true,
    val onEditor: ((TextFieldState?) -> Unit)? = null,
    val placeholder: String? = null,
    val onPreviewKey: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean)? = null,
    val onExpand: ((Boolean) -> Unit)? = null,
    val onPickMention: (() -> Boolean)? = null,
    val turnFootnotes: ChatTurnFootnotes? = null,
    val replyMenu: ChatReplyMenu? = null,
    val reader: ChatReaderSource? = null,
    /** Changes when a retired conversation is replaced, even if the login and session ID match. */
    val editorOwner: Any? = null,
    val onInterruptAndSend: ((ChatDraftSubmission) -> Unit)? = null,
    val balanceBanner: (@Composable () -> Unit)? = null,
    val composerBanners: (@Composable () -> Unit)? = null,
    val onVisualReply: ((AssistantChatItem, String) -> Unit)? = null,
    val onSelectModel: (() -> Unit)? = null,
    /** A press may finish only on the same error, even when the next one has identical text. */
    val statusActionKey: Any? = null,
    /** Only a rejected send supplies a draft. All other status actions are independent of the editor. */
    val retryDraft: ChatDraftSubmission? = null,
)

/** Stable test tags for Compose UI regressions. */
object ChatScreenTags {
    const val Root = "chat-screen"
    const val TopBar = "chat-top-bar"
    const val Back = "chat-nav-back"
    const val Drawer = "chat-nav-drawer"
    const val NewChat = "chat-new-chat"
    const val StatusBanner = "chat-status-banner"
    const val StatusRetry = "chat-status-retry"
    const val StatusSelectModel = "chat-status-select-model"
    const val StatusSignIn = "chat-status-sign-in"
    const val StatusDismiss = "chat-status-dismiss"
    const val HistoryHeader = "chat-history-header"
    const val HistoryLoad = "chat-history-load"
    const val HistoryRetry = "chat-history-retry"
    const val RequestsContainer = "chat-requests-container"
    const val JumpToBottom = "chat-jump-to-bottom"
}

/**
 * Integrated pure-Compose chat screen combining the top bar, connection/error/retry banner,
 * earlier-history pagination row, [ChatTimeline], pending [ChatRequestCard] stack, and
 * [ChatComposer].
 *
 * - Owns no network client, `ViewModel`, or `Activity`.
 * - Never clears the editable draft on send tap or failure; only clears once the caller advances
 *   [ChatScreenState.draftClearToken] and the current editor text still matches what was sent.
 * - Zero `PlatformView`, zero hardcoded user-visible prose.
 */
@Composable
fun ChatScreen(
    state: ChatScreenState,
    strings: L10n,
    callbacks: ChatScreenCallbacks,
    modifier: Modifier = Modifier,
    timeline: ChatTimelineState? = null,
) {
    val timelineLabels = remember(strings) { buildChatTimelineLabels(strings) }
    val composerLabels = remember(strings) { ChatComposerLabels.from(strings) }
    val banner = remember(state, strings) { chatScreenBanner(state, strings) }

    key(state.sessionKey, callbacks.editorOwner) {
        // An old IME action must never pick up the new conversation's callbacks or attachments.
        val currentState by rememberUpdatedState(state)
        val currentCallbacks by rememberUpdatedState(callbacks)
        // A refused handshake needs manual sign-in. Leave the text intact, but release
        // the focused editor so the IME cannot pan the only recovery action off screen.
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(state.connection) {
            if (state.connection == ChatConnectionState.SignInRequired) {
                focus.clearFocus(force = true)
                keyboard?.hide()
            }
        }
        val signedOut = state.connection == ChatConnectionState.SignInRequired
        var selectedChange by remember(signedOut) { mutableStateOf<ChatDiffSelection?>(null) }
        // The conversation owns rotation recovery. Keep large drafts and shared content out of Bundles.
        val draftState = remember { TextFieldState(initialText = state.initialDraft) }
        val attached = remember { AtomicBoolean(true) }
        androidx.compose.runtime.DisposableEffect(draftState) {
            currentCallbacks.onEditor?.invoke(draftState)
            onDispose {
                attached.set(false)
                currentCallbacks.onEditor?.invoke(null)
            }
        }
        // Dictation and slash completion replace only the field. The timeline, quote,
        // IME focus and in-flight request cards keep their session identity.
        var appliedRevision by remember { mutableIntStateOf(state.draftRevision) }
        LaunchedEffect(state.draftRevision) {
            if (appliedRevision != state.draftRevision) {
                appliedRevision = state.draftRevision
                draftState.setTextAndPlaceCursorAtEnd(state.initialDraft)
            }
        }
        LaunchedEffect(draftState) {
            androidx.compose.runtime.snapshotFlow { draftState.text.toString() }.collect {
                if (attached.get()) currentCallbacks.onDraftChanged(it)
            }
        }
        val timelineState = timeline ?: rememberChatTimelineState()
        val density = LocalDensity.current.density
        val cursor = state.history.oldestSeq
        var requestedHistory by remember(timelineState, cursor) { mutableStateOf(false) }
        // One automatic request per log cursor. A metadata-only page can advance the
        // cursor without changing any messages. A stalled fetch needs a manual retry.
        LaunchedEffect(timelineState, cursor) {
            if (cursor == null) return@LaunchedEffect
            androidx.compose.runtime.withFrameNanos { } // Let the committed page reach the viewport.
            androidx.compose.runtime.snapshotFlow {
                val screen = currentState
                val history = screen.history
                screen.connection == ChatConnectionState.Connected && screen.sessionReady &&
                    history.oldestSeq == cursor && history.hasMore && !history.loading && history.error == null &&
                    currentCallbacks.onLoadHistory != null &&
                    timelineState.nearHistoryStart(screen.items.firstOrNull()?.key, density)
            }.first { it }
            if (attached.get()) {
                requestedHistory = true
                currentCallbacks.onLoadHistory?.invoke()
            }
        }
        val commandDraft by remember(draftState) {
            derivedStateOf { draftState.text.firstOrNull { !it.isWhitespace() } == '/' }
        }
        val sendVisualReply = callbacks.onVisualReply
        val inlineBridge = remember { ChatInlineBridge() }
        val visualOwner = if ((sendVisualReply != null || !commandDraft) && LocalChatPreferences.current.visualReplies)
            state.answerableReply() else null
        var localQuote by remember { mutableStateOf(state.quote) }
        val answer = if (callbacks.onDraftAnswer != null && callbacks.showRequests)
            state.composerQuestion(localQuote) else null
        val waitHint = chatPendingHint(state.pendingRequests, strings, answer != null)
        val modeLabel = when {
            answer != null -> strings.chatAnswerMode
            state.pendingRequests.any { it.event is UserQuestionRequestedEvent } -> strings.chatMessageMode
            else -> null
        }
        // Attaching a timer must not claim an already restored draft as a new edit.
        LaunchedEffect(draftState, answer) {
            val request = (answer?.event as? UserQuestionRequestedEvent)?.request
            if (answer != null && request?.timed == true) {
                androidx.compose.runtime.snapshotFlow { draftState.text.toString() }.drop(1).collect {
                    if (currentState.composerQuestion(localQuote) === answer) currentCallbacks.onQuestionEdit(answer)
                }
            }
        }
        var lastSubmittedDraft by remember { mutableStateOf<String?>(null) }
        var followOnAcceptance by remember(timelineState) { mutableStateOf<(suspend () -> Unit)?>(null) }
        var lastSubmittedQuote by remember { mutableStateOf<String?>(null) }
        var lastClearToken by remember { mutableIntStateOf(state.draftClearToken) }

        LaunchedEffect(state.quote) {
            localQuote = state.quote
        }

        LaunchedEffect(state.draftClearToken) {
            val nextToken = state.draftClearToken
            val prevToken = lastClearToken
            lastClearToken = nextToken
            val returnToBottom = nextToken > prevToken && lastSubmittedDraft != null
            if (shouldClearDraftAfterAccept(prevToken, nextToken, draftState.text.toString(), lastSubmittedDraft)) {
                draftState.clearText()
                lastSubmittedDraft = null
            }
            if (shouldClearQuoteAfterAccept(prevToken, nextToken, localQuote, lastSubmittedQuote)) {
                if (currentState.quote == null) {
                    localQuote = null
                }
                lastSubmittedQuote = null
            }
            val follow = followOnAcceptance
            followOnAcceptance = null
            if (returnToBottom) follow?.invoke()
        }

        fun currentDraft() = if (attached.get() && appliedRevision == currentState.draftRevision &&
            lastClearToken == currentState.draftClearToken) {
            chatDraftSubmission(currentState, draftState.text.toString(), localQuote)
        } else null
        fun submitted(draft: ChatDraftSubmission) {
            followOnAcceptance = timelineState.followOnAcceptance()
            lastSubmittedDraft = draft.text
            lastSubmittedQuote = draft.quote
        }
        fun retryAction(): (() -> Unit)? {
            val retry = callbacks.onRetry ?: return null
            val expected = callbacks.retryDraft ?: return retry
            // The editor and quote can change before the shell receives its next draft callback.
            if (currentDraft() != expected) return null
            return {
                if (currentCallbacks.statusActionKey === callbacks.statusActionKey &&
                    currentCallbacks.retryDraft == expected && currentDraft() == expected) {
                    submitted(expected)
                    retry()
                }
            }
        }
        val submitDraft: () -> Unit = {
            if (attached.get() && currentCallbacks.onPickMention?.invoke() != true) currentDraft()?.let {
                submitted(it)
                // Slash commands and explicit queue/steer actions retain their own paths.
                if (answer != null && !it.text.trimStart().startsWith("/")) {
                    if (currentState.composerQuestion(it.quote) === answer) currentCallbacks.onDraftAnswer?.invoke(answer, it)
                } else currentCallbacks.onSend(it)
            }
        }

        // A bare slash command uses its own action path, never a prompt delivery mode.
        val options = callbacks.onSendOptions?.takeIf {
            state.running && !state.stopping && !state.busy && state.sendAllowed &&
                (!commandDraft || localQuote != null || state.attachments.isNotEmpty())
        }
        val interrupt = callbacks.onInterruptAndSend
        var held by remember(options, interrupt, state.draftRevision, state.draftClearToken) {
            mutableStateOf<ChatDraftSubmission?>(null)
        }
        val sendMenu = if (options != null) held?.let { draft ->
            fun dismiss() { if (held === draft) held = null }
            fun current(): Boolean {
                val now = currentState
                return held === draft && currentCallbacks.onSendOptions === options && now.sessionKey == state.sessionKey &&
                    currentCallbacks.onInterruptAndSend === interrupt &&
                    now.running && !now.stopping && appliedRevision == now.draftRevision &&
                    now.draftRevision == state.draftRevision && now.draftClearToken == state.draftClearToken &&
                    currentDraft() == draft
            }
            fun choose(mode: PromptMode?) {
                val valid = current()
                dismiss()
                if (!valid) return
                submitted(draft)
                if (mode == null) interrupt?.invoke(draft) else options(draft, mode)
            }
            fun dictate() {
                val valid = current()
                dismiss()
                val voice = currentCallbacks.voice
                if (valid && voice?.state == ComposerVoiceState.Idle) {
                    focus.clearFocus()
                    voice.onStart(false)
                }
            }
            if (!current()) {
                androidx.compose.runtime.SideEffect { dismiss() }
                null
            } else ChatSendMenu(strings, ::dismiss,
                onSteer = { choose(PromptMode.STEER) },
                onInterrupt = if (interrupt != null) ({ choose(null) }) else null,
                onQueue = { choose(PromptMode.QUEUE) },
                onDictate = if (callbacks.voice?.state == ComposerVoiceState.Idle) ::dictate else null)
        } else null

        val colors = MaterialTheme.colorScheme

        androidx.compose.runtime.CompositionLocalProvider(LocalChatInlineBridge provides inlineBridge) {
        ChatScreenContent(
            modifier = modifier
                .fillMaxSize()
                .testTag(ChatScreenTags.Root),
            change = selectedChange,
            openChange = if (signedOut || callbacks.onFileChange != null) null else { change ->
                if (state.sessionKey == currentState.sessionKey && currentState.connection != ChatConnectionState.SignInRequired) {
                    focus.clearFocus(force = true)
                    keyboard?.hide()
                    selectedChange = change
                }
            },
            strings = strings,
            onClose = { selectedChange = null },
        ) { narrow ->
            val viewport = currentChatViewport(narrow)
            val localDrafts = remember(state.sessionKey) { QuestionDraftStore() }
            val draftStore = state.questionDrafts ?: localDrafts
            LaunchedEffect(draftStore, state.pendingRequests) {
                draftStore.retainOnly(state.pendingRequests)
            }
            val requestActions = if (currentCallbacks.showRequests) {
                val holdAction = currentCallbacks.onHoldQuestion
                val watchAction = currentCallbacks.onWatchQuestionTimeout
                val claimWaitAction = currentCallbacks.onClaimQuestionWait
                val allowAction = callbacks.onAllowForChat
                ChatTimelineRequestActions(
                    requests = state.pendingRequests,
                    continued = state.continuedQuestions,
                    enabled = state.canRespondRequests,
                    strings = strings,
                    draftStore = draftStore,
                    onQuestionEdit = { ticket -> currentCallbacks.onQuestionEdit(ticket) },
                    onAllowForChat = if (allowAction != null) ({ ticket -> allowAction(ticket) }) else null,
                    onRespond = { ticket, outcome -> currentCallbacks.onRespond(ticket, outcome) },
                    onAnswerContinued = { question, answers -> currentCallbacks.onAnswerContinued(question, answers) },
                    onHold = if (holdAction != null) ({ ticket -> holdAction(ticket) }) else null,
                    watchTimeout = if (watchAction != null) ({ ticket, listener -> watchAction(ticket, listener) }) else null,
                    claimWait = if (claimWaitAction != null) ({ ticket, listener -> claimWaitAction(ticket, listener) }) else null,
                    busyResetToken = state.statusError,
                )
            } else null

            val veiled = state.items.isNotEmpty() || state.backgroundTasks.isNotEmpty()
            ChatChromeFrame(
                timelineState = timelineState,
                veiled = veiled,
                hideHeader = viewport.hideHeader,
                sessionKey = state.sessionKey,
                showJump = timelineState.showJump && veiled,
                jumpContent = { jumpModifier ->
                    ChatJumpToBottom(timelineState, strings, state.pendingRequests.size, jumpModifier)
                },
                header = {
                    ChatTopBar(
                        onTitle = callbacks.onOpenDetails, onHive = callbacks.onHive, onCall = callbacks.onCall,
                        modelPicker = callbacks.modelPicker, headerActions = callbacks.headerActions, schedule = callbacks.schedule,
                        compactModel = callbacks.compactHeaderModel || !viewport.composerOpens,
                        state = state,
                        strings = strings,
                        onNavigateBack = callbacks.onNavigateBack?.let { back ->
                            {
                                // Leaving a private chat must not leave its keyboard over
                                // the Hive room or swallow the next system Back.
                                focus.clearFocus(force = true)
                                keyboard?.hide()
                                back()
                            }
                        },
                        onOpenDrawer = callbacks.onOpenDrawer,
                        onNewChat = callbacks.onNewChat,
                    )
                },
                bottom = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (banner != null) key(callbacks.statusActionKey, callbacks.retryDraft != null) {
                            Box(
                                Modifier.fillMaxWidth()
                                    .padding(horizontal = DshSpace.floatInset, vertical = DshSpace.xs),
                            ) {
                                ChatStatusBanner(
                                    banner = banner,
                                    strings = strings,
                                    onAction = when (banner.action) {
                                        ChatBannerAction.SignIn -> callbacks.onSignInAgain
                                        ChatBannerAction.Reconnect -> callbacks.onReconnect ?: callbacks.onRetry
                                        ChatBannerAction.Retry -> retryAction()
                                        ChatBannerAction.SelectModel -> callbacks.onSelectModel
                                        null -> null
                                    },
                                    onDismiss = callbacks.onDismissError,
                                )
                            }
                        }
                        if (state.connection == ChatConnectionState.Connected) callbacks.balanceBanner?.invoke()
                        val activeComposerBanners = callbacks.composerBanners ?: inlineBridge.composerBanners
                        activeComposerBanners?.let { banners ->
                            Box(
                                Modifier.fillMaxWidth()
                                    .padding(horizontal = DshSpace.floatInset, vertical = DshSpace.xs),
                            ) { banners() }
                        }
                        androidx.compose.runtime.CompositionLocalProvider(LocalChatQuote provides localQuote) {
                            currentCallbacks.queuedPrompts?.invoke()
                        }
                        if (!viewport.hideHeader) currentCallbacks.progressDock?.invoke()
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = DshSpace.floatInset,
                                    end = DshSpace.floatInset,
                                    top = DshSpace.xs,
                                    bottom = DshSpace.sm,
                                ),
                        ) {
                            ChatComposer(
                                draft = draftState,
                                labels = composerLabels,
                                onSend = submitDraft,
                                onStop = callbacks.onStop,
                        status = state.composerStatus(),
                        attachments = state.attachments,
                        onRemoveAttachment = callbacks.onRemoveAttachment,
                        quote = localQuote,
                        onRemoveQuote = {
                            localQuote = null
                            currentCallbacks.onRemoveQuote?.invoke()
                        },
                        onPlus = callbacks.onAddAttachment,
                        sendMenu = sendMenu,
                        onSendOptions = if (options == null) null else ({
                            if (attached.get() && currentCallbacks.onSendOptions === options && currentState.running &&
                                !currentState.stopping && appliedRevision == currentState.draftRevision
                            ) held = currentDraft()
                        }),
                        voice = callbacks.voice,
                        onSlashQuery = callbacks.onSlashQuery, onPreviewKey = callbacks.onPreviewKey,
                        onExpand = callbacks.onExpand,
                        onReceiveImages = callbacks.onReceiveImages,
                        waitHint = waitHint, modeLabel = modeLabel, placeholder = callbacks.placeholder,
                        footer = callbacks.modelPicker.takeIf { viewport.composerOpens },
                    )
                }
            }
                },
                body = { contentPadding ->
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalVisualReplyImmediate provides (sendVisualReply != null),
                        LocalVisualRepair provides (sendVisualReply != null),
                    ) {
                        ChatTimeline(
                            items = state.items,
                            backgroundTasks = state.backgroundTasks,
                            labels = timelineLabels.copy(turnAction = callbacks.turnAction),
                            state = timelineState,
                            historyHeader = if (state.history.hasMore || state.history.loading || state.history.error != null) ({
                                ChatHistoryHeader(
                                    history = state.history,
                                    requested = requestedHistory,
                                    enabled = state.connection == ChatConnectionState.Connected && !state.history.loading,
                                    strings = strings,
                                    onLoadHistory = callbacks.onLoadHistory,
                                )
                            }) else null,
                            modifier = Modifier
                                .fillMaxSize()
                                .chatScrollEdges(timelineState),
                            contentPadding = contentPadding,
                            onFork = callbacks.onFork,
                            onEdit = callbacks.onEdit,
                            onQuote = { text ->
                                localQuote = text
                                currentCallbacks.onQuote?.invoke(text)
                            },
                            onLink = callbacks.onLink,
                            onImage = callbacks.onImage,
                            onTool = callbacks.onTool,
                            workspaceCwd = callbacks.workspaceCwd,
                            onWorkspaceFile = if (signedOut) null else callbacks.onWorkspaceFile,
                            onNotice = callbacks.onNotice,
                            onFileChange = callbacks.onFileChange,
                            onImageAttachment = callbacks.onImageAttachment,
                            onFileAttachment = callbacks.onFileAttachment,
                            loadImage = callbacks.loadImage,
                            replyActions = callbacks.replyActions,
                            replyMenu = if (signedOut) null else callbacks.replyMenu,
                            reader = if (signedOut) null else callbacks.reader,
                            turnFootnotes = callbacks.turnFootnotes,
                            visualOwner = visualOwner,
                            onVisualDraft = { answer ->
                                val now = currentState
                                if (attached.get() && visualOwner != null && visualOwner === now.answerableReply() &&
                                    state.sessionKey == now.sessionKey) {
                                    if (sendVisualReply != null) sendVisualReply(visualOwner, answer)
                                    else if (appliedRevision == now.draftRevision) appendVisualAnswer(draftState.text.toString(), answer)?.let {
                                        draftState.setTextAndPlaceCursorAtEnd(it)
                                    }
                                }
                            },
                            requestActions = requestActions,
                            pendingPrompts = inlineBridge.pendingPrompts,
                            pendingHandlers = inlineBridge.pendingHandlers,
                        )
                    }
                },
            )
        }
        }
    }
}

// Keep the timeline mounted so closing a diff preserves its reading anchor and pending drafts.
@Composable
private fun ChatScreenContent(
    modifier: Modifier,
    change: ChatDiffSelection?,
    openChange: ((ChatDiffSelection) -> Unit)?,
    strings: L10n,
    onClose: () -> Unit,
    content: @Composable BoxScope.(narrow: Boolean) -> Unit,
) {
    BoxWithConstraints(modifier) {
        val narrow = maxWidth < 600.dp
        val covered = if (change == null) Modifier else {
            Modifier.clearAndSetSemantics { }.focusProperties { canFocus = false }
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalDiffSelection provides openChange) {
            Box(Modifier.fillMaxSize().then(covered)) { content(narrow) }
        }
        if (change != null) ChatFileDiff(change.files, change.index, strings, onClose = onClose)
    }
}

@Composable
fun ChatTopBar(
    state: ChatScreenState,
    strings: L10n,
    onNavigateBack: (() -> Unit)? = null,
    onOpenDrawer: (() -> Unit)? = null,
    onNewChat: (() -> Unit)? = null,
    onTitle: (() -> Unit)? = null,
    onCall: (() -> Unit)? = null,
    onHive: (() -> Unit)? = null,
    modelPicker: (@Composable () -> Unit)? = null,
    menuTag: String = ChatScreenTags.Drawer,
    headerActions: (@Composable () -> Unit)? = null,
    compactModel: Boolean = onNewChat == null,
    schedule: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val chrome = style.headerGlass(colors, surfaces) ?: surfaces.chrome
    val pillShape = style.pillShape(44f)
    val status = when {
        state.statusError != null || state.connection == ChatConnectionState.SignInRequired -> colors.error
        state.connection == ChatConnectionState.Disconnected -> DshThemeTokens.colors.warning
        state.connection != ChatConnectionState.Connected || !state.sessionReady -> DshThemeTokens.colors.textTertiary
        else -> DshThemeTokens.colors.success
    }
    @Composable fun modelKey(modifier: Modifier) {
        Surface(
            modifier = modifier.dshGlassSurface(pillShape, chrome, surfaces.blurEnabled),
            shape = pillShape,
            color = Color.Transparent,
        ) {
            Box(Modifier.heightIn(min = 44.dp).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                modelPicker?.invoke()
            }
        }
    }
    @Composable fun roundKey(tag: String, icon: Int, label: String, click: () -> Unit) {
        Surface(
            onClick = click,
            shape = pillShape,
            color = Color.Transparent,
            modifier = Modifier.size(44.dp).dshGlassSurface(pillShape, chrome, surfaces.blurEnabled).testTag(tag),
        ) {
            Box(contentAlignment = Alignment.Center) { ChatGlyph(icon, label) }
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = DshSpace.floatInset, vertical = 6.dp)
            .testTag(ChatScreenTags.TopBar), contentAlignment = Alignment.Center,
    ) {
        val wide = maxWidth + DshSpace.floatInset * 2 >= 600.dp
        Row(Modifier.widthIn(max = DshSpace.floatingWidth).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                onNavigateBack != null -> Surface(
                    onClick = onNavigateBack,
                    shape = pillShape,
                    color = Color.Transparent,
                    modifier = Modifier.size(44.dp).dshGlassSurface(pillShape, chrome, surfaces.blurEnabled).testTag(ChatScreenTags.Back),
                ) {
                    Box(contentAlignment = Alignment.Center) { Icon(DshIcons.ArrowBack, strings.commonBack) }
                }
                onOpenDrawer != null -> roundKey(menuTag, 0xe003, strings.chatChats, onOpenDrawer)
            }
            Box(Modifier.weight(1f)) {
                val click = if (onTitle == null) Modifier else Modifier.clickable(
                    role = Role.Button, onClickLabel = strings.chatViewChatDetails, onClick = onTitle,
                )
                Surface(
                    modifier = Modifier.dshGlassSurface(pillShape, chrome, surfaces.blurEnabled),
                    shape = pillShape,
                    color = Color.Transparent,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f, fill = false).heightIn(min = 44.dp).testTag("chat-title-pill").then(click)
                            .padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.Center) {
                            ChatMotionLabel(androidx.compose.ui.text.AnnotatedString(state.title.ifBlank { strings.chatChat }),
                                fluidSwap = false,
                                style = style.headerTitleTextStyle(MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)))
                            state.subtitle?.takeIf { it.isNotBlank() }?.let { subtitle ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Box(Modifier.size(6.dp).background(status, CircleShape))
                                    ChatMotionLabel(androidx.compose.ui.text.AnnotatedString(subtitle), color = colors.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        if (this@BoxWithConstraints.maxWidth >= 310.dp) schedule?.invoke()
                    }
                }
            }
            val custom = LocalHostUiConfig.current.headerActions
            val fire = LocalHostUiAction.current
            if (custom == null || fire == null) {
                headerActions?.invoke()
                if (modelPicker != null && (wide || compactModel)) {
                    modelKey(Modifier.widthIn(max = if (wide) 184.dp else this@BoxWithConstraints.maxWidth * 0.32f))
                }
                if (onHive != null) roundKey("open-hive", 0xe09c, strings.hiveTitle, onHive)
                if (onCall != null) roundKey("chat-call", 0xe0e9, strings.speechCallTile, onCall)
                if (onNewChat != null) roundKey(ChatScreenTags.NewChat, 0xe03f, strings.commonNewChat, onNewChat)
            } else if (custom.isNotEmpty()) {
                Row(Modifier.widthIn(max = this@BoxWithConstraints.maxWidth * 0.60f)
                    .preferHorizontalChild().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (item in custom) when (item.builtin) {
                        "model" -> if (modelPicker != null) modelKey(Modifier.widthIn(max = 164.dp))
                        "newChat" -> if (onNewChat != null) roundKey(ChatScreenTags.NewChat, 0xe03f, strings.commonNewChat, onNewChat)
                        "detail" -> if (onTitle != null) roundKey("header-detail", 0xe04c, strings.chatViewChatDetails, onTitle)
                        "schedule" -> roundKey("header-schedule", 0xe0df, strings.viewScheduleTitle) {
                            fire(HostUiAction("open", page = "schedules"))
                        }
                        "agents" -> roundKey("header-agents", 0xe0c9, strings.desktopAgents) {
                            fire(HostUiAction("open", page = "agents"))
                        }
                        else -> if (item.action != null) roundKey("header-" + item.id, hostUiIcon(item.icon) ?: 0xe09e,
                            item.label) { fire(item.action) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatStatusBanner(
    banner: ChatBannerModel,
    strings: L10n,
    onAction: (() -> Unit)?,
    onDismiss: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val dshColors = DshThemeTokens.colors
    val containerColor: Color
    val contentColor: Color
    when (banner.tone) {
        ChatBannerTone.Error -> {
            containerColor = colors.errorContainer
            contentColor = colors.onErrorContainer
        }
        ChatBannerTone.Warning -> {
            containerColor = dshColors.warningContainer
            contentColor = dshColors.onWarningContainer
        }
        ChatBannerTone.Info -> {
            containerColor = colors.surfaceVariant
            contentColor = colors.onSurfaceVariant
        }
    }

    val surfaces = DshThemeTokens.surfaces
    val resolvedContainerColor = if (surfaces.hasWallpaper) containerColor.copy(alpha = 0.90f) else containerColor
    val borderColor = when (banner.tone) {
        ChatBannerTone.Error -> colors.error.copy(alpha = 0.28f)
        ChatBannerTone.Warning -> dshColors.warning.copy(alpha = 0.28f)
        ChatBannerTone.Info -> colors.outlineVariant.copy(alpha = 0.45f)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DshSpace.floatInset, vertical = DshSpace.xs)
            .testTag(ChatScreenTags.StatusBanner),
        shape = DshThemeTokens.style.cardShape(),
        color = resolvedContainerColor,
        border = BorderStroke(0.5.dp, borderColor),
        tonalElevation = 0.dp,
    ) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        if (banner.showProgress) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = contentColor,
            )
        } else if (banner.tone != ChatBannerTone.Info) {
            Icon(
                imageVector = DshIcons.Warning,
                contentDescription = null,
                tint = if (banner.tone == ChatBannerTone.Error) colors.error else dshColors.warning,
                modifier = Modifier.size(18.dp),
            )
        }

        Text(
            text = banner.message,
            style = MaterialTheme.typography.bodySmall,
            color = contentColor,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        // A press that began on Retry must not complete on a newly displayed Sign in button.
        if (onAction != null) key(banner.action) {
            val (tag, label) = when (banner.action) {
                ChatBannerAction.SignIn -> ChatScreenTags.StatusSignIn to strings.remoteSignInAgain
                ChatBannerAction.SelectModel -> ChatScreenTags.StatusSelectModel to strings.viewModelSelect
                else -> ChatScreenTags.StatusRetry to strings.commonRetry
            }
            TextButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = DshSpace.sm, vertical = 0.dp),
                modifier = Modifier.testTag(tag),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (banner.tone == ChatBannerTone.Error) colors.error else colors.primary,
                )
            }
        }

        if (banner.dismissible && onDismiss != null) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(32.dp)
                    .testTag(ChatScreenTags.StatusDismiss),
            ) {
                Icon(
                    imageVector = DshIcons.Close,
                    contentDescription = strings.commonClose,
                    tint = contentColor,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
    }
}

@Composable
private fun ChatHistoryHeader(
    history: ChatHistoryState,
    requested: Boolean,
    enabled: Boolean,
    strings: L10n,
    onLoadHistory: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val dshColors = DshThemeTokens.colors
    // Match the original reserved slot. Swapping the idle button and a shorter
    // loading row would move the first message even before the page arrives.
    val automatic = history.oldestSeq != null && history.error == null
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (automatic) 48.dp else 56.dp)
            .padding(horizontal = DshSpace.gutter, vertical = if (automatic) 0.dp else DshSpace.xs)
            .testTag(ChatScreenTags.HistoryHeader),
        contentAlignment = Alignment.Center,
    ) {
        when {
            automatic && history.loading -> {
                if (currentChatMotion().fluid) FluidLoadingArc(colors.primary)
                else CircularProgressIndicator(Modifier.size(16.dp), color = colors.primary, strokeWidth = 1.8.dp)
            }
            history.loading -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                modifier = Modifier.padding(vertical = DshSpace.xs),
            ) {
                if (currentChatMotion().fluid) FluidLoadingArc(colors.primary)
                else CircularProgressIndicator(Modifier.size(14.dp), color = colors.onSurfaceVariant, strokeWidth = 2.dp)
                Text(
                    text = strings.stateLoading,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            history.error != null -> Surface(
                shape = DshThemeTokens.style.cardShape(),
                color = colors.errorContainer.copy(alpha = 0.65f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = DshSpace.md, vertical = DshSpace.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                ) {
                    Text(
                        text = history.error.ifBlank { strings.stateChatEarlierHistoryFailed },
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onErrorContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (onLoadHistory != null) {
                        TextButton(
                            onClick = onLoadHistory,
                            enabled = enabled,
                            contentPadding = PaddingValues(horizontal = DshSpace.sm, vertical = 0.dp),
                            modifier = Modifier.testTag(ChatScreenTags.HistoryRetry),
                        ) {
                            Text(
                                text = strings.commonRetry,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
            history.hasMore && onLoadHistory != null && (!automatic || requested) -> TextButton(
                onClick = onLoadHistory,
                enabled = enabled,
                modifier = Modifier.testTag(ChatScreenTags.HistoryLoad),
            ) {
                Text(
                    text = strings.hubSessionLoadEarlier,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
fun ChatJumpToBottom(state: ChatTimelineState, strings: L10n, pendingCount: Int, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    ChatJumpToBottomButton(strings, modifier, pendingCount, state.hasNewContent, state.unreadRows) {
        scope.launch { state.scrollToBottom() }
    }
}

@Composable
fun ChatJumpToBottomButton(
    strings: L10n, modifier: Modifier = Modifier, pendingCount: Int = 0,
    hasNewContent: Boolean = false, unreadRows: Int = 0, jump: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = DshThemeTokens.style.pillShape(44f)
    val jumpLabel = if (pendingCount > 0) {
        strings.chatWaitingBackToBottom(pendingCount.toLong())
    } else {
        strings.chatBackToBottom
    }
    val surfaces = DshThemeTokens.surfaces
    // This control floats over readable rows, outside the faded composer strip.
    val jumpGlass = surfaces.chrome.copy(fallbackFill = surfaces.sheet.fallbackFill,
        fill = if (surfaces.chrome.blurs) surfaces.chrome.fill else surfaces.sheet.fallbackFill)
    Box(modifier.padding(end = DshSpace.gutter, bottom = DshSpace.md).fluidJumpEntrance()) {
        Surface(
            onClick = jump,
            modifier = Modifier.height(44.dp).then(if (pendingCount == 0) Modifier.width(44.dp) else Modifier)
                .dshGlassSurface(shape, jumpGlass, surfaces.blurEnabled)
                .testTag(ChatScreenTags.JumpToBottom)
                .semantics { contentDescription = jumpLabel },
            shape = shape,
            color = Color.Transparent,
        ) {
            if (pendingCount > 0) {
                Row(Modifier.padding(horizontal = 16.dp).clearAndSetSemantics {},
                    verticalAlignment = Alignment.CenterVertically) {
                    ChatGlyph(0xe082, size = 18, color = DshThemeTokens.colors.warning)
                    Spacer(Modifier.width(8.dp))
                    JumpCount(strings.chatWaitingCount(pendingCount.toLong()),
                        MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(4.dp))
                    ChatGlyph(0xe00e, size = 18, color = colors.onSurfaceVariant)
                }
            } else Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                ChatGlyph(0xe00e, size = 22, color = colors.onSurface)
            }
        }
        if (pendingCount == 0 && hasNewContent) {
            val count = unreadRows
            val border = BorderStroke(1.5.dp, colors.surface)
            if (count > 0) {
                Surface(Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp)
                    .testTag("chat-unread-count").height(18.dp).widthIn(min = 18.dp),
                    color = colors.primary, shape = CircleShape, border = border) {
                    Box(Modifier.padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
                        val fontSize = with(LocalDensity.current) { 10.5.dp.toSp() }
                        val label = if (count > 99) "99+" else count.toString()
                        val style = MaterialTheme.typography.labelSmall.copy(fontSize = fontSize, lineHeight = fontSize,
                            fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum", color = colors.onPrimary)
                        JumpCount(label, style)
                    }
                }
            } else {
                Surface(Modifier.align(Alignment.TopEnd).offset((-2).dp, 2.dp).size(9.dp).testTag("chat-unread-dot"),
                    shape = CircleShape, color = colors.primary, border = border) {}
            }
        }
    }
}

@Composable
private fun JumpCount(label: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    if (currentChatMotion().fluid) {
        AnimatedContent(label, modifier, transitionSpec = {
            val before = initialState.filter(Char::isDigit).toIntOrNull()
            val after = targetState.filter(Char::isDigit).toIntOrNull()
            val sign = if (before != null && after != null && after < before) -1 else 1
            (slideInVertically { sign * it } + fadeIn()) togetherWith (slideOutVertically { -sign * it } + fadeOut())
        }, label = "chat jump count") { Text(it, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    } else Text(label, modifier, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
