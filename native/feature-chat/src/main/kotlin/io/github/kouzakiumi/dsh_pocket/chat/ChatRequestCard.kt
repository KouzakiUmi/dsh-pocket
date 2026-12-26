package io.github.kouzakiumi.dsh_pocket.chat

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

/**
 * Pure Compose approval / user-question card styled with [DshThemeTokens].
 *
 * - Explicit user actions only; auto-allow grants are strictly owned by upper layers.
 * - State is keyed by [PendingHostRequest] object identity so a redelivery (even with the
 *   same `eventId`) always resets selections and free-text drafts cleanly.
 * - Question submissions always validate through [HostOutcome.Answers.of].
 * - [onHold] when non-null performs holds for both edit gestures and the pause button; when null,
 *   edit gestures fall back to [onQuestionEdit].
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
    onQuestionEdit: () -> Unit = {},
    draftStore: QuestionDraftStore? = null,
    onHold: (suspend () -> Boolean)? = null,
    watchTimeout: ((QuestionTimeoutListener) -> Closeable?)? = null,
    claimWait: ((QuestionTimeoutListener) -> Closeable?)? = null,
) {
    val currentOnRespond by rememberUpdatedState(onRespond)
    key(request) {
        when (val event = request.event) {
            is ApprovalRequestedEvent -> ApprovalRequestCardBody(
                request = event.request,
                strings = strings,
                passLabel = passLabel,
                enabled = enabled,
                onRespond = { outcome -> if (enabled) currentOnRespond(outcome) },
                modifier = modifier,
            )
            is UserQuestionRequestedEvent -> QuestionRequestCardBody(
                identityKey = request,
                onEdit = onQuestionEdit,
                request = event.request,
                strings = strings,
                enabled = enabled,
                onRespond = { outcome -> if (enabled) currentOnRespond(outcome) },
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
private fun ApprovalRequestCardBody(
    request: ApprovalRequest,
    strings: L10n,
    passLabel: String,
    enabled: Boolean,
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
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = DshShapeTokens.radiusSm,
                    color = colors.codeWellBg,
                    border = BorderStroke(style.borderWidth, colors.codeWellBorder),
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
                    onClick = { onRespond(HostOutcome.Reject) },
                    enabled = enabled,
                    shape = DshShapeTokens.radiusMd,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .testTag("chat_request_reject"),
                    contentPadding = PaddingValues(horizontal = DshSpace.md),
                ) {
                    Text(text = strings.chatDecline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Button(
                    onClick = { onRespond(HostOutcome.AllowOnce) },
                    enabled = enabled,
                    shape = DshShapeTokens.radiusMd,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .testTag("chat_request_allow_once"),
                    contentPadding = PaddingValues(horizontal = DshSpace.md),
                ) {
                    Text(text = strings.chatAllowOnce, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                TextButton(
                    onClick = { onRespond(HostOutcome.Pass) },
                    enabled = enabled,
                    modifier = Modifier.testTag("chat_request_pass"),
                    colors = ButtonDefaults.textButtonColors(contentColor = scheme.onSurfaceVariant),
                ) {
                    Text(text = passLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    val waitCallId = QuestionWaitLogic.claimableCallId(request)
    val isTimedWait = waitCallId != null
    val isWaitOrTimed = request.timed || !request.raw.isNull("wait")
    val hasClaimWait = claimWait != null
    var drafts by remember(identityKey, draftStore) {
        mutableStateOf(draftStore?.initial(identityKey, request) ?: ChatRequestLogic.initialDrafts(request))
    }
    var deadlineState by remember(identityKey) { mutableStateOf(QuestionDeadlineState()) }
    var waitState by remember(identityKey, waitCallId) { mutableStateOf(QuestionWaitState()) }
    var nowMs by remember(identityKey) { mutableStateOf(System.nanoTime() / 1_000_000L) }
    val currentOnHold by rememberUpdatedState(onHold)
    val currentWatch by rememberUpdatedState(watchTimeout)
    val currentClaimWait by rememberUpdatedState(claimWait)
    val complete = ChatRequestLogic.isComplete(request, drafts)

    LaunchedEffect(identityKey, request.timeoutId, isWaitOrTimed) {
        if (isWaitOrTimed) return@LaunchedEffect
        val watch = currentWatch ?: return@LaunchedEffect
        if (request.timeoutId == null) return@LaunchedEffect
        val handle = try {
            watch(object : QuestionTimeoutListener {
                override fun onRemaining(remainingMs: Long) {
                    deadlineState = QuestionDeadlineLogic.apply(
                        deadlineState, QuestionTimeoutEvent.Remaining(remainingMs), System.nanoTime() / 1_000_000L,
                    )
                }

                override fun onHeld() {
                    deadlineState = QuestionDeadlineLogic.apply(deadlineState, QuestionTimeoutEvent.Held, 0L)
                }

                override fun onEnd() {
                    deadlineState = QuestionDeadlineLogic.apply(deadlineState, QuestionTimeoutEvent.Ended, 0L)
                }

                override fun onError() {
                    deadlineState = QuestionDeadlineLogic.apply(deadlineState, QuestionTimeoutEvent.Failed, 0L)
                }
            })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        try {
            awaitCancellation()
        } finally {
            runCatching { handle?.close() }
        }
    }

    LaunchedEffect(identityKey, waitCallId, hasClaimWait) {
        val claim = currentClaimWait
        if (waitCallId == null || claim == null) {
            waitState = QuestionWaitState()
            return@LaunchedEffect
        }
        val stateLock = Any()
        var active = true
        val handle = try {
            claim(object : QuestionTimeoutListener {
                override fun onRemaining(remainingMs: Long) {
                    synchronized(stateLock) {
                        if (!active) return
                        waitState = QuestionWaitLogic.apply(
                            waitState, QuestionTimeoutEvent.Remaining(remainingMs), System.nanoTime() / 1_000_000L,
                        )
                    }
                }

                override fun onHeld() {
                    synchronized(stateLock) {
                        if (!active) return
                        waitState = QuestionWaitLogic.apply(waitState, QuestionTimeoutEvent.Held, 0L)
                    }
                }

                override fun onEnd() {
                    synchronized(stateLock) {
                        if (!active) return
                        waitState = QuestionWaitLogic.apply(waitState, QuestionTimeoutEvent.Ended, 0L)
                    }
                }

                override fun onError() {
                    synchronized(stateLock) {
                        if (!active) return
                        waitState = QuestionWaitLogic.apply(waitState, QuestionTimeoutEvent.Failed, 0L)
                    }
                }
            })
        } catch (cancelled: CancellationException) {
            active = false
            throw cancelled
        } catch (_: Exception) {
            active = false
            null
        }
        try {
            awaitCancellation()
        } finally {
            synchronized(stateLock) { active = false }
            runCatching { handle?.close() }
        }
    }

    val deadlineTicking = !isWaitOrTimed && deadlineState.remainingMs != null && !deadlineState.held
    val waitTicking = isTimedWait && hasClaimWait && waitState.remainingMs != null && !waitState.closed
    LaunchedEffect(deadlineTicking, waitTicking, identityKey) {
        if (deadlineTicking || waitTicking) {
            nowMs = System.nanoTime() / 1_000_000L
            while (true) {
                delay(1_000L)
                nowMs = System.nanoTime() / 1_000_000L
            }
        }
    }

    fun launchHold() {
        if (isWaitOrTimed) return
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
                val left = if (isWaitOrTimed) null else deadlineState.remainingAt(nowMs)
                val waitLeft = if (isTimedWait && hasClaimWait) waitState.remainingAt(nowMs) else null
                if (left != null && left > 0L) {
                    TextButton(
                        onClick = { launchHold() },
                        enabled = onHold != null && !deadlineState.holding,
                        modifier = Modifier.testTag("chat_request_question_pause"),
                    ) {
                        Text(
                            text = "${strings.viewUiTimerPause} · ${strings.viewTimerAlarmSeconds((left + 999L) / 1000L)}",
                            maxLines = 1,
                            modifier = Modifier.testTag("chat_request_question_countdown"),
                        )
                    }
                } else if (waitLeft != null) {
                    Text(
                        text = strings.viewTimerAlarmSeconds((waitLeft + 999L) / 1000L),
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.testTag("chat_request_question_wait_countdown"),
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
                    onClick = { onRespond(HostOutcome.RejectQuestion.declined()) },
                    enabled = enabled,
                    shape = DshShapeTokens.radiusMd,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .testTag("chat_request_question_decline"),
                    contentPadding = PaddingValues(horizontal = DshSpace.md),
                ) {
                    Text(text = strings.chatDeclineQuestion, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Button(
                    onClick = {
                        val outcome = ChatRequestLogic.buildAnswers(request, drafts)
                        if (outcome != null) onRespond(outcome)
                    },
                    enabled = enabled && complete,
                    shape = DshShapeTokens.radiusMd,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .testTag("chat_request_question_submit"),
                    contentPadding = PaddingValues(horizontal = DshSpace.md),
                ) {
                    Text(text = strings.chatSubmit, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                shape = DshShapeTokens.radiusMd,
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
                    val shape = DshShapeTokens.radiusSm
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
                    shape = DshShapeTokens.radiusSm,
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
