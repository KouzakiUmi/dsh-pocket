package io.github.kouzakiumi.dsh_pocket.chat

import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Keep the watch and sheet above the lazy header. Scrolling it off screen must not reset a choice. */
@Composable
internal fun rememberAutoResumeBanner(
    source: SessionAutoResume,
    s: L10n,
    current: () -> Boolean,
    onOpen: (String) -> Unit,
): (@Composable () -> Unit)? {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val feedback = LocalDshFeedback.current
    var report by remember(source) { mutableStateOf<SessionAutoResumeView?>(null) }
    var selected by remember(source) { mutableStateOf<Set<String>?>(null) }
    var sending by remember(source) { mutableStateOf(false) }
    var accepted by remember(source) { mutableStateOf<SessionAutoResumeView?>(null) }
    var failed by remember(source) { mutableStateOf(false) }
    var attempt by remember(source) { mutableIntStateOf(0) }
    LaunchedEffect(source, attempt) {
        failed = false
        try {
            source.watch().collect { next ->
                selected = selected?.let { chosen ->
                    val waiting = next?.waiting.orEmpty().mapTo(hashSetOf()) { it.sessionId }
                    chosen.filter { it in waiting }.take(next?.selectionLimit ?: 0).toSet()
                }
                accepted = null
                report = next
            }
            report = null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: DshException) {
            report = null
            selected = null
            failed = true
        }
    }
    val view = report
    val ready = view != null && !sending && accepted !== view
    fun live() = scope.isActive && current() && view != null && source.current(view)
    fun submit(decision: SessionAutoResumeDecision?) {
        if (!ready || sending || decision == null || !live()) return
        sending = true
        scope.launch {
            try {
                // The login or report can change between a tap and dispatch on the main queue.
                if (!live()) return@launch
                val ok = try {
                    source.decide(decision)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: DshException) {
                    false
                }
                if (isActive && current()) {
                    if (ok) {
                        if (report === view) accepted = view
                        feedback.emit(DshBeat.Success)
                    } else Toast.makeText(context, s.autoResumeFailed, Toast.LENGTH_SHORT).show()
                }
            } finally {
                sending = false
            }
        }
    }
    val chosen = selected
    if (chosen != null) {
        RecoverySheet(
            view, s, chosen, ready,
            onDismiss = { selected = null },
            onToggle = { id ->
                if (live() && !sending && selected === chosen) {
                    selected = if (id in chosen) chosen - id else chosen + id
                }
            },
            onOpen = { id ->
                if (live() && selected != null) {
                    selected = null
                    onOpen(id)
                }
            },
            submit = ::submit,
        )
    }
    if (failed) return {
        val colors = MaterialTheme.colorScheme
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 8.dp),
            color = colors.errorContainer.copy(alpha = 0.85f).compositeOver(colors.surface),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(0.6.dp, colors.error.copy(alpha = 0.25f)),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChatGlyph(0xe060, size = 18, color = colors.error)
                Text(s.autoResumeTitle, Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = colors.onErrorContainer)
                TextButton({ if (scope.isActive && current()) attempt++ }) {
                    Text(s.commonRetry)
                }
            }
        }
    }
    if (view?.visible != true) return null
    return {
        RecoveryCard(view, s, ready, ::submit) {
            if (scope.isActive && current() && report === view) {
                feedback.emit(DshBeat.Tap)
                selected = view.initialSelection()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecoveryCard(
    view: SessionAutoResumeView, s: L10n, ready: Boolean,
    submit: (SessionAutoResumeDecision?) -> Unit, details: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val waiting = view.waiting.size
    val moving = view.moving
    val (title, body) = when {
        waiting > 0 -> s.autoResumeWaiting(waiting.toLong()) to s.autoResumeWaitingBody
        moving > 0 -> s.autoResumeMoving(moving.toLong()) to s.autoResumeMovingBody
        else -> s.autoResumeSettled to s.autoResumeSettledBody(view.resumed.toLong(), view.failed.toLong())
    }
    Surface(
        onClick = details,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 8.dp)
            .testTag("home-auto-resume").semantics { liveRegion = LiveRegionMode.Polite },
        color = colors.primary.copy(alpha = .08f).compositeOver(colors.surface),
        shape = MaterialTheme.shapes.medium, border = BorderStroke(.6.dp, colors.primary.copy(alpha = .16f)),
    ) {
        Column(Modifier.padding(start = 14.dp, top = 12.dp, end = 6.dp, bottom = 6.dp)) {
            Row(Modifier.padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (moving > 0 && waiting == 0) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else ChatGlyph(0xe0ae, size = 20, color = colors.primary)
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(body, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (waiting > 0) {
                    TextButton({ submit(view.resumeAll()) }, enabled = ready && view.selectionLimit > 0) {
                        Text(s.autoResumeAll, fontWeight = FontWeight.SemiBold)
                    }
                } else if (moving == 0) {
                    TextButton({ submit(view.clear()) }, enabled = ready && view.canClear) { Text(s.autoResumeClear) }
                }
                TextButton(details) { Text(s.autoResumeDetails) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecoverySheet(
    view: SessionAutoResumeView?, s: L10n, chosen: Set<String>, ready: Boolean,
    onDismiss: () -> Unit, onToggle: (String) -> Unit, onOpen: (String) -> Unit,
    submit: (SessionAutoResumeDecision?) -> Unit,
) {
    DshBottomSheet(onDismiss, title = s.autoResumeTitle, closeContentDescription = s.commonClose) {
        if (view?.visible != true) {
            Text(s.autoResumeNothing, Modifier.padding(24.dp), color = DshThemeTokens.colors.textTertiary)
        } else Column(Modifier.fillMaxWidth().fillMaxHeight(.7f).padding(bottom = 8.dp)) {
            val waiting = view.waiting.isNotEmpty()
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                Text(
                    if (waiting) s.autoResumeSheetHint(view.selectionLimit.toLong()) else s.autoResumeSheetSettled,
                    Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (waiting) DshSettingsSection(title = s.autoResumeGroupWaiting) {
                    for (item in view.waiting) {
                        val checked = item.sessionId in chosen
                        DshSettingsRow(
                            title = item.title?.takeIf(String::isNotBlank) ?: s.autoResumeUntitled,
                            modifier = Modifier.semantics { toggleableState = ToggleableState(checked) },
                            leading = { RecoveryCheck(checked) }, showChevron = false, role = Role.Checkbox,
                            enabled = ready && (checked || chosen.size < view.selectionLimit),
                            onClick = { onToggle(item.sessionId) },
                        )
                    }
                }
                if (view.others.isNotEmpty()) DshSettingsSection(title = s.autoResumeGroupNow) {
                    for (item in view.others) RecoveryItem(item, s, onOpen)
                }
                if (view.earlier.isNotEmpty()) DshSettingsSection(title = s.autoResumeGroupEarlier) {
                    for (item in view.earlier) RecoveryItem(item, s, onOpen)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (waiting) {
                    TextButton({ submit(view.letGo()) }, Modifier.weight(1f), enabled = ready) { Text(s.autoResumeLetGo) }
                    Button({ submit(view.chosen(chosen)) }, Modifier.weight(1f), enabled = ready && chosen.isNotEmpty()) {
                        Text(s.autoResumeChosen(chosen.size.toLong()))
                    }
                } else OutlinedButton({ submit(view.clear()) }, Modifier.weight(1f), enabled = ready && view.canClear) {
                    Text(s.autoResumeClear)
                }
            }
        }
    }
}

@Composable
private fun RecoveryCheck(checked: Boolean) {
    val colors = MaterialTheme.colorScheme
    val border = if (checked) colors.primary else colors.outline
    Box(
        Modifier.size(20.dp).border(1.5.dp, border, CircleShape)
            .then(if (checked) Modifier.background(colors.primary, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) ChatGlyph(0xe02f, size = 12, color = colors.onPrimary)
    }
}

@Composable
private fun RecoveryItem(item: SessionAutoResumeItem, s: L10n, onOpen: (String) -> Unit) {
    val colors = DshThemeTokens.colors
    val note = when (item.status) {
        "queued" -> s.autoResumeQueued
        "resuming" -> s.autoResumeResuming
        "resumed" -> if (item.errorCode == "SESSION_AUTO_RESUME_UNFLUSHED") s.autoResumeUnflushed else s.autoResumeResumed
        "failed" -> item.error?.takeIf(String::isNotBlank) ?: s.autoResumeFailedItem
        else -> item.status
    }
    DshSettingsRow(
        title = item.title?.takeIf(String::isNotBlank) ?: s.autoResumeUntitled, subtitle = note,
        leading = {
            when (item.status) {
                "queued" -> Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                "resuming" -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 1.8.dp)
                "resumed" -> ChatGlyph(0xe02f, size = 18, color = colors.success)
                "failed" -> ChatGlyph(0xe060, size = 18, color = colors.warning)
                else -> ChatGlyph(0xe0ae, size = 18, color = colors.textTertiary)
            }
        },
        onClick = if (item.status == "resumed") ({ onOpen(item.sessionId) }) else null,
    )
}
