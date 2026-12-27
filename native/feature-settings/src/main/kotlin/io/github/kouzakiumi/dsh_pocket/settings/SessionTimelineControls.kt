package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val LocalTimelineControls = staticCompositionLocalOf<TimelineControls?> { null }

@Composable
internal fun TimelineEditing(
    host: PresetHost, actions: SessionActions, running: Boolean, content: @Composable () -> Unit,
) {
    val liveTurn by rememberUpdatedState(running)
    val scope = rememberCoroutineScope()
    val controls = remember(host, actions) {
        TimelineEditor.direct(host, actions) { liveTurn }?.let { TimelineControls(it, scope) }
    }
    CompositionLocalProvider(LocalTimelineControls provides controls, content = content)
}

internal data class TimelineDialog(val target: TimelineTarget, val note: Boolean)

internal class TimelineControls(private val editor: TimelineEditor, private val scope: CoroutineScope) {
    var dialog by mutableStateOf<TimelineDialog?>(null)
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)

    fun submit(s: L10n, target: TimelineTarget, choice: TimelineChoice) {
        if (busy) return
        busy = true
        dialog = null
        notice = null
        // The session owns the write, not the modal. Closing a sheet must not drop a receipt.
        scope.launch {
            try {
                notice = when (editor.submit(s, target, choice)) {
                    TimelineResult.Noted -> s.chatTimelineNoted
                    TimelineResult.Requested -> s.chatTimelineAsked
                    TimelineResult.SavedOnly -> s.chatTimelineSavedOnly
                    TimelineResult.ReceiptUnknown -> s.chatTimelineReceiptUnknown
                    TimelineResult.Unavailable -> s.chatTimelineUnavailable
                    TimelineResult.Failed -> s.chatTimelineEditFailed
                    TimelineResult.Prioritized, TimelineResult.Busy -> null
                }
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun TimelinePlanButton(s: L10n, tree: TimelineTree) {
    val controls = LocalTimelineControls.current ?: return
    IconButton(onClick = { controls.dialog = TimelineDialog(TimelineTarget(tree), false) },
        enabled = !controls.busy, modifier = Modifier.testTag("timeline-plan-actions")) {
        Text("⋯", Modifier.clearAndSetSemantics { contentDescription = s.chatTimelineActions },
            style = MaterialTheme.typography.titleLarge)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimelineTaskButtons(s: L10n, target: TimelineTarget, details: (() -> Unit)? = null) {
    val controls = LocalTimelineControls.current
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (details != null) AssistChip(onClick = details, label = { Text(s.chatTimelineOpenDetails) })
        if (controls != null && target.status != "retired" && (details == null || target.status != "done")) {
            if (target.canControl) {
                AssistChip(onClick = { controls.submit(s, target, TimelineChoice.Control) }, enabled = !controls.busy,
                    label = { Text(if (target.paused) s.chatTimelineResume else s.chatTimelinePause) })
            }
            AssistChip(onClick = { controls.dialog = TimelineDialog(target, true) },
                enabled = !controls.busy, label = { Text(s.chatTimelineDiscuss) })
            if (target.task != null) {
                AssistChip(onClick = { controls.dialog = TimelineDialog(target, false) },
                    modifier = Modifier.testTag("timeline-priority-" + target.task.id),
                    enabled = !controls.busy, label = { Text(s.chatTimelinePriority) })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimelineActionOverlay(s: L10n, view: SessionTimeline) {
    val controls = LocalTimelineControls.current ?: return
    DisposableEffect(controls) { onDispose { controls.dialog = null } }
    if (controls.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    val notice = controls.notice
    if (notice != null) {
        Text(notice, Modifier.padding(horizontal = DshSheetGutter, vertical = 4.dp).testTag("timeline-result"),
            style = MaterialTheme.typography.bodyMedium)
        LaunchedEffect(notice) {
            delay(4000)
            if (controls.notice == notice) controls.notice = null
        }
    }
    val dialog = controls.dialog ?: return
    val target = dialog.target.resolve(view)
    if (target == null) {
        LaunchedEffect(dialog) { controls.dialog = null; controls.notice = s.chatTimelineGone }
        return
    }
    val about = target.task?.title ?: target.tree?.title ?: target.report?.periodMs?.let {
        val minutes = (it / 60000.0).roundToLong()
        val duration = if (minutes >= 60 && minutes % 60 == 0L) s.chatTimelineReportHours(minutes / 60)
            else s.chatTimelineReportMinutes(minutes)
        s.chatTimelineChronicleReports + " · " + duration
    } ?: s.chatTimelineChronicleReports
    val close = { controls.dialog = null }
    if (dialog.note) {
        var text by remember(dialog) { mutableStateOf("") }
        val focus = remember { FocusRequester() }
        DshBottomSheet(close, title = s.chatTimelineDiscuss) {
            Column(Modifier.imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = DshSheetGutter).padding(bottom = 16.dp)) {
                Text(s.chatTimelineAbout(about), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(vertical = 10.dp)
                    .focusRequester(focus).testTag("timeline-note"), minLines = 3, maxLines = 8,
                    placeholder = { Text(s.chatTimelineNoteHint) })
                Button(onClick = { controls.submit(s, target, TimelineChoice.Note(text)) },
                    enabled = text.isNotBlank() && !controls.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)) {
                    Text(s.chatTimelineNoteSend)
                }
                LaunchedEffect(focus) { focus.requestFocus() }
            }
        }
        return
    }
    DshBottomSheet(close, title = about) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            val plan = target.task == null
            Text((if (plan) s.chatTimelineMsgPlan else s.chatTimelineMsgTask) + " · " + s.timelineStatus(target.status),
                Modifier.padding(horizontal = DshSheetGutter, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
            DshSheetGroup {
                if (target.canControl) {
                    val title = when {
                        target.paused && plan -> s.chatTimelineResumePlan
                        target.paused -> s.chatTimelineResume
                        plan -> s.chatTimelinePausePlan
                        else -> s.chatTimelinePause
                    }
                    DshSettingsRow(title, subtitle = if (target.paused) s.chatTimelineResumeHint else s.chatTimelinePauseHint,
                        enabled = !controls.busy, showChevron = false,
                        onClick = { controls.submit(s, target, TimelineChoice.Control) })
                    DshSettingsDivider()
                }
                DshSettingsRow(s.chatTimelineDiscuss, subtitle = s.chatTimelineDiscussHint, enabled = !controls.busy,
                    showChevron = false, onClick = { controls.dialog = TimelineDialog(target, true) })
            }
            val task = target.task
            if (task != null) {
                Row(Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(s.chatTimelinePriority, Modifier.widthIn(max = 92.dp))
                    Row(Modifier.weight(1f).background(MaterialTheme.colorScheme.surfaceVariant,
                        androidx.compose.foundation.shape.CircleShape).padding(3.dp)) {
                        for (priority in listOf(null, "P0", "P1", "P2", "P3")) {
                            val selected = task.priority == priority
                            Surface(onClick = {
                                if (!selected) controls.submit(s, target, TimelineChoice.Priority(priority))
                            }, modifier = Modifier.weight(if (priority == null) 1.4f else 1f),
                                enabled = !controls.busy, shape = androidx.compose.foundation.shape.CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.surface else androidx.compose.ui.graphics.Color.Transparent
                            ) {
                                Box(Modifier.heightIn(min = 36.dp), contentAlignment = Alignment.Center) {
                                    Text(priority ?: s.chatTimelinePriorityNone, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
