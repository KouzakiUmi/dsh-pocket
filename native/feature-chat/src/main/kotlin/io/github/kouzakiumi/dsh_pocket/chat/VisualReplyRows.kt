package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

// dsh_ui_widgets.dart, © 2026 Fei2411 and the DS Bot contributors, Apache-2.0.
internal fun compareColumns(count: Int, width: Float): Int {
    val fit = ((width + 8f) / 148f).toInt()
    return when {
        count <= fit -> count
        count == 4 && fit >= 2 -> 2
        else -> 1
    }
}

@Composable
internal fun ReplyCompare(part: ReplyPart.Group, s: L10n) {
    val cards = part.items.filterIsInstance<ReplyPart.Rows>()
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val muted = DshThemeTokens.colors.textTertiary
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = compareColumns(cards.size, maxWidth.value)
        val gap = Arrangement.spacedBy(8.dp)
        Column(Modifier.fillMaxWidth(), verticalArrangement = gap) {
            for (items in cards.chunked(columns)) {
                val surfaces = DshThemeTokens.surfaces
                Box(Modifier.fillMaxWidth()) {
                    Row(Modifier.matchParentSize(), horizontalArrangement = gap) {
                        for (item in items) {
                            val tint = if (item.badge != null) colors.primary.copy(alpha = .08f)
                                else surfaces.card.effectiveFill(surfaces.blurEnabled)
                            Spacer(Modifier.fillMaxHeight().weight(1f).background(tint, MaterialTheme.shapes.medium))
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = gap) {
                        Row(horizontalArrangement = gap) {
                            for (item in items) {
                                Row(Modifier.weight(1f).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(item.title.orEmpty(), Modifier.weight(1f, fill = false),
                                        style = type.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    item.badge?.let { badge ->
                                        Text(badge, Modifier.padding(start = 8.dp), color = colors.primary, style = type.labelSmall)
                                    }
                                }
                            }
                        }
                        for (r in 0 until items.maxOf { it.items.size }) {
                            Row(horizontalArrangement = gap) {
                                for (item in items) {
                                    val cell = item.items.getOrNull(r)
                                    Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                        if (cell != null && columns == 1) {
                                            Row(horizontalArrangement = gap) {
                                                Text(cell.label, Modifier.weight(1f), style = type.bodySmall, color = muted)
                                                Text(cell.value.orEmpty(), Modifier.weight(1f, fill = false), style = type.bodyMedium)
                                            }
                                        } else if (cell != null) {
                                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(cell.label, style = type.bodySmall, color = muted)
                                                Text(cell.value.orEmpty(), style = type.bodyMedium)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val notes = buildList {
                if (part.hidden > 0) add(s.viewUiFirstItems(4))
                if (cards.any { it.truncated }) add(s.viewUiFirstRows(8))
            }
            if (notes.isNotEmpty()) Text(s.viewUiTruncated(notes.joinToString(s.viewListSeparator)), style = type.labelSmall)
        }
    }
}

@Composable
internal fun ReplySteps(part: ReplyPart.Rows, s: L10n) {
    val dsh = DshThemeTokens.colors
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (entry in part.items) {
            val current = entry.status == "current"
            val state = when (entry.status) {
                "done" -> s.commonCompleted
                "failed" -> s.commonFailed
                "current" -> s.commonInProgress
                else -> s.viewUiNotStarted
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(20.dp).semantics { contentDescription = state }, contentAlignment = Alignment.Center) {
                    when (entry.status) {
                        "done" -> ChatGlyph(0xe053, size = 18, color = dsh.success)
                        "failed" -> ChatGlyph(0xe036, size = 18, color = dsh.danger)
                        else -> Box(
                            Modifier.size(16.dp).border(if (current) 2.dp else 1.5.dp,
                                if (current) dsh.info else colors.outline, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (current) Spacer(Modifier.size(6.dp).background(dsh.info, CircleShape))
                        }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(entry.label, style = type.bodyMedium, fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (entry.status == "done") colors.onSurfaceVariant else colors.onSurface)
                    entry.detail?.let { Text(it, style = type.bodySmall,
                        color = if (entry.status == "failed") dsh.danger else dsh.textTertiary) }
                }
            }
        }
        if (part.truncated) Text(s.viewUiFirstSteps(12), style = type.labelSmall, color = dsh.textTertiary)
    }
}

@Composable
internal fun ReplyNote(part: ReplyPart.Note, s: L10n) {
    val dsh = DshThemeTokens.colors
    if (!part.callout) {
        ChatMarkdown(part.text, selectable = false, secondary = part.tone == "muted")
    } else {
        val (background, foreground, icon) = when (part.tone) {
            "good" -> Triple(dsh.successContainer, dsh.success, 0xe042)
            "warn" -> Triple(dsh.warningContainer, dsh.warning, 0xe061)
            "bad" -> Triple(dsh.dangerContainer, dsh.danger, 0xe060)
            else -> Triple(dsh.infoContainer, dsh.info, 0xe062)
        }
        Row(Modifier.fillMaxWidth().background(background.copy(alpha = .7f), MaterialTheme.shapes.medium).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChatGlyph(icon, size = 18, color = foreground)
            if (part.restricted) Text(part.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            else ChatMarkdown(part.text, Modifier.weight(1f), selectable = false, secondary = true)
        }
    }
    if (part.truncated) Text(s.viewUiTextTruncated, style = MaterialTheme.typography.labelSmall, color = dsh.textTertiary)
}
