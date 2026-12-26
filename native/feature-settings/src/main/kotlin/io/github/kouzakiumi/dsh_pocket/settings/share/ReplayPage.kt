package io.github.kouzakiumi.dsh_pocket.settings.share

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.delay

/** Replay pacing follows the bundled web viewer. Long gaps are compressed, overlapping tools stagger. */
internal fun playbackTimes(rows: List<ReplayEntry>): LongArray {
    val times = LongArray(rows.size + 1)
    var lastEnd = 0L
    var previous = 0L
    var wall = 0L
    for ((i, row) in rows.withIndex()) {
        val t = row.time.coerceAtMost(Int.MAX_VALUE.toLong())
        val gap = (t - lastEnd).coerceAtLeast(0)
        val start = when {
            i == 0 -> 0L
            t < lastEnd -> times[i - 1] + (t - previous).coerceIn(120, 400)
            else -> wall + (minOf(500, gap) + (gap - 500).coerceAtLeast(0) / 5)
                .coerceAtMost(if (row.type == "user") 900 else 1600)
        }
        val d = row.duration?.coerceAtMost(Int.MAX_VALUE.toLong())
        val run = when (row.type) {
            "reply" -> {
                val n = row.text.codePointCount(0, row.text.length).toLong()
                (d ?: (n * 1000 / 80)).coerceIn(n * 2, n * 1000 / 30).coerceIn(300, 6000)
            }
            "tool" -> d?.let { (minOf(it, 300) + (it - 300).coerceAtLeast(0) * 15 / 100).coerceIn(250, 2500) } ?: 400L
            else -> 0L
        }
        times[i] = start
        previous = t
        lastEnd = maxOf(lastEnd, t + if (row.type in listOf("reply", "tool")) d ?: 0L else 0L)
        wall = maxOf(wall, start + run)
    }
    times[rows.size] = wall.coerceAtLeast(1)
    return times
}

/** Text and verified inline image bytes only. A share cannot navigate, call tools or execute Markdown. */
@Composable
internal fun ReplayPage(
    replay: Replay, strings: L10n, onBack: () -> Unit, onEdit: (() -> Unit)?,
    onPreferences: (() -> Unit)? = null,
) = with(strings) {
    BackHandler(onBack = onBack)
    val rows = replay.entries
    val times = remember(replay) { playbackTimes(rows) }
    val list = rememberLazyListState()
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(times.last()) }
    var speed by remember { mutableIntStateOf(1) }
    var full by remember { mutableStateOf(true) }
    val visible = if (full || position >= times.last()) rows.size else {
        var lower = 0
        var upper = rows.size
        while (lower < upper) {
            val mid = (lower + upper) / 2
            if (times[mid] <= position) lower = mid + 1 else upper = mid
        }
        lower
    }
    LaunchedEffect(playing, speed) {
        while (playing && position < times.last()) {
            delay(60)
            position = minOf(times.last(), position + 60 * speed)
        }
        if (position == times.last()) playing = false
    }
    LaunchedEffect(visible, full) {
        if (!full && visible > 0) list.scrollToItem(visible - 1)
    }
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(commonBack) }
            Text(replay.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 2)
        }
        if (replay.conversation && rows.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = {
                    full = false
                    if (position == times.last()) position = 0
                    playing = !playing
                }) {
                    Text(if (playing) viewReplayPause else if (position == times.last()) viewReplayRestart else viewReplayPlay)
                }
                TextButton(onClick = { speed = if (speed == 4) 1 else speed * 2 }) { Text(viewReplaySpeed(speed.toLong())) }
                TextButton(onClick = { playing = false; full = true; position = times.last() }) { Text(viewReplayFull) }
            }
            Slider(value = position.toFloat(), onValueChange = {
                full = false
                playing = false
                position = it.toLong().coerceIn(0, times.last())
            }, valueRange = 0f..times.last().toFloat())
        }
        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (rows.isEmpty()) item { Text(viewShareEmpty) }
            items(visible) { index ->
                val row = rows[index]
                val speaker = when (row.type) {
                    "user" -> viewShareYou
                    "reply" -> "DSH"
                    "tool" -> viewShareIncludeTools
                    else -> null
                }
                Column(Modifier.fillMaxWidth()) {
                    if (speaker != null) Text(speaker, color = MaterialTheme.colorScheme.primary)
                    row.pictures.forEach { image ->
                        AsyncImage(image, viewShareImageMarker, Modifier.fillMaxWidth().heightIn(max = 320.dp))
                    }
                    if (row.text.isNotEmpty()) SelectionContainer { Text(row.text) }
                    if (row.files.isNotEmpty()) Text(viewContinueAttachments(row.files.joinToString(viewAttachmentSeparator)))
                    if (row.interrupted) Text(viewContinueInterrupted)
                }
            }
        }
        if (onPreferences != null) {
            Button(onClick = onPreferences, modifier = Modifier.fillMaxWidth()) { Text(pluginsPersonalPreferences) }
        }
        if (onEdit != null && replay.conversation && rows.isNotEmpty()) {
            Button(onClick = onEdit, modifier = Modifier.fillMaxWidth()) { Text(viewReplayContinue) }
        }
    }
}
