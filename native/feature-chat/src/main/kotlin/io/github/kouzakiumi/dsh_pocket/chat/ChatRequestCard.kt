package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.design.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAllowOnce
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAllowForChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.riskAllowForChatTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.riskAllowForChatBody
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.riskAllowForChatAction
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.riskDontShowAgain
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatCustomAnswer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatCustomAnswerHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatDecline
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatDeclineQuestion
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatMultipleChoices
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatOneQuestion
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatQuestionsTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatSubmit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonLater
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewTimerAlarmSeconds
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiTimerPause
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.ContinuedQuestion
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.core.protocol.QuestionAnswer
import io.github.kouzakiumi.dsh_pocket.core.protocol.QuestionTimeoutListener
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestion
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** SharedPreferences key used by Flutter `PrefsRiskNoticeStore` (unprefixed logical key). */
internal const val RISK_SILENCE_PREFS_KEY = "risk_notice.silenced"
private const val CHAT_REQUEST_BUSY_TIMEOUT_MS = 15_000L
private const val ALLOW_FOR_CHAT_RISK_ID = "chat.allow-for-chat"

/** Stores medium-risk notice silencing; every-time (high) notices never use this store. */
public interface RiskSilenceStore {
    public fun isSilenced(id: String): Boolean
    public fun silence(id: String)
}

private class PrefsRiskSilenceStore(private val prefs: PrefsStore) : RiskSilenceStore {
    override fun isSilenced(id: String): Boolean =
        runCatching { isRiskSilenced(prefs.stringList(RISK_SILENCE_PREFS_KEY), id) }.getOrDefault(false)

    override fun silence(id: String) {
        runCatching {
            prefs.putStringList(RISK_SILENCE_PREFS_KEY, nextSilencedRiskIds(prefs.stringList(RISK_SILENCE_PREFS_KEY), id))
        }
    }
}

internal fun isRiskSilenced(stored: List<String>?, id: String): Boolean = stored?.contains(id) == true

internal fun nextSilencedRiskIds(stored: List<String>?, id: String): List<String> =
    (stored.orEmpty() + id).toSet().sorted()

internal enum class ChatRequestBusy { Reject, AllowOnce, Pass, AllowForChat, SubmitQuestion, DeclineQuestion }

@Composable
private fun RequestButtonContent(busyHere: Boolean, label: String, indicatorColor: Color) {
    if (busyHere) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp).testTag("chat_request_busy"),
            strokeWidth = 2.dp,
            color = indicatorColor,
        )
    } else {
        Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Pure Compose approval / user-question card styled with [DshThemeTokens].
 *
 * - Explicit user actions only; auto-allow grants are strictly owned by upper layers.
 * - State is keyed by [PendingHostRequest] object identity so a redelivery (even with the
 *   same `eventId`) always resets selections and free-text drafts cleanly.
 * - Question submissions always validate through [HostOutcome.Answers.of].
 * - Blocking deadlines support [onHold] on edit or pause. Timed tool waits use [claimWait]
 *   and never send a hold or a local timeout rejection.
 * - Zero `PlatformView`, zero hardcoded UI prose.
 */
@Composable
fun ChatRequestCard(
    request: PendingHostRequest,
    strings: L10n,
    onRespond: (HostOutcome) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    passLabel: String = strings.commonLater,
    onAllowForChat: (() -> Unit)? = null,
    onQuestionEdit: () -> Unit = {},
    draftStore: QuestionDraftStore? = null,
    onHold: (suspend () -> Boolean)? = null,
    watchTimeout: ((QuestionTimeoutListener) -> Closeable?)? = null,
    claimWait: ((QuestionTimeoutListener) -> Closeable?)? = null,
    busyResetToken: Any? = null,
    riskSilenceStore: RiskSilenceStore? = null,
) {
    val currentOnRespond by rememberUpdatedState(onRespond)
    val context = LocalContext.current
    val riskStore = riskSilenceStore ?: remember(context) {
        PrefsRiskSilenceStore(FlutterSharedPrefsStore(context.applicationContext))
    }
    key(request) {
        var busy by remember(request) { mutableStateOf(false) }
        var busyKind by remember(request) { mutableStateOf<ChatRequestBusy?>(null) }
        // Failure (statusError) or connectivity change releases local busy so the person can retry.
        LaunchedEffect(busyResetToken, enabled) {
            busy = false
            busyKind = null
        }
        LaunchedEffect(busy) {
            if (!busy) return@LaunchedEffect
            delay(CHAT_REQUEST_BUSY_TIMEOUT_MS)
            busy = false
            busyKind = null
        }
        fun trigger(kind: ChatRequestBusy, action: () -> Unit) {
            if (!enabled || busy) return
            busy = true
            busyKind = kind
            try {
                action()
            } catch (error: Throwable) {
                busy = false
                busyKind = null
                throw error
            }
        }
        val interactive = enabled && !busy
        when (val event = request.event) {
            is ApprovalRequestedEvent -> ApprovalRequestCardBody(
                request = event.request,
                strings = strings,
                passLabel = passLabel,
                onAllowForChat = onAllowForChat,
                enabled = interactive,
                busyKind = busyKind,
                onTrigger = ::trigger,
                riskStore = riskStore,
                onRespond = { outcome -> if (interactive) currentOnRespond(outcome) },
                modifier = modifier,
            )
            is UserQuestionRequestedEvent -> QuestionRequestCardBody(
                identityKey = request,
                onEdit = onQuestionEdit,
                request = event.request,
                strings = strings,
                enabled = interactive,
                busyKind = busyKind,
                onTrigger = ::trigger,
                onRespond = { outcome -> if (interactive) currentOnRespond(outcome) },
                modifier = modifier,
                draftStore = draftStore,
                onHold = onHold,
                watchTimeout = watchTimeout,
                claimWait = claimWait,
            )
            else -> Unit
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ApprovalRequestCardBody(
    request: ApprovalRequest,
    strings: L10n,
    passLabel: String,
    onAllowForChat: (() -> Unit)?,
    enabled: Boolean,
    busyKind: ChatRequestBusy?,
    onTrigger: (ChatRequestBusy, () -> Unit) -> Unit,
    riskStore: RiskSilenceStore,
    onRespond: (HostOutcome) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DshThemeTokens.colors
    val style = DshThemeTokens.style
    val scheme = MaterialTheme.colorScheme
    val title = ChatRequestLogic.approvalTitle(request, strings)
    val preview = remember(request) { ChatRequestLogic.approvalPreview(request) }
    val reason = remember(request, strings.locale) {
        ChatRequestLogic.approvalReason(request, strings.locale.tag)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_request_approval_card"),
        shape = style.cardShape(),
        color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled),
        border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.65f)),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(DshSpace.lg),
            verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
            ) {
                Icon(
                    imageVector = RequestIcons.Shield,
                    contentDescription = null,
                    tint = colors.warning,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }

            if (preview != null) {
                val surfaces = DshThemeTokens.surfaces
                val dark = DshThemeTokens.isDark
                val wellFill = when {
                    surfaces.wallpaperGuarded -> scheme.onSurface.copy(alpha = 0.045f)
                    surfaces.hasWallpaper -> colors.codeWellBg.copy(alpha = 0.72f)
                    else -> colors.codeWellBg
                }
                val wellBorder = when {
                    surfaces.wallpaperGuarded -> scheme.onSurface.copy(alpha = if (dark) 0.12f else 0.10f)
                    surfaces.hasWallpaper -> colors.codeWellBorder.copy(alpha = 0.55f)
                    else -> colors.codeWellBorder
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = DshShapeTokens.cornerShape(style.codeRadius, style = style.shapes.cornerStyle),
                    color = wellFill,
                    border = BorderStroke(style.borderWidth, wellBorder),
                    tonalElevation = 0.dp,
                ) {
                    Text(
                        text = preview,
                        style = style.codeTextStyle(
                            TextStyle(
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                color = colors.codeWellFg,
                            ),
                        ),
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
                    )
                }
            }

            if (reason != null) {
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.size(DshSpace.xs))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DshSpace.md),
            ) {
                OutlinedButton(
                    onClick = { onTrigger(ChatRequestBusy.Reject) { onRespond(HostOutcome.Reject) } },
                    enabled = enabled,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .testTag("chat_request_reject"),
                    contentPadding = PaddingValues(horizontal = DshSpace.md),
                ) {
                    RequestButtonContent(busyKind == ChatRequestBusy.Reject, strings.chatDecline, scheme.primary)
                }
                Button(
                    onClick = { onTrigger(ChatRequestBusy.AllowOnce) { onRespond(HostOutcome.AllowOnce) } },
                    enabled = enabled,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .testTag("chat_request_allow_once"),
                    contentPadding = PaddingValues(horizontal = DshSpace.md),
                ) {
                    RequestButtonContent(
                        busyKind == ChatRequestBusy.AllowOnce || busyKind == ChatRequestBusy.AllowForChat,
                        strings.chatAllowOnce,
                        scheme.onPrimary,
                    )
                }
            }

            if (onAllowForChat != null) {
                var riskOpen by remember(request) { mutableStateOf(false) }
                var silence by remember(request) { mutableStateOf(true) }
                LaunchedEffect(busyKind) { if (busyKind != null) riskOpen = false }
                val noticeId = ALLOW_FOR_CHAT_RISK_ID
                val noticeTitle = strings.riskAllowForChatTitle
                val noticeBody = strings.riskAllowForChatBody
                val noticeAction = strings.riskAllowForChatAction
                TextButton(
                    onClick = {
                        if (!enabled) return@TextButton
                        val silenced = runCatching { riskStore.isSilenced(noticeId) }.getOrDefault(false)
                        if (silenced) onTrigger(ChatRequestBusy.AllowForChat) { onAllowForChat() }
                        else riskOpen = true
                    },
                    enabled = enabled,
                    modifier = Modifier.align(Alignment.CenterHorizontally).testTag("approval-allow-chat"),
                    shape = style.pillShape(40f),
                ) { Text(strings.chatAllowForChat, color = scheme.onSurfaceVariant) }
                if (riskOpen) {
                    DshBottomSheet(
                        onDismissRequest = { riskOpen = false },
                        title = noticeTitle,
                        closeContentDescription = strings.commonClose,
                        showDragHandle = false,
                    ) {
                        Text(
                            text = noticeBody,
                            style = MaterialTheme.typography.bodyLarge,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = DshSpace.gutter),
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = DshSpace.md, start = DshSpace.gutter - 7.dp, end = DshSpace.gutter)
                                .toggleable(
                                    value = silence,
                                    enabled = enabled,
                                    role = Role.Checkbox,
                                    onValueChange = { silence = it },
                                )
                                .testTag("chat-risk-silence"),
                        ) {
                            Checkbox(
                                checked = silence,
                                onCheckedChange = null,
                                enabled = enabled,
                                modifier = Modifier.size(32.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = strings.riskDontShowAgain,
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        Button(
                            onClick = {
                                if (!enabled) return@Button
                                if (silence) runCatching { riskStore.silence(noticeId) }
                                riskOpen = false
                                onTrigger(ChatRequestBusy.AllowForChat) { onAllowForChat() }
                            },
                            enabled = enabled,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .padding(horizontal = DshSpace.gutter, vertical = DshSpace.md)
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("chat-risk-confirm"),
                        ) {
                            Text(text = noticeAction, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            AskGuideLink(
                                topic = GuideTopic.AllowForChat,
                                label = strings.riskAskAi,
                                dismiss = { riskOpen = false },
                            )
                        }
                    }
                }
            } else Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                TextButton(
                    onClick = { onTrigger(ChatRequestBusy.Pass) { onRespond(HostOutcome.Pass) } },
                    enabled = enabled,
                    modifier = Modifier.testTag("chat_request_pass"),
                    colors = ButtonDefaults.textButtonColors(contentColor = scheme.onSurfaceVariant),
                ) {
                    RequestButtonContent(busyKind == ChatRequestBusy.Pass, passLabel, scheme.primary)
                }
            }
        }
    }
}

@Composable
private fun QuestionRequestCardBody(
    identityKey: PendingHostRequest,
    onEdit: () -> Unit,
    request: UserQuestionRequest,
    strings: L10n,
    enabled: Boolean,
    busyKind: ChatRequestBusy?,
    onTrigger: (ChatRequestBusy, () -> Unit) -> Unit,
    onRespond: (HostOutcome) -> Unit,
    modifier: Modifier = Modifier,
    draftStore: QuestionDraftStore?,
    onHold: (suspend () -> Boolean)?,
    watchTimeout: ((QuestionTimeoutListener) -> Closeable?)?,
    claimWait: ((QuestionTimeoutListener) -> Closeable?)?,
) {
    val style = DshThemeTokens.style
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val isTimedWait = request.timedWaitCallId != null
    val isWaitOrTimed = request.timed || !request.raw.isNull("wait")
    val observer = when {
        isTimedWait -> claimWait
        !isWaitOrTimed && request.timeoutId != null -> watchTimeout
        else -> null
    }
    var drafts by remember(identityKey, draftStore) {
        mutableStateOf(draftStore?.initial(identityKey, request) ?: ChatRequestLogic.initialDrafts(request))
    }
    var deadlineState by remember(identityKey) { mutableStateOf(QuestionDeadlineState()) }
    var waitState by remember(identityKey, observer != null) { mutableStateOf(QuestionWaitState()) }
    var nowMs by remember(identityKey) { mutableStateOf(System.nanoTime() / 1_000_000L) }
    val currentOnHold by rememberUpdatedState(onHold)
    val currentObserver by rememberUpdatedState(observer)
    val complete = ChatRequestLogic.isComplete(request, drafts)

    // Callback wrappers may change on every composition. Only the ticket and availability
    // of its observer determine the stream lifetime.
    LaunchedEffect(identityKey, observer != null) {
        val open = currentObserver ?: return@LaunchedEffect
        val stateLock = Any()
        var active = true
        fun update(event: QuestionTimeoutEvent) {
            synchronized(stateLock) {
                if (!active) return
                val now = System.nanoTime() / 1_000_000L
                if (isTimedWait) waitState = QuestionWaitLogic.apply(waitState, event, now)
                else deadlineState = QuestionDeadlineLogic.apply(deadlineState, event, now)
            }
        }
        var handle: Closeable? = null
        try {
            handle = open(object : QuestionTimeoutListener {
                override fun onRemaining(remainingMs: Long) = update(QuestionTimeoutEvent.Remaining(remainingMs))
                override fun onHeld() = update(QuestionTimeoutEvent.Held)
                override fun onEnd() = update(QuestionTimeoutEvent.Ended)
                override fun onError() = update(QuestionTimeoutEvent.Failed)
            })
            awaitCancellation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            update(QuestionTimeoutEvent.Failed)
        } finally {
            synchronized(stateLock) { active = false }
            runCatching { handle?.close() }
        }
    }

    val left = if (isWaitOrTimed) null else deadlineState.remainingAt(nowMs)
    val waitLeft = if (isTimedWait && observer != null) waitState.remainingAt(nowMs) else null
    val ticking = (left ?: waitLeft ?: 0L) > 0L
    LaunchedEffect(identityKey, ticking) {
        if (!ticking) return@LaunchedEffect
        while (true) {
            nowMs = System.nanoTime() / 1_000_000L
            delay(1_000L)
        }
    }

    fun launchHold() {
        if (isWaitOrTimed || !enabled) return
        val hold = currentOnHold ?: return
        val started = QuestionDeadlineLogic.beginHold(deadlineState) ?: return
        deadlineState = started
        scope.launch {
            val confirmed = try {
                hold()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            deadlineState = QuestionDeadlineLogic.finishHold(deadlineState, confirmed)
        }
    }

    val headerTitle = if (request.questions.size > 1) {
        strings.chatQuestionsTitle(request.questions.size.toLong())
    } else {
        strings.chatOneQuestion
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_request_question_card"),
        shape = style.cardShape(),
        color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled),
        border = BorderStroke(1.dp, scheme.tertiary.copy(alpha = 0.55f)),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(DshSpace.lg),
            verticalArrangement = Arrangement.spacedBy(DshSpace.md),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
            ) {
                Icon(
                    imageVector = RequestIcons.Help,
                    contentDescription = null,
                    tint = scheme.tertiary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = headerTitle,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (left != null && left > 0L) {
                    TextButton(
                        onClick = { launchHold() },
                        enabled = enabled && onHold != null && !deadlineState.holding,
                        modifier = Modifier.testTag("chat_request_question_pause"),
                    ) {
                        Text(
                            text = "${strings.viewUiTimerPause} · ${strings.viewTimerAlarmSeconds(countdownSeconds(left))}",
                            maxLines = 1,
                            modifier = Modifier.testTag("chat_request_question_countdown"),
                        )
                    }
                } else if (waitLeft != null) {
                    Text(
                        text = strings.viewTimerAlarmSeconds(countdownSeconds(waitLeft)),
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.testTag("chat_request_question_countdown"),
                    )
                }
            }

            request.questions.forEachIndexed { qIndex, question ->
                val draft = drafts.getOrElse(qIndex) { QuestionDraft() }
                val scheduleAuth = ChatRequestLogic.isScheduleAuthorization(request, question)
                QuestionSection(
                    questionIndex = qIndex,
                    question = question,
                    draft = draft,
                    allowCustom = !scheduleAuth,
                    enabled = enabled,
                    strings = strings,
                    onUpdate = { next ->
                        if (enabled && next != draft && !isWaitOrTimed) {
                            if (onHold != null) launchHold() else onEdit()
                        }
                        val updated = drafts.toMutableList().also { list ->
                            if (qIndex in list.indices) list[qIndex] = next
                        }
                        drafts = updated
                        draftStore?.save(identityKey, updated)
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DshSpace.md),
            ) {
                OutlinedButton(
                    onClick = { onTrigger(ChatRequestBusy.DeclineQuestion) { onRespond(HostOutcome.RejectQuestion.declined()) } },
                    enabled = enabled,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .testTag("chat_request_question_decline"),
                    contentPadding = PaddingValues(horizontal = DshSpace.md),
                ) {
                    RequestButtonContent(busyKind == ChatRequestBusy.DeclineQuestion, strings.chatDeclineQuestion, scheme.primary)
                }
                Button(
                    onClick = {
                        val outcome = ChatRequestLogic.buildAnswers(request, drafts)
                        if (outcome != null) onTrigger(ChatRequestBusy.SubmitQuestion) { onRespond(outcome) }
                    },
                    enabled = enabled && complete,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .testTag("chat_request_question_submit"),
                    contentPadding = PaddingValues(horizontal = DshSpace.md),
                ) {
                    RequestButtonContent(busyKind == ChatRequestBusy.SubmitQuestion, strings.chatSubmit, scheme.onPrimary)
                }
            }
        }
    }
}

/**
 * Late-reply card for one `continued` timed question from `userQuestions` projection.
 * Has no decline button and never touches a retired waterfall `$events/result` ticket: its
 * only submit goes to `userQuestions/answer` with the projected `callId` and validated answers.
 */
@Composable
fun ContinuedQuestionCard(
    question: ContinuedQuestion,
    strings: L10n,
    onAnswer: (List<QuestionAnswer>) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val currentOnAnswer by rememberUpdatedState(onAnswer)
    val style = DshThemeTokens.style
    val scheme = MaterialTheme.colorScheme
    val request = remember(question) { question.draftRequest() }
    var drafts by remember(question) { mutableStateOf(ChatRequestLogic.initialDrafts(request)) }
    val complete = ChatRequestLogic.isComplete(request, drafts)
    val headerTitle = if (request.questions.size > 1) {
        strings.chatQuestionsTitle(request.questions.size.toLong())
    } else {
        strings.chatOneQuestion
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_continued_question_card"),
        shape = style.cardShape(),
        color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled),
        border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.45f)),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(DshSpace.lg),
            verticalArrangement = Arrangement.spacedBy(DshSpace.md),
        ) {
            Text(
                text = headerTitle,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.onSurface,
            )
            request.questions.forEachIndexed { qIndex, item ->
                val draft = drafts.getOrElse(qIndex) { QuestionDraft() }
                QuestionSection(
                    questionIndex = qIndex,
                    question = item,
                    draft = draft,
                    allowCustom = !ChatRequestLogic.isScheduleAuthorization(request, item),
                    enabled = enabled,
                    strings = strings,
                    onUpdate = { next ->
                        drafts = drafts.toMutableList().also { list ->
                            if (qIndex in list.indices) list[qIndex] = next
                        }
                    },
                )
            }
            Button(
                onClick = {
                    val items = ChatRequestLogic.answerItems(request, drafts)
                    if (enabled && items != null) currentOnAnswer(items)
                },
                enabled = enabled && complete,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .testTag("chat_continued_question_submit"),
            ) {
                Text(text = strings.chatSubmit, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun QuestionSection(
    questionIndex: Int,
    question: UserQuestion,
    draft: QuestionDraft,
    allowCustom: Boolean,
    enabled: Boolean,
    strings: L10n,
    onUpdate: (QuestionDraft) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = DshThemeTokens.colors
    Column(verticalArrangement = Arrangement.spacedBy(DshSpace.xs)) {
        if (!question.header.isNullOrBlank()) {
            Text(
                text = question.header!!,
                style = MaterialTheme.typography.labelMedium,
                color = scheme.tertiary,
            )
        }
        Text(
            text = question.question,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            color = scheme.onSurface,
        )
        if (!question.detail.isNullOrBlank()) {
            Text(
                text = question.detail!!,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
        if (question.multiSelect) {
            Text(
                text = strings.chatMultipleChoices,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
        }

        if (question.options.isNotEmpty()) {
            val groupModifier = if (question.multiSelect) Modifier else Modifier.selectableGroup()
            Column(
                modifier = groupModifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
            ) {
                question.options.forEachIndexed { oIndex, option ->
                    val selected = oIndex in draft.selected
                    val shape = MaterialTheme.shapes.small
                    val rowBg = if (selected) scheme.primaryContainer else scheme.onSurface.copy(alpha = 0.03f)
                    val rowBorder = if (selected) scheme.primary.copy(alpha = 0.5f) else scheme.outlineVariant
                    val interactionModifier = if (question.multiSelect) {
                        Modifier.toggleable(
                            value = selected,
                            enabled = enabled,
                            role = Role.Checkbox,
                            onValueChange = {
                                onUpdate(ChatRequestLogic.toggleOption(draft, oIndex, multiSelect = true))
                            },
                        )
                    } else {
                        Modifier.selectable(
                            selected = selected,
                            enabled = enabled,
                            role = Role.RadioButton,
                            onClick = {
                                onUpdate(ChatRequestLogic.toggleOption(draft, oIndex, multiSelect = false))
                            },
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(rowBg)
                            .border(1.dp, rowBorder, shape)
                            .then(interactionModifier)
                            .testTag("chat_question_${questionIndex}_option_$oIndex")
                            .padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (question.multiSelect) {
                            Checkbox(checked = selected, onCheckedChange = null, enabled = enabled)
                        } else {
                            RadioButton(selected = selected, onClick = null, enabled = enabled)
                        }
                        Spacer(modifier = Modifier.width(DshSpace.sm))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
                            )
                            if (!option.description.isNullOrBlank()) {
                                Text(
                                    text = option.description!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (selected) {
                                        scheme.onPrimaryContainer.copy(alpha = 0.85f)
                                    } else {
                                        colors.textTertiary
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (allowCustom) {
            if (question.options.isNotEmpty()) {
                FilterChip(
                    selected = draft.customOpen,
                    shape = DshThemeTokens.style.pillShape(32f),
                    enabled = enabled,
                    onClick = { onUpdate(ChatRequestLogic.toggleCustom(draft)) },
                    label = { Text(strings.chatCustomAnswer) },
                    modifier = Modifier.testTag("chat_question_${questionIndex}_custom_toggle"),
                )
            }
            if (draft.customOpen) {
                OutlinedTextField(
                    value = draft.customText,
                    onValueChange = { onUpdate(ChatRequestLogic.updateCustomText(draft, it)) },
                    enabled = enabled,
                    placeholder = { Text(strings.chatCustomAnswerHint) },
                    shape = MaterialTheme.shapes.small,
                    minLines = 1,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_question_${questionIndex}_custom_input"),
                )
            }
        }
    }
}

private object RequestIcons {
    val Shield: ImageVector by lazy {
        ImageVector.Builder(
            name = "ReqShield",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3f)
                lineTo(20f, 6f)
                lineTo(20f, 12f)
                curveTo(20f, 16.5f, 16.5f, 19.5f, 12f, 21f)
                curveTo(7.5f, 19.5f, 4f, 16.5f, 4f, 12f)
                lineTo(4f, 6f)
                close()
                moveTo(9f, 12f)
                lineTo(11f, 14f)
                lineTo(15f, 10f)
            }
        }.build()
    }

    val Help: ImageVector by lazy {
        ImageVector.Builder(
            name = "ReqHelp",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3f)
                arcTo(9f, 9f, 0f, isMoreThanHalf = true, isPositiveArc = true, 11.99f, 3f)
                close()
                moveTo(9.5f, 9.5f)
                curveTo(9.5f, 7.8f, 14.5f, 7.8f, 14.5f, 10f)
                curveTo(14.5f, 11.5f, 12f, 11.8f, 12f, 13.5f)
                moveTo(12f, 16.5f)
                lineTo(12f, 16.7f)
            }
        }.build()
    }
}
