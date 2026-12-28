package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

private const val Han = "一二三文语思行点线光风影时明清静合序解"
private const val Upper = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
private const val Lower = "abcdefghijklmnopqrstuvwxyz"
private const val Digits = "0123456789"

private fun Int.isHan() = this in 0x4e00..0x9fff || this in 0x3400..0x4dbf

/** Resolve whole code points, never split emoji or substitute punctuation and other scripts. */
internal fun scrambleTextFrame(target: String, progress: Float, rng: Random = Random.Default): String {
    if (target.isEmpty() || progress >= 1f) return target
    val codes = target.codePoints().toArray()
    val resolved = (codes.size * progress.coerceAtLeast(0f)).toInt()
    val han = buildString {
        for (i in resolved until codes.size) if (codes[i].isHan()) appendCodePoint(codes[i])
        append(Han)
    }
    return buildString(target.length) {
        for ((index, cp) in codes.withIndex()) {
            val pool = when {
                index < resolved -> null
                cp.isHan() -> han
                cp in 48..57 -> Digits
                cp in 65..90 -> Upper
                cp in 97..122 -> Lower
                else -> null
            }
            if (pool == null) appendCodePoint(cp) else {
                val candidate = rng.nextInt(pool.length)
                append(if (pool[candidate].code != cp) pool[candidate] else pool[(candidate + 1) % pool.length])
            }
        }
    }
}

/** Only for short titles, status or model labels. Keep the final text as the sole semantic node
 * and use its measured box for every transient frame, including a width-constrained model chip. */
@Composable
fun ChatMotionLabel(
    text: AnnotatedString, style: TextStyle, modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current, fluidSwap: Boolean = true,
) {
    val motion = currentChatMotion()
    if (motion.textScramble && text.isNotEmpty() && text.length <= 256) {
        var previous by remember { mutableStateOf(text.text) }
        var frame by remember(text.text) {
            mutableStateOf(if (previous == text.text) null else scrambleTextFrame(text.text, 0f))
        }
        LaunchedEffect(text.text) {
            previous = text.text
            if (frame != null) {
                for (step in 1..7) {
                    delay(35)
                    frame = if (step == 7) null else scrambleTextFrame(text.text, step / 7f)
                }
            }
        }
        Box(modifier) {
            Text(text, Modifier.drawWithContent { if (frame == null) drawContent() },
                style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            frame?.let { display ->
                Text(AnnotatedString(display, spanStyles = text.spanStyles),
                    Modifier.matchParentSize().clearAndSetSemantics {},
                    style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    } else if (motion.fluid && fluidSwap) {
        Crossfade(text, modifier, animationSpec = tween(240), label = "chat status") { value ->
            Text(value, if (value == text) Modifier else Modifier.clearAndSetSemantics {},
                style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else {
        Text(text, modifier, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private var shimmerOwner by mutableStateOf<Any?>(null)

/** One second of motion per four seconds. The idle part has no mask, layer or animation frame. */
@Composable
fun ChatShimmerText(
    text: String, active: Boolean, style: TextStyle, modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current, maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip, exclusive: Boolean = true,
) {
    var ink = modifier
    if (active && currentChatMotion().textShimmer) {
        val identity = remember { Any() }
        val sweep = remember { Animatable(0f) }
        var sweeping by remember { mutableStateOf(false) }
        LaunchedEffect(exclusive) {
            delay(600)
            if (exclusive) shimmerOwner = identity
            try {
                while (isActive) {
                    if (!exclusive || shimmerOwner == null || shimmerOwner === identity) {
                        if (exclusive) shimmerOwner = identity
                        sweep.snapTo(0f)
                        sweeping = true
                        sweep.animateTo(1f, tween(1000, easing = LinearEasing))
                        sweeping = false
                        delay(3000)
                    } else delay(4000)
                }
            } finally {
                if (shimmerOwner === identity) shimmerOwner = null
                sweeping = false
            }
        }
        if (sweeping && (!exclusive || shimmerOwner === identity)) {
            val scheme = MaterialTheme.colorScheme
            val highlight = if (color == scheme.onSurface) lerp(color, scheme.surface, .42f) else scheme.onSurface
            val band = remember(color, highlight) { listOf(color, highlight, color) }
            ink = ink.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    if (size.width > 0f) {
                        val start = (2f * sweep.value - 1f) * size.width
                        drawRect(Brush.horizontalGradient(band, start, start + size.width), blendMode = BlendMode.SrcIn)
                    }
                }
        }
    }
    Text(text, ink, color = color, maxLines = maxLines, style = style, overflow = overflow)
}

@Composable
internal fun FluidLoadingArc(color: Color) {
    val degrees = rememberInfiniteTransition(label = "chat loading").animateFloat(
        0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "arc",
    )
    Canvas(Modifier.size(16.dp)) {
        val width = 1.6.dp.toPx()
        drawArc(color, degrees.value - 90f, 108f, false, Offset(width / 2f, width / 2f),
            Size(size.width - width, size.height - width), style = Stroke(width, cap = StrokeCap.Round))
    }
}

@Composable
internal fun Modifier.fluidJumpEntrance(): Modifier {
    if (!currentChatMotion().fluid) return this
    val open = remember { Animatable(0f) }
    LaunchedEffect(open) { open.animateTo(1f, spring(dampingRatio = .72f, stiffness = 520f)) }
    return graphicsLayer {
        translationY = (1f - open.value) * 10.dp.toPx()
        alpha = open.value.coerceIn(0f, 1f)
        scaleX = .6f + .4f * open.value
        scaleY = scaleX
    }
}

/** An item first composed while scrolling back through history must not replay its entrance. */
internal class TimelineArrivals(val order: Map<String, Int>) {
    private val deadline = if (order.isEmpty()) 0L else android.os.SystemClock.uptimeMillis() + 500L
    fun entrance(key: String): Int? = order[key]?.takeIf { android.os.SystemClock.uptimeMillis() <= deadline }
}

@Composable
internal fun TimelineEntry(
    batch: TimelineArrivals, key: String, outgoing: Boolean, state: ChatTimelineState,
    body: @Composable () -> Unit,
) {
    val order = remember(key) { batch.entrance(key)?.takeIf { state.pinned && !state.touching } }
    if (order == null) {
        TimelineRowAnchor(state, key, body)
        return
    }
    val prefs = LocalChatPreferences.current
    val enabled = prefs.animations && systemMotionAllowed()
    val rise = outgoing && prefs.motion.fluid
    val height = remember { Animatable(if (enabled) 0f else 1f) }
    val lift = remember { Animatable(if (enabled && rise) 0f else 1f) }
    LaunchedEffect(enabled, rise) {
        if (!enabled) {
            height.snapTo(1f)
            lift.snapTo(1f)
            return@LaunchedEffect
        }
        delay(30L * order.coerceAtMost(7))
        if (rise) launch { lift.animateTo(1f, spring(dampingRatio = .74f, stiffness = 490f)) }
        else lift.snapTo(1f)
        height.animateTo(1f, tween(240))
    }
    val settled by remember { derivedStateOf { height.value == 1f && lift.value == 1f } }
    val effect = if (settled || !enabled) Modifier else {
        val bounds = if (rise) Modifier else Modifier.clipToBounds()
        bounds.layout { measurable, constraints ->
            val row = measurable.measure(constraints)
            val fraction = height.value.coerceIn(0f, 1f)
            // Animate paint only. A stack of 1 px placeholders defeats LazyColumn's
            // viewport budget and repeatedly moves the anchor during a burst.
            layout(row.width, row.height) {
                row.placeRelativeWithLayer(0, 0) {
                    alpha = fraction
                    if (rise) {
                        translationY = 36.dp.toPx() * (1f - lift.value)
                        transformOrigin = TransformOrigin(1f, 1f)
                        scaleX = .94f + .06f * lift.value
                        scaleY = scaleX
                    } else translationY = 8.dp.toPx() * (1f - fraction)
                }
            }
        }
    }
    // Keep the wrapper mounted when the animation settles. Replacing it would reset
    // an expanded tool result or a visual reply form inside this row.
    Box(effect) { TimelineRowAnchor(state, key, body) }
}
