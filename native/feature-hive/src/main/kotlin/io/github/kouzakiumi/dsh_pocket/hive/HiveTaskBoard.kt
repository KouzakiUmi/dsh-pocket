package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Task order follows the room log. Exactly one row is expanded, even as revisions stream in. */
@Composable
internal fun HiveTaskBoardContent(
    roomId: String?,
    roomView: HiveRoomView?,
    strings: L10n,
    onAnswerTask: ((String, String, String) -> Unit)?,
    onAssign: ((String, String) -> Unit)?,
    inactiveTasks: Set<String>,
    onAddTask: ((String) -> Unit)? = null,
    state: HiveRoomScreenState = HiveRoomScreenState(),
    onAction: (suspend (HiveTaskAction) -> Unit)? = null,
) {
    val tasks = roomView?.tasks?.values?.toList().orEmpty()
    val host = state.host
    val scope = rememberCoroutineScope()
    var expanded by remember(host.id, roomId) { mutableStateOf<String?>(null) }
    var adding by remember(host.id, roomId) { mutableStateOf(false) }
    var busy by remember(host.id, roomId) { mutableStateOf(false) }
    var failed by remember(host.id, roomId) { mutableStateOf<HiveWorkTarget?>(null) }
    val now by produceState(System.currentTimeMillis(), roomId) {
        while (true) {
            delay(10_000)
            value = System.currentTimeMillis()
        }
    }
    fun send(action: HiveTaskAction, success: () -> Unit = {}) {
        if (busy || onAction == null) return
        busy = true
        failed = null
        scope.launch {
            try {
                onAction(action)
                success()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = action.target
            } finally {
                busy = false
            }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().testTag(HiveRoomTags.Board),
        contentPadding = PaddingValues(horizontal = 15.dp, vertical = 6.dp),
    ) {
        if (roomView != null && roomId != null) items(tasks, key = { it.id }) { task ->
            val member = roomView.seats[task.who]
            val target = HiveWorkTarget(host.id, roomId, task.id, revision = task.rev)
            val session = member?.let { seat ->
                host.place(seat.node)?.sessions?.singleOrNull {
                    it.room == roomId && it.seat == seat.id && it.agent == seat.agent
                }
            }
            val status = when (task.state) {
                HiveRoomTaskState.Done -> strings.ago(task.time, now)
                HiveRoomTaskState.Need -> strings.roomYourCall
                HiveRoomTaskState.Open -> task.needs.asSequence().mapNotNull(roomView.tasks::get)
                    .firstOrNull { it.state != HiveRoomTaskState.Done }?.let { strings.roomWaitsFor(it.title) }
                    ?: strings.roomNobody
                HiveRoomTaskState.Doing -> if (task.step > 0 && session?.still == null) {
                    "${task.step}/${task.steps.size}"
                } else strings.hiveNowText(session, now) ?: strings.hiveBusy
            }
            val open = expanded == task.id
            Column {
                Row(Modifier.fillMaxWidth().testTag(HiveRoomTags.task(task.id))
                    .clickable { expanded = if (open) null else task.id }.heightIn(min = 42.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    HiveTaskProgress(task)
                    Text(task.title.ifBlank { task.id }, Modifier.weight(1f), maxLines = 1,
                        style = MaterialTheme.typography.bodyMedium, overflow = TextOverflow.Ellipsis)
                    Text(status, Modifier.widthIn(max = 150.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (task.state == HiveRoomTaskState.Need) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (member != null) ChatAgentMark(member.agent, member.displayName, 19)
                }
                if (task.state == HiveRoomTaskState.Need) {
                    task.question?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    if (onAnswerTask != null) {
                        HiveTaskAnswer(task, roomId, onAnswerTask, task.id !in inactiveTasks, strings)
                    }
                }
                AnimatedVisibility(open) {
                    Column(Modifier.fillMaxWidth().padding(start = 29.dp, bottom = 10.dp)
                        .testTag("hive-task-detail-${task.id}"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HiveTaskDetails(task, member, strings)
                        if (task.state == HiveRoomTaskState.Open) {
                            if (onAction != null) {
                                HiveAssignment(roomView, state, strings, target, busy) { seat ->
                                    send(HiveTaskAction(target, seat = seat.id))
                                }
                            } else if (onAssign != null) {
                                TextButton({ onAssign(roomId, task.id) }, Modifier.testTag("hive-assign-" + task.id)) {
                                    Text(strings.roomGiveTo)
                                }
                            }
                        }
                        if (task.state == HiveRoomTaskState.Doing && member != null && onAction != null &&
                            host.canAddress(member, state.disabledLocally)
                        ) key(member.id) {
                            HiveBoardInput("hive-task-note-${task.id}", strings.roomAddTo(member.displayName),
                                strings.commonSend, busy, autofocus = false) { value, clear ->
                                send(HiveTaskAction(target, strings.roomAbout(task.title, value), member.id), clear)
                            }
                        }
                        if (failed == target) Text(strings.hiveAskFailed, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        if (roomId != null && (onAction != null || onAddTask != null)) item {
            val target = HiveWorkTarget(host.id, roomId)
            if (adding && onAction != null) {
                HiveBoardInput("hive-board-new", strings.roomNewTask, strings.commonAdd, busy,
                    autofocus = true, limit = 1_000) { value, clear ->
                    send(HiveTaskAction(target, value)) { clear(); adding = false }
                }
                if (failed == target) Text(strings.hiveAskFailed, color = MaterialTheme.colorScheme.error)
            } else TextButton({
                if (onAction != null) adding = true else onAddTask?.invoke(roomId)
            }, Modifier.testTag("hive-board-add")) { Text("+  " + strings.roomAddTask) }
        } else if (tasks.isEmpty()) item { Text(strings.chatTimelineEmpty) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HiveAssignment(
    room: HiveRoomView, state: HiveRoomScreenState, s: L10n, target: HiveWorkTarget,
    busy: Boolean, assign: (HiveRoomSeat) -> Unit,
) {
    FlowRow(Modifier.fillMaxWidth().testTag("hive-assign-" + target.task),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(s.roomGiveTo, Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodySmall)
        for (seat in room.seats.values) {
            if (!target.accepts(state.host, state.disabledLocally, seat.id)) continue
            IconButton({ assign(seat) }, Modifier.testTag("hive-assign-${target.task}-${seat.id}")
                .semantics { contentDescription = seat.displayName }, enabled = !busy) {
                ChatAgentMark(seat.agent, seat.displayName, 26)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HiveTaskDetails(task: HiveRoomTask, member: HiveRoomSeat?, s: L10n) {
    val tint = rememberHiveCanvasTint()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    if (task.steps.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        task.steps.forEachIndexed { index, step ->
            val active = index == task.step && task.state == HiveRoomTaskState.Doing
            Surface(shape = CircleShape, color = when {
                active -> tint.honey
                index < task.step -> tint.ghost.copy(alpha = 0f)
                else -> tint.ghost.copy(alpha = .13f)
            }) {
                Text(step, Modifier.padding(horizontal = 9.dp, vertical = 2.dp), style = small,
                    color = if (active) tint.solid else muted)
            }
        }
    }
    if (task.state != HiveRoomTaskState.Done) {
        task.details?.let { Text(it, style = small, color = muted, maxLines = 6, overflow = TextOverflow.Ellipsis) }
    }
    task.result?.let(::hiveHeadline)?.takeIf { it.isNotEmpty() }?.let {
        Text(it, style = small, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
    if (task.state == HiveRoomTaskState.Done && task.since != null) {
        Text(s.roomTook(member?.displayName.orEmpty(), maxOf(1L, (task.time - task.since) / 60_000L)),
            style = small, color = muted)
    }
    task.made.forEach { HiveDocumentChip(HiveDocument.Made(task.id, task.rev, it), s) }
    task.why?.let { Text(it, style = small, color = muted) }
}

@Composable
private fun HiveBoardInput(
    tag: String, hint: String, action: String, busy: Boolean, autofocus: Boolean, limit: Int = 100_000,
    send: (String, () -> Unit) -> Unit,
) {
    val focus = LocalFocusManager.current
    val request = remember { FocusRequester() }
    var draft by remember { mutableStateOf("") }
    fun submit() {
        val value = draft.trim()
        if (value.isNotEmpty() && !busy) send(value) {
            draft = ""
            focus.clearFocus()
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            draft, { if (it.length <= limit) draft = it }, Modifier.weight(1f).testTag(tag).focusRequester(request),
            singleLine = true, enabled = !busy, placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { submit() }),
        )
        TextButton(::submit, Modifier.testTag("$tag-send"), enabled = !busy && draft.isNotBlank()) { Text(action) }
    }
    if (autofocus) LaunchedEffect(request) { request.requestFocus() }
}

@Composable
private fun HiveTaskProgress(task: HiveRoomTask) {
    val tint = rememberHiveCanvasTint()
    val part by animateFloatAsState(task.progress, label = "TaskProgress")
    Canvas(Modifier.size(20.dp)) {
        val scale = size.width / 20f
        val stroke = Stroke(1.7f * scale, cap = StrokeCap.Round)
        val inset = Offset(scale, scale)
        val bounds = Size(size.width * .9f, size.height * .9f)
        val faint = tint.ink.copy(alpha = .25f)
        if (task.state == HiveRoomTaskState.Open) {
            repeat(10) { drawArc(faint, it * 36f, 18f, false, inset, bounds, style = stroke) }
        } else {
            drawArc(faint, 0f, 360f, false, inset, bounds, style = stroke)
            if (part > 0f) drawArc(tint.honey, -90f, 360f * part, false, inset, bounds, style = stroke)
            if (task.state == HiveRoomTaskState.Done) {
                drawLine(tint.honey, Offset(6.4f, 10.2f) * scale, Offset(8.9f, 12.7f) * scale,
                    stroke.width, StrokeCap.Round)
                drawLine(tint.honey, Offset(8.9f, 12.7f) * scale, Offset(13.5f, 7.6f) * scale,
                    stroke.width, StrokeCap.Round)
            } else if (task.state == HiveRoomTaskState.Need) {
                drawLine(tint.accent, Offset(10f, 6.6f) * scale, Offset(10f, 10.6f) * scale,
                    stroke.width, StrokeCap.Round)
                drawCircle(tint.accent, stroke.width / 2, Offset(10f, 13.4f) * scale)
            }
        }
    }
}
