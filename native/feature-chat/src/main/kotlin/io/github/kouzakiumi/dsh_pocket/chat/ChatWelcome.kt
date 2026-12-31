package io.github.kouzakiumi.dsh_pocket.chat

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.LocalTime

@Composable
fun ChatGlyph(code: Int, label: String? = null, size: Int = 22, color: Color = MaterialTheme.colorScheme.onSurface) =
    DshGlyph(code, label, size, color)

internal fun greetingAt(hour: Int, strings: L10n): String = when (hour) {
    in 5..10 -> strings.viewGreetingMorning
    11, 12 -> strings.viewGreetingNoon
    in 13..17 -> strings.viewGreetingAfternoon
    in 18..22 -> strings.viewGreetingEvening
    else -> strings.viewGreetingNight
}

data class ChatSuggestion(val icon: Int, val color: Color, val title: String, val detail: String, val prompt: String, val action: HostUiAction? = null)

@Composable
fun ChatWelcome(
    strings: L10n,
    ready: Boolean,
    onSuggestion: (String) -> Unit,
    modifier: Modifier = Modifier,
    options: @Composable ColumnScope.() -> Unit = {},
) {
    val defaults = remember(strings) {
        with(strings) {
            listOf(
                ChatSuggestion(0xe01c, Color(0xff139e90), viewSuggestWorkspace, viewSuggestWorkspaceHint, viewSuggestWorkspacePrompt),
                ChatSuggestion(0xe09b, Color(0xff8865cf), viewSuggestWordCount, viewSuggestWordCountHint, viewSuggestWordCountPrompt),
                ChatSuggestion(0xe04d, Color(0xffc28822), viewSuggestNode, viewSuggestNodeHint, viewSuggestNodePrompt),
                ChatSuggestion(0xe0b5, Color(0xff468bd9), viewSuggestGit, viewSuggestGitHint, viewSuggestGitPrompt),
            )
        }
    }
    val config = LocalHostUiConfig.current
    val suggestions = config.suggestions?.mapIndexed { index, item ->
        val original = defaults[index % defaults.size]
        ChatSuggestion(hostUiIcon(item.icon) ?: original.icon, original.color, item.label,
            item.subtitle.orEmpty(), "", item.action)
    } ?: defaults
    val tips = remember(strings) { with(strings) {
        listOf(
            viewTipSteer, viewTipMidRun, viewTipSlash, viewTipMention,
            viewTipReplyMenu, viewTipEditResend, viewTipQuote, viewTipTitleDetails,
            viewTipContextRing, viewTipDrawerMenu, viewTipSearch, viewTipSettingsSearch,
            viewTipModelHere, viewTipQuickPanel, viewTipFolderNewChat, viewTipSwitchHost,
            viewTipPasteImage, viewTipLauncher, viewTipActivityStrip, viewTipImageZoom,
            viewTipQueuedRecall, viewTipKeyboard, viewTipShareIn, viewTipShareSelect,
            viewTipChartDrag, viewTipCopyPath, viewTipAnswerInline, viewTipWallpaper,
        )
    } }
    val spec = DshThemeTokens.style.emptyState
    val tag = strings.locale.tag
    ChatWelcomeContent(ready, onSuggestion, suggestions,
        tips, spec.greeting?.resolve(tag) ?: greetingAt(LocalTime.now().hour, strings),
        when {
            !ready -> strings.viewEmptyConnecting
            spec.showConnectedSubtitle -> spec.subtitle?.resolve(tag) ?: strings.viewEmptySubtitle
            else -> ""
        }, hero = { WelcomeHero(spec, config.hides("whaleTail")) }, modifier = modifier, options = options)
}

@Composable
private fun WelcomeHero(spec: ThemeEmptyStateSpec, hidden: Boolean) {
    val style = DshThemeTokens.style
    val compact = spec.layout == ThemeEmptyLayout.compact
    val scale = spec.heroScale.toFloat()
    val image = style.pack?.folderPath?.let { root -> spec.heroImage?.let { java.io.File(root, it) } }
    val mark = spec.heroGlyph
    val primary = MaterialTheme.colorScheme.primary
    when {
        spec.heroStyle == ThemeHeroStyle.hidden -> return
        spec.heroStyle == ThemeHeroStyle.glyph && mark != null ->
            Text(mark, color = primary, fontSize = ((if (compact) 32 else 40) * scale).sp)
        spec.heroStyle == ThemeHeroStyle.seal && mark != null -> Box(Modifier.rotate(-6f)
            .size(((if (compact) 44 else 56) * scale).dp).background(primary, MaterialTheme.shapes.small),
            contentAlignment = Alignment.Center) {
            Text(mark, color = MaterialTheme.colorScheme.onPrimary, textAlign = TextAlign.Center,
                fontSize = (16 * scale).sp)
        }
        spec.heroStyle == ThemeHeroStyle.customImage && image != null -> key(image, style.pack?.assetRevision) {
            AsyncImage(image, null, Modifier.height(((if (compact) 48 else 64) * scale).dp))
        }
        hidden -> return
        else -> {
            val badge = spec.heroStyle != ThemeHeroStyle.whale
            val height = (if (badge) { if (compact) 20 else 26 } else if (compact) 30 else 40) * scale
            Box(if (badge) Modifier.background(primary.copy(alpha = 0.10f), CircleShape).padding((10 * scale).dp)
                else Modifier) {
                AsyncImage("file:///android_asset/pocket/activity_1.png", null, Modifier.size((height * 1.25f).dp, height.dp))
            }
        }
    }
    Spacer(Modifier.height(if (compact) 8.dp else 12.dp))
}

@Composable
fun ChatWelcomeContent(
    ready: Boolean,
    onSuggestion: (String) -> Unit,
    suggestions: List<ChatSuggestion>,
    tips: List<String>,
    title: String,
    subtitle: String,
    hero: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    alwaysShowHero: Boolean = false,
    options: @Composable ColumnScope.() -> Unit = {},
) {
    val style = DshThemeTokens.style
    val spec = style.emptyState
    val compact = spec.layout == ThemeEmptyLayout.compact
    val editorial = spec.layout == ThemeEmptyLayout.editorial
    val collapsible = spec.suggestionsDisplay == ThemeSuggestionsDisplay.collapsible
    val prefs = LocalChatPreferences.current
    val animate = prefs.animations && systemMotionAllowed()
    val fluid = prefs.motion.fluid
    val firstAppearance = remember { SystemClock.uptimeMillis() }
    val cards = if (prefs.suggestions) suggestions else emptyList()
    var expanded by remember(spec) { mutableStateOf(!collapsible) }
    BoxWithConstraints(modifier.fillMaxSize().testTag("chat-welcome"), contentAlignment = BiasAlignment(0f, -0.25f)) {
        val height = maxHeight
        Column(
            Modifier.widthIn(max = DshSpace.floatingWidth).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = DshSpace.floatInset, vertical = 12.dp),
            horizontalAlignment = if (editorial) Alignment.Start else Alignment.CenterHorizontally,
        ) {
            var order = 0
            if (alwaysShowHero || height >= 360.dp) {
                Column(
                    Modifier.listEntrance(order++, firstAppearance, animate, fluid),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    hero()
                }
            }
            val base = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displaySmall
            val heading = if (spec.useReadingFontForGreeting) style.readingTextStyle(base).copy(
                fontSize = ((if (compact) 24 else 32) * style.typography.headingScale.toFloat()).sp) else base
            val align = if (editorial) TextAlign.Start else TextAlign.Center
            Text(title, Modifier.listEntrance(order++, firstAppearance, animate, fluid),
                style = heading, textAlign = align)
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, Modifier.listEntrance(order++, firstAppearance, animate, fluid),
                    style = MaterialTheme.typography.bodyLarge, textAlign = align,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (ready) {
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier.listEntrance(order++, firstAppearance, animate, fluid),
                    horizontalAlignment = if (editorial) Alignment.Start else Alignment.CenterHorizontally,
                    content = options,
                )
            }
            if (ready && collapsible && (tips.isNotEmpty() || cards.isNotEmpty())) {
                Spacer(Modifier.height(if (compact) 14.dp else 24.dp))
                TextButton({ expanded = !expanded }, Modifier.testTag("chat-expand-suggestions")) {
                    ChatGlyph(0xe0b5, size = 17)
                    Spacer(Modifier.width(6.dp))
                    Text(if (LocalContext.current.resources.configuration.locales[0].language == "zh") "快速上手" else "Quick start")
                    Icon(DshIcons.ChevronRight, null, Modifier.size(16.dp).rotate(if (expanded) -90f else 90f))
                }
            }
            if (ready && expanded && (tips.isNotEmpty() || cards.isNotEmpty())) {
                Spacer(Modifier.height(when { collapsible -> 6.dp; compact || height < 440.dp -> 14.dp; else -> 28.dp }))
                if (cards.isNotEmpty()) WelcomeSuggestions(cards, onSuggestion, order, firstAppearance, animate, fluid)
                if (tips.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    WelcomeTip(tips, Modifier.listEntrance(order + cards.size, firstAppearance, animate, fluid))
                }
            }
        }
    }
}

/** Flutter's FadeSlideIn staggers the first eight welcome sections or list rows by 30 ms. */
internal fun welcomeEntranceDelay(index: Int, elapsedMillis: Long): Int? =
    index.takeIf { it in 0..7 && elapsedMillis in 0L..400L }?.times(30)

// Read animation values in the layer so the scrollable keeps its final measurements
// throughout the entrance. Applying the transform never removes the child's semantics.
@Composable
internal fun Modifier.listEntrance(index: Int, firstAppearance: Long, animate: Boolean, fluid: Boolean): Modifier {
    // Decide once per child. A later relayout or a return from reduced motion
    // must not replay the entrance on content that was already visible.
    val stagger = remember(firstAppearance) {
        if (animate) welcomeEntranceDelay(index, SystemClock.uptimeMillis() - firstAppearance) else null
    } ?: return this
    val springRise = remember(firstAppearance) { fluid }
    val opacity = remember(firstAppearance) { Animatable(0f) }
    val rise = remember(firstAppearance) { Animatable(if (springRise) 0f else 1f) }
    LaunchedEffect(stagger, animate, firstAppearance) {
        if (!animate) {
            opacity.snapTo(1f)
            rise.snapTo(1f)
        } else if (opacity.value < 1f) {
            delay(stagger.toLong())
            if (springRise) launch { rise.animateTo(1f, spring(dampingRatio = .82f, stiffness = 224f)) }
            opacity.animateTo(1f, tween(240, easing = CubicBezierEasing(.05f, .7f, .1f, 1f)))
        }
    }
    return if (!animate) this else graphicsLayer {
        alpha = opacity.value
        translationY = if (springRise) 20.dp.toPx() * (1f - rise.value) else 8.dp.toPx() * (1f - opacity.value)
    }
}

@Composable
private fun WelcomeSuggestions(
    suggestions: List<ChatSuggestion>, onSuggestion: (String) -> Unit,
    firstIndex: Int, firstAppearance: Long, animate: Boolean, fluid: Boolean,
) {
    val fire = LocalHostUiAction.current
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val dark = DshThemeTokens.isDark
    val palette = MaterialTheme.colorScheme
    val themed = style.pack != null
    val variant = style.components.suggestionCardStyle
    val glass = variant == ThemeSuggestionCardStyle.glass
    val step = when (variant) {
        ThemeSuggestionCardStyle.glass -> DshShapeTokens.lg
        ThemeSuggestionCardStyle.minimal -> DshShapeTokens.sm
        else -> DshShapeTokens.md
    }
    val shape = DshShapeTokens.cornerShape(style.shapes.cardRadius?.toFloat() ?: style.scaleRadius(step.value),
        style = style.shapes.cornerStyle)
    val card = surfaces.card
    val chrome = surfaces.chrome
    val fill = when {
        variant == ThemeSuggestionCardStyle.paper -> if (surfaces.hasWallpaper || style.surfaces.cardOpacity != null)
            card.effectiveFill(surfaces.blurEnabled) else palette.surfaceContainerLow
        !glass -> Color.Transparent
        themed -> card.effectiveFill(surfaces.blurEnabled)
        surfaces.hasWallpaper -> chrome.fallbackFill
        dark -> Color.White.copy(alpha = .07f)
        else -> palette.onSurface.copy(alpha = .05f)
    }
    val border = when (variant) {
        ThemeSuggestionCardStyle.paper -> BorderStroke(style.borderWidth.coerceIn(.5.dp, 2.dp), palette.outlineVariant)
        ThemeSuggestionCardStyle.outlined -> BorderStroke(style.borderWidth.coerceIn(1.dp, 2.dp), palette.outline)
        ThemeSuggestionCardStyle.minimal -> null
        ThemeSuggestionCardStyle.glass -> when {
            themed -> BorderStroke(card.hairlineWidthDp.dp, card.hairline)
            surfaces.hasWallpaper -> BorderStroke(chrome.hairlineWidthDp.dp, chrome.hairline)
            else -> BorderStroke(.5.dp, if (dark) Color.White.copy(alpha = .08f) else palette.onSurface.copy(alpha = .06f))
        }
    }
    val detail = MaterialTheme.typography.bodySmall
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 10.dp
        val cell = (maxWidth - gap) / 2
        val preferGrid = style.emptyState.suggestionsDisplay == ThemeSuggestionsDisplay.grid
        val columns = if (cell >= (if (preferGrid) 128.dp else 150.dp)) 2 else 1
        // 12dp padding on each side of a 34dp badge, followed by a 12dp gap.
        val textWidth = (if (columns == 2) cell else maxWidth) - 70.dp
        val width = with(LocalDensity.current) { textWidth.roundToPx().coerceAtLeast(0) }
        val lines = remember(measurer, detail, suggestions, width, themed) {
            val fits = suggestions.all {
                it.detail.isEmpty() || !measurer.measure(it.detail, detail, maxLines = 1,
                    constraints = Constraints(maxWidth = width)).hasVisualOverflow
            }
            when { fits -> 1; themed -> 2; else -> 0 }
        }
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            suggestions.chunked(columns).forEachIndexed { rowIndex, row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEachIndexed { columnIndex, item ->
                        val tint = if (glass) item.color else palette.primary
                        val badge = if (glass || variant == ThemeSuggestionCardStyle.minimal)
                            tint.copy(alpha = .14f) else Color.Transparent
                        val showDetail = lines > 0 && item.detail.isNotEmpty()
                        val index = rowIndex * columns + columnIndex
                        Surface(
                            onClick = {
                                if (item.action != null) fire?.invoke(item.action) else onSuggestion(item.prompt)
                            },
                            modifier = Modifier.weight(1f).fillMaxHeight()
                                .listEntrance(firstIndex + index, firstAppearance, animate, fluid)
                                .testTag("chat-suggest-$index")
                                .semantics {
                                    // Preserve the full hint for screen readers even when the grid hides it.
                                    if (!showDetail && item.detail.isNotEmpty()) {
                                        contentDescription = item.title + ", " + item.detail
                                    }
                                },
                            shape = shape, color = fill, border = border,
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(34.dp).background(badge, MaterialTheme.shapes.small),
                                    contentAlignment = Alignment.Center) {
                                    ChatGlyph(item.icon, size = 18, color = tint)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(item.title, maxLines = if (showDetail) 1 else 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleSmall, color = palette.onSurface)
                                    if (showDetail) {
                                        Spacer(Modifier.height(1.dp))
                                        Text(item.detail, maxLines = lines, overflow = TextOverflow.Ellipsis,
                                            color = palette.onSurfaceVariant, style = detail)
                                    }
                                }
                            }
                        }
                    }
                    if (row.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun WelcomeTip(tips: List<String>, modifier: Modifier) {
    var tip by remember(tips) { mutableIntStateOf(kotlin.random.Random.nextInt(tips.size)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val many = tips.size > 1
    val animate = LocalChatPreferences.current.animations && systemMotionAllowed() && many
    if (animate) LaunchedEffect(lifecycle, tips, tip) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(7_000)
            tip = (tip + 1) % tips.size
        }
    }
    val textStyle = MaterialTheme.typography.bodySmall
    val muted = DshThemeTokens.colors.textTertiary
    Row(modifier.fillMaxWidth().testTag("chat-tip").clickable(enabled = many, role = Role.Button) {
        tip = (tip + 1) % tips.size
    }.padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChatGlyph(0xe0b5, size = 16, color = DshThemeTokens.colors.warning)
        BoxWithConstraints(Modifier.weight(1f)) {
            val measure = rememberTextMeasurer()
            val width = constraints.maxWidth
            val height = remember(measure, width, tips, textStyle) {
                tips.maxOf { measure.measure(it, textStyle, constraints = Constraints(maxWidth = width)).size.height }
            }
            val dp = with(androidx.compose.ui.platform.LocalDensity.current) { height.toDp() }
            Text(tips[tip], Modifier.heightIn(min = dp), color = muted, style = textStyle)
        }
        if (many) Icon(DshIcons.ChevronRight, null, Modifier.size(14.dp), tint = muted)
    }
}
