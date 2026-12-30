package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderGroup
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlin.math.roundToInt

/** Only the current conversation can supply model menu extensions. */
interface ChatModelOptions {
    @Composable fun Rows(sessionId: String, enabled: Boolean, open: (String) -> Unit)
    @Composable fun Page(sessionId: String, key: String, close: () -> Unit)
}

val LocalChatModelOptions = staticCompositionLocalOf<ChatModelOptions?> { null }

/** The channel is a browsing filter. Only an explicit card or effort gesture writes a selection. */
@Composable
internal fun ModelPickerBody(
    groups: List<ProviderGroup>,
    current: ModelSelection?,
    canReselect: Boolean,
    selecting: ModelSelection?,
    query: String,
    strings: L10n,
    sessionId: String?,
    readOnly: Boolean,
    onQueryChange: (String) -> Unit,
    onSelect: (ModelSelection) -> Unit,
    onEffort: (ModelSelection) -> Unit,
    onReselect: () -> Unit,
    onManage: (() -> Unit)?,
    interruptClose: () -> Unit,
) {
    val active = remember(groups, current) {
        groups.firstOrNull { it.id == current?.provider }?.models?.firstOrNull { isSameModel(current, it) }
    }
    val owner = LocalChatModelCatalog.current
    var channel by remember(owner, sessionId) { mutableStateOf<String?>(null) }
    val shown = groups.firstOrNull { it.id == (channel ?: current?.provider) } ?: groups.first()
    val index = remember(shown) { PickerModelIndex(shown) }
    val visible = remember(index, query) { index.visible(query) }
    var expanded by remember(owner, sessionId, groups.map { it.id }) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val enabled = selecting == null && !expanded && !readOnly
    val extensions = LocalChatModelOptions.current
    var extension by remember(sessionId, extensions) { mutableStateOf<String?>(null) }
    val page = extension
    if (extensions != null && sessionId != null && page != null) {
        extensions.Page(sessionId, page) { extension = null }
        return
    }
    val pickCard by rememberUpdatedState<(ModelInfo) -> Unit> { model ->
        if (enabled && visible.any { it.model === model }) {
            interruptClose()
            if (canReselect && isSameModel(current, model)) onReselect()
            else onSelect(ModelSelection(model.provider, model.id, defaultEffortForModel(model, current)))
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter).padding(top = 8.dp)) {
        if (groups.size == 1) {
            Text(shown.name.ifBlank { shown.id },
                Modifier.padding(horizontal = 6.dp).testTag(ChatModelSheetTags.Provider),
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        // Preserve a search that is already being edited even when the catalog shrinks.
        if (groups.size > 1 || shown.models.size > 6 || query.isNotEmpty()) Row(
            Modifier.fillMaxWidth().padding(top = if (groups.size == 1) 8.dp else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val height = maxOf(40.dp, with(LocalDensity.current) { 19.6.sp.toDp() + 14.dp })
            ChatModelSearch(query, strings, { interruptClose(); onQueryChange(it) }, Modifier.weight(1f).height(height))
            if (groups.size > 1) {
                Channels(groups, shown, height, expanded, onOpen = {
                    interruptClose()
                    focus.clearFocus()
                    expanded = true
                }, onClose = { expanded = false }, onChoose = {
                    if (expanded) {
                        channel = it
                        expanded = false
                    }
                })
            }
        }
        Spacer(Modifier.height(10.dp))
        if (visible.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(vertical = 24.dp).testTag(ChatModelSheetTags.Empty),
                horizontalAlignment = Alignment.CenterHorizontally) {
                ChatGlyph(0xe03a, size = 24, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Text(strings.engineProviderNoMatchingModels, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            // Fresh model objects alone must not reset a user's scroll position.
            key(owner, sessionId, shown.id, query.trim().lowercase()) {
                val cards = remember(visible, index) {
                    visible.map { entry ->
                        val model = entry.model
                        ChatModelCard(model.id, entry.label, entry.description, index.subtitle(entry),
                            ChatModelSheetTags.modelRow(model.provider, model.id))
                    }
                }
                ChatModelCards(cards, enabled,
                    selected = { isSameModel(current, visible[it].model) },
                    revealSelection = query.isBlank(),
                    busy = { isSameModel(selecting, visible[it].model) },
                    onPick = { pickCard(visible[it].model) })
            }
        }
        // Browsing another channel or filtering out the active card must not change the effort target.
        if (active != null && active.efforts.size > 1) {
            val effective = selecting?.takeIf { isSameModel(it, active) } ?: current
            EffortBar(active, defaultEffortForModel(active, effective), enabled, strings) { id ->
                if (enabled && active.efforts.any { it.id == id }) {
                    onEffort(ModelSelection(active.provider, active.id, id))
                }
            }
        }
        LocalChatModelExtras.current?.let { extras ->
            PersonalModelFooter(extras, sessionId, active, strings, enabled, refreshing = readOnly)
        }
        if (sessionId != null && extensions != null) extensions.Rows(sessionId, enabled) {
            if (enabled) {
                interruptClose()
                focus.clearFocus()
                extension = it
            }
        }
        if (onManage != null) TextButton(
            onClick = { interruptClose(); focus.clearFocus(); onManage() },
            enabled = selecting == null && !expanded,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).testTag(ChatModelSheetTags.Manage),
        ) {
            Text(strings.viewModelManageProviders, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(4.dp))
            ChatGlyph(0xe006, size = 14, color = LocalContentColor.current)
        }
    }
}

@Composable
internal fun pickerPill(height: Dp) = DshThemeTokens.style.let {
    DshShapeTokens.cornerShape(it.scaleRadius(height.value / 2f), style = it.shapes.cornerStyle)
}

@Composable
private fun pickerFill(): Color {
    val surfaces = DshThemeTokens.surfaces
    return when {
        DshThemeTokens.style.pack != null -> surfaces.card.effectiveFill(surfaces.blurEnabled)
        DshThemeTokens.isDark -> Color.White.copy(alpha = 0.07f)
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    }
}

@Composable
fun ChatModelSearch(query: String, strings: L10n, onChange: (String) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = if (DshThemeTokens.style.pack == null) DshShapeTokens.radiusMd else pickerPill(40.dp)
    val style = MaterialTheme.typography.bodyMedium
    BasicTextField(
        value = query,
        onValueChange = onChange,
        modifier = modifier.testTag(ChatModelSheetTags.Search).clip(shape).background(pickerFill())
            .then(if (focused && DshThemeTokens.style.pack == null) Modifier.border(1.5.dp, colors.primary, shape)
                else Modifier),
        interactionSource = interaction,
        singleLine = true,
        textStyle = style.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
    ) { inner ->
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) {
                ChatGlyph(0xe03a, size = 16, color = colors.onSurfaceVariant)
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text(strings.engineProviderSearchModels, style = style, maxLines = 1,
                    color = colors.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
                inner()
            }
            if (query.isEmpty()) Spacer(Modifier.width(12.dp))
            else Box(Modifier.width(36.dp).fillMaxHeight().testTag(ChatModelSheetTags.SearchClear)
                .clickable(role = Role.Button) { onChange("") }, contentAlignment = Alignment.Center) {
                ChatGlyph(0xe002, strings.commonClear, 16, colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Channels(
    groups: List<ProviderGroup>, shown: ProviderGroup, height: Dp, expanded: Boolean,
    onOpen: () -> Unit, onClose: () -> Unit, onChoose: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = DshThemeTokens.surfaces
    val config = LocalConfiguration.current
    val animate = LocalChatPreferences.current.animations && systemMotionAllowed()
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, tween(if (animate) 160 else 0), label = "Model channel")
    Box {
        Row(Modifier.widthIn(max = 150.dp).height(height).clip(pickerPill(height)).background(pickerFill())
            .testTag(ChatModelSheetTags.Channel).clickable(role = Role.Button, onClick = onOpen)
            .padding(start = 12.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ChatGlyph(0xe077, size = 14, color = colors.primary)
            key(shown.id) {
                Text(shown.name.ifBlank { shown.id }, Modifier.weight(1f, fill = false)
                    .horizontalScroll(rememberScrollState()), style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Box(Modifier.rotate(rotation)) {
                ChatGlyph(0xe007, size = 12, color = colors.onSurfaceVariant)
            }
        }
        val scroll = rememberScrollState()
        val rowHeight = maxOf(44.dp, with(LocalDensity.current) { 24.sp.toDp() + 20.dp })
        val rowPx = with(LocalDensity.current) { (rowHeight + 2.dp).roundToPx() }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onClose,
            offset = DpOffset(0.dp, 8.dp),
            modifier = Modifier.width(minOf(300.dp, (config.screenWidthDp - 32).coerceAtLeast(1).dp))
                .heightIn(max = minOf(360.dp, (config.screenHeightDp - 32).coerceAtLeast(1).dp * 0.68f))
                .testTag(ChatModelSheetTags.ChannelMenu),
            scrollState = scroll,
            shape = DshThemeTokens.style.groupShape(),
            containerColor = surfaces.sheet.fallbackFill,
        ) {
            LaunchedEffect(shown.id, scroll.viewportSize, rowPx) {
                val center = rowPx * groups.indexOf(shown) + rowPx / 2
                scroll.scrollTo((center - scroll.viewportSize / 2).coerceAtLeast(0))
            }
            groups.forEach { group ->
                val selected = group.id == shown.id
                val color = if (selected) colors.primary else colors.onSurface
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 1.dp).height(rowHeight)
                        .testTag(ChatModelSheetTags.channelItem(group.id)).clip(MaterialTheme.shapes.small)
                        .background(if (selected) colors.primary.copy(alpha = if (DshThemeTokens.isDark) 0.16f else 0.1f)
                            else Color.Transparent)
                        .selectable(selected, role = Role.RadioButton) { onChoose(group.id) }
                        .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(group.name.ifBlank { group.id }, Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = color)
                    if (selected) ChatGlyph(0xe02f, size = 16, color = color)
                }
            }
        }
    }
}

// 2.3.25 measures every title at the selected weight, including the odd last card. Long
// catalogs scroll inside a viewport ending at a complete row, small ones scroll with the sheet.
/** Layout is shared. The caller owns the model identity, transport and confirmation policy. */
data class ChatModelCard(
    val id: String, val label: String, val description: String?, val subtitle: String?, val tag: String,
)

@Composable
fun ChatModelCards(
    entries: List<ChatModelCard>, enabled: Boolean, selected: (Int) -> Boolean,
    busy: (Int) -> Boolean = { false }, revealSelection: Boolean = false, onPick: (Int) -> Unit,
) {
    val title = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, lineHeight = 18.2.sp,
        fontWeight = FontWeight.SemiBold)
    val body = MaterialTheme.typography.bodySmall
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val gap = 12.dp
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Reserve the same end space for a check, an in-flight indicator, or neither.
        val endSpace = 26.dp
        val inset = 31.dp + endSpace
        val half = with(density) { ((maxWidth - gap) / 2f - inset).roundToPx() }
        val full = with(density) { (maxWidth - inset).roundToPx().coerceAtLeast(1) }
        val (columns, heights) = remember(entries, half, full, measure, title, body, density) {
            with(density) {
                val detail = measure.measure("Ag", body, maxLines = 1).size.height.toDp() + 3.dp
                fun measureRows(count: Int): List<Dp>? {
                    val heights = mutableListOf<Dp>()
                    for ((i, item) in entries.withIndex()) {
                        val width = if (count == 2) half else full
                        var measured = measure.measure(item.label, title, maxLines = 2,
                            constraints = Constraints(maxWidth = width))
                        if (count == 2 && measured.hasVisualOverflow) return null
                        if (count == 2 && i == entries.lastIndex && i % 2 == 0) {
                            measured = measure.measure(item.label, title, maxLines = 2,
                                constraints = Constraints(maxWidth = full))
                        }
                        val row = i / count
                        val height = 27.dp + measured.size.height.toDp() + if (item.subtitle != null) detail else 0.dp
                        if (row == heights.size) heights.add(48.dp)
                        heights[row] = maxOf(heights[row], height)
                    }
                    return heights
                }
                val paired = if (half > 0) measureRows(2) else null
                if (paired != null) 2 to paired else 1 to checkNotNull(measureRows(1))
            }
        }
        val large = density.fontScale > 1.375f
        val cap = if (large) 400.dp else 340.dp
        var viewport = 0.dp
        for ((row, h) in heights.withIndex()) {
            val next = viewport + h + if (row == 0) 0.dp else gap
            if ((large || heights.size > 6) && row > 0 && next > cap) break
            viewport = next
        }
        val initialRow = if (revealSelection) (entries.indices.firstOrNull(selected) ?: 0) / columns else 0
        val scroll = rememberLazyListState(initialFirstVisibleItemIndex = initialRow)
        LazyColumn(Modifier.fillMaxWidth().height(viewport).testTag(ChatModelSheetTags.List), state = scroll,
            verticalArrangement = Arrangement.spacedBy(gap)) {
            items(heights.size) { row ->
                Row(Modifier.fillMaxWidth().height(heights[row]), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (i in row * columns until minOf(entries.size, row * columns + columns)) {
                        val item = entries[i]
                        val selected = selected(i)
                        val busy = busy(i) && !selected
                        val style = DshThemeTokens.style
                        val surfaces = DshThemeTokens.surfaces
                        val scheme = MaterialTheme.colorScheme
                        val dark = DshThemeTokens.isDark
                        val shape = style.groupShape()
                        val base = surfaces.card.effectiveFill(surfaces.blurEnabled)
                        val tint = scheme.primary.copy(alpha = if (dark) 0.18f else 0.10f)
                        val edge = scheme.primary.copy(alpha = if (dark) 0.70f else 0.55f)
                        Box(Modifier.weight(1f).fillMaxHeight().testTag(item.tag)
                            .clip(shape).background(if (selected) tint.compositeOver(base) else base)
                            .border(if (selected) 1.5.dp else style.borderWidth,
                                if (selected) edge else surfaces.card.hairline, shape)
                            .selectable(selected, enabled = enabled, role = Role.RadioButton) { onPick(i) }
                            .semantics { contentDescription = listOfNotNull(item.label, item.description,
                                item.id.takeUnless { it == item.label }).joinToString(", ") }
                            .padding(horizontal = 15.5.dp), contentAlignment = Alignment.CenterStart) {
                            Column(Modifier.fillMaxWidth().padding(end = endSpace)) {
                                Text(item.label, style = title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
                                item.subtitle?.let {
                                    Text(it, Modifier.padding(top = 3.dp), style = body, maxLines = 1,
                                        color = DshThemeTokens.colors.textTertiary,
                                        overflow = if (it != item.description) TextOverflow.StartEllipsis else TextOverflow.Ellipsis)
                                }
                            }
                            if (busy) CircularProgressIndicator(Modifier.size(14.dp).align(Alignment.CenterEnd),
                                strokeWidth = 2.dp)
                            else if (selected) Box(
                                Modifier.align(Alignment.CenterEnd).size(20.dp).background(scheme.primary, CircleShape)
                                    .testTag(item.tag + ":checked"),
                                contentAlignment = Alignment.Center,
                            ) { ChatGlyph(0xe02f, size = 13, color = scheme.onPrimary) }
                        }
                    }
                }
            }
        }
    }
}

/** Flutter's segmented_pill.dart keeps a single sliding thumb and commits a drag only on release. */
@Composable
private fun EffortBar(
    model: ModelInfo, selected: String?, enabled: Boolean, strings: L10n, onPick: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val skin = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val dark = DshThemeTokens.isDark
    val feedback = LocalDshFeedback.current
    val levels = model.efforts
    val target = levels.indexOfFirst { it.id == selected }.coerceAtLeast(0)
    val height = maxOf(40.dp, with(LocalDensity.current) { 16.2.sp.toDp() + 20.dp })
    val labels = levels.map {
        if (model.provider == "trae" && it.id == "low") strings.pickerTraeLight else resolveEffortLabel(it, strings)
    }
    val track = if (skin.pack != null) surfaces.pill.effectiveFill(surfaces.blurEnabled) else pickerFill()
    val thumb = when {
        skin.pack != null -> colors.primary.copy(alpha = 0.20f)
        dark -> Color.White.copy(alpha = 0.20f)
        else -> Color.White
    }
    Text(strings.viewModelEffort, Modifier.padding(start = 8.dp, top = 16.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelLarge, color = DshThemeTokens.colors.textTertiary)
    BoxWithConstraints(Modifier.fillMaxWidth().height(height).testTag(ChatModelSheetTags.EffortBar)
        .clip(pickerPill(height)).background(track).padding(3.dp)) {
        val segment = maxWidth / levels.size
        val px = with(LocalDensity.current) { segment.toPx().coerceAtLeast(1f) }
        val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp, lineHeight = 16.2.sp,
            fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp)
        val widest = remember(labels, style, measurer) {
            labels.maxOf { measurer.measure(it, style, maxLines = 1).size.width }.coerceAtLeast(1)
        }
        val scale = ((px - 6) / widest).coerceIn(0.25f, 1f)
        var drag by remember(model, target, enabled) { mutableStateOf<Float?>(null) }
        val at = drag ?: target.toFloat()
        val animate = LocalChatPreferences.current.animations && systemMotionAllowed()
        val position by animateFloatAsState(at, tween(if (animate && drag == null) 240 else 0), label = "Thinking effort")
        val pick by rememberUpdatedState(onPick)
        val liveModel by rememberUpdatedState(model)
        fun commit(index: Int) {
            if (enabled && liveModel === model && index != target) {
                feedback.emit(DshBeat.Tick)
                pick(levels[index].id)
            }
        }
        Box(Modifier.offset { IntOffset((position * px).roundToInt(), 0) }
            .width(segment).fillMaxHeight().background(thumb, pickerPill(height - 6.dp)))
        Row(Modifier.fillMaxSize().selectableGroup().pointerInput(model, target, enabled, px, direction) {
            if (!enabled) return@pointerInput
            detectHorizontalDragGestures(
                onDragStart = { drag = target.toFloat() },
                onHorizontalDrag = { change, amount ->
                    change.consume()
                    drag = ((drag ?: target.toFloat()) + direction * amount / px)
                        .coerceIn(0f, levels.lastIndex.toFloat())
                },
                onDragEnd = {
                    val nearest = drag?.roundToInt()
                    drag = null
                    if (nearest != null) commit(nearest)
                },
                onDragCancel = { drag = null },
            )
        }) {
            levels.forEachIndexed { i, level ->
                val active = at.roundToInt() == i
                Box(Modifier.weight(1f).fillMaxHeight()
                    .testTag(ChatModelSheetTags.effortChip(model.provider, model.id, level.id))
                    .selectable(active, enabled = enabled, role = Role.RadioButton) { commit(i) },
                    contentAlignment = Alignment.Center) {
                    Text(labels[i], style = style, fontSize = 13.5.sp * scale, lineHeight = 16.2.sp * scale,
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) colors.onSurface else colors.onSurfaceVariant)
                }
            }
        }
    }
}
