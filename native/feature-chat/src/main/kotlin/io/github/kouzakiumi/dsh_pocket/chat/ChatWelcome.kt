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
import androidx.compose.ui.text.font.FontWeight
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
        listOf(viewTipQuickPanel, viewTipTitleDetails, viewTipSwitchHost, viewTipPasteImage, viewTipSlash)
    } }
    ChatWelcomeContent(ready, onSuggestion, suggestions, tips, greetingAt(LocalTime.now().hour, strings),
        if (ready) strings.viewEmptySubtitle else strings.viewEmptyConnecting,
        hero = {
            if (!config.hides("whaleTail")) AsyncImage(model = "file:///android_asset/pocket/activity_1.png", contentDescription = null,
                modifier = Modifier.size(90.dp, 72.dp))
        }, modifier = modifier, options = options)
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
    var tip by remember(tips) { mutableIntStateOf(0) }
    BoxWithConstraints(modifier.fillMaxSize().testTag("chat-welcome"), contentAlignment = Alignment.Center) {
        val height = maxHeight
        Column(
            Modifier.widthIn(max = DshSpace.floatingWidth).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = DshSpace.floatInset, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (height >= 360.dp) {
                hero()
                Spacer(Modifier.height(8.dp))
            }
            Text(title,
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle,
                style = MaterialTheme.typography.bodyMedium, color = palette.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            options()
            if (ready) {
                Spacer(Modifier.height(if (height >= 440.dp) 28.dp else 14.dp))
                val columns = if (this@BoxWithConstraints.maxWidth < 330.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.4f) 1 else 2
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    suggestions.chunked(columns).forEachIndexed { rowIndex, row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(IntrinsicSize.Min)) {
                            row.forEachIndexed { columnIndex, item ->
                                Surface(
                                    onClick = {
                                        if (item.action != null) fire?.invoke(item.action) else onSuggestion(item.prompt)
                                    },
                                    modifier = Modifier.weight(1f).fillMaxHeight().testTag("chat-suggest-" + (rowIndex * columns + columnIndex)),
                                    shape = RoundedCornerShape(18.dp),
                                    color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled),
                                ) {
                                    Row(Modifier.padding(horizontal = 10.dp, vertical = 13.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(32.dp).background(item.color.copy(alpha = 0.12f), CircleShape),
                                            contentAlignment = Alignment.Center) {
                                            ChatGlyph(item.icon, size = 18, color = item.color)
                                        }
                                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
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
                if (tips.isNotEmpty()) Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { tip = (tip + 1) % tips.size }
                    .padding(horizontal = 10.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChatGlyph(0xe0b5, size = 16, color = palette.onSurfaceVariant)
                    Text(tips[tip], Modifier.weight(1f), color = palette.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                    Text("${tip + 1}/${tips.size}", color = palette.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                    Icon(DshIcons.ChevronRight, null, Modifier.size(14.dp), tint = palette.onSurfaceVariant)
                }
            }
        }
    }
}
