package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The names and declaration order of Flutter's DrawerDestination are part of the stored format. */
enum class QuickPanelDestination(val id: String) {
    Web("web"), Remote("remote"), Plugins("plugins"), Engine("engine"), Settings("settings"),
    SettingsSearch("settingsSearch"), Features("features");

    fun label(strings: L10n): String = when (this) {
        Web -> strings.commonWeb
        Remote -> strings.commonRemoteHost
        Plugins -> strings.hubPlugins
        Engine -> strings.hubSettingsEngine
        Settings -> strings.commonSettings
        SettingsSearch -> strings.searchSettingsHint
        Features -> strings.hubSettingsAllFeatures
    }
}

data class QuickPanelState(
    val swipe: Boolean = true,
    val items: List<QuickPanelDestination> = listOf(
        QuickPanelDestination.Plugins, QuickPanelDestination.Engine, QuickPanelDestination.Settings,
    ),
    val loaded: Boolean = false,
) {
    // An empty shortcut list still allows the current chat or Agent details to be pulled in.
    fun canOpen(conversation: Boolean) = loaded && swipe && (conversation || items.isNotEmpty())
}

private const val SWIPE = "quick_panel_swipe"
private const val ITEMS = "quick_panel_items"

private inline fun <T> bestEffortPreference(block: () -> T): T? = try {
    block()
} catch (cancel: CancellationException) {
    throw cancel
} catch (_: Exception) {
    null
}

/** Share one instance between the shell and its settings for the Activity ViewModel's lifetime. */
class QuickPanelPreferences(private val store: PrefsStore, private val scope: CoroutineScope) {
    private val current = MutableStateFlow(QuickPanelState())
    val state = current.asStateFlow()
    private val swipeWrites = Mutex()
    private val itemWrites = Mutex()
    private val load = scope.launch(Dispatchers.IO) {
        val stored = bestEffortPreference { store.stringList(ITEMS) }
        val defaults = QuickPanelState()
        val byId = QuickPanelDestination.entries.associateBy { it.id }
        current.value = QuickPanelState(
            swipe = bestEffortPreference { store.boolean(SWIPE) } ?: defaults.swipe,
            items = stored?.mapNotNull(byId::get)?.distinct() ?: defaults.items,
            loaded = true,
        )
    }

    // The shell's single-flight settings writer would drop taps while a previous commit is slow.
    // Apply immediately on the UI scope, then serialize each key independently. As in Flutter a
    // failed commit leaves the user's choice in effect for this run and never blocks the next edit.
    fun setSwipe(enabled: Boolean) {
        scope.launch {
            load.join()
            current.update { it.copy(swipe = enabled) }
            swipeWrites.withLock {
                withContext(Dispatchers.IO) { bestEffortPreference { store.putBoolean(SWIPE, enabled) } }
            }
        }
    }

    fun setItems(items: List<QuickPanelDestination>) {
        val snapshot = items.distinct()
        scope.launch {
            load.join()
            current.update { it.copy(items = snapshot) }
            itemWrites.withLock {
                withContext(Dispatchers.IO) {
                    bestEffortPreference { store.putStringList(ITEMS, snapshot.map { it.id }) }
                }
            }
        }
    }
}

/** Keep unticked rows in place for the duration of this edit. Only the ticked order is saved. */
internal data class QuickPanelEditor(
    val rows: List<QuickPanelDestination>,
    val checked: Set<QuickPanelDestination>,
) {
    constructor(items: List<QuickPanelDestination>) : this(
        (items + QuickPanelDestination.entries).distinct(), items.toSet(),
    )

    val items get() = rows.filter { it in checked }

    fun toggle(item: QuickPanelDestination) =
        copy(checked = if (item in checked) checked - item else checked + item)

    fun move(item: QuickPanelDestination, to: Int): QuickPanelEditor {
        if (to !in rows.indices || rows[to] == item) return this
        return copy(rows = rows.toMutableList().apply {
            remove(item)
            add(to, item)
        })
    }
}

@Composable
fun QuickPanelSettings(preferences: QuickPanelPreferences, strings: L10n) {
    val panel by preferences.state.collectAsState()
    var editing by rememberSaveable { mutableStateOf(false) }
    DshSettingsSection(title = strings.hubQuickPanel) {
        DshSettingsSwitchRow(
            strings.hubQuickPanelSwipe, panel.swipe, preferences::setSwipe,
            Modifier.testTag("quick-panel-swipe"), subtitle = strings.hubQuickPanelSwipeHint,
            enabled = panel.loaded,
        )
        DshSettingsDivider()
        DshSettingsRow(
            strings.hubQuickPanelItems, Modifier.testTag("quick-panel-items"),
            subtitle = if (panel.items.isEmpty()) strings.hubQuickPanelItemsNone
                else panel.items.joinToString(strings.shellListSeparator) { it.label(strings) },
            enabled = panel.loaded, onClick = { editing = true },
        )
    }
    if (editing && panel.loaded) {
        QuickPanelItemsSheet(strings, panel.items, preferences::setItems) { editing = false }
    }
}

// Cross a neighbour when the leading edge passes its centre. A large font can make rows unequal.
internal fun quickPanelDragTarget(heights: List<Int>, from: Int, delta: Float): Int {
    val direction = if (delta > 0) 1 else -1
    var remaining = kotlin.math.abs(delta)
    var target = from
    while (target + direction in heights.indices) {
        val next = heights[target + direction]
        if (next <= 0 || remaining < next / 2f) break
        target += direction
        remaining -= next
    }
    return target
}

private class PanelDrag(val from: Int, val startScroll: Int, val startY: Float) {
    var distance by mutableFloatStateOf(0f)
    fun translation(scroll: Int) = distance + scroll - startScroll
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickPanelItemsSheet(
    strings: L10n,
    initial: List<QuickPanelDestination>,
    save: (List<QuickPanelDestination>) -> Unit,
    close: () -> Unit,
) {
    var editor by remember { mutableStateOf(QuickPanelEditor(initial)) }
    var drag by remember { mutableStateOf<PanelDrag?>(null) }
    val heights = remember { mutableStateMapOf<QuickPanelDestination, Int>() }
    val haptics = LocalHapticFeedback.current
    val scroll = rememberScrollState()
    val density = LocalDensity.current

    fun commit(next: QuickPanelEditor) {
        if (next == editor) return
        editor = next
        save(next.items)
    }

    fun Modifier.dragGrip(item: QuickPanelDestination) = pointerInput(item) {
        awaitEachGesture {
            val down = awaitFirstDown()
            if (drag != null) return@awaitEachGesture
            down.consume()
            val source = editor.rows.indexOf(item)
            val rowTop = editor.rows.take(source).sumOf { heights[it] ?: 0 }
            val rowHeight = heights[item] ?: size.height
            val y = rowTop + (rowHeight - size.height) / 2f + down.position.y
            val hold = PanelDrag(source, scroll.value, y - scroll.value)
            drag = hold
            try {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                while (true) {
                    val change = awaitPointerEvent().changes.singleOrNull() ?: break
                    if (change.isConsumed || change.id != down.id) break
                    hold.distance += change.positionChange().y
                    change.consume()
                    if (!change.pressed) {
                        val measured = editor.rows.map { heights[it] ?: 0 }
                        val to = quickPanelDragTarget(measured, source, hold.translation(scroll.value))
                        commit(editor.move(item, to))
                        break
                    }
                }
            } finally {
                drag = null
            }
        }
    }

    // Scroll while a held grip stays near a viewport edge, including between pointer events.
    LaunchedEffect(drag) {
        val active = drag ?: return@LaunchedEffect
        val edge = with(density) { 48.dp.toPx() }.coerceAtMost(scroll.viewportSize / 2f)
        val step = with(density) { 8.dp.toPx() }
        if (edge <= 0) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val pointer = active.startY + active.distance
            val overlap = when {
                pointer < edge -> pointer - edge
                pointer > scroll.viewportSize - edge -> pointer - (scroll.viewportSize - edge)
                else -> 0f
            }
            if (overlap != 0f && active.distance != 0f) {
                scroll.scrollBy(step * (overlap / edge).coerceIn(-1f, 1f))
            }
        }
    }

    DshBottomSheet(
        onDismissRequest = close,
        title = strings.hubQuickPanelItems,
        modifier = Modifier.heightIn(max = LocalConfiguration.current.screenHeightDp.dp * 0.8f),
    ) {
        val sizes = editor.rows.map { heights[it] ?: 0 }
        val active = drag
        val offset = active?.translation(scroll.value) ?: 0f
        val target = active?.let { quickPanelDragTarget(sizes, it.from, offset) }
        DshSheetGroup(Modifier.verticalScroll(scroll)) {
            editor.rows.forEachIndexed { index, item ->
                key(item) {
                    val checked = item in editor.checked
                    val lifted = active?.from == index
                    val shift = when {
                        active == null || target == null -> 0f
                        lifted -> offset
                        index in (active.from + 1)..target -> -sizes[active.from].toFloat()
                        index in target until active.from -> sizes[active.from].toFloat()
                        else -> 0f
                    }
                    Column(
                        Modifier.onSizeChanged { heights[item] = it.height }
                            .zIndex(if (lifted) 1f else 0f)
                            .graphicsLayer {
                                translationY = shift
                                shadowElevation = if (lifted) 6.dp.toPx() else 0f
                            }
                            .then(if (lifted) Modifier.background(MaterialTheme.colorScheme.surface) else Modifier),
                    ) {
                        fun move(to: Int): Boolean {
                            if (drag != null || to !in editor.rows.indices) return false
                            commit(editor.move(item, to))
                            return true
                        }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("quick-panel-${item.id}")
                                .semantics {
                                    contentDescription = item.label(strings)
                                    customActions = buildList {
                                        if (index > 0) add(CustomAccessibilityAction(strings.moveUp) { move(index - 1) })
                                        if (index < editor.rows.lastIndex) {
                                            add(CustomAccessibilityAction(strings.moveDown) { move(index + 1) })
                                        }
                                    }
                                }
                                .toggleable(checked, role = Role.Checkbox) {
                                    if (drag == null) commit(editor.toggle(item))
                                }
                                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked, onCheckedChange = null, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(item.label(strings), Modifier.weight(1f), fontSize = 15.sp)
                            val tint = MaterialTheme.colorScheme.onSurfaceVariant
                            Canvas(
                                Modifier.size(48.dp).semantics { contentDescription = strings.shellDragToReorder }
                                    .dragGrip(item),
                            ) {
                                for (i in -1..1) {
                                    val y = center.y + 4.5.dp.toPx() * i
                                    drawLine(tint, Offset(center.x - 8.dp.toPx(), y), Offset(center.x + 8.dp.toPx(), y),
                                        2.dp.toPx(), StrokeCap.Round)
                                }
                            }
                        }
                        if (index < editor.rows.lastIndex) DshSettingsDivider()
                    }
                }
            }
        }
    }
}
