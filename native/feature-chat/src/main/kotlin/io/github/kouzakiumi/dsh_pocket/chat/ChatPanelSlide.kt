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
import androidx.compose.ui.composed
import androidx.compose.ui.modifier.modifierLocalConsumer
import androidx.compose.ui.modifier.modifierLocalOf
import androidx.compose.ui.modifier.modifierLocalProvider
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

/** Settle from the distance travelled from the resting edge. A short pause
 * or a noisy last sample must not reverse a deliberate thumb stroke. */
fun chatPanelTarget(progress: Float, velocityDp: Float, opened: Boolean = false, extentDp: Float = 360f): Boolean {
    val distance = if (opened) 1f - progress else progress
    val speed = if (opened) -velocityDp else velocityDp
    val travelDp = distance * extentDp
    val switchSide = when {
        speed <= -480f -> false
        distance >= .30f || travelDp >= 56f -> true
        // Restore the original 50 dp/s threshold, but ignore a fast, tiny twitch.
        else -> speed >= 50f && travelDp >= 24f
    }
    return if (opened) !switchSide else switchSide
}

private val glide = CubicBezierEasing(.32f, .72f, 0f, 1f)

// Use the session drawer's travel and spring for both hands. A wider detail sheet
// can still show more content without changing how far the thumb has to travel.
internal val drawerSpring = spring<Float>(dampingRatio = .85f, stiffness = 158f, visibilityThreshold = .002f)

internal fun drawerReleaseVelocity(speed: Float, remaining: Float): Float {
    // Near the edge a fast UP must not finish the entire animation in one frame.
    // Keep the same phase of the spring regardless of how much travel is left.
    val limit = abs(remaining) * 3f
    return if (speed * remaining > 0f) speed.coerceIn(-limit, limit) else 0f
}

// A conversation may have both a session drawer and a details panel.
// Protect only the current pointer sequence, including in nested drawers.
private class PanelTouch {
    var parent: PanelTouch? = null
    var horizontalChildDown = Long.MIN_VALUE
    fun preferChild(time: Long) {
        horizontalChildDown = time
        parent?.preferChild(time)
    }
}

private val LocalPanelTouch = modifierLocalOf<PanelTouch?> { null }

internal fun Modifier.preferHorizontalChild(): Modifier = composed {
    val touch = remember { PanelTouch() }
    Modifier.modifierLocalConsumer { touch.parent = LocalPanelTouch.current }
        .pointerInput(touch) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touch.parent?.preferChild(down.uptimeMillis)
            }
        }
}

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

    private fun settle(open: Boolean, releaseSpeed: Float? = null) {
        motion?.cancel()
        val target = if (open) 1f else 0f
        if (!animated || fraction == target) {
            fraction = target
            return
        }
        motion = scope.launch {
            val velocity = drawerReleaseVelocity(releaseSpeed ?: 0f, target - fraction)
            animate(fraction, target, initialVelocity = velocity,
                animationSpec = if (releaseSpeed == null) tween(340, easing = glide) else drawerSpring,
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

    @Composable
    internal fun gesture(enabled: Boolean, overlay: Boolean = false, clearFocus: () -> Unit): Modifier {
        // When a right panel first peeks out, the shell disables its left drawer.
        // Detaching the ancestor pointer node then cancels the child's live drag.
        // Keep the node mounted and gate new pointer sequences at DOWN only.
        val acceptsDown by rememberUpdatedState(enabled)
        val clearCurrentFocus by rememberUpdatedState(clearFocus)
        val touch = remember(this, overlay) { PanelTouch() }
        return Modifier.modifierLocalConsumer { touch.parent = LocalPanelTouch.current }
            .modifierLocalProvider(LocalPanelTouch) { touch }
            .pointerInput(this, overlay) {
            val direction = if (fromStart) 1f else -1f
            val maxWidth = SidebarWidth.toPx()
            val gutter = 56.dp.toPx()
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (!acceptsDown) return@awaitEachGesture
                if (overlay) touch.parent?.preferChild(first.uptimeMillis)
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
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                        if (change.id != first.id || change.isConsumed) break
                        val delta = change.position - first.position
                        val slop = viewConfiguration.touchSlop
                        // A batched first MOVE can pass both thresholds. LazyColumn will
                        // otherwise lock to Y before we see a clearly horizontal sweep.
                        val diagonal = change.pressed && !overlay && touch.horizontalChildDown != first.uptimeMillis &&
                            change.uptimeMillis - first.uptimeMillis < viewConfiguration.longPressTimeoutMillis &&
                            abs(delta.y) > slop &&
                            abs(delta.x) > abs(delta.y) && (delta.x * direction > 0f || visible)
                        if (!dragging && !diagonal) {
                            // Let child scroll, selection and click handlers decide first.
                            awaitPointerEvent(PointerEventPass.Main)
                            if (change.isConsumed) break
                        }
                        tracker.addPosition(change.uptimeMillis, change.position)
                        if (!change.pressed) {
                            if (dragging) {
                                // Low frame rates can coalesce the final part of a swipe into UP.
                                fraction = (fraction + direction * (change.position.x - previous) / extent).coerceIn(0f, 1f)
                                val dp = direction * tracker.calculateVelocity().x / density
                                val target = chatPanelTarget(fraction, dp, opened, extent / density)
                                released = true
                                settle(target, dp * density / extent)
                                change.consume()
                            }
                            break
                        }
                        if (!dragging) {
                            // Do not discard a horizontal thumb stroke for a little vertical
                            // drift before the list even reaches its own touch slop.
                            if (abs(delta.y) > slop && abs(delta.y) >= abs(delta.x)) break
                            if (abs(delta.x) <= slop) continue
                            if (delta.x * direction < 0 && !visible) break
                            dragging = true
                            if (overlay) overlayDragging = true
                            motion?.cancel()
                            clearCurrentFocus()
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
