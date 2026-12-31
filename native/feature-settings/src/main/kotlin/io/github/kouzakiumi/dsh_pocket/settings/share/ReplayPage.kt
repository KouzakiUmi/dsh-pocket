package io.github.kouzakiumi.dsh_pocket.settings.share

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdown
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdownLabels
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshBackdropOverlay
import io.github.kouzakiumi.dsh_pocket.core.design.dshBackdrop
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.delay

/** Passive replay. No URL resolver, remote Markdown pictures or live tool surfaces. */
@Composable
internal fun ReplayPage(
    replay: Replay, strings: L10n, onBack: () -> Unit, onEdit: (() -> Unit)?,
    onPreferences: (() -> Unit)? = null,
    onImport: (() -> Unit)? = null,
) = with(strings) {
    BackHandler(onBack = onBack)
    val rows = replay.entries
    val timing = remember(replay) { ReplayTimeline(rows) }
    val list = rememberLazyListState()
    var playing by remember(replay) { mutableStateOf(false) }
    var waiting by remember(replay) { mutableStateOf(replay.conversation && timing.duration > 0) }
    var position by remember(replay) { mutableDoubleStateOf(0.0) }
    var speed by remember { mutableIntStateOf(1) }
    var full by remember(replay) { mutableStateOf(!replay.conversation || timing.duration == 0.0) }
    val visible = if (full) rows.size else timing.visible(position)
    LaunchedEffect(waiting) {
        if (waiting) {
            delay(450)
            waiting = false
            playing = true
        }
    }
    LaunchedEffect(playing, speed) {
        if (!playing) return@LaunchedEffect
        var previous = withFrameMillis { it }
        while (position < timing.duration) {
            val frame = withFrameMillis { it }
            if (frame - previous >= 33) {
                position = minOf(timing.duration, position + minOf(250L, frame - previous) * speed)
                previous = frame
            }
        }
        playing = false
    }
    LaunchedEffect(visible, full) {
        if (!full && visible > 0) list.scrollToItem(visible - 1)
        if (full) list.scrollToItem(0)
    }
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    Box(Modifier.fillMaxSize().dshBackdrop()) {
        LocalDshBackdropOverlay.current?.invoke()
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(commonBack) }
            Column(Modifier.weight(1f)) {
                Text(replay.title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                if (replay.conversation) {
                    val meta = remember(replay, strings) { replay.description(strings) }
                    Text(meta, style = MaterialTheme.typography.labelSmall, maxLines = 2)
                }
            }
            if (replay.conversation && rows.isNotEmpty()) TextButton(onClick = {
                waiting = false
                playing = false
                full = true
                position = timing.duration
            }) { Text(viewReplayFull) }
        }
        if (replay.conversation && timing.duration > 0) {
            Surface(shape = MaterialTheme.shapes.extraLarge,
                color = surfaces.card.effectiveFill(surfaces.blurEnabled),
                border = BorderStroke(style.borderWidth, surfaces.card.hairline)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        waiting = false
                        full = false
                        if (position >= timing.duration) position = 0.0
                        playing = !playing
                    }) {
                        Text(if (playing) viewReplayPause else if (position >= timing.duration) viewReplayRestart else viewReplayPlay)
                    }
                    Slider(modifier = Modifier.weight(1f), value = position.toFloat(), onValueChange = {
                        waiting = false
                        full = false
                        playing = false
                        position = it.toDouble().coerceIn(0.0, timing.duration)
                    }, valueRange = 0f..timing.duration.toFloat())
                    Text(replayClock(position), style = MaterialTheme.typography.labelSmall)
                    TextButton(onClick = { speed = if (speed == 4) 1 else speed * 2 },
                        modifier = Modifier.semantics { contentDescription = viewReplaySpeed(speed.toLong()) }) {
                        Text("$speed×")
                    }
                }
            }
        }
        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 14.dp)) {
            if (rows.isEmpty()) item { Text(viewShareEmpty) }
            items(visible) { index ->
                val row = rows[index]
                if (row.type != "turn") {
                    val beat = timing.beats[index]
                    ReplayRow(row, strings, beat, if (full || position >= beat.end) beat.end else position)
                }
            }
        }
        if (onImport != null) {
            Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text(pluginsImportProfile) }
        } else if (onPreferences != null) {
            Button(onClick = onPreferences, modifier = Modifier.fillMaxWidth()) { Text(pluginsPersonalPreferences) }
        }
        if (onEdit != null && replay.conversation && rows.any { it.type == "user" || it.type == "reply" }) {
            Button(onClick = { waiting = false; playing = false; onEdit() }, modifier = Modifier.fillMaxWidth()) {
                Text(viewReplayContinue)
            }
        }
        }
    }
}

private fun replayClock(position: Double): String {
    val sec = position.toLong() / 1000
    return "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"
}

internal fun Replay.description(s: L10n): String = buildList {
    val day = start.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    add(s.viewReplayDate(day.monthValue.toString(), day.dayOfMonth.toLong()))
    model?.takeIf(String::isNotBlank)?.let { add(it) }
    range?.let { add(if (it.first == it.last) s.viewShareTurn(it.first) else s.viewReplayTurns(it.first, it.last)) }
    val seconds = entries.maxOfOrNull { it.time.coerceIn(0, Int.MAX_VALUE.toLong()) +
        (it.duration ?: 0).coerceIn(0, Int.MAX_VALUE.toLong()) }?.div(1000) ?: 0
    if (seconds > 0) {
        val minutes = seconds / 60
        add(when {
            seconds < 60 -> s.viewReplaySeconds(seconds)
            minutes < 60 -> s.viewReplayMinutes(minutes)
            minutes % 60 == 0L -> s.viewReplayHours(minutes / 60)
            else -> s.viewReplayHoursMinutes(minutes / 60, minutes % 60)
        })
    }
}.joinToString(" · ")

@Composable
private fun ReplayRow(row: ReplayEntry, s: L10n, beat: ReplayBeat, position: Double) {
    val complete = position >= beat.end
    var expanded by remember(row) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (row.type == "user") Alignment.End else Alignment.Start) {
        if (row.type == "tool") {
            val surfaces = DshThemeTokens.surfaces
            val style = DshThemeTokens.style
            Surface(onClick = { expanded = !expanded }, shape = style.cardShape(),
                color = surfaces.card.effectiveFill(surfaces.blurEnabled),
                border = BorderStroke(style.borderWidth, surfaces.card.hairline)) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(listOfNotNull(row.verb ?: row.name, row.summary).joinToString(" · "),
                        style = MaterialTheme.typography.labelLarge, maxLines = if (expanded) 20 else 2)
                    if (!complete) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else {
                        when (row.status) {
                            "failed" -> Text(s.viewContinueFailed, color = MaterialTheme.colorScheme.error)
                            "denied" -> Text(s.viewContinueDeclined)
                            "cancelled" -> Text(s.viewContinueCancelled)
                        }
                        if (expanded) SelectionContainer {
                            Text(listOfNotNull(row.arguments?.toString(), row.result).joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        } else {
            row.pictures.forEach { image ->
                AsyncImage(image, s.viewShareImageMarker, Modifier.widthIn(max = 240.dp).heightIn(max = 240.dp))
            }
            if (row.type == "reply" && !row.thinking.isNullOrEmpty()) {
                TextButton(onClick = { expanded = !expanded }) { Text(s.viewShareThinking) }
                if (expanded || position < beat.think) {
                    SelectionContainer { Text(row.thinking.replayPrefix(position, beat.start, beat.think),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                }
            }
            val text = if (complete || row.type != "reply") row.text else row.text.replayPrefix(position, beat.think, beat.end)
            if (text.isNotEmpty()) {
                when {
                    row.type == "user" -> Surface(
                        color = DshThemeTokens.surfaces.userBubble,
                        contentColor = DshThemeTokens.surfaces.onUserBubble,
                        shape = DshThemeTokens.style.bubbleShape(),
                        modifier = Modifier.widthIn(max = 320.dp),
                    ) { SelectionContainer { Text(text, Modifier.padding(horizontal = 15.dp, vertical = 10.dp)) } }
                    row.type == "reply" && complete ->
                        ChatMarkdown(text.replace("![", "["), labels = ChatMarkdownLabels.fromL10n(s))
                    else -> SelectionContainer { Text(text) }
                }
            }
            if (row.files.isNotEmpty()) Text(s.viewContinueAttachments(row.files.joinToString(s.viewAttachmentSeparator)))
            if (complete && row.interrupted) Text(s.viewContinueInterrupted)
        }
    }
}
