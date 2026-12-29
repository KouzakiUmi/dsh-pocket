package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/** Surface layering tiers matching `GlassTier` in Flutter. */
enum class GlassTier { chrome, sheet, card, pill }

/** Pure value representation of an exterior drop shadow. */
@Immutable
data class DshShadowSpec(
    val color: Color,
    val blurRadiusDp: Float,
    val offsetYDp: Float = 0f,
    val offsetXDp: Float = 0f,
    val spreadRadiusDp: Float = 0f,
)

/** Material parameters for glass, paper, flat, outlined, or elevated surfaces. */
@Immutable
data class GlassStyle(
    val fill: Color,
    val fallbackFill: Color,
    val hairline: Color,
    val rim: Color,
    val blurSigmaDp: Float = 0f,
    val saturation: Float = 1f,
    val hairlineWidthDp: Float = 0.5f,
    val shadows: List<DshShadowSpec> = emptyList(),
) {
    val blurs: Boolean
        get() = blurSigmaDp > 0f

    fun effectiveFill(blurEnabled: Boolean): Color =
        if (blurEnabled && blurs) fill else fallbackFill
}

/** Page backdrop gradients, glow accents, user bubble, and surface tiers. */
@Immutable
data class DshSurfaces(
    val backdropTop: Color,
    val backdropBottom: Color,
    val glowPrimary: Color,
    val glowSecondary: Color,
    val userBubble: Color,
    val onUserBubble: Color,
    val scrim: Color,
    val chrome: GlassStyle,
    val sheet: GlassStyle,
    val card: GlassStyle,
    val pill: GlassStyle,
    val accent: DshAccent = DshAccent.MIST,
    val blurEnabled: Boolean = true,
    val hasWallpaper: Boolean = false,
    val wallpaperGuarded: Boolean = false,
) {
    fun glass(tier: GlassTier): GlassStyle = when (tier) {
        GlassTier.chrome -> chrome
        GlassTier.sheet -> sheet
        GlassTier.card -> card
        GlassTier.pill -> pill
    }

    /** Softened card/pill materials over custom wallpapers (mirrors Flutter surfaces.dart). */
    fun forWallpaper(
        darkTheme: Boolean,
        preserveCardFill: Boolean = false,
        guarded: Boolean = true,
    ): DshSurfaces {
        if (preserveCardFill) return copy(hasWallpaper = true, wallpaperGuarded = guarded)
        if (darkTheme) {
            return copy(
                hasWallpaper = true,
                wallpaperGuarded = guarded,
                card = card.copy(
                    fill = Color.White.copy(alpha = 0.06f),
                    fallbackFill = Color.White.copy(alpha = 0.07f),
                    hairline = Color.White.copy(alpha = 0.10f),
                ),
            )
        }
        val ink = NeutralTones.forAccent(accent).shadowInk
        return copy(
            hasWallpaper = true,
            wallpaperGuarded = guarded,
            card = card.copy(
                fill = Color.White.copy(alpha = 0.36f),
                fallbackFill = Color.White.copy(alpha = 0.44f),
                hairline = ink.copy(alpha = 0.09f),
                rim = Color.White.copy(alpha = 0.55f),
            ),
            pill = pill.copy(
                fill = Color.White.copy(alpha = 0.34f),
                fallbackFill = Color.White.copy(alpha = 0.42f),
                hairline = ink.copy(alpha = 0.09f),
                rim = Color.White.copy(alpha = 0.55f),
            ),
        )
    }

    companion object {
        fun light(
            accent: DshAccent = DshAccent.MIST,
            blurEnabled: Boolean = true,
            hasWallpaper: Boolean = false,
        ): DshSurfaces {
            val n = NeutralTones.forAccent(accent)
            val ink = n.shadowInk
            return DshSurfaces(
                backdropTop = n.mistTop,
                backdropBottom = n.mistBottom,
                glowPrimary = accent.glow.copy(alpha = 0.42f),
                glowSecondary = accent.haze.copy(alpha = 0.38f),
                userBubble = accent.bubble,
                onUserBubble = n.ink,
                scrim = n.scrim.copy(alpha = 0.32f),
                accent = accent,
                blurEnabled = blurEnabled,
                hasWallpaper = hasWallpaper,
                chrome = GlassStyle(
                    fill = Color.White.copy(alpha = 0.70f),
                    fallbackFill = n.mistLowest.copy(alpha = 0.96f),
                    hairline = ink.copy(alpha = 0.08f),
                    rim = Color.White.copy(alpha = 0.85f),
                    blurSigmaDp = 18f,
                    saturation = 1.3f,
                    shadows = listOf(
                        DshShadowSpec(ink.copy(alpha = 0.08f), blurRadiusDp = 24f, offsetYDp = 8f),
                        DshShadowSpec(ink.copy(alpha = 0.05f), blurRadiusDp = 3f, offsetYDp = 1f),
                    ),
                ),
                sheet = GlassStyle(
                    fill = n.mistLow.copy(alpha = 0.82f),
                    fallbackFill = n.mistLow,
                    hairline = ink.copy(alpha = 0.07f),
                    rim = Color.White.copy(alpha = 0.90f),
                    blurSigmaDp = 24f,
                    saturation = 1.4f,
                    shadows = listOf(
                        DshShadowSpec(ink.copy(alpha = 0.10f), blurRadiusDp = 32f, offsetYDp = 8f),
                    ),
                ),
                card = GlassStyle(
                    fill = Color.White.copy(alpha = 0.62f),
                    fallbackFill = Color.White.copy(alpha = 0.72f),
                    hairline = ink.copy(alpha = 0.06f),
                    rim = Color.White.copy(alpha = 0.70f),
                ),
                pill = GlassStyle(
                    fill = Color.White.copy(alpha = 0.55f),
                    fallbackFill = Color.White.copy(alpha = 0.66f),
                    hairline = ink.copy(alpha = 0.07f),
                    rim = Color.White.copy(alpha = 0.75f),
                ),
            )
        }

        fun dark(
            accent: DshAccent = DshAccent.MIST,
            blurEnabled: Boolean = true,
            hasWallpaper: Boolean = false,
        ): DshSurfaces {
            val n = NeutralTones.forAccent(accent)
            val smoke = n.smoke
            return DshSurfaces(
                backdropTop = n.nightTop,
                backdropBottom = n.nightBottom,
                glowPrimary = accent.glowDark.copy(alpha = 0.28f),
                glowSecondary = accent.hazeDark.copy(alpha = 0.24f),
                userBubble = accent.bubbleDark,
                onUserBubble = n.paper,
                scrim = Color.Black.copy(alpha = 0.48f),
                accent = accent,
                blurEnabled = blurEnabled,
                hasWallpaper = hasWallpaper,
                chrome = GlassStyle(
                    fill = smoke.copy(alpha = 0.72f),
                    fallbackFill = smoke.copy(alpha = 0.97f),
                    hairline = Color.White.copy(alpha = 0.09f),
                    rim = Color.White.copy(alpha = 0.12f),
                    blurSigmaDp = 18f,
                    saturation = 1.2f,
                    shadows = listOf(
                        DshShadowSpec(Color.Black.copy(alpha = 0.35f), blurRadiusDp = 24f, offsetYDp = 8f),
                        DshShadowSpec(Color.Black.copy(alpha = 0.25f), blurRadiusDp = 3f, offsetYDp = 1f),
                    ),
                ),
                sheet = GlassStyle(
                    fill = n.sheetDark.copy(alpha = 0.86f),
                    fallbackFill = n.sheetDark,
                    hairline = Color.White.copy(alpha = 0.08f),
                    rim = Color.White.copy(alpha = 0.10f),
                    blurSigmaDp = 24f,
                    saturation = 1.2f,
                    shadows = listOf(
                        DshShadowSpec(Color.Black.copy(alpha = 0.40f), blurRadiusDp = 32f, offsetYDp = 8f),
                    ),
                ),
                card = GlassStyle(
                    fill = Color.White.copy(alpha = 0.05f),
                    fallbackFill = Color.White.copy(alpha = 0.06f),
                    hairline = Color.White.copy(alpha = 0.07f),
                    rim = Color.White.copy(alpha = 0.06f),
                ),
                pill = GlassStyle(
                    fill = Color.White.copy(alpha = 0.06f),
                    fallbackFill = Color.White.copy(alpha = 0.07f),
                    hairline = Color.White.copy(alpha = 0.08f),
                    rim = Color.White.copy(alpha = 0.08f),
                ),
            )
        }
    }
}

/** Projects a [ThemePack]'s surface preset and colour overrides onto [DshSurfaces]. */
fun applyThemePackSurfaces(
    base: DshSurfaces,
    pack: ThemePack?,
    darkTheme: Boolean,
    blurEnabled: Boolean,
): DshSurfaces {
    if (pack == null) {
        if (!blurEnabled) return base
        fun liquid(style: GlassStyle, opacity: Float, blurSigma: Float): GlassStyle {
            val baseColor = if (darkTheme) Color(0xFF101B2B.toInt()) else Color.White
            return style.copy(
                fill = baseColor.copy(alpha = opacity),
                blurSigmaDp = blurSigma,
                saturation = 1f,
                hairline = Color.White.copy(alpha = if (darkTheme) 0.17f else 0.38f),
                rim = Color.White.copy(alpha = if (darkTheme) 0.48f else 0.83f),
                hairlineWidthDp = 0.85f,
            )
        }
        return base.copy(
            chrome = liquid(base.chrome, if (darkTheme) 0.62f else 0.58f, 14f),
            sheet = liquid(base.sheet, if (darkTheme) 0.78f else 0.76f, 18f),
        )
    }

    val n = NeutralTones.forAccent(base.accent)
    val o = if (darkTheme) pack.palette.dark else pack.palette.light
    val s = pack.surfaces
    val glowMul = pack.palette.glowOpacity.toFloat().coerceIn(0f, 1f)

    var top = o.backdropTop?.let { Color(it) } ?: base.backdropTop
    var bottom = o.backdropBottom?.let { Color(it) } ?: base.backdropBottom
    var chrome = base.chrome
    var sheet = base.sheet
    var card = base.card
    var pill = base.pill

    when (s.preset) {
        ThemeSurfacePreset.glass -> Unit
        ThemeSurfacePreset.paper -> {
            if (o.backdropTop == null) top = if (darkTheme) n.night else n.mist
            if (o.backdropBottom == null) bottom = if (darkTheme) n.night else n.mist
            val chromeFill = if (darkTheme) n.nightContainer else n.mistLowest
            val sheetFill = if (darkTheme) n.sheetDark else n.mistLow
            val rule = if (darkTheme) n.ruleDark else n.ruleLight
            val hw = (s.hairlineWidth ?: 1.0).toFloat()
            chrome = GlassStyle(chromeFill, chromeFill, rule, Color.Transparent, hairlineWidthDp = hw)
            sheet = GlassStyle(sheetFill, sheetFill, rule, Color.Transparent, hairlineWidthDp = hw)
            card = card.copy(hairline = rule, hairlineWidthDp = hw, rim = Color.Transparent, shadows = emptyList())
            pill = pill.copy(hairline = rule, hairlineWidthDp = hw, rim = Color.Transparent)
        }
        ThemeSurfacePreset.flat -> {
            val chromeFill = if (darkTheme) n.nightLow else n.mistLowest
            val sheetFill = if (darkTheme) n.sheetDark else n.mistLow
            val cardFill = if (darkTheme) n.nightContainer else n.mistLow
            val rule = (if (darkTheme) n.ruleDark else n.ruleLight).copy(alpha = 0.4f)
            val hw = (s.hairlineWidth ?: 0.5).toFloat()
            chrome = GlassStyle(chromeFill, chromeFill, rule, Color.Transparent, hairlineWidthDp = hw)
            sheet = GlassStyle(sheetFill, sheetFill, rule, Color.Transparent, hairlineWidthDp = hw)
            card = GlassStyle(cardFill, cardFill, rule, Color.Transparent, hairlineWidthDp = hw)
            pill = GlassStyle(cardFill, cardFill, rule, Color.Transparent, hairlineWidthDp = hw)
        }
        ThemeSurfacePreset.outlined -> {
            val baseFill = if (darkTheme) n.night else n.mist
            val rule = if (darkTheme) n.outlineDark.copy(alpha = 0.55f) else n.outlineLight.copy(alpha = 0.45f)
            val hw = (s.hairlineWidth ?: 1.0).toFloat()
            chrome = GlassStyle(baseFill.copy(alpha = 0.94f), baseFill, rule, Color.Transparent, hairlineWidthDp = hw)
            val sheetFill = if (darkTheme) n.sheetDark else n.mistLow
            sheet = GlassStyle(sheetFill, sheetFill, rule, Color.Transparent, hairlineWidthDp = hw)
            card = GlassStyle(baseFill.copy(alpha = 0.4f), baseFill, rule, Color.Transparent, hairlineWidthDp = hw)
            pill = GlassStyle(baseFill.copy(alpha = 0.4f), baseFill, rule, Color.Transparent, hairlineWidthDp = hw)
        }
        ThemeSurfacePreset.elevated -> {
            val ink = n.shadowInk
            val chromeFill = if (darkTheme) n.smoke else n.mistLowest
            val sheetFill = if (darkTheme) n.sheetDark else n.mistLowest
            val cardFill = if (darkTheme) n.nightContainer else n.mistLowest
            val pillFill = if (darkTheme) n.nightLow else n.mistLow
            val hairline = if (darkTheme) Color.White.copy(alpha = 0.10f) else ink.copy(alpha = 0.08f)
            val rim = if (darkTheme) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.92f)
            val hw = (s.hairlineWidth ?: 0.6).toFloat()
            val shadowBase = if (darkTheme) Color.Black else ink
            chrome = GlassStyle(
                fill = chromeFill,
                fallbackFill = chromeFill,
                hairline = hairline,
                rim = rim,
                hairlineWidthDp = hw,
                shadows = listOf(
                    DshShadowSpec(shadowBase.copy(alpha = if (darkTheme) 0.42f else 0.10f), 22f, 8f),
                    DshShadowSpec(shadowBase.copy(alpha = if (darkTheme) 0.28f else 0.06f), 4f, 1f),
                ),
            )
            sheet = GlassStyle(
                fill = sheetFill,
                fallbackFill = sheetFill,
                hairline = hairline,
                rim = rim,
                hairlineWidthDp = hw,
                shadows = listOf(
                    DshShadowSpec(shadowBase.copy(alpha = if (darkTheme) 0.46f else 0.12f), 30f, 10f),
                ),
            )
            card = GlassStyle(
                fill = cardFill,
                fallbackFill = cardFill,
                hairline = hairline,
                rim = rim,
                hairlineWidthDp = hw,
                shadows = listOf(
                    DshShadowSpec(shadowBase.copy(alpha = if (darkTheme) 0.34f else 0.08f), 14f, 5f),
                    DshShadowSpec(shadowBase.copy(alpha = if (darkTheme) 0.22f else 0.04f), 3f, 1f),
                ),
            )
            pill = GlassStyle(
                fill = pillFill,
                fallbackFill = pillFill,
                hairline = hairline,
                rim = rim,
                hairlineWidthDp = hw,
                shadows = listOf(
                    DshShadowSpec(shadowBase.copy(alpha = if (darkTheme) 0.24f else 0.05f), 8f, 2f),
                ),
            )
        }
    }

    fun tuneTier(style: GlassStyle, blur: Double? = null, fillOpacity: Double? = null): GlassStyle {
        var next = style
        if (blur != null) next = next.copy(blurSigmaDp = blur.toFloat())
        if (fillOpacity != null) {
            val pageArgb = top.copy(alpha = 1f).toArgb()
            val tintArgb = if (darkTheme && s.preset == ThemeSurfacePreset.glass) {
                alphaBlendArgb(next.fill.toArgb(), pageArgb)
            } else {
                next.fill.toArgb()
            }
            val fillArgb = withAlphaArgb(tintArgb, fillOpacity.coerceIn(0.0, 1.0))
            next = next.copy(
                fill = Color(fillArgb),
                fallbackFill = Color(alphaBlendArgb(fillArgb, pageArgb)),
            )
        }
        s.hairlineWidth?.let { next = next.copy(hairlineWidthDp = it.toFloat()) }
        s.rimOpacity?.let { mul ->
            val rim = if (next.rim == Color.Transparent) {
                Color.Transparent
            } else {
                next.rim.copy(alpha = (next.rim.alpha * mul.toFloat()).coerceIn(0f, 1f))
            }
            next = next.copy(rim = rim)
        }
        s.shadowOpacity?.let { mul ->
            next = if (mul <= 0.0) {
                next.copy(shadows = emptyList())
            } else {
                val factor = mul.toFloat()
                next.copy(
                    shadows = next.shadows.map { sh ->
                        sh.copy(color = sh.color.copy(alpha = (sh.color.alpha * factor).coerceIn(0f, 1f)))
                    },
                )
            }
        }
        return next
    }

    chrome = tuneTier(chrome, blur = s.chromeBlur)
    sheet = tuneTier(sheet, blur = s.sheetBlur)
    card = tuneTier(card, fillOpacity = s.cardOpacity)
    pill = tuneTier(pill, fillOpacity = s.pillOpacity)

    fun applyTokens(style: GlassStyle, fillOverride: Int?): GlassStyle {
        if (fillOverride == null && o.hairline == null) return style
        val opaqueTop = top.copy(alpha = 1f).toArgb()
        return style.copy(
            fill = fillOverride?.let { Color(it) } ?: style.fill,
            fallbackFill = fillOverride?.let { Color(alphaBlendArgb(it, opaqueTop)) } ?: style.fallbackFill,
            hairline = o.hairline?.let { Color(it) } ?: style.hairline,
        )
    }

    chrome = applyTokens(chrome, o.chromeFill)
    sheet = applyTokens(sheet, o.sheetFill)
    card = applyTokens(card, o.cardFill)
    pill = applyTokens(pill, null)

    val rawGlow1 = o.glowPrimary?.let { Color(it).copy(alpha = if (darkTheme) 0.28f else 0.42f) } ?: base.glowPrimary
    val rawGlow2 = o.glowSecondary?.let { Color(it).copy(alpha = if (darkTheme) 0.24f else 0.38f) } ?: base.glowSecondary
    val glow1 = if (glowMul <= 0f) Color.Transparent else rawGlow1.copy(alpha = (rawGlow1.alpha * glowMul).coerceIn(0f, 1f))
    val glow2 = if (glowMul <= 0f) Color.Transparent else rawGlow2.copy(alpha = (rawGlow2.alpha * glowMul).coerceIn(0f, 1f))

    return base.copy(
        backdropTop = top,
        backdropBottom = bottom,
        glowPrimary = glow1,
        glowSecondary = glow2,
        userBubble = o.userBubble?.let { Color(it) } ?: base.userBubble,
        onUserBubble = o.onUserBubble?.let { Color(it) } ?: base.onUserBubble,
        chrome = chrome,
        sheet = sheet,
        card = card,
        pill = pill,
        blurEnabled = blurEnabled,
    )
}
