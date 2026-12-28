package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** A quick link belongs to the shell. Session commands always belong to the displayed Agent. */
data class AgentQuickLink(val id: String, val label: String, val icon: Int, val open: () -> Unit)

internal fun agentPanelTarget(progress: Float, velocityDp: Float): Boolean =
    if (abs(velocityDp) >= 50f) velocityDp > 0 else progress >= .5f

private val glide = CubicBezierEasing(.32f, .72f, 0f, 1f)

@Stable
internal class AgentPanelSlide(private val scope: CoroutineScope, private val animated: Boolean) {
    private var motion: Job? = null
    private var width = 0f
    var fraction by mutableFloatStateOf(0f)
        private set
    val visible by derivedStateOf { fraction > 0f }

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

    fun close() = settle(false)

    fun gesture(enabled: Boolean, clearFocus: () -> Unit): Modifier {
        if (!enabled) return Modifier
        return Modifier.onSizeChanged { width = it.width.toFloat() }.pointerInput(this, enabled) {
            val maxWidth = 360.dp.toPx()
            val gutter = 56.dp.toPx()
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false)
                val extent = minOf(maxWidth, width - gutter)
                if (extent <= 0f) return@awaitEachGesture
                val opened = fraction >= .5f
                val tracker = VelocityTracker()
                tracker.addPosition(first.uptimeMillis, first.position)
                var dragging = false
                var previous = first.position.x
                while (true) {
                    // Children (code panes, selections, lists and chips) have first refusal.
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.singleOrNull()
                    if (change == null || change.id != first.id || change.isConsumed) {
                        if (dragging) settle(opened)
                        break
                    }
                    tracker.addPosition(change.uptimeMillis, change.position)
                    if (!change.pressed) {
                        if (dragging) {
                            val speed = -tracker.calculateVelocity().x
                            val dp = speed / density
                            settle(agentPanelTarget(fraction, dp), if (abs(dp) >= 50f) speed / extent else 0f)
                            change.consume()
                        }
                        break
                    }
                    if (!dragging) {
                        val delta = change.position - first.position
                        val slop = viewConfiguration.touchSlop
                        if (abs(delta.y) > slop && abs(delta.y) >= abs(delta.x) * .6f) break
                        if (abs(delta.x) <= slop) continue
                        if (abs(delta.y) > abs(delta.x) * .6f || (delta.x > 0 && !visible)) break
                        dragging = true
                        motion?.cancel()
                        clearFocus()
                    }
                    fraction = (fraction + (previous - change.position.x) / extent).coerceIn(0f, 1f)
                    previous = change.position.x
                    change.consume()
                }
            }
        }
    }
}

@Composable
internal fun rememberAgentSlide(chat: AgentChat, enabled: Boolean): AgentPanelSlide {
    val animate = LocalChatPreferences.current.animations && systemMotionAllowed()
    return key(chat.activity.attachment, enabled, animate) {
        val scope = rememberCoroutineScope()
        remember { AgentPanelSlide(scope, animate) }
    }
}

@Composable
internal fun AgentSlideGesture(slide: AgentPanelSlide, enabled: Boolean): Modifier {
    val focus = LocalFocusManager.current
    return slide.gesture(enabled) { focus.clearFocus() }
        .then(if (slide.visible) Modifier.clearAndSetSemantics {} else Modifier)
}

@Composable
internal fun AgentConversationPanel(
    slide: AgentPanelSlide, chat: AgentChat, backend: String, strings: L10n, actions: AgentScreenActions,
    onControls: () -> Unit, onHandoff: (() -> Unit)?,
) {
    if (!slide.visible) return
    BackHandler { slide.close() }
    val focus = LocalFocusManager.current
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    val radius = style.scaleRadius(24f)
    val scrim = surfaces.scrim
    // A separate host window would lose the opening drag and the system home transition.
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().testTag("agent-panel-layer")
        .then(slide.gesture(true) { focus.clearFocus() })) {
        Box(Modifier.fillMaxSize().drawBehind { drawRect(scrim.copy(alpha = scrim.alpha * slide.fraction)) }
            .clickable(interactionSource = null, indication = null, onClickLabel = strings.commonClose) { slide.close() })
        val width = minOf(360.dp, (maxWidth - 56.dp).coerceAtLeast(0.dp))
        Surface(Modifier.align(Alignment.CenterEnd).width(width).fillMaxHeight()
            .graphicsLayer { translationX = size.width * (1f - slide.fraction) }.testTag("agent-quick-panel"),
            shape = DshShapeTokens.cornerShape(radius, 0f, 0f, radius, style.shapes.cornerStyle),
            color = surfaces.sheet.effectiveFill(surfaces.blurEnabled),
        ) {
            AgentPanelContent(chat, backend, strings, actions, onControls, onHandoff, slide::close)
        }
    }
}

// WIP: AgentPanelContent is still pending. See the main worktree's HANDOFF.md.
