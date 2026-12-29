package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateChatModelSwitchFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsFullText
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClose
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatWrapLines
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatUnwrapLines
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAlertNote
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAlertTip
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAlertWarning
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAlertImportant
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAlertCaution
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityStepProcessing
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityStepSuccess
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityTools
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentPlanReviewCollapse
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.alpha4PatchDeleted
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.alpha4PatchUpdated
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAddAttachment
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatBackgroundTaskNotice
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatBranchFromHere
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatChanges
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatConnecting
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatDockSpread
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatFile
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatGenerating
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatImage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatQuote
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatReconnecting
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatThinking
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatToolDeclined
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatToolNeedsApproval
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatToolRunning
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancelled
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonEdit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonWaitingAnswer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleCreated
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateChatSynchronizing
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateEngineAuthFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateEngineDisconnected
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAnswerHint
import io.github.kouzakiumi.dsh_pocket.core.protocol.ContinuedQuestion
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeBackgroundTask
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent

/** Connection status displayed by [ChatScreen]. */
enum class ChatConnectionState {
    Connected,
    Connecting,
    Reconnecting,
    Disconnected,
    SignInRequired,
}

/** Earlier-history pagination state shown above [ChatTimeline]. */
data class ChatHistoryState(
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    /** Null while an explicit reveal owns pagination or a host only supports manual loading. */
    val oldestSeq: Int? = null,
)

/** Snapshot sent to [ChatScreenCallbacks.onSend] without mutating or clearing the editor. */
data class ChatDraftSubmission(
    val text: String,
    val quote: String? = null,
    val attachments: List<ChatComposerAttachment> = emptyList(),
)

/** Banner tone rendered directly under the top bar. */
enum class ChatBannerTone {
    Info,
    Warning,
    Error,
}

enum class ChatBannerAction { Retry, Reconnect, SignIn, SelectModel }

/** Resolved status banner derived purely from [ChatScreenState] and [L10n]. */
data class ChatBannerModel(
    val message: String,
    val tone: ChatBannerTone,
    val showProgress: Boolean = false,
    val action: ChatBannerAction? = null,
    val dismissible: Boolean = false,
)

/**
 * Pure UI state for [ChatScreen].
 *
 * Draft clearing is explicit and acceptance-gated: tapping send never clears the editor.
 * The integrator increments [draftClearToken] only after the Host accepts the submission,
 * and [ChatScreen] clears the draft only if the current text still matches what was sent.
 */
data class ChatScreenState(
    val sessionKey: String = "",
    val title: String = "",
    val subtitle: String? = null,
    val items: List<ChatItem> = emptyList(),
    val pendingRequests: List<PendingHostRequest> = emptyList(),
    val connection: ChatConnectionState = ChatConnectionState.Connected,
    val sessionReady: Boolean = true,
    val running: Boolean = false,
    val busy: Boolean = false,
    val stopping: Boolean = false,
    val sendAllowed: Boolean = true,
    val sendWhenEmpty: Boolean = false,
    val hardwareEnterSends: Boolean = false,
    val statusError: String? = null,
    val history: ChatHistoryState = ChatHistoryState(),
    val attachments: List<ChatComposerAttachment> = emptyList(),
    val quote: String? = null,
    val draftClearToken: Int = 0,
    val initialDraft: String = "",
    val requestsEnabled: Boolean = true,
    val draftRevision: Int = 0,
    val continuedQuestions: List<ContinuedQuestion> = emptyList(),
    val questionDrafts: QuestionDraftStore? = null,
    val generatingMedia: Boolean = false,
    val visualReplyBlocked: Boolean = false,
    val backgroundTasks: List<NativeBackgroundTask> = emptyList(),
    val modelSelectionFailed: Boolean = false,
) {
    /** Maps screen state to [ChatComposerStatus] using the same readiness rules as the composer. */
    fun composerStatus(): ChatComposerStatus = ChatComposerStatus(
        connected = connection == ChatConnectionState.Connected,
        sessionReady = sessionReady,
        sendAllowed = sendAllowed,
        running = running,
        busy = busy,
        stopping = stopping,
        waiting = pendingRequests.isNotEmpty(),
        sendWhenEmpty = sendWhenEmpty,
        hardwareEnterSends = hardwareEnterSends,
    )

    /** Pending request cards are only interactive when the session is connected and ready. */
    val canRespondRequests: Boolean
        get() = requestsEnabled &&
            connection == ChatConnectionState.Connected &&
            sessionReady &&
            !busy
}

/** Builds a localized [ChatTimelineLabels] using existing `.arb` keys (zero hardcoded copy). */
fun buildChatTimelineLabels(strings: L10n): ChatTimelineLabels = ChatTimelineLabels(
    fork = strings.chatBranchFromHere,
    edit = strings.commonEdit,
    quote = strings.chatQuote,
    thinking = strings.chatThinking,
    tool = strings.activityTools,
    notice = strings.chatBackgroundTaskNotice,
    process = strings.activityStepProcessing,
    changedFiles = strings.chatChanges,
    created = strings.featuresScheduleCreated,
    modified = strings.alpha4PatchUpdated,
    deleted = strings.alpha4PatchDeleted,
    image = strings.chatImage,
    file = strings.chatFile,
    attachment = strings.chatAddAttachment,
    streaming = strings.chatGenerating,
    expand = strings.chatDockSpread,
    collapse = strings.agentPlanReviewCollapse,
    fullText = strings.botsFullText,
    close = strings.commonClose,
    visualStrings = strings,
    markdown = ChatMarkdownLabels.fromL10n(
        strings, wrap = strings.chatWrapLines, unwrap = strings.chatUnwrapLines,
        imageFallback = strings.chatImage,
        alertTitles = mapOf(
            MarkdownAlertKind.NOTE to strings.chatAlertNote,
            MarkdownAlertKind.TIP to strings.chatAlertTip,
            MarkdownAlertKind.IMPORTANT to strings.chatAlertImportant,
            MarkdownAlertKind.WARNING to strings.chatAlertWarning,
            MarkdownAlertKind.CAUTION to strings.chatAlertCaution,
        ),
    ),
    toolStatus = mapOf(
        ToolStatus.STREAMING to strings.chatGenerating,
        ToolStatus.RUNNING to strings.chatToolRunning,
        ToolStatus.AWAITING_APPROVAL to strings.chatToolNeedsApproval,
        ToolStatus.SUCCEEDED to strings.activityStepSuccess,
        ToolStatus.FAILED to strings.commonFailed,
        ToolStatus.DENIED to strings.chatToolDeclined,
        ToolStatus.CANCELLED to strings.commonCancelled,
    ),
)

/**
 * Resolves the highest-priority status banner for [state], or `null` when idle and healthy.
 *
 * A refused login requires a new host. An old operation error must not hide that transition.
 * Otherwise explicit errors win over connection/sync notices.
 */
fun chatScreenBanner(state: ChatScreenState, strings: L10n): ChatBannerModel? {
    val error = state.statusError?.takeIf { it.isNotBlank() }
    if (error != null && state.connection != ChatConnectionState.SignInRequired) {
        return ChatBannerModel(
            message = error,
            tone = ChatBannerTone.Error,
            action = ChatBannerAction.Retry,
            dismissible = true,
        )
    }
    if (state.modelSelectionFailed && state.connection == ChatConnectionState.Connected && state.sessionReady) {
        return ChatBannerModel(
            message = strings.stateChatModelSwitchFailed, tone = ChatBannerTone.Error,
            action = ChatBannerAction.SelectModel.takeUnless { state.busy }, dismissible = true,
        )
    }
    return when (state.connection) {
        ChatConnectionState.SignInRequired -> ChatBannerModel(
            message = strings.stateEngineAuthFailed,
            tone = ChatBannerTone.Error,
            action = ChatBannerAction.SignIn,
        )
        ChatConnectionState.Disconnected -> ChatBannerModel(
            message = strings.stateEngineDisconnected,
            tone = ChatBannerTone.Warning,
            action = ChatBannerAction.Reconnect,
        )
        ChatConnectionState.Reconnecting -> ChatBannerModel(
            message = strings.chatReconnecting,
            tone = ChatBannerTone.Info,
            showProgress = true,
        )
        ChatConnectionState.Connecting -> ChatBannerModel(
            message = strings.chatConnecting,
            tone = ChatBannerTone.Info,
            showProgress = true,
        )
        ChatConnectionState.Connected -> when {
            !state.sessionReady -> ChatBannerModel(
                message = strings.stateChatSynchronizing,
                tone = ChatBannerTone.Info,
                showProgress = true,
            )
            else -> null
        }
    }
}

/** Only a single explicit live question can own the normal Send action. */
fun ChatScreenState.composerQuestion(quoted: String? = quote): PendingHostRequest? {
    if (quoted != null || attachments.isNotEmpty() || generatingMedia || !requestsEnabled) return null
    val ticket = pendingRequests.singleOrNull() ?: return null
    val request = (ticket.event as? UserQuestionRequestedEvent)?.request ?: return null
    val question = request.questions.singleOrNull() ?: return null
    if (ChatRequestLogic.isScheduleAuthorization(request, question)) return null
    return ticket
}

fun chatPendingHint(pendingRequests: List<PendingHostRequest>, strings: L10n, answering: Boolean = false): String? =
    when {
        pendingRequests.any { it.event is ApprovalRequestedEvent } -> null
        pendingRequests.none { it.event is UserQuestionRequestedEvent } -> null
        answering -> strings.chatAnswerHint
        else -> strings.commonWaitingAnswer
    }

/**
 * Builds a send payload when the composer is allowed to submit, or `null` if blocked/empty.
 * Does not clear any draft state.
 */
fun chatDraftSubmission(
    state: ChatScreenState,
    draftText: String,
    quote: String?,
): ChatDraftSubmission? {
    val status = state.composerStatus()
    val hasAttachments = state.attachments.isNotEmpty()
    val empty = draftText.isBlank() && !hasAttachments
    if (!status.connected || !status.sessionReady || !status.sendAllowed || status.busy) return null
    if (empty && !status.sendWhenEmpty) return null
    return ChatDraftSubmission(
        text = draftText,
        quote = quote?.takeIf { it.isNotBlank() },
        attachments = state.attachments,
    )
}

/**
 * Pure draft-clearing guard: only clear after an accepted token advance AND only if the user
 * has not edited the draft since submitting.
 */
fun shouldClearDraftAfterAccept(
    previousToken: Int,
    nextToken: Int,
    currentDraft: String,
    submittedDraft: String?,
): Boolean {
    if (nextToken == previousToken) return false
    if (submittedDraft == null) return false
    return currentDraft == submittedDraft
}

/** Clears the local quote only when the accepted send included that exact quote. */
fun shouldClearQuoteAfterAccept(
    previousToken: Int,
    nextToken: Int,
    currentQuote: String?,
    submittedQuote: String?,
): Boolean {
    if (nextToken == previousToken) return false
    if (submittedQuote == null) return false
    return currentQuote == submittedQuote
}
