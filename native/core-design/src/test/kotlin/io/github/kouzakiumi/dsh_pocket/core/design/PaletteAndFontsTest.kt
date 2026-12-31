package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PaletteAndFontsTest {

    private fun fontTestPack(
        ui: String = "serif",
        reading: String = "serif",
        heading: String = "serif",
        code: String = "code.ttf",
    ): ThemePack = ThemePack(
        id = "user-fontpack",
        name = "Font Pack",
        folderPath = "/private/themes/user-fontpack",
        assetRevision = 3,
        typography = ThemeTypographySpec(
            uiFont = ui,
            readingFont = reading,
            headingFont = heading,
            codeFont = code,
            readingScale = 1.1,
            readingLineHeight = 1.8,
            readingLetterSpacing = 0.6,
            headingScale = 1.25,
            headingLetterSpacing = 1.5,
            headingWeight = 800,
            codeScale = 1.2,
        ),
        components = ThemeComponentSpec(
            headerTitleFont = ThemeHeaderTitleFont.heading,
            useReadingFontForReply = true,
        ),
    )

    @Test
    fun codeAndHeadingScaleAdjustAbsoluteLineHeightsOnceAndKeepRelativeMetrics() {
        val style = DshThemeStyle.build(fontTestPack(), false, FontConfig(monoFont = MonoFontChoice.system))
        val base = TextStyle(fontSize = 16.sp, lineHeight = 24.sp)
        val heading = style.headingTextStyle(base)
        assertEquals(20.sp, heading.fontSize)
        assertEquals(30.sp, heading.lineHeight)
        val code = style.codeTextStyle(base)
        assertEquals(FontFamily.Monospace, code.fontFamily)
        assertEquals(19.2f, code.fontSize.value, 0.001f)
        assertEquals(28.8f, code.lineHeight.value, 0.001f)
        assertEquals(FontResolver.MONO_DISABLE_LIGATURES, code.fontFeatureSettings)
        assertEquals(base.lineHeight, style.codeTextStyle(base, applyScale = false).lineHeight)
        assertEquals(1.5.em, style.headingTextStyle(base.copy(lineHeight = 1.5.em)).lineHeight)
        assertEquals(TextUnit.Unspecified, style.codeTextStyle(TextStyle.Default).lineHeight)
    }

    @Test
    fun drawerAndDetailTabsUseReadablePairsAcrossThemeAndWallpaperChanges() {
        for (pack in ThemePack.BUILT_INS + listOf(null)) {
            val accent = pack?.let { DshAccent.fromThemePack(it) } ?: DshAccent.MIST
            for (dark in listOf(false, true)) {
                val base = if (dark) DshPalette.darkScheme(accent) else DshPalette.lightScheme(accent)
                val scheme = applyThemePackScheme(base, pack, dark)
                val skin = if (dark) DshSurfaces.dark(accent) else DshSurfaces.light(accent)
                val surfaces = applyThemePackSurfaces(skin, pack, dark, blurEnabled = true)
                val mode = "${pack?.id ?: "mist"} dark=$dark"
                assertTrue(mode, contrastRatio(scheme.onPrimaryContainer, scheme.primaryContainer) >= 4.5)
                for (s in listOf(surfaces, surfaces.forWallpaper(dark))) {
                    val sheet = s.sheet.fallbackFill
                    assertEquals(mode, 1f, sheet.alpha, 0f)
                    for (fill in listOf(sheet, s.pill.fallbackFill.compositeOver(sheet), s.card.fallbackFill.compositeOver(sheet))) {
                        assertTrue("$mode body", contrastRatio(scheme.onSurface, fill) >= 4.5)
                        assertTrue("$mode subtitle", contrastRatio(scheme.onSurfaceVariant, fill) >= 4.5)
                    }
                }
            }
        }
    }

    @Test
    fun builtInCaptionsLinksAndCodeTokensStayReadableWithoutChangingCustomInk() {
        for (pack in ThemePack.BUILT_INS + listOf(null)) {
            val accent = pack?.let { DshAccent.fromThemePack(it) } ?: DshAccent.MIST
            for (dark in listOf(false, true)) {
                val colors = applyThemePackColors(DshColors.forAccent(dark, accent), pack, dark)
                val surface = if (dark) DshSurfaces.dark(accent) else DshSurfaces.light(accent)
                val surfaces = applyThemePackSurfaces(surface, pack, dark, blurEnabled = true)
                val style = DshThemeStyle.build(pack, dark)
                val mode = "${pack?.id ?: "mist"} dark=$dark"
                fun readable(ink: Color, fill: Color) {
                    assertTrue("$mode $ink over $fill", contrastRatio(ink, fill) >= 4.5)
                }
                for (background in listOf(surfaces.backdropTop, surfaces.backdropBottom)) {
                    readable(colors.textTertiary, background)
                    style.composerFill?.let { readable(colors.textTertiary, it.compositeOver(background)) }
                    val reply = style.assistantBubble?.compositeOver(background) ?: background
                    readable(colors.textTertiary, reply)
                    style.link?.let { readable(it, reply) }
                }
                if (pack == null) {
                    readable(colors.textTertiary, if (dark) DshPalette.nightHighest else DshPalette.mistHighest)
                }
                readable(colors.textTertiary, colors.codeWellHeader)
                readable(colors.textTertiary, colors.codeWellBg)
                val base = MistSyntaxPalette.forBrightness(dark)
                val syntax = style.syntax
                for (ink in listOf(syntax?.comment ?: base.comment, syntax?.keyword ?: base.keyword,
                    syntax?.number ?: base.number, syntax?.string ?: base.string, syntax?.function ?: base.function,
                    syntax?.type ?: base.type, base.attribute, base.meta)) {
                    readable(ink, colors.codeWellBg)
                }
            }
        }
        val customInk = 0xFFB5ACC7.toInt()
        val custom = ThemePack("custom", "Custom", palette = ThemePaletteSpec(light = ThemeColorOverrides(
            textTertiary = customInk, link = customInk, syntaxComment = customInk,
        )))
        assertEquals(Color(customInk), applyThemePackColors(DshColors.LIGHT, custom, false).textTertiary)
        val style = DshThemeStyle.build(custom, false)
        assertEquals(Color(customInk), style.link)
        assertEquals(Color(customInk), style.syntax?.comment)
    }

    @Test
    fun builtInThemePacksMaintainReadableContrastInLightAndDark() {
        for (pack in ThemePack.BUILT_INS) {
            val accent = DshAccent.fromThemePack(pack)
            for (dark in listOf(false, true)) {
                val baseScheme = if (dark) DshPalette.darkScheme(accent) else DshPalette.lightScheme(accent)
                val scheme = applyThemePackScheme(baseScheme, pack, dark)
                val baseSurfaces = if (dark) DshSurfaces.dark(accent) else DshSurfaces.light(accent)
                val surfaces = applyThemePackSurfaces(baseSurfaces, pack, dark, blurEnabled = true)
                val style = DshThemeStyle.build(pack, dark)

                val mode = "${pack.id} ${if (dark) "dark" else "light"}"
                assertTrue(
                    "$mode onSurface vs backdropTop below 7:1",
                    contrastRatio(scheme.onSurface, surfaces.backdropTop) >= 7.0,
                )
                assertTrue(
                    "$mode onUserBubble vs userBubble below 7:1",
                    contrastRatio(surfaces.onUserBubble, surfaces.userBubble) >= 7.0,
                )
                if (style.sendButton != null && style.onSendButton != null) {
                    assertTrue(
                        "$mode onSendButton vs sendButton below 4.5:1",
                        contrastRatio(style.onSendButton, style.sendButton) >= 4.5,
                    )
                }
            }
        }
    }

    @Test
    fun accentDeriveGuardsContrastAndPaperSurfacesDisableGlow() {
        val brightYellow = DshAccent.derive(0xFFFFFF00.toInt())
        val mistHighest = retintArgb(0xFFDFE4EE.toInt(), brightYellow.tintHue - NeutralTones.BASE_HUE, brightYellow.tintChroma)
        assertTrue(contrastRatioArgb(0xFFFFFFFF.toInt(), brightYellow.seed.let { argbOf(it) }) >= DshAccent.MIN_TEXT)
        assertTrue(contrastRatioArgb(argbOf(brightYellow.seed), mistHighest) >= DshAccent.MIN_ON_SURFACE)

        val paperAccent = DshAccent.fromThemePack(ThemePack.PAPER)
        val paperSurfaces = applyThemePackSurfaces(
            DshSurfaces.light(paperAccent),
            ThemePack.PAPER,
            darkTheme = false,
            blurEnabled = true,
        )
        assertEquals(Color.Transparent, paperSurfaces.glowPrimary)
        assertFalse(paperSurfaces.chrome.blurs)
        assertEquals(Color(0xFFEAE3D4.toInt()), paperSurfaces.userBubble)
    }

    @Test
    fun oklchRoundTripsAndPreservesLightnessWhenRetinting() {
        val mist = 0xFF4B67B4.toInt()
        val roundTripped = Oklch.fromArgb(mist).toArgb()
        assertEquals(mist, roundTripped)

        val original = Oklch.fromArgb(0xFF1E232E.toInt())
        val shifted = Oklch.fromArgb(retintArgb(0xFF1E232E.toInt(), hueShift = 120.0, chromaScale = 0.5))
        assertEquals(original.l, shifted.l, 0.02)
    }

    @Test
    fun followThemePreservesPackRolesAndMetrics() {
        val pack = fontTestPack()
        val loaded = mapOf("ui.ttf" to "PackUiCustom", "code.ttf" to "PackCodeCustom")
        val follow = FontConfig()

        assertEquals(FontDescriptor.Serif, FontResolver.resolveUi(follow, pack, loaded))
        val reading = FontResolver.resolveReading(follow, pack, loaded)
        assertEquals(FontDescriptor.Serif, reading.descriptor)
        assertEquals(1.1, reading.sizeMultiplier, 0.0001)
        assertEquals(1.8, reading.lineHeight!!, 0.0001)
        assertEquals(0.6, reading.letterSpacingSp!!, 0.0001)

        val heading = FontResolver.resolveHeading(follow, pack, loaded)
        assertEquals(FontDescriptor.Serif, heading.descriptor)
        assertEquals(1.25, heading.sizeMultiplier, 0.0001)
        assertEquals(1.5, heading.letterSpacingSp!!, 0.0001)
        assertEquals(800, heading.fontWeight)

        val code = FontResolver.resolveCode(follow, pack, loaded)
        assertEquals(
            FontDescriptor.ThemePackFont("user-fontpack", "code.ttf", 3, "PackCodeCustom"),
            code.descriptor,
        )
        assertEquals(1.2, code.sizeMultiplier, 0.0001)
        assertTrue(code.disableLigatures)
    }

    @Test
    fun headerUiAndMonoTextRolesUseThePackFamilyWhileCodeKeepsItsOwnRole() {
        val pack = fontTestPack(ui = "mono", reading = "mono", heading = "mono", code = "mono")
            .copy(components = ThemeComponentSpec(headerTitleFont = ThemeHeaderTitleFont.ui))
        val follow = FontConfig()
        val expected = FontDescriptor.Named(FontResolver.FAMILY_JETBRAINS_MONO)

        assertEquals(expected, FontResolver.resolveUi(follow, pack))
        assertEquals(expected, FontResolver.resolveReading(follow, pack).descriptor)
        assertEquals(expected, FontResolver.resolveHeading(follow, pack).descriptor)
        assertEquals(expected, FontResolver.resolveHeaderTitle(follow, pack).descriptor)
        assertEquals(FontDescriptor.SystemMono, FontResolver.resolveCode(follow, pack).descriptor)
    }

    @Test
    fun themeRuleStaysUnsetUnlessThePackProvidesOne() {
        val outline = 0xFF777777.toInt()
        val rule = 0xFF123456.toInt()
        val pack = fontTestPack().copy(
            palette = ThemePaletteSpec(
                light = ThemeColorOverrides(outlineVariant = outline),
                dark = ThemeColorOverrides(outlineVariant = outline),
            ),
        )

        assertNull(DshThemeStyle.build(pack, darkTheme = false).rule)
        assertNull(DshThemeStyle.build(pack, darkTheme = true).rule)
        assertEquals(
            Color(rule),
            DshThemeStyle.build(
                pack.copy(palette = pack.palette.copy(light = ThemeColorOverrides(rule = rule))),
                darkTheme = false,
            ).rule,
        )
    }

    @Test
    fun explicitUserFontChoicesOverridePackFamiliesWhileKeepingPackMetrics() {
        val pack = fontTestPack(ui = "ui.ttf")
        val loaded = mapOf("ui.ttf" to "PackUiCustom", "code.ttf" to "PackCodeCustom")
        val override = FontConfig(uiFont = UiFontChoice.system, monoFont = MonoFontChoice.maple)

        assertEquals(FontDescriptor.SystemSans, FontResolver.resolveUi(override, pack, loaded))

        val reading = FontResolver.resolveReading(override, pack, loaded)
        assertEquals(FontDescriptor.SystemSans, reading.descriptor)
        assertEquals(1.1, reading.sizeMultiplier, 0.0001)
        assertEquals(1.8, reading.lineHeight!!, 0.0001)
        assertEquals(0.6, reading.letterSpacingSp!!, 0.0001)

        val heading = FontResolver.resolveHeading(override, pack, loaded)
        assertEquals(FontDescriptor.SystemSans, heading.descriptor)
        assertEquals(1.25, heading.sizeMultiplier, 0.0001)
        assertEquals(800, heading.fontWeight)

        val headerTitle = FontResolver.resolveHeaderTitle(override, pack, loaded)
        assertEquals(FontDescriptor.SystemSans, headerTitle.descriptor)

        val code = FontResolver.resolveCode(override, pack, loaded)
        assertEquals(FontDescriptor.Named(FontResolver.FAMILY_MAPLE_MONO_NF), code.descriptor)
        assertEquals(1.2, code.sizeMultiplier, 0.0001)

        // Previews stay tied to the pack regardless of explicit user choice.
        assertEquals(
            FontDescriptor.ThemePackFont("user-fontpack", "ui.ttf", 3, "PackUiCustom"),
            FontResolver.previewPackUi(pack, loaded),
        )
        assertEquals(
            FontDescriptor.ThemePackFont("user-fontpack", "code.ttf", 3, "PackCodeCustom"),
            FontResolver.previewPackMono(pack, loaded),
        )

        val sourceHan = FontConfig(uiFont = UiFontChoice.sourceHan, monoFont = MonoFontChoice.system)
        assertEquals(
            FontDescriptor.Named(FontResolver.FAMILY_NOTO_SANS_SC),
            FontResolver.resolveUi(sourceHan, pack, loaded),
        )
        assertEquals(FontDescriptor.SystemMono, FontResolver.resolveCode(sourceHan, pack, loaded).descriptor)
    }

    @Test
    fun fontPrefParsingDefaultsToFollowTheme() {
        assertEquals(UiFontChoice.followTheme, UiFontChoice.fromPref(null))
        assertEquals(UiFontChoice.followTheme, UiFontChoice.fromPref("unknown"))
        assertEquals(UiFontChoice.sourceHan, UiFontChoice.fromPref("sourceHan"))
        assertEquals(MonoFontChoice.followTheme, MonoFontChoice.fromPref(null))
        assertEquals(MonoFontChoice.maple, MonoFontChoice.fromPref("maple"))
    }

    @Test
    fun headerComposerAndPillStylesMatchBuiltInPacksAndDefault() {
        val defaultStyle = DshThemeStyle.build(null, darkTheme = false)
        val lightScheme = DshPalette.lightScheme(DshAccent.MIST)
        val lightSurfaces = DshSurfaces.light(DshAccent.MIST)
        assertEquals(null, defaultStyle.headerGlass(lightScheme))
        assertEquals(lightSurfaces.chrome, defaultStyle.composerGlass(lightScheme, lightSurfaces))
        assertEquals(androidx.compose.foundation.shape.CircleShape, defaultStyle.pillShape(44f))

        val paperStyle = DshThemeStyle.build(ThemePack.PAPER, darkTheme = false)
        val paperScheme = applyThemePackScheme(DshPalette.lightScheme(DshAccent.fromThemePack(ThemePack.PAPER)), ThemePack.PAPER, false)
        val paperSurfaces = applyThemePackSurfaces(DshSurfaces.light(DshAccent.fromThemePack(ThemePack.PAPER)), ThemePack.PAPER, false, true)
        assertEquals(Color.Transparent, paperStyle.headerGlass(paperScheme)?.fill)
        assertEquals(paperStyle.composerFill ?: paperScheme.surfaceContainerLowest, paperStyle.composerGlass(paperScheme, paperSurfaces).fallbackFill)
        assertEquals(paperStyle.composerBorder ?: paperScheme.outlineVariant, paperStyle.composerGlass(paperScheme, paperSurfaces).hairline)

        val terminalStyle = DshThemeStyle.build(ThemePack.TERMINAL_NOIR, darkTheme = true)
        val terminalScheme = applyThemePackScheme(DshPalette.darkScheme(DshAccent.fromThemePack(ThemePack.TERMINAL_NOIR)), ThemePack.TERMINAL_NOIR, true)
        val terminalSurfaces = applyThemePackSurfaces(DshSurfaces.dark(DshAccent.fromThemePack(ThemePack.TERMINAL_NOIR)), ThemePack.TERMINAL_NOIR, true, true)
        val terminalHeader = terminalStyle.headerGlass(terminalScheme)
        assertTrue(terminalHeader != null && terminalHeader.hairline.alpha > 0f)
        assertEquals(terminalStyle.composerBorder ?: terminalScheme.outline, terminalStyle.composerGlass(terminalScheme, terminalSurfaces).hairline)
    }

    @Test
    fun squircleShapeProducesContinuousOutlineAndRespectsCornerStyles() {
        val squircle = DshShapeTokens.cornerShape(20f, style = ThemeCornerStyle.squircle)
        val round = DshShapeTokens.cornerShape(20f, style = ThemeCornerStyle.round)
        val bevel = DshShapeTokens.cornerShape(20f, style = ThemeCornerStyle.bevel)
        assertTrue(squircle is SquircleShape)
        assertTrue(round is androidx.compose.foundation.shape.RoundedCornerShape)
        assertTrue(bevel is androidx.compose.foundation.shape.CutCornerShape)

        val normal = SquircleShape.squircleReaches(120f, 80f, 20f, 20f, 20f, 20f)
        assertEquals(25.6f, normal[0], 0.001f)
        assertTrue(normal.all { it in 0f..40f })

        // Tight bounds normalize adjacent reaches so curves never overlap.
        val tight = SquircleShape.squircleReaches(36f, 28f, 20f, 20f, 4f, 20f)
        assertTrue(tight[0] + tight[1] <= 36.001f)
        assertTrue(tight[2] + tight[3] <= 36.001f)
        assertTrue(tight[0] + tight[3] <= 28.001f)
        assertTrue(tight[1] + tight[2] <= 28.001f)

        val density = androidx.compose.ui.unit.Density(2f)
        val zero = DshShapeTokens.cornerShape(0f, style = ThemeCornerStyle.squircle)
        assertTrue(
            zero.createOutline(
                androidx.compose.ui.geometry.Size(40f, 40f),
                androidx.compose.ui.unit.LayoutDirection.Ltr,
                density,
            ) is androidx.compose.ui.graphics.Outline.Rectangle,
        )

        // Outlined header over wallpaper gains translucent backing for readability.
        val terminalStyle = DshThemeStyle.build(ThemePack.TERMINAL_NOIR, darkTheme = true)
        val terminalScheme = applyThemePackScheme(DshPalette.darkScheme(DshAccent.fromThemePack(ThemePack.TERMINAL_NOIR)), ThemePack.TERMINAL_NOIR, true)
        val wallpaperSurfaces = applyThemePackSurfaces(
            DshSurfaces.dark(DshAccent.fromThemePack(ThemePack.TERMINAL_NOIR)),
            ThemePack.TERMINAL_NOIR,
            true,
            true,
        ).forWallpaper(true, pack = ThemePack.TERMINAL_NOIR)
        val header = requireNotNull(terminalStyle.headerGlass(terminalScheme, wallpaperSurfaces))
        assertTrue(header.hairline.alpha > 0f)
        assertTrue(header.effectiveFill(false).alpha in 0.15f..0.55f)
        assertEquals(header.fill, header.effectiveFill(false))
    }

    @Test
    fun tintAndOpacityAreIndependentOfBlurAndOfWallpaperReadability() {
        for (dark in listOf(false, true)) for (blur in listOf(false, true)) {
            val base = if (dark) DshSurfaces.dark() else DshSurfaces.light()
            val rgb = ThemeColorOverrides(cardFill = 0x58214A76)
            for (preset in ThemeSurfacePreset.entries) for (opacity in listOf(0.0, 0.35, 1.0)) {
                val pack = ThemePack("test", "Test", palette = ThemePaletteSpec(light = rgb, dark = rgb),
                    surfaces = ThemeSurfaceSpec(preset = preset, cardOpacity = opacity, pillOpacity = opacity))
                val raw = applyThemePackSurfaces(base, pack, dark, blur)
                for (s in listOf(raw, raw.forWallpaper(dark, pack = pack),
                    raw.forWallpaper(dark, guarded = false, pack = pack))) {
                    val tint = s.card.effectiveFill(blur)
                    assertEquals(opacity.toFloat(), tint.alpha, .005f)
                    assertEquals(Color(0xFF214A76).red, tint.red, .005f)
                    assertEquals(Color(0xFF214A76).blue, tint.blue, .005f)
                    assertEquals(opacity.toFloat(), s.pill.effectiveFill(blur).alpha, .005f)
                    assertEquals(1f, s.sheet.fallbackFill.alpha, 0f)
                }
            }
        }
    }

    @Test
    fun wallpaperControlsLetThePhotoThroughButModalSheetsStaySolid() {
        for (pack in ThemePack.BUILT_INS + listOf(null)) for (dark in listOf(false, true)) {
            val accent = pack?.let(DshAccent::fromThemePack) ?: DshAccent.MIST
            val style = DshThemeStyle.build(pack, dark)
            val scheme = if (dark) DshPalette.darkScheme(accent) else DshPalette.lightScheme(accent)
            val base = if (dark) DshSurfaces.dark(accent) else DshSurfaces.light(accent)
            for (blur in listOf(false, true)) {
                val raw = applyThemePackSurfaces(base, pack, dark, blur)
                val s = raw.forWallpaper(dark, pack = pack)
                val header = style.headerGlass(scheme, s) ?: s.chrome
                val composer = style.composerGlass(scheme, s)
                for (control in listOf(header, composer, s.pill)) {
                    assertTrue("Opaque control in ${pack?.id}", control.effectiveFill(blur).alpha < .80f)
                }
                assertTrue(composer.fill.alpha > .10f)
                if (dark) assertTrue("White-on-white pill in ${pack?.id}", s.pill.fill.red < .55f)
                assertEquals(raw.sheet, s.sheet)
                assertEquals(1f, s.sheet.fallbackFill.alpha, 0f)
            }
        }
    }

    @Test
    fun customFloatingAlphaIsContinuousAndDoesNotRecolorOtherPillsWhenBlurIsOff() {
        val starter = ThemePack.TERMINAL_NOIR
        val scheme = DshPalette.darkScheme(DshAccent.MIST)
        val base = DshSurfaces.dark(blurEnabled = false)
        val defaults = applyThemePackSurfaces(base, starter, true, false).forWallpaper(true, pack = starter)
        var previous = -1f
        for (alpha in listOf(0, 1, 64, 191, 255)) {
            val tint = (alpha shl 24) or 0x214a76
            val pack = starter.copy(palette = starter.palette.copy(
                dark = starter.palette.dark.copy(chromeFill = tint, composerFill = tint)),
                surfaces = starter.surfaces.copy(chromeBlur = 18.0))
            val style = DshThemeStyle.build(pack, true)
            val raw = applyThemePackSurfaces(base, pack, true, false)
            assertEquals(Color(tint), raw.chrome.effectiveFill(false))
            assertEquals(Color(tint), style.composerGlass(scheme, raw).effectiveFill(false))
            val photo = raw.forWallpaper(true, pack = pack)
            assertEquals(defaults.pill.fill, photo.pill.fill)
            val moving = raw.forWallpaper(true, pack = pack, moving = true)
            val header = requireNotNull(style.headerGlass(scheme, moving)).effectiveFill(false)
            assertEquals(header, style.composerGlass(scheme, moving).effectiveFill(false))
            if (alpha == 0) assertEquals(0f, header.alpha, 0f)
            assertTrue(header.alpha > previous)
            previous = header.alpha
        }
    }

    @Test
    fun guardedMovingMediaKeepsDefaultControlInkReadableOnTheBrightestAndDarkestFrames() {
        for (pack in ThemePack.BUILT_INS + listOf(null)) for (dark in listOf(false, true)) {
            val accent = pack?.let(DshAccent::fromThemePack) ?: DshAccent.MIST
            val style = DshThemeStyle.build(pack, dark)
            val base = if (dark) DshSurfaces.dark(accent) else DshSurfaces.light(accent)
            val scheme = applyThemePackScheme(
                if (dark) DshPalette.darkScheme(accent) else DshPalette.lightScheme(accent), pack, dark)
            val surfaces = applyThemePackSurfaces(base, pack, dark, false).forWallpaper(dark,
                pack = pack, moving = true)
            val frame = if (dark) Color.White else Color.Black
            val header = style.headerGlass(scheme, surfaces) ?: surfaces.chrome
            for (item in listOf(header, style.composerGlass(scheme, surfaces), surfaces.pill)) {
                val ratio = contrastRatio(scheme.onSurface, item.effectiveFill(false).compositeOver(frame))
                assertTrue("Control contrast ${pack?.id} dark=$dark, $ratio", ratio >= 4.5)
            }
        }
    }

    @Test
    fun assetFileAndLocalizedCopyEnforceFolderBoundsAndIgnoreBlanks() {
        val tempRoot = Files.createTempDirectory("dsh-theme-asset-test").toFile()
        val packDir = File(tempRoot, "pack").apply { mkdirs() }
        val validPng = File(packDir, "avatar.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val badExt = File(packDir, "notes.txt").apply { writeText("hi") }
        val outsidePng = File(tempRoot, "evil.png").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        try {
            val pack = ThemePack(id = "user-test", name = "Test", folderPath = packDir.path)
            val style = DshThemeStyle.build(pack, darkTheme = false)
            assertEquals(validPng.canonicalFile, style.assetFile("avatar.png"))
            assertNull(style.assetFile("../evil.png"))
            assertNull(style.assetFile(badExt.name))
            assertNull(style.assetFile("missing.png"))
            assertNull(style.assetFile(null))
            assertTrue(outsidePng.isFile)

            val noFolderStyle = DshThemeStyle.build(pack.copy(folderPath = null), darkTheme = false)
            assertNull(noFolderStyle.assetFile("avatar.png"))

            val text = ThemeLocalizedText(zh = "助手", en = "Assistant")
            assertEquals("助手", style.localized(text, "zh-CN"))
            assertEquals("Assistant", style.localized(text, "en-US"))
            assertNull(style.localized(ThemeLocalizedText(zh = "  ", en = ""), "zh"))
            assertNull(style.localized(null, "en"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun surfacesForWallpaperSoftenFillsAndTrackGuardedFlag() {
        val accent = DshAccent.MIST
        val darkBase = DshSurfaces.dark(accent)
        val darkWallpaper = darkBase.forWallpaper(darkTheme = true, preserveCardFill = false, guarded = true)
        assertTrue(darkWallpaper.hasWallpaper)
        assertTrue(darkWallpaper.wallpaperGuarded)
        assertEquals(0.06f, darkWallpaper.card.fill.alpha, 0.01f)
        assertEquals(0.07f, darkWallpaper.card.fallbackFill.alpha, 0.01f)
        assertEquals(0.10f, darkWallpaper.card.hairline.alpha, 0.01f)

        val preserved = darkBase.forWallpaper(darkTheme = true, preserveCardFill = true, guarded = false)
        assertTrue(preserved.hasWallpaper)
        assertFalse(preserved.wallpaperGuarded)
        assertEquals(darkBase.card, preserved.card)

        val lightBase = DshSurfaces.light(accent)
        val lightWallpaper = lightBase.forWallpaper(darkTheme = false, preserveCardFill = false, guarded = false)
        assertTrue(lightWallpaper.hasWallpaper)
        assertFalse(lightWallpaper.wallpaperGuarded)
        assertEquals(0.36f, lightWallpaper.card.fill.alpha, 0.01f)
        assertEquals(0.44f, lightWallpaper.card.fallbackFill.alpha, 0.01f)
        assertEquals(0.34f, lightWallpaper.pill.fill.alpha, 0.01f)
        assertEquals(0.42f, lightWallpaper.pill.fallbackFill.alpha, 0.01f)
    }

    private fun argbOf(color: Color): Int {
        val a = (color.alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
        val r = (color.red * 255f + 0.5f).toInt().coerceIn(0, 255)
        val g = (color.green * 255f + 0.5f).toInt().coerceIn(0, 255)
        val b = (color.blue * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}
