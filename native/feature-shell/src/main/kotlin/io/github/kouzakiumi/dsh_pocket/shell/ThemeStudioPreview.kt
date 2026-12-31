package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import io.github.kouzakiumi.dsh_pocket.chat.ChatAppearancePreview
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatPreferences
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClose
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import io.github.kouzakiumi.dsh_pocket.settings.ThemeWindowBars
import io.github.kouzakiumi.dsh_pocket.settings.WallpaperBackdropState
import java.io.File

/** Same frame, media priority and text settings as a saved theme. Only the conversation is synthetic. */
@Composable
internal fun StudioPreview(
    draft: ThemeStudioDraft, folder: File, newChat: Boolean, dark: Boolean, blur: Boolean,
    lightweight: Boolean, wallpaper: WallpaperBackdropState?, expanded: Boolean, typed: Boolean,
    onExpand: (Boolean) -> Unit, modifier: Modifier = Modifier,
) {
    val s = draft.s
    val pack = draft.pack
    val preview = remember(pack, folder) { pack.copy(id = "draft-preview", folderPath = folder.path) }
    val lines = remember(s) {
        listOf(
            AssistantChatItem("a1", s.studio(
                "## 已调整配色\n\n- 在 `theme.json` 查看[颜色](https://example.com)。",
                "## Updated palette\n\n- View [colors](https://example.com) in `theme.json`.",
            ) + "\n\n~~~kotlin\nval size = 16\n~~~", "", 1),
            UserChatItem(2, 0, s.studio("再看一下深色", "Let's try dark mode"), emptyList(), emptyList()),
        )
    }
    val font = DshThemeTokens.style.fontConfig
    val frame = remember(preview.shapes) { DshShapeTokens.materialShapes(preview).medium }
    val label = s.studio("主题预览", "Theme preview")
    val action = if (expanded) s.commonClose else s.studio("放大预览", "Expand preview")
    val panel: @Composable (Modifier) -> Unit = { insets ->
        DshTheme(darkTheme = dark, themePack = preview, blurEnabled = blur, fontConfig = font) {
            if (expanded) (LocalView.current.parent as? DialogWindowProvider)?.window?.let { ThemeWindowBars(it) }
            // Use the still frame or video poster. Opening a draft must never start a second player.
            ChatPageBackdrop(reducedMotion = !LocalChatPreferences.current.animations, lightweight = lightweight,
                wallpaper = wallpaper, previewOnly = true) { artwork ->
                CompositionLocalProvider(LocalChatPreferences provides
                    LocalChatPreferences.current.copy(wallpaper = artwork, animations = false)) {
                    ChatAppearancePreview(
                        strings = s, modifier = insets,
                        title = label,
                        subtitle = s.studio("本机 · workspace", "Local · workspace"),
                        items = lines, newChat = newChat, showFileChanges = true,
                        composerText = if (typed) s.studio("你好", "Hello") else "",
                    )
                }
            }
        }
    }
    val target = Modifier.testTag(if (expanded) "theme-studio-preview-full" else "theme-studio-preview")
        .clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            onClick(action) { onExpand(!expanded); true }
        }
    val hit = Modifier.fillMaxSize().clickable(interactionSource = null, indication = null, onClickLabel = action) { onExpand(!expanded) }
    if (expanded) {
        Dialog(onDismissRequest = { onExpand(false) },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Box(Modifier.fillMaxSize().then(target)) {
                panel(Modifier)
                Box(hit)
            }
        }
    } else BoxWithConstraints(modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
        // Keep the rendered viewport stable during IME animation. Resizing the actual
        // wallpaper every frame would restart decoding and contrast sampling.
        val window = LocalWindowInfo.current.containerSize
        val density = LocalDensity.current
        val width = with(density) { window.width.toDp() }.coerceAtLeast(1.dp)
        val height = with(density) { window.height.toDp() }.coerceAtLeast(1.dp)
        val resolution = minOf(maxWidth / width, 324.dp / height, 1f)
        val scale = minOf(maxHeight / height, resolution)
        // Reserve the same top/bottom bars as the full page at the scaled density.
        // Only the foreground moves inwards. The picture still covers the entire viewport.
        val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
        val foreground = Modifier.padding(top = bars.calculateTopPadding(), bottom = bars.calculateBottomPadding())
        if (scale > 0f) Box(Modifier.size(width * scale, height * scale).clip(frame).then(target)) {
            Box(Modifier.requiredSize(width * resolution, height * resolution).graphicsLayer {
                scaleX = scale / resolution
                scaleY = scale / resolution
            }.consumeWindowInsets(WindowInsets.safeDrawing.union(WindowInsets.ime))) {
                CompositionLocalProvider(LocalDensity provides Density(density.density * resolution, density.fontScale)) {
                    panel(foreground)
                }
            }
            Box(hit)
        }
    }
}
