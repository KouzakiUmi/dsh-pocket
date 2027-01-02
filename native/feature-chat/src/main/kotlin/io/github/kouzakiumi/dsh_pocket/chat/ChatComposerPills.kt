package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.dshGlassSurface
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.delay

/** Presets looser than workspace-write that surface a warning pill above the composer. */
fun isRiskyPermissionPreset(preset: String?): Boolean =
    preset == "danger-full-access" || preset == "auto"

@Composable
fun ChatAutoApprovePill(
    strings: L10n,
    onDisable: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val colors = DshThemeTokens.colors
    val shape = DshThemeTokens.style.pillShape(34f)
    val bg = colors.warningContainer.copy(alpha = 0.94f).compositeOver(MaterialTheme.colorScheme.surface)
    val border = colors.warning.copy(alpha = 0.35f)
    val fg = colors.onWarningContainer
    Box(
        modifier = Modifier
            .testTag("chat-revoke-approval")
            .then(modifier)
            .height(34.dp)
            .background(bg, shape)
            .border(0.5.dp, border, shape)
            .clip(shape)
            .clickable(role = Role.Button, onClickLabel = strings.commonClose, onClick = onDisable)
            .clearAndSetSemantics { contentDescription = strings.chatAutoApproveCommands }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChatGlyph(0xe050, size = 16, color = fg)
            if (!compact) {
                Spacer(Modifier.width(6.dp))
                Text(
                    strings.chatAutoApproving,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium,
                    color = fg,
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(16.dp).background(fg.copy(alpha = 0.12f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                ChatGlyph(0xe002, size = 12, color = fg)
            }
        }
    }
}

@Composable
fun ChatPermissionPill(
    preset: String,
    strings: L10n,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = DshThemeTokens.colors
    val shape = DshThemeTokens.style.pillShape(34f)
    val bg = colors.warningContainer.copy(alpha = 0.94f).compositeOver(MaterialTheme.colorScheme.surface)
    val border = colors.warning.copy(alpha = 0.35f)
    val fg = colors.onWarningContainer
    val name = permissionDisplayName(preset, strings)
    val sizing = if (compact) Modifier.size(34.dp) else Modifier.height(34.dp)
    val inset = if (compact) Modifier else Modifier.padding(horizontal = 10.dp)
    Box(
        modifier = Modifier
            .testTag("chat-permission-pill")
            .then(modifier)
            .then(sizing)
            .background(bg, shape)
            .border(0.5.dp, border, shape)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = strings.nearbyPermissionPill(name) }
            .then(inset),
        contentAlignment = Alignment.Center,
    ) {
        if (compact) {
            ChatGlyph(0xe061, size = 16, color = fg)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChatGlyph(0xe061, size = 16, color = fg)
                Spacer(Modifier.width(6.dp))
                Text(
                    name,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium,
                    color = fg,
                )
                Spacer(Modifier.width(4.dp))
                Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                    ChatGlyph(0xe006, size = 14, color = fg)
                }
            }
        }
    }
}

@Composable
fun ChatStripRiskChip(
    icon: Int,
    label: String,
    semanticsLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    closes: Boolean = false,
    closeLabel: String? = null,
    enabled: Boolean = true,
    wordsDurationMs: Long = 3000L,
) {
    val colors = DshThemeTokens.colors
    val shape = DshThemeTokens.style.pillShape(36f)
    val bg = colors.warningContainer.copy(alpha = 0.94f).compositeOver(MaterialTheme.colorScheme.surface)
    val border = colors.warning.copy(alpha = 0.35f)
    val fg = colors.onWarningContainer
    var showWords by remember(label, wordsDurationMs) { mutableStateOf(true) }
    LaunchedEffect(label, wordsDurationMs) {
        if (wordsDurationMs >= 0L) {
            delay(wordsDurationMs)
            showWords = false
        }
    }
    Box(
        modifier = modifier
            .height(36.dp)
            .background(bg, shape)
            .border(0.5.dp, border, shape)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = closeLabel, onClick = onClick)
            .clearAndSetSemantics { contentDescription = semanticsLabel }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChatGlyph(icon, size = 16, color = fg)
            Box(Modifier.animateContentSize()) {
                if (showWords) {
                    Text(
                        label,
                        modifier = Modifier.padding(start = 6.dp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium,
                        color = fg,
                    )
                }
            }
            if (closes) {
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier.size(16.dp).background(fg.copy(alpha = 0.12f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    ChatGlyph(0xe002, size = 12, color = fg)
                }
            }
        }
    }
}

@Composable
fun ChatStripAutoApproveChip(
    strings: L10n,
    onDisable: () -> Unit,
    modifier: Modifier = Modifier,
    wordsDurationMs: Long = 3000L,
) {
    ChatStripRiskChip(
        icon = 0xe050,
        label = strings.chatAutoApproving,
        semanticsLabel = strings.chatAutoApproveCommands,
        onClick = onDisable,
        modifier = Modifier.testTag("chat-revoke-approval").then(modifier),
        closes = true,
        closeLabel = strings.commonClose,
        wordsDurationMs = wordsDurationMs,
    )
}

@Composable
fun ChatStripPermissionChip(
    preset: String,
    strings: L10n,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    wordsDurationMs: Long = 3000L,
) {
    val name = permissionDisplayName(preset, strings)
    ChatStripRiskChip(
        icon = 0xe061,
        label = name,
        semanticsLabel = strings.nearbyPermissionPill(name),
        onClick = onClick,
        modifier = Modifier.testTag("chat-permission-pill").then(modifier),
        closes = false,
        enabled = enabled,
        wordsDurationMs = wordsDurationMs,
    )
}

@Composable
fun ChatGenerateCapsule(
    summary: String,
    video: Boolean,
    strings: L10n,
    enabled: Boolean = true,
    onOpen: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = DshThemeTokens.style.pillShape(34f)
    val fg = MaterialTheme.colorScheme.onSurface
    Row(
        modifier
            .widthIn(max = 248.dp)
            .height(34.dp)
            .dshGlassSurface(shape, DshThemeTokens.surfaces.pill)
            .alpha(if (enabled) 1f else 0.38f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f, fill = false)
                .fillMaxHeight()
                .testTag("generate-capsule")
                .clickable(enabled = enabled, role = Role.Button, onClick = onOpen)
                .clearAndSetSemantics { contentDescription = strings.mediaModeLabel(summary) }
                .padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChatGlyph(if (video) 0xe094 else 0xe01d, size = 16, color = fg)
            Spacer(Modifier.width(6.dp))
            Text(
                summary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = fg,
            )
        }
        Box(
            Modifier
                .fillMaxHeight()
                .testTag("generate-exit")
                .clickable(enabled = enabled, role = Role.Button, onClick = onExit)
                .clearAndSetSemantics { contentDescription = strings.mediaModeExit }
                .padding(start = 2.dp, end = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(16.dp).background(fg.copy(alpha = 0.10f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                ChatGlyph(0xe002, size = 12, color = fg)
            }
        }
    }
}

@Composable
fun ChatReadOnlyBar(text: String, modifier: Modifier = Modifier) {
    val shape = DshThemeTokens.style.pillShape(48f)
    val tertiary = DshThemeTokens.colors.textTertiary
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .dshGlassSurface(shape, DshThemeTokens.surfaces.chrome)
            .testTag("chat-read-only-bar")
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 18.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ChatGlyph(0xe073, size = 16, color = tertiary)
            Text(
                text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
                color = tertiary,
            )
        }
    }
}
