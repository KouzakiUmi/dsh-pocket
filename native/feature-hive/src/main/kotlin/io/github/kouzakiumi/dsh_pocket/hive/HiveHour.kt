package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.delay
import kotlin.math.roundToLong

private const val HOUR = 3_600_000L
private const val BARS = 44

internal fun L10n.hiveAgo(time: Long, now: Long): String {
    val seconds = (now - time) / 1000
    return when {
        seconds < 8 -> hiveJustNow
        seconds < 60 -> hiveSecondsAgo(seconds)
        seconds < 3600 -> hiveMinutesAgo(seconds / 60)
        seconds < 86400 -> hiveHoursAgo(seconds / 3600)
        else -> hiveDaysAgo(seconds / 86400)
    }
}

internal fun hiveHourBins(times: List<Long>, now: Long): IntArray {
    val counts = IntArray(BARS)
    for (time in times) {
        val age = now - time
        if (age in 0 until HOUR) counts[BARS - 1 - (age * BARS / HOUR).toInt()]++
    }
    return counts
}

@Stable
internal class HiveHour(private val position: MutableState<Long?>) {
    var head by position
    var dragging by mutableStateOf(false)
    var now by mutableLongStateOf(System.currentTimeMillis())
    val part get() = (1f - (now - (head ?: now)) / HOUR.toFloat()).coerceIn(0f, 1f)

    fun seek(fraction: Float) {
        now = System.currentTimeMillis()
        head = if (fraction > 0.985f) null else now - ((1 - fraction.coerceIn(0f, 1f)) * HOUR).roundToLong()
    }
}

@Composable
internal fun rememberHiveHour(live: HiveOverview): HiveHour {
    val position = rememberSaveable { mutableStateOf<Long?>(null) }
    val hour = remember { HiveHour(position) }
    val owner = LocalLifecycleOwner.current
    var foreground by remember(owner) { mutableStateOf(false) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ ->
            foreground = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (!foreground) hour.dragging = false
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val running = live.activity.isNotEmpty() || live.rooms.isNotEmpty() ||
        live.members.any { it.status != HiveCellStatus.Idle || it.session?.still != null }
    LaunchedEffect(live) { hour.now = System.currentTimeMillis() }
    LaunchedEffect(foreground, running, hour.dragging, hour.head != null) {
        if (!foreground || hour.dragging) return@LaunchedEffect
        hour.now = System.currentTimeMillis()
        if (hour.now - (hour.head ?: hour.now) > HOUR) hour.head = null
        while (hour.head != null || running) {
            val replay = hour.head != null
            delay(if (replay) 100L else 5_000L)
            hour.now = System.currentTimeMillis()
            if (replay && !hour.dragging) hour.head = hour.head?.plus(10_000L)?.takeIf { it < hour.now }
        }
    }
    return hour
}

@Composable
internal fun HiveHourStrip(live: HiveOverview, hour: HiveHour, s: L10n) {
    if (live.activity.isEmpty()) return
    val times = remember(live) { live.activity.map { it.time } }
    val bins = remember(times, hour.now) { hiveHourBins(times, hour.now) }
    val haptic = LocalHapticFeedback.current
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(start = 14.dp, end = 12.dp, top = 6.dp, bottom = 4.dp)) {
            Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.hiveLastHour, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                val at = hour.head
                if (at == null) Text(s.hiveLastHourCount(bins.sum().toLong()), style = MaterialTheme.typography.labelMedium)
                else TextButton({ hour.seek(1f) }, Modifier.testTag("hive-live").height(32.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp)) { Text(s.hiveBackToNow(s.hiveAgo(at, hour.now))) }
            }
            Canvas(Modifier.fillMaxWidth().height(38.dp).testTag("hive-seek")
                .semantics {
                    contentDescription = s.hiveLastHour
                    stateDescription = s.hiveAgo(hour.head ?: hour.now, hour.now)
                    progressBarRangeInfo = ProgressBarRangeInfo(hour.part, 0f..1f, 11)
                    setProgress { hour.seek(it); true }
                }
                .pointerInput(hour) { detectTapGestures { hour.seek(it.x / size.width) } }
                .pointerInput(hour) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            hour.dragging = true
                            hour.seek(it.x / size.width)
                        },
                        onDragEnd = { hour.dragging = false },
                        onDragCancel = { hour.dragging = false },
                    ) { change, _ ->
                        change.consume()
                        hour.seek(change.position.x / size.width)
                    }
                }) {
                val gap = minOf(2.dp.toPx(), size.width / (BARS * 2))
                val width = (size.width + gap) / BARS - gap
                val peak = maxOf(4, bins.maxOrNull() ?: 0)
                val foot = size.height - 7.dp.toPx()
                val cursor = size.width * hour.part
                for ((n, count) in bins.withIndex()) {
                    val x = n * (width + gap)
                    val height = if (count == 0) 3.dp.toPx() else 5.dp.toPx() + count.toFloat() / peak * (foot - 9.dp.toPx())
                    val color = if (count == 0) ink.copy(alpha = .20f) else if (x > cursor) ink.copy(alpha = .42f) else accent
                    drawRoundRect(color, Offset(x, foot - height), Size(width, height), CornerRadius(2.dp.toPx()))
                }
                if (hour.head != null) {
                    drawLine(ink, Offset(cursor, 0f), Offset(cursor, foot), 2.dp.toPx())
                    drawCircle(ink, 3.dp.toPx(), Offset(cursor, foot))
                }
            }
        }
    }
}
