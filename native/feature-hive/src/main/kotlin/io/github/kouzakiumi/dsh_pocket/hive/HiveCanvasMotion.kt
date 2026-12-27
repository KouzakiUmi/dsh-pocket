package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import io.github.kouzakiumi.dsh_pocket.chat.systemMotionAllowed
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** A drawing instruction, without room data or any ability to send. */
@Immutable
data class HiveCanvasSignal(
    val id: String, val from: String, val to: List<String>, val text: String,
    val done: Boolean = false, val note: Boolean = false, val ask: Boolean = false,
)

@Composable
internal fun HiveAnimatedMap(
    figure: HiveCanvasState, snapshot: HiveOverview, hour: HiveHour, labels: HiveCanvasLabels, modifier: Modifier,
    pick: (String?) -> Unit, device: (Int) -> Unit,
) {
    val signals = remember(snapshot.activity) {
        snapshot.activity.mapNotNull { event ->
            val from = event.cell ?: return@mapNotNull null
            HiveCanvasSignal(
                event.id, from, event.to, hiveHeadline(event.text),
                done = event.kind == HiveEventKind.Done,
                note = event.kind == HiveEventKind.Step || event.kind == HiveEventKind.Claim,
                ask = event.ask,
            )
        }
    }
    HiveCanvas(figure.copy(signals = signals, scrubbing = hour.dragging || !hour.foreground), labels, modifier,
        onSelectCell = pick, onSelectDevice = device)
}

internal class HiveCanvasFlight(val signal: HiveCanvasSignal, val to: String, val duration: Int) {
    val elapsed = Animatable(0f)
}

internal class HiveCanvasMotion {
    val flights = mutableStateListOf<HiveCanvasFlight>()
    val captions = mutableStateListOf<Pair<String, HiveCanvasSignal>>()
    var seen = emptySet<String>()
    var initialized = false
}

/** Animate only fresh events. The canvas reads elapsed time in draw, independent of page composition. */
@Composable
internal fun rememberHiveMotion(layout: HiveCanvasLayout, signals: List<HiveCanvasSignal>, scrubbing: Boolean): HiveCanvasMotion {
    val moving = systemMotionAllowed()
    val motion = remember(layout, moving) { HiveCanvasMotion() }
    val scope = rememberCoroutineScope()
    DisposableEffect(motion) {
        onDispose { scope.coroutineContext.cancelChildren() }
    }
    LaunchedEffect(motion, signals, scrubbing) {
        val fresh = signals.filter { it.id !in motion.seen }
        val back = signals.size < motion.seen.size
        val animate = motion.initialized && !back && !scrubbing && fresh.size <= 6
        if (back || scrubbing) {
            scope.coroutineContext.cancelChildren()
            motion.flights.clear()
            motion.captions.clear()
        }
        motion.seen = signals.mapTo(mutableSetOf()) { it.id }
        motion.initialized = true
        if (!animate) return@LaunchedEffect
        for (event in fresh.asReversed()) {
            if (event.from !in layout.cells) continue
            val targets = if (event.to.isEmpty()) listOf(event.from) else event.to.filter { it in layout.cells }
            for ((n, to) in targets.withIndex()) {
                val duration = if (!moving || event.from == to) 0 else
                    (420 + layout.route(event.from, to).length * 4.2f).roundToInt().coerceAtMost(1500)
                if (moving && (duration > 0 || event.done)) {
                    val flight = HiveCanvasFlight(event, to, duration)
                    motion.flights.add(flight)
                    scope.launch {
                        flight.elapsed.animateTo(duration.toFloat() + 1500, tween(duration + 1500, easing = LinearEasing))
                        motion.flights.remove(flight)
                    }
                }
                if (n == 0 && !event.done && event.text.isNotBlank()) scope.launch {
                    if (duration > 0) delay(duration.toLong())
                    if (event.id !in motion.seen) return@launch
                    val caption = to to event
                    motion.captions.removeAll { it.first == to }
                    if (motion.captions.size == 2) motion.captions.removeAt(0)
                    motion.captions.add(caption)
                    delay(if (event.note) 2200L else 3000L)
                    motion.captions.remove(caption)
                }
            }
        }
    }
    return motion
}
