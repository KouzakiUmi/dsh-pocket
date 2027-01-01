package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shared geometry metrics matching `SettingsMetrics` in Flutter. */
object DshSettingsMetrics {
    val inset = 16.dp
    val trailingPad = 12.dp
    val iconSlot = 32.dp
    val iconGlyph = 18.dp
    val lineGlyph = 20.dp
    val iconGap = 12.dp
    val textStart = inset + iconSlot + iconGap
    val rowHeight = 52.dp
    val rowHeightTwoLine = 64.dp
    val groupGap = 24.dp
}

/**
 * Reusable settings screen scaffold with translucent/flat top app bar, themed backdrop gradient,
 * centered readable content column on wide displays, and scrollable [LazyColumn] body.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DshSettingsScaffold(
    title: String,
    modifier: Modifier = Modifier,
    onNavigateBack: (() -> Unit)? = null,
    backContentDescription: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(top = DshSpace.sm, bottom = DshSpace.xxxl),
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    showLargeTitle: Boolean = true,
    backModifier: Modifier = Modifier,
    listModifier: Modifier = Modifier,
    itemSpacing: Dp = DshSettingsMetrics.groupGap,
    backEnabled: Boolean = true,
    content: LazyListScope.() -> Unit,
) {
    val surfaces = DshThemeTokens.surfaces
    val scheme = MaterialTheme.colorScheme
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val density = LocalDensity.current.density
    val compactTitleAlpha by remember(listState, density) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / (96f * density)).coerceIn(0f, 1f)
        }
    }

    Box(modifier = modifier.fillMaxSize().dshBackdrop()) {
        LocalDshBackdropOverlay.current?.invoke()
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = Color.Transparent,
            contentColor = scheme.onSurface,
            topBar = {
                TopAppBar(
                    title = {
                        if (compactTitleAlpha > 0.01f) Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().alpha(compactTitleAlpha)
                                .testTag("dsh-settings-compact-title"),
                        )
                    },
                    navigationIcon = {
                        if (onNavigateBack != null) {
                            IconButton(onClick = onNavigateBack, enabled = backEnabled, modifier = backModifier) {
                                Icon(
                                    imageVector = DshIcons.ArrowBack,
                                    contentDescription = backContentDescription,
                                )
                            }
                        }
                    },
                    actions = actions,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = surfaces.chrome.fallbackFill.compositeOver(scheme.surface.copy(alpha = 1f)),
                        navigationIconContentColor = scheme.onSurface,
                        titleContentColor = scheme.onSurface,
                        actionIconContentColor = scheme.onSurfaceVariant,
                    ),
                    scrollBehavior = scrollBehavior,
                    expandedHeight = 56.dp,
                )
            },
            bottomBar = bottomBar,
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter,
            ) {
                LazyColumn(
                    state = listState,
                    modifier = listModifier
                        .widthIn(max = DshSpace.readingWidth)
                        .fillMaxWidth(),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(itemSpacing),
                ) {
                    if (showLargeTitle) item(key = "dsh-settings-large-title") {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.headlineLarge,
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 0.dp, bottom = 20.dp)
                                .semantics { heading() }
                                .testTag("dsh-settings-large-title"),
                        )
                    }
                    content()
                }
            }
        }
    }
}

/** Grouped card section for settings rows with optional header label and footer caption. */
@Composable
fun DshSettingsSection(
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val colors = DshThemeTokens.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DshSettingsMetrics.inset),
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = colors.textTertiary,
                modifier = Modifier.padding(start = DshSpace.sm, bottom = DshSpace.sm),
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = style.groupShape(),
            color = surfaces.card.effectiveFill(surfaces.blurEnabled),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(style.borderWidth, surfaces.card.hairline),
            tonalElevation = 0.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
        if (!footer.isNullOrBlank()) {
            Text(
                text = footer,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
                modifier = Modifier.padding(start = DshSpace.sm, top = DshSpace.sm),
            )
        }
    }
}

/** Hairline row divider inside a [DshSettingsSection]. */
@Composable
fun DshSettingsDivider(
    modifier: Modifier = Modifier,
    indented: Boolean = false,
) {
    HorizontalDivider(
        modifier = modifier.padding(
            start = if (indented) DshSettingsMetrics.textStart else DshSettingsMetrics.inset,
            end = DshSettingsMetrics.inset,
        ),
        thickness = DshThemeTokens.style.borderWidth,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

/** Tinted 32dp circular icon badge matching `SettingsIcon` in Flutter. */
@Composable
fun DshSettingsIconBadge(
    modifier: Modifier = Modifier,
    tintIndex: Int = 0,
    danger: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = DshThemeTokens.colors
    val idx = ((tintIndex % colors.identity.size) + colors.identity.size) % colors.identity.size
    val bg = if (danger) colors.dangerContainer else colors.identity[idx]
    val fg = if (danger) colors.onDangerContainer else colors.onIdentity[idx]
    Surface(
        modifier = modifier.size(DshSettingsMetrics.iconSlot),
        shape = CircleShape,
        color = bg,
        contentColor = fg,
        tonalElevation = 0.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

/**
 * Standard settings row: optional leading slot, title (+ optional subtitle), optional value,
 * optional trailing control, and chevron affordance.
 */
@Composable
fun DshSettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    value: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    showChevron: Boolean = (onClick != null && trailing == null),
    role: Role? = if (onClick != null) Role.Button else null,
    subtitleMaxLines: Int = 3,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = DshThemeTokens.colors
    val endsInGlyph = showChevron || trailing != null
    val feedback = LocalDshFeedback.current
    val minHeight = if (subtitle.isNullOrBlank()) {
        DshSettingsMetrics.rowHeight
    } else {
        DshSettingsMetrics.rowHeightTwoLine
    }
    // Modifier.clickable(enabled = false) publishes Disabled semantics and suppresses clicks.
    val clickModifier = when {
        onClick != null -> Modifier.clickable(enabled = enabled, role = role) {
            if (role != Role.Switch) feedback.emit(DshBeat.Tap)
            onClick()
        }
        !enabled -> Modifier.semantics { disabled() }
        else -> Modifier
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(clickModifier)
            .alpha(if (enabled) 1f else 0.5f)
            .heightIn(min = minHeight)
            .padding(
                start = DshSettingsMetrics.inset,
                top = 6.dp,
                end = if (endsInGlyph) DshSettingsMetrics.trailingPad else DshSettingsMetrics.inset,
                bottom = 6.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            Box(
                modifier = Modifier.defaultMinSize(
                    minWidth = DshSettingsMetrics.iconSlot,
                    minHeight = DshSettingsMetrics.iconSlot,
                ),
                contentAlignment = Alignment.Center,
            ) {
                leading()
            }
            Spacer(modifier = Modifier.width(DshSettingsMetrics.iconGap))
        }
        val label: @Composable ColumnScope.() -> Unit = {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 21.sp),
                color = if (danger) colors.danger else scheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (value.isNullOrEmpty()) Column(Modifier.weight(1f), content = label)
        else SettingsLabelAndValue(value, Modifier.weight(1f), label)
        if (trailing != null) {
            Spacer(modifier = Modifier.width(DshSpace.sm))
            trailing()
        }
        if (showChevron) {
            Spacer(modifier = Modifier.width(DshSpace.xs))
            Icon(
                imageVector = DshIcons.ChevronRight,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** Preserve the leading icon, trailing action and chevron before measuring either text block.
 * Go reserves at most 45% for a value. Move longer values below the label on narrow screens. */
@Composable
private fun SettingsLabelAndValue(value: String, modifier: Modifier, label: @Composable ColumnScope.() -> Unit) {
    Layout(modifier = modifier, content = {
        Column(content = label)
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val detail = children[1].measure(loose)
        val gap = DshSpace.md.roundToPx()
        val below = constraints.hasBoundedWidth && detail.width > (constraints.maxWidth - gap) * .45f
        val text = children[0].measure(
            if (below || !constraints.hasBoundedWidth) loose
            else loose.copy(maxWidth = constraints.maxWidth - gap - detail.width),
        )
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth
            else maxOf(constraints.minWidth, text.width + gap + detail.width)
        val height = if (below) text.height + 4.dp.roundToPx() + detail.height else maxOf(text.height, detail.height)
        layout(width, height) {
            text.placeRelative(0, if (below) 0 else (height - text.height) / 2)
            detail.placeRelative(width - detail.width, if (below) height - detail.height else (height - detail.height) / 2)
        }
    }
}

/** Settings row with a Material 3 [Switch]; tapping anywhere on the row toggles it. */
@Composable
fun DshSettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    val feedback = LocalDshFeedback.current
    DshSettingsRow(
        title = title,
        subtitle = subtitle,
        leading = leading,
        enabled = enabled,
        showChevron = false,
        role = Role.Switch,
        onClick = {
            feedback.emit(if (checked) DshBeat.Off else DshBeat.On)
            onCheckedChange(!checked)
        },
        modifier = modifier
            .clip(DshShapeTokens.radiusXs)
            .semantics(mergeDescendants = true) { toggleableState = ToggleableState(checked) },
        trailing = {
            DshSwitch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                mergeWithRowSemantics = true,
            )
        },
    )
}

/** Settings row displaying a right-aligned current value and optional navigation chevron. */
@Composable
fun DshSettingsValueRow(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    showChevron: Boolean = (onClick != null),
) {
    DshSettingsRow(
        title = title,
        value = value,
        subtitle = subtitle,
        leading = leading,
        enabled = enabled,
        onClick = onClick,
        showChevron = showChevron,
        modifier = modifier,
    )
}
