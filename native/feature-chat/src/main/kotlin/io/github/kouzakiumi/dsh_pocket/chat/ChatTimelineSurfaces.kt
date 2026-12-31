package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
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
fun ThemeRoleTag(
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
fun UserBubbleSurface(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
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
        if (!surfaces.blurEnabled && !surfaces.hasWallpaper) outlined.background(base, shape) else {
            val tint = if (dark) base else Color.White.copy(alpha = 0.16f).compositeOver(base)
            val wallpaper = surfaces.hasWallpaper || LocalChatPreferences.current.wallpaper
            val top = if (wallpaper) 0.70f else if (dark) 0.58f else 0.56f
            val bottom = if (wallpaper) 0.62f else if (dark) 0.52f else 0.50f
            outlined.background(Brush.verticalGradient(listOf(tint.copy(alpha = top), base.copy(alpha = bottom))), shape)
        }
    } else when (style.components.userBubbleStyle) {
        ThemeUserBubbleStyle.soft -> modifier.background(
            if (surfaces.hasWallpaper) base.copy(alpha = base.alpha * .72f) else base, shape)
        ThemeUserBubbleStyle.outlined -> modifier.background(
            base.copy(alpha = base.alpha * if (surfaces.wallpaperGuarded && !surfaces.wallpaperMoving) .50f else .72f), shape)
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
fun AssistantSurface(modifier: Modifier, content: @Composable () -> Unit) {
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val colors = MaterialTheme.colorScheme
    val rule = style.rule ?: colors.primary.copy(alpha = 0.65f)
    val shape = style.cardShape()
    val cardFill = surfaces.card.effectiveFill(surfaces.blurEnabled)
    val bubble = style.assistantBubble?.let { tint ->
        val alpha = style.surfaces.cardOpacity?.toFloat()
            ?: if (surfaces.hasWallpaper) tint.alpha * 0.48f else tint.alpha
        tint.copy(alpha = alpha)
    }
    val body = modifier.fillMaxWidth()
    val variant = style.components.assistantStyle
    val decoration = when (variant) {
        ThemeAssistantStyle.plain -> body
        ThemeAssistantStyle.leftRule -> body
            .background(if (surfaces.hasWallpaper) bubble ?: colors.surface.copy(
                alpha = style.surfaces.cardOpacity?.toFloat() ?: 0.26f,
            ) else Color.Transparent)
            .messageRule(rule, 2.5.dp).padding(start = 12.dp)
        ThemeAssistantStyle.quote -> body
            .clip(shape)
            .background(colors.primary.copy(alpha = 0.06f), shape)
            .messageRule(rule, 3.dp)
            .then(style.assistantBorder?.let { Modifier.border(style.borderWidth, it, shape) } ?: Modifier)
            .padding(start = 15.dp, top = 10.dp, end = 12.dp, bottom = 10.dp)
        ThemeAssistantStyle.card -> body
            .background(bubble ?: cardFill, shape)
            .border(style.borderWidth, style.assistantBorder ?: colors.outlineVariant, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp)
        ThemeAssistantStyle.glass -> body
            .background(bubble ?: cardFill, shape)
            .border(style.borderWidth, style.assistantBorder ?: surfaces.card.hairline, shape)
            .padding(horizontal = 14.dp, vertical = 11.dp)
    }
    // Long plain slices and Markdown blocks share the same reply ink, including unframed replies.
    CompositionLocalProvider(LocalContentColor provides (style.onAssistantBubble ?: colors.onSurface)) {
        Box(decoration) { content() }
    }
}

/** Inline queue prompt published by the integrator (ChatQueue) for transcript bubbles. */
public data class ChatPendingPrompt(
    val key: String,
    val promptId: String,
    val text: String,
    val attachments: List<String> = emptyList(),
    val label: String,
    val failed: Boolean = false,
    val canSendNow: Boolean = false,
    val sendNowLabel: String = "",
    val canSteer: Boolean = false,
    val steerLabel: String = "",
    val canWithdraw: Boolean = false,
    val withdrawLabel: String = "",
    val canEditFailed: Boolean = false,
    val editFailedLabel: String = "",
    val actionsEnabled: Boolean = true,
)

public class ChatPendingPromptHandlers(
    val onSendNow: (String) -> Unit,
    val onSteer: (String) -> Unit,
    val onWithdraw: (String) -> Unit,
    val onEditFailed: (String) -> Unit,
)

/**
 * Per-conversation presentation bridge from composer/header slots into the chat overlay.
 * Each field has exactly one writer (ChatQueue owns pendingPrompts/pendingHandlers,
 * SessionHeaderAgents owns composerBanners) and clears only its own field on dispose.
 */
public class ChatInlineBridge {
    public var pendingPrompts: List<ChatPendingPrompt> by mutableStateOf(emptyList())
    public var pendingHandlers: ChatPendingPromptHandlers? by mutableStateOf(null)
    public var composerBanners: (@Composable () -> Unit)? by mutableStateOf(null)
}

public val LocalChatInlineBridge = compositionLocalOf<ChatInlineBridge?> { null }

/** Optimistic / queued user bubble with Flutter UserBubble._PendingMeta status and actions below. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PendingPromptBubble(
    prompt: ChatPendingPrompt,
    handlers: ChatPendingPromptHandlers?,
    labels: ChatTimelineLabels,
    modifier: Modifier = Modifier,
) {
    val style = DshThemeTokens.style
    val muted = DshThemeTokens.colors.textTertiary
    val visible = remember(prompt.text) { withoutAppNotes(prompt.text) }
    val body = remember(visible) { chatBubbleText(visible) }
    Column(
        modifier = modifier
            .widthIn(max = DshSpace.readingWidth)
            .fillMaxWidth()
            .testTag("chat-pending-bubble"),
        horizontalAlignment = Alignment.End,
    ) {
        ThemeRoleTag(user = true, languageTag = labels.visualStrings?.locale?.tag)
        Column(
            Modifier.fillMaxWidth(style.shapes.bubbleMaxWidth.toFloat()),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (prompt.attachments.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().alpha(0.72f),
                    horizontalAlignment = Alignment.End,
                ) {
                    for (name in prompt.attachments) {
                        Text(
                            name,
                            style = MaterialTheme.typography.labelMedium,
                            color = LocalContentColor.current.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (visible.isNotBlank() || prompt.attachments.isEmpty()) {
                UserBubbleSurface(Modifier.alpha(0.72f).testTag("chat-pending-bubble-body")) {
                    if (body.quote != null) {
                        Text(
                            chatQuotePreview(body.quote),
                            style = MaterialTheme.typography.bodyMedium,
                            color = LocalContentColor.current.copy(alpha = 0.85f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (body.body.isNotEmpty()) {
                        Text(
                            chatMentionDisplay(chatMaskedText(body.body)),
                            style = style.readingTextStyle(MaterialTheme.typography.bodyLarge),
                        )
                    }
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                prompt.label,
                style = MaterialTheme.typography.labelSmall,
                color = if (prompt.failed) MaterialTheme.colorScheme.error else muted,
                modifier = Modifier.padding(top = if (prompt.canSendNow || prompt.canSteer || prompt.canWithdraw || prompt.canEditFailed) 0.dp else 4.dp),
            )
            val actionPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            val actionStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
            if (prompt.canEditFailed) {
                TextButton(
                    onClick = { handlers?.onEditFailed?.invoke(prompt.promptId) },
                    enabled = prompt.actionsEnabled && handlers != null,
                    contentPadding = actionPadding,
                    modifier = Modifier.heightIn(min = 32.dp).testTag("chat-pending-edit-failed"),
                ) { Text(prompt.editFailedLabel, style = actionStyle) }
            }
            if (prompt.canSendNow) {
                TextButton(
                    onClick = { handlers?.onSendNow?.invoke(prompt.promptId) },
                    enabled = prompt.actionsEnabled && handlers != null,
                    contentPadding = actionPadding,
                    modifier = Modifier.heightIn(min = 32.dp).testTag("chat-pending-send-now"),
                ) { Text(prompt.sendNowLabel, style = actionStyle) }
            }
            if (prompt.canSteer) {
                TextButton(
                    onClick = { handlers?.onSteer?.invoke(prompt.promptId) },
                    enabled = prompt.actionsEnabled && handlers != null,
                    contentPadding = actionPadding,
                    modifier = Modifier.heightIn(min = 32.dp).testTag("chat-pending-steer"),
                ) { Text(prompt.steerLabel, style = actionStyle) }
            }
            if (prompt.canWithdraw) {
                TextButton(
                    onClick = { handlers?.onWithdraw?.invoke(prompt.promptId) },
                    enabled = prompt.actionsEnabled && handlers != null,
                    contentPadding = actionPadding,
                    modifier = Modifier.heightIn(min = 32.dp).testTag("chat-pending-withdraw"),
                ) { Text(prompt.withdrawLabel, style = actionStyle) }
            }
        }
    }
}
