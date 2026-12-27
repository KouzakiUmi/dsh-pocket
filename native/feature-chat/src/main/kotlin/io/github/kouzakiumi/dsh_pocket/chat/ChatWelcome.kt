package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.LocalTime

/** Code points come from app/lib/ui/theme/dsh_glyphs.dart and the same bundled typeface. */
@Composable
fun ChatGlyph(code: Int, label: String? = null, size: Int = 22, color: Color = MaterialTheme.colorScheme.onSurface) {
    val assets = LocalContext.current.assets
    val icons = remember(assets) { DshBundledFontLoader.loadBundledFontFamily(assets, FontResolver.FAMILY_DSH_ICONS) }
    val unit = with(androidx.compose.ui.platform.LocalDensity.current) { size.dp.toSp() }
    Text(code.toChar().toString(), fontFamily = icons, fontSize = unit, lineHeight = unit,
        color = color, maxLines = 1, modifier = Modifier.clearAndSetSemantics {
            if (label != null) contentDescription = label
        })
}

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
    ChatWelcomeContent(ready, onSuggestion, if (LocalChatPreferences.current.suggestions) suggestions else emptyList(),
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
            .size(((if (compact) 44 else 56) * scale).dp).background(primary, DshShapeTokens.radiusSm),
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
    options: @Composable ColumnScope.() -> Unit = {},
) {
    val fire = LocalHostUiAction.current
    val palette = MaterialTheme.colorScheme
    val style = DshThemeTokens.style
    val spec = style.emptyState
    val compact = spec.layout == ThemeEmptyLayout.compact
    val editorial = spec.layout == ThemeEmptyLayout.editorial
    val collapsible = spec.suggestionsDisplay == ThemeSuggestionsDisplay.collapsible
    var expanded by remember(spec) { mutableStateOf(!collapsible) }
    BoxWithConstraints(modifier.fillMaxSize().testTag("chat-welcome"), contentAlignment = Alignment.Center) {
        val height = maxHeight
        Column(
            Modifier.widthIn(max = DshSpace.floatingWidth).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = DshSpace.floatInset, vertical = 12.dp),
            horizontalAlignment = if (editorial) Alignment.Start else Alignment.CenterHorizontally,
        ) {
            if (height >= 360.dp) hero()
            val base = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displaySmall
            val heading = if (spec.useReadingFontForGreeting) style.readingTextStyle(base).copy(
                fontSize = ((if (compact) 24 else 32) * style.typography.headingScale.toFloat()).sp) else base
            val align = if (editorial) TextAlign.Start else TextAlign.Center
            Text(title, style = heading, textAlign = align)
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, style = MaterialTheme.typography.bodyLarge, textAlign = align,
                    color = DshThemeTokens.colors.textTertiary)
            }
            if (ready) {
                Spacer(Modifier.height(if (compact) 8.dp else 12.dp))
                options()
            }
            if (ready && collapsible && (tips.isNotEmpty() || suggestions.isNotEmpty())) {
                Spacer(Modifier.height(if (compact) 14.dp else 24.dp))
                TextButton({ expanded = !expanded }, Modifier.testTag("chat-expand-suggestions")) {
                    ChatGlyph(0xe0b5, size = 17)
                    Spacer(Modifier.width(6.dp))
                    Text(if (LocalContext.current.resources.configuration.locales[0].language == "zh") "快速上手" else "Quick start")
                    Icon(DshIcons.ChevronRight, null, Modifier.size(16.dp).rotate(if (expanded) -90f else 90f))
                }
            }
            if (ready && expanded && (tips.isNotEmpty() || suggestions.isNotEmpty())) {
                Spacer(Modifier.height(when { collapsible -> 6.dp; compact || height < 440.dp -> 14.dp; else -> 28.dp }))
                val columns = if (this@BoxWithConstraints.maxWidth < 334.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.4f) 1 else 2
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    suggestions.chunked(columns).forEachIndexed { rowIndex, row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.height(IntrinsicSize.Min)) {
                            row.forEachIndexed { columnIndex, item ->
                                Surface(
                                    onClick = {
                                        if (item.action != null) fire?.invoke(item.action) else onSuggestion(item.prompt)
                                    },
                                    modifier = Modifier.weight(1f).fillMaxHeight().testTag("chat-suggest-" + (rowIndex * columns + columnIndex)),
                                    shape = RoundedCornerShape(18.dp),
                                    color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled),
                                ) {
                                    Row(Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(34.dp).background(item.color.copy(alpha = 0.12f), CircleShape),
                                            contentAlignment = Alignment.Center) {
                                            ChatGlyph(item.icon, size = 18, color = item.color)
                                        }
                                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.labelLarge)
                                            if (item.detail.isNotEmpty()) Text(item.detail, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                color = palette.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (tips.isNotEmpty()) WelcomeTip(tips)
            }
        }
    }
}

@Composable
private fun WelcomeTip(tips: List<String>) {
    var tip by remember(tips) { mutableIntStateOf(kotlin.random.Random.nextInt(tips.size)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val many = tips.size > 1
    val animate = LocalChatPreferences.current.animations && many
    if (animate) LaunchedEffect(lifecycle, tips, tip) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(7_000)
            tip = (tip + 1) % tips.size
        }
    }
    val textStyle = MaterialTheme.typography.bodySmall
    val muted = DshThemeTokens.colors.textTertiary
    Row(Modifier.fillMaxWidth().testTag("chat-tip").clickable(enabled = many, role = Role.Button) {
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
