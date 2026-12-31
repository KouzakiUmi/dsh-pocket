package io.github.kouzakiumi.dsh_pocket.core.design

import android.content.res.AssetManager
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/** Defaults shared by the code renderer and the theme editor's inherited swatches. */
@Immutable
class MistSyntaxPalette private constructor(dark: Boolean) {
    val keyword = Color(if (dark) 0xFFC4ACF2L else 0xFF6A499BL)
    val string = Color(if (dark) 0xFF97D2A2L else 0xFF336F43L)
    val number = Color(if (dark) 0xFFF2BB8AL else 0xFF90561AL)
    val comment = Color(if (dark) 0xFF868C97L else 0xFF636975L)
    val function = Color(if (dark) 0xFF95BDF8L else 0xFF2C5CA3L)
    val type = Color(if (dark) 0xFF85CFD8L else 0xFF006E77L)
    val attribute = Color(if (dark) 0xFFECA4A9L else 0xFF97464FL)
    val meta = Color(if (dark) 0xFFBFAF95L else 0xFF726042L)

    companion object {
        private val light = MistSyntaxPalette(false)
        private val night = MistSyntaxPalette(true)
        fun forBrightness(dark: Boolean) = if (dark) night else light
    }
}

/** Optional syntax-highlighting colours supplied by a [ThemePack]. */
@Immutable
data class ThemeSyntaxColors(
    val keyword: Color? = null,
    val string: Color? = null,
    val number: Color? = null,
    val comment: Color? = null,
    val function: Color? = null,
    val type: Color? = null,
) {
    val isEmpty: Boolean
        get() = keyword == null && string == null && number == null &&
            comment == null && function == null && type == null
}

/** Projected theme-pack styling tokens available via [DshThemeTokens.style]. */
@Immutable
data class DshThemeStyle(
    val pack: ThemePack? = null,
    val fontConfig: FontConfig = FontConfig(),
    val loadedFonts: Map<String, String> = emptyMap(),
    val fontFamilies: Map<String, FontFamily> = emptyMap(),
    val assistantBubble: Color? = null,
    val onAssistantBubble: Color? = null,
    val link: Color? = null,
    val heading: Color? = null,
    val rule: Color? = null,
    val userBubbleBorder: Color? = null,
    val assistantBorder: Color? = null,
    val chromeFill: Color? = null,
    val composerFill: Color? = null,
    val composerBorder: Color? = null,
    val sendButton: Color? = null,
    val onSendButton: Color? = null,
    val inlineCodeBg: Color? = null,
    val inlineCodeFg: Color? = null,
    val syntax: ThemeSyntaxColors? = null,
    private val assets: AssetManager? = null,
) {
    val packId: String? get() = pack?.id
    val surfaces: ThemeSurfaceSpec get() = pack?.surfaces ?: ThemeSurfaceSpec()
    val typography: ThemeTypographySpec get() = pack?.typography ?: ThemeTypographySpec()
    val shapes: ThemeShapeSpec get() = pack?.shapes ?: ThemeShapeSpec()
    val components: ThemeComponentSpec get() = pack?.components ?: ThemeComponentSpec()
    val emptyState: ThemeEmptyStateSpec get() = pack?.emptyState ?: ThemeEmptyStateSpec()

    val cornerScale: Float get() = shapes.cornerScale.toFloat()
    val borderWidth: Dp get() = shapes.borderWidth.toFloat().dp

    fun scaleRadius(baseDp: Float): Float = (baseDp * cornerScale).coerceIn(0f, 44f)

    val bubbleRadius: Float get() = shapes.bubbleRadius?.toFloat() ?: scaleRadius(20f)
    val cardRadius: Float get() = shapes.cardRadius?.toFloat() ?: scaleRadius(14f)
    val groupRadius: Float get() = shapes.cardRadius?.toFloat() ?: if (pack == null) 20f else scaleRadius(20f)
    val codeRadius: Float get() = shapes.codeRadius?.toFloat() ?: scaleRadius(14f)
    val composerRadius: Float get() = shapes.composerRadius?.toFloat() ?: scaleRadius(28f)

    fun cardShape(): CornerBasedShape = DshShapeTokens.cornerShape(cardRadius, style = shapes.cornerStyle)
    fun groupShape(): CornerBasedShape = DshShapeTokens.cornerShape(groupRadius, style = shapes.cornerStyle)

    fun pillShape(heightDp: Float): CornerBasedShape = if (pack == null) CircleShape else {
        DshShapeTokens.cornerShape(scaleRadius(heightDp / 2f).coerceIn(0f, 44f), style = shapes.cornerStyle)
    }

    /** Chat header capsule material; null keeps the active theme's chrome glass. */
    fun headerGlass(colors: ColorScheme): GlassStyle? = when (components.headerStyle) {
        ThemeHeaderStyle.glass -> null
        ThemeHeaderStyle.ghost -> GlassStyle(
            fill = Color.Transparent,
            fallbackFill = Color.Transparent,
            hairline = Color.Transparent,
            rim = Color.Transparent,
        )
        ThemeHeaderStyle.outlined -> GlassStyle(
            fill = Color.Transparent,
            fallbackFill = Color.Transparent,
            hairline = colors.outlineVariant,
            rim = Color.Transparent,
            hairlineWidthDp = 1f,
        )
        ThemeHeaderStyle.minimal -> GlassStyle(
            fill = colors.surfaceContainerLow.copy(alpha = 0.72f),
            fallbackFill = colors.surfaceContainerLow,
            hairline = Color.Transparent,
            rim = Color.Transparent,
        )
    }

    /** Keep the header outline/ghost shape, with the same wallpaper tint as other controls. */
    fun headerGlass(colors: ColorScheme, surfaces: DshSurfaces): GlassStyle? {
        val base = headerGlass(colors) ?: return null
        if (!surfaces.hasWallpaper) {
            if (components.headerStyle != ThemeHeaderStyle.outlined) return base
            val tint = chromeFill ?: Color.Transparent
            return base.copy(
                fill = tint, fallbackFill = tint,
                blurSigmaDp = surfaces.chrome.blurSigmaDp,
                hairlineWidthDp = this.surfaces.hairlineWidth?.toFloat() ?: base.hairlineWidthDp,
            )
        }
        return when (components.headerStyle) {
            ThemeHeaderStyle.outlined -> surfaces.chrome.copy(
                hairlineWidthDp = this.surfaces.hairlineWidth?.toFloat() ?: 1f,
                rim = Color.Transparent, shadows = emptyList(),
            )
            ThemeHeaderStyle.ghost -> if (surfaces.wallpaperMoving && surfaces.wallpaperGuarded)
                base.copy(fill = surfaces.chrome.fill, fallbackFill = surfaces.chrome.fallbackFill) else base
            ThemeHeaderStyle.minimal -> surfaces.chrome.copy(
                hairline = Color.Transparent, rim = Color.Transparent, shadows = emptyList(), blurSigmaDp = 0f,
            )
            else -> base
        }
    }

    /** Composer material shared by chat and room inputs, respecting pack fill/border overrides. */
    fun composerGlass(colors: ColorScheme, surfaces: DshSurfaces): GlassStyle {
        val base = when (components.composerStyle) {
            ThemeComposerStyle.floatingGlass -> surfaces.chrome
            ThemeComposerStyle.solidPaper -> GlassStyle(
                fill = colors.surfaceContainerLowest,
                fallbackFill = colors.surfaceContainerLowest,
                hairline = colors.outlineVariant,
                rim = Color.Transparent,
                hairlineWidthDp = borderWidth.value.coerceIn(0.5f, 2.5f),
            )
            ThemeComposerStyle.outlined -> GlassStyle(
                fill = colors.surface.copy(alpha = 0.92f),
                fallbackFill = colors.surface,
                hairline = colors.outline,
                rim = Color.Transparent,
                hairlineWidthDp = borderWidth.value.coerceIn(1f, 2.5f),
            )
        }
        val floating = components.composerStyle == ThemeComposerStyle.floatingGlass
        val custom = composerFill ?: base.fill.takeUnless { floating }
        val fill = when {
            custom == null -> base.fill
            !surfaces.hasWallpaper -> custom
            else -> wallpaperControlTint(custom, this.surfaces.preset, surfaces.wallpaperGuarded,
                surfaces.wallpaperMoving, explicit = composerFill != null)
        }
        return base.copy(
            fill = fill,
            fallbackFill = if (custom != null) fill else base.fallbackFill,
            hairline = composerBorder ?: if (surfaces.hasWallpaper) surfaces.chrome.hairline else base.hairline,
            hairlineWidthDp = this.surfaces.hairlineWidth?.toFloat() ?: base.hairlineWidthDp,
            blurSigmaDp = this.surfaces.chromeBlur?.toFloat() ?: base.blurSigmaDp,
        )
    }

    /** Resolves the chat header title font from the active pack and user font preference. */
    fun headerTitleTextStyle(base: TextStyle): TextStyle {
        val role = FontResolver.resolveHeaderTitle(fontConfig, pack, loadedFonts)
        val family = DshBundledFontLoader.resolveComposeFamily(
            descriptor = role.descriptor,
            families = fontFamilies,
            assets = assets,
            packFolderPath = pack?.folderPath,
        )
        return base.copy(
            fontFamily = family,
            fontFeatureSettings = if (role.disableLigatures) FontResolver.MONO_DISABLE_LIGATURES else base.fontFeatureSettings,
        )
    }

    /** Resolves a validated theme-pack image file inside [ThemePack.folderPath], or null. */
    fun assetFile(name: String?): File? {
        val folder = pack?.folderPath ?: return null
        if (name == null || !isSafeThemeAssetName(name, THEME_IMAGE_EXTENSIONS)) return null
        return runCatching {
            val root = File(folder).canonicalFile
            val target = File(root, name).canonicalFile
            target.takeIf { it.parentFile == root && it.isFile }
        }.getOrNull()
    }

    /** Resolves localized copy carried by the active theme pack, ignoring blank values. */
    fun localized(text: ThemeLocalizedText?, languageCode: String?): String? =
        text?.resolve(languageCode)?.takeIf { it.isNotBlank() }

    fun bubbleShape(): CornerBasedShape = when (shapes.bubbleCorners) {
        ThemeBubbleCorners.uniform -> DshShapeTokens.cornerShape(bubbleRadius, style = shapes.cornerStyle)
        ThemeBubbleCorners.tail -> DshShapeTokens.cornerShape(
            topStart = bubbleRadius,
            topEnd = bubbleRadius,
            bottomEnd = 4f,
            bottomStart = bubbleRadius,
            style = shapes.cornerStyle,
        )
        ThemeBubbleCorners.leaf -> DshShapeTokens.cornerShape(
            topStart = bubbleRadius,
            topEnd = 6f,
            bottomEnd = bubbleRadius,
            bottomStart = 6f,
            style = shapes.cornerStyle,
        )
    }

    /** Resolves a reading text style applying font priority and pack reading metrics. */
    fun readingTextStyle(base: TextStyle): TextStyle {
        val role = FontResolver.resolveReading(fontConfig, pack, loadedFonts)
        val family = DshBundledFontLoader.resolveComposeFamily(
            descriptor = role.descriptor,
            families = fontFamilies,
            assets = assets,
            packFolderPath = pack?.folderPath,
        )
        val baseSp = if (base.fontSize.value.isFinite() && base.fontSize.value > 0f) base.fontSize.value else 16f
        val sizeSp = baseSp * role.sizeMultiplier.toFloat()
        return base.copy(
            fontFamily = family,
            fontSize = sizeSp.sp,
            lineHeight = role.lineHeight?.let { (sizeSp * it.toFloat()).sp } ?: base.lineHeight,
            letterSpacing = role.letterSpacingSp?.toFloat()?.sp ?: base.letterSpacing,
        )
    }

    /** Resolves a heading text style applying font priority and pack heading traits. */
    fun headingTextStyle(base: TextStyle): TextStyle {
        val role = FontResolver.resolveHeading(fontConfig, pack, loadedFonts)
        val family = DshBundledFontLoader.resolveComposeFamily(
            descriptor = role.descriptor,
            families = fontFamilies,
            assets = assets,
            packFolderPath = pack?.folderPath,
        )
        val baseSp = if (base.fontSize.value.isFinite() && base.fontSize.value > 0f) base.fontSize.value else 28f
        val scale = role.sizeMultiplier.toFloat()
        return base.copy(
            fontFamily = family,
            fontSize = (baseSp * scale).sp,
            lineHeight = if (base.lineHeight.isSp) base.lineHeight * scale else base.lineHeight,
            fontWeight = role.fontWeight?.let { FontWeight(it) } ?: base.fontWeight,
            letterSpacing = role.letterSpacingSp?.toFloat()?.sp ?: base.letterSpacing,
        )
    }

    /** Resolves a code text style with ligatures disabled and pack code scaling applied. */
    fun codeTextStyle(base: TextStyle, applyScale: Boolean = true): TextStyle {
        val role = FontResolver.resolveCode(fontConfig, pack, loadedFonts, applyScale = applyScale)
        val family = DshBundledFontLoader.resolveComposeFamily(
            descriptor = role.descriptor,
            families = fontFamilies,
            assets = assets,
            packFolderPath = pack?.folderPath,
        )
        val baseSp = if (base.fontSize.value.isFinite() && base.fontSize.value > 0f) base.fontSize.value else 13f
        val scale = role.sizeMultiplier.toFloat()
        return base.copy(
            fontFamily = family,
            fontSize = (baseSp * scale).sp,
            lineHeight = if (base.lineHeight.isSp) base.lineHeight * scale else base.lineHeight,
            fontFeatureSettings = FontResolver.MONO_DISABLE_LIGATURES,
        )
    }

    companion object {
        fun build(
            pack: ThemePack?,
            darkTheme: Boolean,
            fontConfig: FontConfig = FontConfig(),
            loadedFonts: Map<String, String> = emptyMap(),
            fontFamilies: Map<String, FontFamily> = emptyMap(),
        ): DshThemeStyle {
            if (pack == null) {
                return DshThemeStyle(
                    fontConfig = fontConfig,
                    loadedFonts = loadedFonts,
                    fontFamilies = fontFamilies,
                )
            }
            val o = if (darkTheme) pack.palette.dark else pack.palette.light
            val syntax = ThemeSyntaxColors(
                keyword = o.syntaxKeyword?.let { Color(it) },
                string = o.syntaxString?.let { Color(it) },
                number = o.syntaxNumber?.let { Color(it) },
                comment = o.syntaxComment?.let { Color(it) },
                function = o.syntaxFunction?.let { Color(it) },
                type = o.syntaxType?.let { Color(it) },
            ).takeUnless { it.isEmpty }
            return DshThemeStyle(
                pack = pack,
                fontConfig = fontConfig,
                loadedFonts = loadedFonts,
                fontFamilies = fontFamilies,
                assistantBubble = o.assistantBubble?.let { Color(it) },
                onAssistantBubble = o.onAssistantBubble?.let { Color(it) },
                link = o.link?.let { Color(it) },
                heading = o.heading?.let { Color(it) },
                rule = o.rule?.let { Color(it) },
                userBubbleBorder = o.userBubbleBorder?.let { Color(it) },
                assistantBorder = o.assistantBorder?.let { Color(it) },
                chromeFill = o.chromeFill?.let { Color(it) },
                composerFill = o.composerFill?.let { Color(it) },
                composerBorder = o.composerBorder?.let { Color(it) },
                sendButton = o.sendButton?.let { Color(it) },
                onSendButton = o.onSendButton?.let { Color(it) },
                inlineCodeBg = o.inlineCodeBg?.let { Color(it) },
                inlineCodeFg = o.inlineCodeFg?.let { Color(it) },
                syntax = syntax,
            )
        }
    }
}

val LocalDshColors = staticCompositionLocalOf { DshColors.LIGHT }
val LocalDshSurfaces = staticCompositionLocalOf { DshSurfaces.light() }
val LocalDshThemeStyle = staticCompositionLocalOf { DshThemeStyle() }
val LocalDshDarkTheme = staticCompositionLocalOf { false }
val LocalDshBackdropOverlay = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }

/** Convenience accessor for DSH design tokens inside any composable under [DshTheme]. */
object DshThemeTokens {
    val colors: DshColors
        @Composable @ReadOnlyComposable get() = LocalDshColors.current

    val surfaces: DshSurfaces
        @Composable @ReadOnlyComposable get() = LocalDshSurfaces.current

    val style: DshThemeStyle
        @Composable @ReadOnlyComposable get() = LocalDshThemeStyle.current

    val isDark: Boolean
        @Composable @ReadOnlyComposable get() = LocalDshDarkTheme.current
}

/**
 * Full Material 3 theme host supporting [ThemePack], [DshAccent], blur toggling, and
 * user [FontConfig] with `followTheme` priority.
 *
 * Simple usage: `DshTheme(darkTheme = isSystemInDarkTheme()) { ... }`.
 */
@Composable
fun DshTheme(
    darkTheme: Boolean,
    accent: DshAccent = DshAccent.MIST,
    themePack: ThemePack? = null,
    blurEnabled: Boolean = true,
    fontConfig: FontConfig = FontConfig(),
    loadedFonts: Map<String, String> = emptyMap(),
    fontFamilies: Map<String, FontFamily> = emptyMap(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val resolvedAccent = remember(themePack, accent) {
        if (themePack != null) DshAccent.fromThemePack(themePack) else accent
    }
    val colorScheme = remember(darkTheme, resolvedAccent, themePack) {
        val base = if (darkTheme) DshPalette.darkScheme(resolvedAccent) else DshPalette.lightScheme(resolvedAccent)
        applyThemePackScheme(base, themePack, darkTheme)
    }
    val dshColors = remember(darkTheme, resolvedAccent, themePack) {
        val base = DshColors.forAccent(darkTheme, resolvedAccent)
        applyThemePackColors(base, themePack, darkTheme)
    }
    val dshSurfaces = remember(darkTheme, resolvedAccent, themePack, blurEnabled) {
        val base = if (darkTheme) {
            DshSurfaces.dark(resolvedAccent, blurEnabled = blurEnabled)
        } else {
            DshSurfaces.light(resolvedAccent, blurEnabled = blurEnabled)
        }
        applyThemePackSurfaces(base, themePack, darkTheme, blurEnabled = blurEnabled)
    }
    val themeStyle = remember(themePack, darkTheme, fontConfig, loadedFonts, fontFamilies, context) {
        DshThemeStyle.build(
            pack = themePack,
            darkTheme = darkTheme,
            fontConfig = fontConfig,
            loadedFonts = loadedFonts,
            fontFamilies = fontFamilies,
        ).copy(assets = context.assets)
    }
    val typography = remember(fontConfig, themePack, loadedFonts, fontFamilies, context) {
        buildDshTypography(
            fontConfig = fontConfig,
            pack = themePack,
            loadedFonts = loadedFonts,
            fontFamilies = fontFamilies,
            assets = context.assets,
        )
    }
    val shapes = remember(themePack) { DshShapeTokens.materialShapes(themePack) }

    CompositionLocalProvider(
        LocalDshDarkTheme provides darkTheme,
        LocalDshColors provides dshColors,
        LocalDshSurfaces provides dshSurfaces,
        LocalDshThemeStyle provides themeStyle,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides colorScheme.onSurface,
        ) {
            MaterialTheme(
                colorScheme = colorScheme,
                typography = typography,
                shapes = shapes,
                content = content,
            )
        }
    }
}
