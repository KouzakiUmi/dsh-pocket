package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeAssistantStyle
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeUserBubbleStyle
import io.github.kouzakiumi.dsh_pocket.core.design.retintArgb

internal fun Modifier.messageRule(color: Color, width: Dp, end: Boolean = false) = drawBehind {
    val stroke = width.toPx()
    val x = if (end) size.width - stroke / 2 else stroke / 2
    drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = stroke)
}

/** Optional role label and 24dp avatar above a message when the active theme pack defines them. */
@Composable
internal fun ThemeRoleTag(
    user: Boolean,
    languageTag: String?,
    modifier: Modifier = Modifier,
) {
    val style = DshThemeTokens.style
    val pack = style.pack ?: return
    val label = style.localized(
        if (user) style.components.userLabel else style.components.assistantLabel,
        languageTag,
    )
    val avatarFile = style.assetFile(
        if (user) style.components.userAvatar else style.components.assistantAvatar,
    )
    if (label == null && avatarFile == null) return
    val avatar: (@Composable () -> Unit)? = avatarFile?.let { file ->
        {
            key(file, pack.assetRevision) {
                AsyncImage(
                    model = file,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp).clip(CircleShape),
                    contentScale = ContentScale.Crop,
                )
            }
        }
    }
    val text: (@Composable () -> Unit)? = label?.let { copy ->
        {
            Text(
                copy,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
                color = DshThemeTokens.colors.textTertiary,
            )
        }
    }
    Row(
        modifier
            .padding(bottom = 4.dp)
            .testTag(if (user) "chat-role-tag-user" else "chat-role-tag-assistant"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (user) {
            text?.invoke()
            avatar?.invoke()
        } else {
            avatar?.invoke()
            text?.invoke()
        }
    }
}

/** Same surface choices as the shipping Flutter message_surface.dart, without per-row blur. */
@Composable
internal fun UserBubbleSurface(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val colors = MaterialTheme.colorScheme
    val shape = style.bubbleShape()
    val base = surfaces.userBubble
    val ink = when (style.components.userBubbleStyle) {
        ThemeUserBubbleStyle.accent -> colors.onPrimaryContainer
        ThemeUserBubbleStyle.minimal -> colors.onSurface
        ThemeUserBubbleStyle.gradient -> colors.onPrimary
        else -> surfaces.onUserBubble
    }
    val bubble = if (style.pack == null) {
        val dark = colors.surface.luminance() < 0.5f
        val outlined = modifier.border(0.8.dp, colors.onSurface.copy(alpha = if (dark) 0.11f else 0.08f), shape)
        if (!surfaces.blurEnabled) outlined.background(base, shape) else {
            val tint = if (dark) base else Color.White.copy(alpha = 0.16f).compositeOver(base)
            val wallpaper = surfaces.hasWallpaper || LocalChatPreferences.current.wallpaper
            val top = if (wallpaper) 0.86f else if (dark) 0.58f else 0.56f
            val bottom = if (wallpaper) 0.82f else if (dark) 0.52f else 0.50f
            outlined.background(Brush.verticalGradient(listOf(tint.copy(alpha = top), base.copy(alpha = bottom))), shape)
        }
    } else when (style.components.userBubbleStyle) {
        ThemeUserBubbleStyle.soft -> modifier.background(base, shape)
        ThemeUserBubbleStyle.outlined -> modifier.background(base.copy(alpha = 0.72f), shape)
            .border(style.borderWidth.coerceIn(0.8.dp, 2.dp), style.userBubbleBorder ?: colors.outlineVariant, shape)
        ThemeUserBubbleStyle.accent -> modifier.background(colors.primaryContainer, shape)
        ThemeUserBubbleStyle.minimal -> modifier.messageRule(style.rule ?: colors.primary, 2.5.dp, end = true)
        ThemeUserBubbleStyle.gradient -> {
            val end = remember(colors.primary) { Color(retintArgb(colors.primary.toArgb(), 24.0, 1.0)) }
            modifier.background(Brush.linearGradient(listOf(colors.primary, end)), shape)
        }
    }
    CompositionLocalProvider(LocalContentColor provides ink) {
        Column(
            bubble.padding(horizontal = style.shapes.bubblePadH.dp, vertical = style.shapes.bubblePadV.dp),
            content = content,
        )
    }
}

@Composable
internal fun AssistantSurface(modifier: Modifier, content: @Composable () -> Unit) {
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val colors = MaterialTheme.colorScheme
    val rule = style.rule ?: colors.primary.copy(alpha = 0.65f)
    val shape = style.cardShape()
    val cardFill = surfaces.card.effectiveFill(surfaces.blurEnabled)
    val body = modifier.fillMaxWidth()
    val variant = style.components.assistantStyle
    val decoration = when (variant) {
        ThemeAssistantStyle.plain -> body
        ThemeAssistantStyle.leftRule -> body
            .background(if (surfaces.hasWallpaper) style.assistantBubble ?: colors.surface.copy(alpha = 0.36f) else Color.Transparent)
            .messageRule(rule, 2.5.dp).padding(start = 12.dp)
        ThemeAssistantStyle.quote -> body
            .clip(shape)
            .background(colors.primary.copy(alpha = 0.06f), shape)
            .messageRule(rule, 3.dp)
            .then(style.assistantBorder?.let { Modifier.border(style.borderWidth, it, shape) } ?: Modifier)
            .padding(start = 15.dp, top = 10.dp, end = 12.dp, bottom = 10.dp)
        ThemeAssistantStyle.card -> body
            .background(style.assistantBubble ?: cardFill, shape)
            .border(style.borderWidth, style.assistantBorder ?: colors.outlineVariant, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp)
        ThemeAssistantStyle.glass -> body
            .background(style.assistantBubble ?: cardFill, shape)
            .border(style.borderWidth, style.assistantBorder ?: surfaces.card.hairline, shape)
            .padding(horizontal = 14.dp, vertical = 11.dp)
    }
    val framed = variant in setOf(ThemeAssistantStyle.card, ThemeAssistantStyle.glass, ThemeAssistantStyle.quote)
    val ink = if (framed) style.onAssistantBubble else null
    if (ink != null) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            Box(decoration) { content() }
        }
    } else {
        Box(decoration) { content() }
    }
}
