package io.github.kouzakiumi.dsh_pocket.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

fun chatPanelTarget(progress: Float, velocityDp: Float): Boolean =
    if (abs(velocityDp) >= 50f) velocityDp > 0 else progress >= .5f

private val glide = CubicBezierEasing(.32f, .72f, 0f, 1f)

@Stable
class ChatPanelSlide internal constructor(
    private val scope: CoroutineScope, private val animated: Boolean, internal val panelWidth: Dp,
    internal val fromStart: Boolean,
) {
    private var motion: Job? = null
    var fraction by mutableFloatStateOf(0f)
        private set
    val visible by derivedStateOf { fraction > 0f }
    var overlayDragging by mutableStateOf(false)
        private set

    private fun settle(open: Boolean, velocity: Float = 0f) {
        motion?.cancel()
        val target = if (open) 1f else 0f
        if (!animated || fraction == target) {
            fraction = target
            return
        }
        motion = scope.launch {
            animate(fraction, target, initialVelocity = velocity,
                animationSpec = if (velocity == 0f) tween(340, easing = glide)
                    else spring(dampingRatio = .85f, stiffness = 158f, visibilityThreshold = .002f),
            ) { value, _ -> fraction = value.coerceIn(0f, 1f) }
            fraction = target
        }
    }

    fun open() = settle(true)
    fun close() = settle(false)

    fun dismiss() {
        motion?.cancel()
        fraction = 0f
    }

    internal fun gesture(enabled: Boolean, overlay: Boolean = false, clearFocus: () -> Unit): Modifier {
        if (!enabled) return Modifier
        return Modifier.pointerInput(this, enabled, overlay) {
            val direction = if (fromStart) 1f else -1f
            val maxWidth = panelWidth.toPx()
            val gutter = 56.dp.toPx()
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false)
                val extent = minOf(maxWidth, size.width.toFloat() - gutter)
                if (extent <= 0f) return@awaitEachGesture
                val opened = fraction >= .5f
                val tracker = VelocityTracker()
                tracker.addPosition(first.uptimeMillis, first.position)
                var dragging = false
                var released = false
                var previous = first.position.x
                try {
                    while (true) {
                        // Children (code panes, selections, lists and chips) have first refusal.
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.singleOrNull()
                        if (change == null || change.id != first.id || change.isConsumed) break
                        tracker.addPosition(change.uptimeMillis, change.position)
                        if (!change.pressed) {
                            if (dragging) {
                                val speed = direction * tracker.calculateVelocity().x
                                val dp = speed / density
                                released = true
                                settle(chatPanelTarget(fraction, dp), if (abs(dp) >= 50f) speed / extent else 0f)
                                change.consume()
                            }
                            break
                        }
                        if (!dragging) {
                            val delta = change.position - first.position
                            val slop = viewConfiguration.touchSlop
                            // Do not discard a horizontal thumb stroke for a little vertical
                            // drift before the list even reaches its own touch slop.
                            if (abs(delta.y) > slop && abs(delta.y) >= abs(delta.x)) break
                            if (abs(delta.x) <= slop) continue
                            if (delta.x * direction < 0 && !visible) break
                            dragging = true
                            if (overlay) overlayDragging = true
                            motion?.cancel()
                            clearFocus()
                        }
                        fraction = (fraction + direction * (change.position.x - previous) / extent).coerceIn(0f, 1f)
                        previous = change.position.x
                        change.consume()
                    }
                } finally {
                    // System Back, a second pointer or a cancelled gesture has no fling.
                    if (dragging && !released) settle(opened)
                    if (overlay && dragging) overlayDragging = false
                }
            }
        }
    }
}

@Composable
fun rememberChatPanelSlide(owner: Any?, enabled: Boolean, width: Dp = 360.dp, fromStart: Boolean = false): ChatPanelSlide {
    val animate = LocalChatPreferences.current.animations && systemMotionAllowed()
    return key(owner, enabled, animate, width, fromStart) {
        val scope = rememberCoroutineScope()
        remember { ChatPanelSlide(scope, animate, width, fromStart) }
    }
}

@Composable
fun ChatPanelGesture(slide: ChatPanelSlide, enabled: Boolean): Modifier {
    val focus = LocalFocusManager.current
    return slide.gesture(enabled) { focus.clearFocus() }
        .then(if (slide.visible) Modifier.clearAndSetSemantics {} else Modifier)
}

/** The corners touching the outer edge of the window are always square. */
fun DshThemeStyle.chatPanelShape(fromStart: Boolean): androidx.compose.ui.graphics.Shape {
    val radius = scaleRadius(24f)
    return if (fromStart) DshShapeTokens.cornerShape(0f, radius, radius, 0f, shapes.cornerStyle)
    else DshShapeTokens.cornerShape(radius, 0f, 0f, radius, shapes.cornerStyle)
}

@Composable
fun ChatPanelLayer(
    slide: ChatPanelSlide, closeLabel: String, layerTag: String, panelTag: String,
    content: @Composable (Dp) -> Unit,
) {
    if (!slide.visible && !slide.overlayDragging) return
    if (slide.visible) BackHandler { slide.close() }
    val focus = LocalFocusManager.current
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    val scrim = surfaces.scrim
    // A separate host window would lose the opening drag and the system home transition.
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().testTag(layerTag)
        .then(slide.gesture(true, overlay = true) { focus.clearFocus() })) {
        if (slide.visible) {
            Box(Modifier.fillMaxSize().drawBehind { drawRect(scrim.copy(alpha = scrim.alpha * slide.fraction)) }
                .clickable(interactionSource = null, indication = null, onClickLabel = closeLabel) { slide.close() })
            val width = minOf(slide.panelWidth, (maxWidth - 56.dp).coerceAtLeast(0.dp))
            val left = slide.fromStart
            Surface(Modifier.align(if (left) Alignment.CenterStart else Alignment.CenterEnd).width(width).fillMaxHeight()
                .graphicsLayer { translationX = size.width * (1f - slide.fraction) * (if (left) -1 else 1) }.testTag(panelTag),
                shape = style.chatPanelShape(left),
                border = BorderStroke(style.borderWidth, surfaces.sheet.hairline),
                color = surfaces.sheet.fallbackFill,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                content(width)
            }
        }
    }
}
