package io.github.kouzakiumi.dsh_pocket.hive

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.chat.preferHorizontalChild
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.dshGlassSurface
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlin.math.*

internal data class HiveDialChoice(val seat: HiveRoomSeat?, val label: String, val more: Boolean = false)

/** Keep the current recipient visible even when the last slot must lead to the full member list. */
internal fun hiveDialChoices(
    seats: List<HiveRoomSeat>, selected: String?, everybody: String, more: String,
): List<HiveDialChoice> {
    val all = listOf(HiveDialChoice(null, everybody)) + seats.map { HiveDialChoice(it, it.displayName) }
    if (all.size <= 5) return all
    val first = all.take(4).toMutableList()
    all.drop(4).firstOrNull { it.seat?.id == selected }?.let { first[3] = it }
    return first + HiveDialChoice(null, more, true)
}

internal class HiveDialRing(val count: Int, val density: Float) {
    val start = Math.toRadians(4.0).toFloat()
    val end = Math.toRadians(86.0).toFloat()
    val step = (end - start) / (count - 1).coerceAtLeast(1)
    val radius = max(78f, 42f / step) * density

    fun angle(i: Int) = if (count == 1) (start + end) / 2 else start + i * step
    fun offset(i: Int, extra: Float = 0f) = Offset(-cos(angle(i)), sin(angle(i))) * (radius + extra * density)
    fun hit(delta: Offset): Int? {
        val angle = atan2(delta.y, -delta.x)
        if (delta.getDistance() !in radius - 45 * density..radius + 91 * density ||
            angle !in start - .4f..end + .4f) return null
        return ((angle - start) / step).roundToInt().coerceIn(0, count - 1)
    }
}

@Stable
internal class HiveRecipientDial(
    val choices: List<HiveDialChoice>,
    val selected: String?,
    val ring: HiveDialRing,
    memberList: MutableState<Boolean>,
    val pick: (String?) -> Unit,
) {
    var origin by mutableStateOf(Offset.Zero)
    var key by mutableStateOf(Offset.Zero)
    var menu by memberList
    var open by mutableStateOf(false)
    var over by mutableStateOf<Int?>(null)
    var aim by mutableFloatStateOf(ring.start)

    fun move(delta: Offset, tick: () -> Unit) {
        val next = ring.hit(delta)
        if (next != null) {
            if (next != over) tick()
            aim = (atan2(delta.y, -delta.x).coerceIn(ring.start, ring.end) + ring.angle(next)) / 2
        }
        over = next
    }

    fun finish(index: Int?) {
        over = null
        open = false
        val choice = index?.let { choices[it] } ?: return
        when {
            choice.more -> menu = true
            choice.seat?.id != selected -> {
                pick(choice.seat?.id)
            }
        }
    }
}

internal val LocalHiveDial = staticCompositionLocalOf<HiveRecipientDial> { error("Missing room frame") }

@Composable
internal fun rememberHiveDial(state: HiveRoomScreenState, view: HiveRoomView?, s: L10n, callbacks: HiveRoomCallbacks): HiveRecipientDial {
    val room = state.selectedRoomId
    val seats = view?.seats?.values.orEmpty().filter { state.host.canReceiveInRoom(it, state.disabledLocally) }
    val choices = hiveDialChoices(seats, state.recipient, s.hiveEverybody, s.commonMore)
    val density = LocalDensity.current.density
    val latest by rememberUpdatedState(callbacks)
    // Updating a permission or model from the roster must not dismiss the roster beneath it.
    val memberList = remember(room) { mutableStateOf(false) }
    return remember(room, choices, density, state.recipient) {
        HiveRecipientDial(choices, state.recipient, HiveDialRing(choices.size, density), memberList) { id ->
            if (room != null) {
                if (id == null) latest.onClearRecipient?.invoke(room) else latest.onSelectRecipient?.invoke(room, id)
            }
        }
    }
}

@Composable
internal fun HiveRecipientKey(view: HiveRoomView, enabled: Boolean, s: L10n) {
    val dial = LocalHiveDial.current
    val chosen = view.seats[dial.selected]
    val feedback = LocalHapticFeedback.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    fun hold() {
        focus.clearFocus()
        feedback.performHapticFeedback(HapticFeedbackType.LongPress)
        dial.open = true
    }
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val pill = style.pillShape(44f)
    val chrome = style.headerGlass(MaterialTheme.colorScheme, surfaces) ?: surfaces.chrome
    Surface(shape = pill, color = androidx.compose.ui.graphics.Color.Transparent,
        modifier = Modifier.preferHorizontalChild().heightIn(min = 44.dp)
            .dshGlassSurface(pill, chrome, surfaces.blurEnabled)
            .onGloballyPositioned { dial.key = it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f) }
            .clearAndSetSemantics {
                testTag = "hive-members-key"
                role = Role.Button
                contentDescription = s.hiveRecipientKey(chosen?.displayName ?: s.hiveEverybody)
                onClick { dial.menu = true; true }
                if (enabled) onLongClick { hold(); true }
            }
            .pointerInput(dial, enabled) {
                awaitEachGesture {
                    val down = awaitFirstDown(pass = PointerEventPass.Initial)
                    down.consume()
                    var moved = false
                    var held = false
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val slop = 10.dp.toPx()
                    val started = down.uptimeMillis
                    val at = down.position
                    val timer = if (enabled) scope.launch {
                        delay(180)
                        held = true
                        hold()
                    } else null
                    // Consume this key's movement before the side pull competes for the same pointer.
                    try {
                        while (true) {
                            val next = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                            if (next == null || next.isConsumed) {
                                if (held) dial.finish(null)
                                break
                            }
                            next.consume()
                            // Batched touch events can arrive before the hold timer runs.
                            if (enabled && !held && next.uptimeMillis - started >= 180L) {
                                timer?.cancel()
                                held = true
                                hold()
                            }
                            if ((next.position - at).getDistance() > slop) moved = true
                            if (held && moved && dial.open) dial.move(next.position - center) {
                                feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            if (!next.pressed) {
                                if (!held && !moved) dial.menu = true
                                if (held && moved && dial.open) dial.finish(dial.over)
                                break
                            }
                        }
                    } finally {
                        timer?.cancel()
                    }
                }
            }) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((-7).dp)) {
            if (chosen != null) {
                Box(Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape).padding(3.dp)) {
                    ChatAgentMark(chosen.agent, chosen.label, 23)
                }
            } else {
                view.seats.values.take(3).forEach { ChatAgentMark(it.agent, it.label, 27) }
            }
        }
    }
}

@Composable
internal fun HiveDialLayer() {
    val dial = LocalHiveDial.current
    if (!dial.open) return
    BackHandler { dial.finish(null) }
    val feedback = LocalHapticFeedback.current
    val centre = dial.key - dial.origin
    val ring = dial.ring
    val colors = MaterialTheme.colorScheme
    val scale = remember(dial) { Animatable(0f) }
    LaunchedEffect(dial) { scale.animateTo(1f, spring(dampingRatio = .78f, stiffness = 305f)) }
    val angle by animateFloatAsState(dial.aim, spring(stiffness = 750f), label = "dial angle")
    Box(Modifier.fillMaxSize().testTag("hive-dial")
        .pointerInput(dial, centre) {
            awaitEachGesture {
                val start = awaitFirstDown()
                var change = start
                while (true) {
                    if (change.isConsumed) { dial.finish(null); break }
                    change.consume()
                    dial.move(change.position - centre) { feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    if (!change.pressed) { dial.finish(dial.over); break }
                    change = awaitPointerEvent().changes.firstOrNull { it.id == start.id } ?: break
                }
            }
        }
        .graphicsLayer {
            transformOrigin = TransformOrigin(centre.x / size.width.coerceAtLeast(1f), centre.y / size.height.coerceAtLeast(1f))
            scaleX = scale.value
            scaleY = scale.value
            alpha = scale.value.coerceIn(0f, 1f)
        }) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = ring.radius + 12.dp.toPx()
            fun arc(from: Float, sweep: Float, color: androidx.compose.ui.graphics.Color) {
                drawArc(color, from, sweep, false, centre - Offset(radius, radius), Size(radius * 2, radius * 2),
                    style = Stroke(70.dp.toPx()))
            }
            arc(82f, 106f, colors.surfaceContainerHigh)
            if (dial.over != null) {
                val sector = min(28f, Math.toDegrees(ring.step.toDouble()).toFloat())
                arc(180f - Math.toDegrees(angle.toDouble()).toFloat() - sector / 2, sector, colors.primary.copy(alpha = .22f))
            }
        }
        dial.choices.forEachIndexed { i, choice ->
            val active = !choice.more && choice.seat?.id == dial.selected
            val tag = if (choice.more) "more" else choice.seat?.id ?: "all"
            val mark = centre + ring.offset(i)
            Box(Modifier.offset { IntOffset(mark.x.roundToInt() - 19.dp.roundToPx(), mark.y.roundToInt() - 19.dp.roundToPx()) }
                .size(38.dp).clearAndSetSemantics {
                    testTag = "hive-to-" + tag
                    contentDescription = choice.label
                    selected = active
                    role = Role.Button
                    onClick { dial.finish(i); true }
                }.then(if (active) Modifier.border(1.5.dp, colors.primary, CircleShape) else Modifier),
                contentAlignment = Alignment.Center) {
                if (choice.seat != null) ChatAgentMark(choice.seat.agent, choice.seat.label, 26)
                else Text(if (choice.more) "…" else "@", style = MaterialTheme.typography.titleLarge)
            }
            val label = centre + ring.offset(i, 35f)
            Box(Modifier.offset { IntOffset(label.x.roundToInt() - 26.dp.roundToPx(), label.y.roundToInt() - 10.dp.roundToPx()) }
                .size(52.dp, 20.dp).graphicsLayer { rotationZ = 90f - Math.toDegrees(ring.angle(i).toDouble()).toFloat() }
                .clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
                Text(choice.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall, color = colors.onSurface)
            }
        }
    }
}
