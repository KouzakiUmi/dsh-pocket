package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.min

/** Tool invocation visual categories matching `ToolTone` in Flutter. */
enum class ToolTone {
    terminal,
    read,
    edit,
    search,
    web,
    agent,
    plan,
    neutral,
}

/**
 * Mist Glass base palette tokens (hand-tuned low-saturation colours, matching `DshPalette`).
 * UI code should consume [ColorScheme], [DshColors], and [DshSurfaces] instead of these constants.
 */
object DshPalette {
    // Light: morning mist
    val mistTop = Color(0xFFEBF1FE.toInt())
    val mistBottom = Color(0xFFF6F7FC.toInt())
    val mist = Color(0xFFF0F4FD.toInt())
    val mistLowest = Color(0xFFFBFCFF.toInt())
    val mistLow = Color(0xFFF6F9FE.toInt())
    val mistContainer = Color(0xFFEEF1F9.toInt())
    val mistHigh = Color(0xFFE7EBF4.toInt())
    val mistHighest = Color(0xFFDFE4EE.toInt())

    val ink = Color(0xFF1E232E.toInt())
    val inkMuted = Color(0xFF4F5562.toInt())
    val inkFaint = Color(0xFF646974.toInt())
    val inkGhost = Color(0xFFA1A5AC.toInt())
    val outlineLight = Color(0xFF7E838D.toInt())
    val ruleLight = Color(0xFFDCE0E8.toInt())
    val shadowInk = Color(0xFF0B152D.toInt())

    // Dark: deep slate (never pure black)
    val nightTop = Color(0xFF1D222C.toInt())
    val nightBottom = Color(0xFF1B1C23.toInt())
    val night = Color(0xFF1C1F28.toInt())
    val nightLowest = Color(0xFF14171E.toInt())
    val nightLow = Color(0xFF232730.toInt())
    val nightContainer = Color(0xFF272C36.toInt())
    val nightHigh = Color(0xFF2D323C.toInt())
    val nightHighest = Color(0xFF343944.toInt())

    val paper = Color(0xFFE6E9F0.toInt())
    val paperMuted = Color(0xFFB6BBC5.toInt())
    val paperFaint = Color(0xFF9A9EA9.toInt())
    val paperGhost = Color(0xFF656971.toInt())
    val outlineDark = Color(0xFF737781.toInt())
    val ruleDark = Color(0xFF343841.toInt())
    val shadowNight = Color(0xFF03060D.toInt())

    // Neutral secondary & semantic accents
    val slate = Color(0xFF545E6F.toInt())
    val slateContainer = Color(0xFFE2E6F0.toInt())
    val slateLift = Color(0xFFB3BED2.toInt())
    val onSlateLift = Color(0xFF1A2230.toInt())
    val slateContainerDark = Color(0x17FFFFFF)

    val dusk = Color(0xFF6B578F.toInt())
    val duskContainer = Color(0xFFECE5FB.toInt())
    val onDuskContainer = Color(0xFF3B2C54.toInt())
    val duskLift = Color(0xFFBEAEDE.toInt())
    val onDuskLift = Color(0xFF251C36.toInt())
    val duskContainerDark = Color(0xFF3E3451.toInt())
    val onDuskContainerDark = Color(0xFFE4DDF3.toInt())

    val danger = Color(0xFFA54743.toInt())
    val onDanger = Color(0xFFFDF9F8.toInt())
    val dangerContainer = Color(0xFFFFE2E0.toInt())
    val onDangerContainer = Color(0xFF642724.toInt())
    val dangerLift = Color(0xFFE69089.toInt())
    val onDangerLift = Color(0xFF331513.toInt())
    val dangerContainerDark = Color(0xFF542C29.toInt())
    val onDangerContainerDark = Color(0xFFF8D9D7.toInt())

    val scrim = Color(0xFF0B111F.toInt())

    fun lightScheme(accent: DshAccent): ColorScheme {
        val n = NeutralTones.forAccent(accent)
        return lightColorScheme(
            primary = accent.seed,
            onPrimary = accent.onSeed,
            primaryContainer = accent.container,
            onPrimaryContainer = accent.onContainer,
            secondary = n.slate,
            onSecondary = Color.White,
            secondaryContainer = n.slateContainer,
            onSecondaryContainer = n.ink,
            tertiary = dusk,
            onTertiary = Color.White,
            tertiaryContainer = duskContainer,
            onTertiaryContainer = onDuskContainer,
            error = danger,
            onError = onDanger,
            errorContainer = dangerContainer,
            onErrorContainer = onDangerContainer,
            background = n.mist,
            onBackground = n.ink,
            surface = n.mist,
            onSurface = n.ink,
            surfaceVariant = n.mistHigh,
            onSurfaceVariant = n.inkMuted,
            surfaceDim = n.mistHighest,
            surfaceBright = n.mistLowest,
            surfaceContainerLowest = n.mistLowest,
            surfaceContainerLow = n.mistLow,
            surfaceContainer = n.mistContainer,
            surfaceContainerHigh = n.mistHigh,
            surfaceContainerHighest = n.mistHighest,
            surfaceTint = Color.Transparent,
            inverseSurface = n.inverseSurface,
            onInverseSurface = n.onInverseSurface,
            inversePrimary = accent.seedDark,
            outline = n.outlineLight,
            outlineVariant = n.ruleLight,
            scrim = n.scrim,
        )
    }

    fun darkScheme(accent: DshAccent): ColorScheme {
        val n = NeutralTones.forAccent(accent)
        return darkColorScheme(
            primary = accent.seedDark,
            onPrimary = accent.onSeedDark,
            primaryContainer = accent.containerDark,
            onPrimaryContainer = accent.onContainerDark,
            secondary = n.slateLift,
            onSecondary = n.onSlateLift,
            secondaryContainer = slateContainerDark,
            onSecondaryContainer = n.paper,
            tertiary = duskLift,
            onTertiary = onDuskLift,
            tertiaryContainer = duskContainerDark,
            onTertiaryContainer = onDuskContainerDark,
            error = dangerLift,
            onError = onDangerLift,
            errorContainer = dangerContainerDark,
            onErrorContainer = onDangerContainerDark,
            background = n.night,
            onBackground = n.paper,
            surface = n.night,
            onSurface = n.paper,
            surfaceVariant = n.nightHigh,
            onSurfaceVariant = n.paperMuted,
            surfaceDim = n.nightLowest,
            surfaceBright = n.nightHighest,
            surfaceContainerLowest = n.nightLowest,
            surfaceContainerLow = n.nightLow,
            surfaceContainer = n.nightContainer,
            surfaceContainerHigh = n.nightHigh,
            surfaceContainerHighest = n.nightHighest,
            surfaceTint = Color.Transparent,
            inverseSurface = n.paper,
            onInverseSurface = n.ink,
            inversePrimary = accent.seed,
            outline = n.outlineDark,
            outlineVariant = n.ruleDark,
            scrim = Color.Black,
        )
    }
}

/** Retinted neutral colour ladder matching `NeutralTones` in Flutter. */
@Immutable
data class NeutralTones(
    val mistTop: Color,
    val mistBottom: Color,
    val mist: Color,
    val mistLowest: Color,
    val mistLow: Color,
    val mistContainer: Color,
    val mistHigh: Color,
    val mistHighest: Color,
    val ink: Color,
    val inkMuted: Color,
    val inkFaint: Color,
    val inkGhost: Color,
    val outlineLight: Color,
    val ruleLight: Color,
    val shadowInk: Color,
    val slate: Color,
    val slateContainer: Color,
    val inverseSurface: Color,
    val onInverseSurface: Color,
    val scrim: Color,
    val codeWell: Color,
    val codeWellHeader: Color,
    val codeWellBorder: Color,
    val lineNumber: Color,
    val comment: Color,
    val nightTop: Color,
    val nightBottom: Color,
    val night: Color,
    val nightLowest: Color,
    val nightLow: Color,
    val nightContainer: Color,
    val nightHigh: Color,
    val nightHighest: Color,
    val paper: Color,
    val paperMuted: Color,
    val paperFaint: Color,
    val paperGhost: Color,
    val outlineDark: Color,
    val ruleDark: Color,
    val shadowNight: Color,
    val slateLift: Color,
    val onSlateLift: Color,
    val smoke: Color,
    val sheetDark: Color,
    val codeWellDark: Color,
    val codeWellHeaderDark: Color,
    val codeWellBorderDark: Color,
    val lineNumberDark: Color,
    val commentDark: Color,
    val terminal: Color,
    val terminalKey: Color,
) {
    companion object {
        const val BASE_HUE: Double = 266.0

        val DEFAULTS = NeutralTones(
            mistTop = DshPalette.mistTop,
            mistBottom = DshPalette.mistBottom,
            mist = DshPalette.mist,
            mistLowest = DshPalette.mistLowest,
            mistLow = DshPalette.mistLow,
            mistContainer = DshPalette.mistContainer,
            mistHigh = DshPalette.mistHigh,
            mistHighest = DshPalette.mistHighest,
            ink = DshPalette.ink,
            inkMuted = DshPalette.inkMuted,
            inkFaint = DshPalette.inkFaint,
            inkGhost = DshPalette.inkGhost,
            outlineLight = DshPalette.outlineLight,
            ruleLight = DshPalette.ruleLight,
            shadowInk = DshPalette.shadowInk,
            slate = DshPalette.slate,
            slateContainer = DshPalette.slateContainer,
            inverseSurface = Color(0xFF252A35.toInt()),
            onInverseSurface = Color(0xFFECEEF4.toInt()),
            scrim = DshPalette.scrim,
            codeWell = Color(0xFFEDF0F6.toInt()),
            codeWellHeader = Color(0xFFE7EBF3.toInt()),
            codeWellBorder = Color(0xFFDBDEE5.toInt()),
            lineNumber = Color(0xFF7D8088.toInt()),
            comment = Color(0xFF636975.toInt()),
            nightTop = DshPalette.nightTop,
            nightBottom = DshPalette.nightBottom,
            night = DshPalette.night,
            nightLowest = DshPalette.nightLowest,
            nightLow = DshPalette.nightLow,
            nightContainer = DshPalette.nightContainer,
            nightHigh = DshPalette.nightHigh,
            nightHighest = DshPalette.nightHighest,
            paper = DshPalette.paper,
            paperMuted = DshPalette.paperMuted,
            paperFaint = DshPalette.paperFaint,
            paperGhost = DshPalette.paperGhost,
            outlineDark = DshPalette.outlineDark,
            ruleDark = DshPalette.ruleDark,
            shadowNight = DshPalette.shadowNight,
            slateLift = DshPalette.slateLift,
            onSlateLift = DshPalette.onSlateLift,
            smoke = Color(0xFF292E39.toInt()),
            sheetDark = Color(0xFF232832.toInt()),
            codeWellDark = Color(0xFF14171E.toInt()),
            codeWellHeaderDark = Color(0xFF1A1E26.toInt()),
            codeWellBorderDark = Color(0xFF2F333A.toInt()),
            lineNumberDark = Color(0xFF71747D.toInt()),
            commentDark = Color(0xFF868C97.toInt()),
            terminal = Color(0xFF12151C.toInt()),
            terminalKey = Color(0xFF262A33.toInt()),
        )

        private val cache = LinkedHashMap<Pair<Double, Double>, NeutralTones>()

        fun forAccent(accent: DshAccent): NeutralTones =
            of(tintHue = accent.tintHue, tintChroma = accent.tintChroma)

        @Synchronized
        fun of(tintHue: Double, tintChroma: Double): NeutralTones {
            if (tintHue == BASE_HUE && tintChroma == 1.0) return DEFAULTS
            val key = tintHue to tintChroma
            cache[key]?.let { return it }
            if (cache.size > 32) cache.clear()
            val shift = tintHue - BASE_HUE
            fun t(c: Color): Color = Color(retintArgb(c.toArgb(), shift, tintChroma))
            val m = DEFAULTS
            return NeutralTones(
                mistTop = t(m.mistTop),
                mistBottom = t(m.mistBottom),
                mist = t(m.mist),
                mistLowest = t(m.mistLowest),
                mistLow = t(m.mistLow),
                mistContainer = t(m.mistContainer),
                mistHigh = t(m.mistHigh),
                mistHighest = t(m.mistHighest),
                ink = t(m.ink),
                inkMuted = t(m.inkMuted),
                inkFaint = t(m.inkFaint),
                inkGhost = t(m.inkGhost),
                outlineLight = t(m.outlineLight),
                ruleLight = t(m.ruleLight),
                shadowInk = t(m.shadowInk),
                slate = t(m.slate),
                slateContainer = t(m.slateContainer),
                inverseSurface = t(m.inverseSurface),
                onInverseSurface = t(m.onInverseSurface),
                scrim = t(m.scrim),
                codeWell = t(m.codeWell),
                codeWellHeader = t(m.codeWellHeader),
                codeWellBorder = t(m.codeWellBorder),
                lineNumber = t(m.lineNumber),
                comment = t(m.comment),
                nightTop = t(m.nightTop),
                nightBottom = t(m.nightBottom),
                night = t(m.night),
                nightLowest = t(m.nightLowest),
                nightLow = t(m.nightLow),
                nightContainer = t(m.nightContainer),
                nightHigh = t(m.nightHigh),
                nightHighest = t(m.nightHighest),
                paper = t(m.paper),
                paperMuted = t(m.paperMuted),
                paperFaint = t(m.paperFaint),
                paperGhost = t(m.paperGhost),
                outlineDark = t(m.outlineDark),
                ruleDark = t(m.ruleDark),
                shadowNight = t(m.shadowNight),
                slateLift = t(m.slateLift),
                onSlateLift = t(m.onSlateLift),
                smoke = t(m.smoke),
                sheetDark = t(m.sheetDark),
                codeWellDark = t(m.codeWellDark),
                codeWellHeaderDark = t(m.codeWellHeaderDark),
                codeWellBorderDark = t(m.codeWellBorderDark),
                lineNumberDark = t(m.lineNumberDark),
                commentDark = t(m.commentDark),
                terminal = t(m.terminal),
                terminalKey = t(m.terminalKey),
            ).also { cache[key] = it }
        }
    }
}

/** Accent specification matching `AppAccent` in Flutter. */
@Immutable
data class DshAccent(
    val id: String,
    val seed: Color,
    val pressed: Color,
    val container: Color,
    val onContainer: Color,
    val bubble: Color,
    val glow: Color,
    val seedDark: Color,
    val pressedDark: Color,
    val onSeedDark: Color,
    val containerDark: Color,
    val onContainerDark: Color,
    val bubbleDark: Color,
    val glowDark: Color,
    val tintHue: Double,
    val tintChroma: Double,
    val haze: Color,
    val hazeDark: Color,
    val onSeed: Color = Color.White,
) {
    fun seedFor(darkTheme: Boolean): Color = if (darkTheme) seedDark else seed

    companion object {
        const val CUSTOM_ID = "custom"
        const val WALLPAPER_ID = "wallpaper"
        const val MAX_CHROMA = 0.13
        const val LIGHT_SEED_L = 0.53
        const val DARK_LIFT = 0.234
        const val MIN_ON_SURFACE = 3.0
        const val MIN_TEXT = 4.5

        val MIST = DshAccent(
            id = "mist",
            seed = Color(0xFF4B67B4.toInt()),
            pressed = Color(0xFF3D569D.toInt()),
            container = Color(0xFFDEE8FF.toInt()),
            onContainer = Color(0xFF213262.toInt()),
            bubble = Color(0xFFD9E4FD.toInt()),
            glow = Color(0xFFABC3FC.toInt()),
            seedDark = Color(0xFF97B1F0.toInt()),
            pressedDark = Color(0xFF859EDC.toInt()),
            onSeedDark = Color(0xFF121C34.toInt()),
            containerDark = Color(0xFF2E3C5F.toInt()),
            onContainerDark = Color(0xFFD8E1F6.toInt()),
            bubbleDark = Color(0xFF293144.toInt()),
            glowDark = Color(0xFF51679D.toInt()),
            tintHue = NeutralTones.BASE_HUE,
            tintChroma = 1.0,
            haze = Color(0xFFD5CBEB.toInt()),
            hazeDark = Color(0xFF514765.toInt()),
        )

        val DAIQING = DshAccent(
            id = "daiqing",
            seed = Color(0xFF236185.toInt()),
            pressed = Color(0xFF145071.toInt()),
            container = Color(0xFFDBEAF5.toInt()),
            onContainer = Color(0xFF123950.toInt()),
            bubble = Color(0xFFD6E7F3.toInt()),
            glow = Color(0xFFA2CAE5.toInt()),
            seedDark = Color(0xFF8CB9D7.toInt()),
            pressedDark = Color(0xFF79A6C4.toInt()),
            onSeedDark = Color(0xFF0D1F2B.toInt()),
            containerDark = Color(0xFF274152.toInt()),
            onContainerDark = Color(0xFFD5E3ED.toInt()),
            bubbleDark = Color(0xFF26333C.toInt()),
            glowDark = Color(0xFF466E88.toInt()),
            tintHue = 238.0,
            tintChroma = 0.9,
            haze = Color(0xFFC7D0EC.toInt()),
            hazeDark = Color(0xFF444C66.toInt()),
        )

        val DUSK = DshAccent(
            id = "dusk",
            seed = Color(0xFF726291.toInt()),
            pressed = Color(0xFF61517D.toInt()),
            container = Color(0xFFEAE5F4.toInt()),
            onContainer = Color(0xFF392F4C.toInt()),
            bubble = Color(0xFFE6E1F1.toInt()),
            glow = Color(0xFFC8BDE1.toInt()),
            seedDark = Color(0xFFB8ABD2.toInt()),
            pressedDark = Color(0xFFA598BF.toInt()),
            onSeedDark = Color(0xFF1F1A29.toInt()),
            containerDark = Color(0xFF40394F.toInt()),
            onContainerDark = Color(0xFFE2DEEC.toInt()),
            bubbleDark = Color(0xFF332F3B.toInt()),
            glowDark = Color(0xFF6D6284.toInt()),
            tintHue = 295.0,
            tintChroma = 0.85,
            haze = Color(0xFFE6C7D7.toInt()),
            hazeDark = Color(0xFF5F4353.toInt()),
        )

        val TURQUOISE = DshAccent(
            id = "turquoise",
            seed = Color(0xFF34766F.toInt()),
            pressed = Color(0xFF296760.toInt()),
            container = Color(0xFFDBECE9.toInt()),
            onContainer = Color(0xFF123D39.toInt()),
            bubble = Color(0xFFD6E8E6.toInt()),
            glow = Color(0xFFA3CEC8.toInt()),
            seedDark = Color(0xFF8DBEB7.toInt()),
            pressedDark = Color(0xFF7BABA4.toInt()),
            onSeedDark = Color(0xFF0D211F.toInt()),
            containerDark = Color(0xFF274340.toInt()),
            onContainerDark = Color(0xFFD6E5E2.toInt()),
            bubbleDark = Color(0xFF263533.toInt()),
            glowDark = Color(0xFF47726D.toInt()),
            tintHue = 190.0,
            tintChroma = 0.7,
            haze = Color(0xFFB9D7E3.toInt()),
            hazeDark = Color(0xFF34525E.toInt()),
        )

        val AMBER = DshAccent(
            id = "amber",
            seed = Color(0xFF8D6636.toInt()),
            pressed = Color(0xFF7A5528.toInt()),
            container = Color(0xFFF2E6D9.toInt()),
            onContainer = Color(0xFF483011.toInt()),
            bubble = Color(0xFFEEE2D3.toInt()),
            glow = Color(0xFFDCBE9D.toInt()),
            seedDark = Color(0xFFCCAC87.toInt()),
            pressedDark = Color(0xFFB99975.toInt()),
            onSeedDark = Color(0xFF271A0C.toInt()),
            containerDark = Color(0xFF4C3A25.toInt()),
            onContainerDark = Color(0xFFEADFD3.toInt()),
            bubbleDark = Color(0xFF392F24.toInt()),
            glowDark = Color(0xFF7F6343.toInt()),
            tintHue = 75.0,
            tintChroma = 0.75,
            haze = Color(0xFFEAC8C1.toInt()),
            hazeDark = Color(0xFF64443D.toInt()),
        )

        val GRAPHITE = DshAccent(
            id = "graphite",
            seed = Color(0xFF2C2E32.toInt()),
            pressed = Color(0xFF1D1F23.toInt()),
            container = Color(0xFFE3E6EC.toInt()),
            onContainer = Color(0xFF2C2E32.toInt()),
            bubble = Color(0xFFE0E3E8.toInt()),
            glow = Color(0xFFBBBEC3.toInt()),
            seedDark = Color(0xFFE5E8ED.toInt()),
            pressedDark = Color(0xFFCED1D6.toInt()),
            onSeedDark = Color(0xFF191B1E.toInt()),
            containerDark = Color(0xFF3B3D41.toInt()),
            onContainerDark = Color(0xFFDEE1E7.toInt()),
            bubbleDark = Color(0xFF2E3034.toInt()),
            glowDark = Color(0xFF616368.toInt()),
            tintHue = 262.0,
            tintChroma = 0.25,
            haze = Color(0xFFCED1D6.toInt()),
            hazeDark = Color(0xFF4A4D52.toInt()),
        )

        val PRESETS: List<DshAccent> = listOf(MIST, DAIQING, DUSK, TURQUOISE, AMBER, GRAPHITE)

        fun preset(id: String?): DshAccent = PRESETS.firstOrNull { it.id == id } ?: MIST

        /** Adjusts [start]'s lightness along OKLCH until it meets WCAG AA contrast targets. */
        fun guardArgb(
            start: Oklch,
            darkTheme: Boolean,
            surfaceArgb: Int,
            onAccentArgb: Int,
        ): Int {
            fun ok(argb: Int): Boolean =
                contrastRatioArgb(argb, surfaceArgb) >= MIN_ON_SURFACE &&
                    contrastRatioArgb(onAccentArgb, argb) >= MIN_TEXT

            val initial = start.toArgb()
            if (ok(initial)) return initial
            var pass = if (darkTheme) 1.0 else 0.0
            var fail = start.l
            repeat(24) {
                val mid = (pass + fail) / 2.0
                if (ok(start.copy(l = mid).toArgb())) {
                    pass = mid
                } else {
                    fail = mid
                }
            }
            return start.copy(l = pass).toArgb()
        }

        /** Derives a full light/dark [DshAccent] from any seed colour using OKLCH rules. */
        fun derive(seedArgb: Int, id: String = CUSTOM_ID): DshAccent {
            val o = Oklch.fromArgb(seedArgb)
            val c = min(o.c, MAX_CHROMA)
            val h = o.h
            val k = min(1.0, c / 0.1255)
            val tintChroma = 0.8 * k
            val shift = h - NeutralTones.BASE_HUE
            val mistHighest = retintArgb(0xFFDFE4EE.toInt(), shift, tintChroma)
            val nightHighest = retintArgb(0xFF343944.toInt(), shift, tintChroma)
            fun tone(l: Double, ratio: Double): Int = Oklch(l, c * ratio, h).toArgb()

            val onSeedDark = tone(0.231, 0.39)
            val lightL = o.l.coerceIn(0.30, 0.60)
            val seed = guardArgb(
                start = Oklch(lightL, c, h),
                darkTheme = false,
                surfaceArgb = mistHighest,
                onAccentArgb = 0xFFFFFFFF.toInt(),
            )
            val seedDark = guardArgb(
                start = Oklch(min(0.93, lightL + DARK_LIFT), c * 0.76, h),
                darkTheme = true,
                surfaceArgb = nightHighest,
                onAccentArgb = onSeedDark,
            )
            val sl = Oklch.fromArgb(seed).l
            val sdl = Oklch.fromArgb(seedDark).l
            return DshAccent(
                id = id,
                seed = Color(seed),
                pressed = Color(tone(sl - 0.06, 0.95)),
                container = Color(tone(0.93, 0.26)),
                onContainer = Color(tone(0.33, 0.70)),
                bubble = Color(tone(0.918, 0.29)),
                glow = Color(tone(0.819, 0.68)),
                seedDark = Color(seedDark),
                pressedDark = Color(tone(sdl - 0.06, 0.76)),
                onSeedDark = Color(onSeedDark),
                containerDark = Color(tone(0.361, 0.51)),
                onContainerDark = Color(tone(0.909, 0.24)),
                bubbleDark = Color(tone(0.314, 0.29)),
                glowDark = Color(tone(0.52, 0.72)),
                tintHue = h,
                tintChroma = tintChroma,
                haze = Color(Oklch(0.86, 0.045 * k, Oklch.normalizeHue(h + 33.0)).toArgb()),
                hazeDark = Color(Oklch(0.42, 0.05 * k, Oklch.normalizeHue(h + 33.0)).toArgb()),
            )
        }

        fun fromThemePack(pack: ThemePack): DshAccent {
            val p = pack.palette
            if (p.seed == ThemePack.PAPER.palette.seed && p.seedDark == ThemePack.PAPER.palette.seedDark) {
                return DshAccent(
                    id = pack.id,
                    seed = Color(p.seed),
                    pressed = Color(0xFF873927.toInt()),
                    container = Color(p.light.primaryContainer ?: 0xFFF5E4DA.toInt()),
                    onContainer = Color(p.light.onPrimaryContainer ?: 0xFF52271D.toInt()),
                    bubble = Color(p.light.userBubble ?: 0xFFECE8E2.toInt()),
                    glow = Color(p.light.glowPrimary ?: 0xFFD7A790.toInt()),
                    seedDark = Color(p.seedDark ?: 0xFFE4A58C.toInt()),
                    pressedDark = Color(0xFFD39178.toInt()),
                    onSeedDark = Color(0xFF321C16.toInt()),
                    containerDark = Color(p.dark.primaryContainer ?: 0xFF4F352C.toInt()),
                    onContainerDark = Color(p.dark.onPrimaryContainer ?: 0xFFF1DFD5.toInt()),
                    bubbleDark = Color(p.dark.userBubble ?: 0xFF36322E.toInt()),
                    glowDark = Color(p.dark.glowPrimary ?: 0xFF845442.toInt()),
                    tintHue = p.tintHue ?: 74.0,
                    tintChroma = p.tintChroma,
                    haze = Color(p.light.glowSecondary ?: 0xFFECD4A9.toInt()),
                    hazeDark = Color(p.dark.glowSecondary ?: 0xFF624939.toInt()),
                )
            }
            val derived = derive(p.seed, id = pack.id)
            return DshAccent(
                id = pack.id,
                seed = p.light.primary?.let { Color(it) } ?: derived.seed,
                pressed = derived.pressed,
                container = p.light.primaryContainer?.let { Color(it) } ?: derived.container,
                onContainer = p.light.onPrimaryContainer?.let { Color(it) } ?: derived.onContainer,
                bubble = p.light.userBubble?.let { Color(it) } ?: derived.bubble,
                glow = p.light.glowPrimary?.let { Color(it) } ?: derived.glow,
                seedDark = (p.dark.primary ?: p.seedDark)?.let { Color(it) } ?: derived.seedDark,
                pressedDark = derived.pressedDark,
                onSeedDark = p.dark.onPrimary?.let { Color(it) } ?: derived.onSeedDark,
                containerDark = p.dark.primaryContainer?.let { Color(it) } ?: derived.containerDark,
                onContainerDark = p.dark.onPrimaryContainer?.let { Color(it) } ?: derived.onContainerDark,
                bubbleDark = p.dark.userBubble?.let { Color(it) } ?: derived.bubbleDark,
                glowDark = p.dark.glowPrimary?.let { Color(it) } ?: derived.glowDark,
                tintHue = p.tintHue ?: derived.tintHue,
                tintChroma = p.tintChroma,
                haze = p.light.glowSecondary?.let { Color(it) } ?: derived.haze,
                hazeDark = p.dark.glowSecondary?.let { Color(it) } ?: derived.hazeDark,
            )
        }
    }
}

/** Semantic colour extension matching `DshColors` in Flutter. */
@Immutable
data class DshColors(
    val textTertiary: Color,
    val textDisabled: Color,
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val danger: Color,
    val onDanger: Color,
    val dangerContainer: Color,
    val onDangerContainer: Color,
    val info: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,
    val diffAddBg: Color,
    val diffAddFg: Color,
    val diffDelBg: Color,
    val diffDelFg: Color,
    val diffHunkFg: Color,
    val codeWellBg: Color,
    val codeWellHeader: Color,
    val codeWellFg: Color,
    val codeWellBorder: Color,
    val lineNumberFg: Color,
    val ansi: List<Color>,
    val identity: List<Color>,
    val onIdentity: List<Color>,
    val toolContainers: List<Color>,
    val onToolContainers: List<Color>,
) {
    fun tool(tone: ToolTone): Pair<Color, Color> =
        toolContainers[tone.ordinal] to onToolContainers[tone.ordinal]

    companion object {
        /** Stable FNV-1a bucket index matching `DshColors.identityIndex`. */
        fun identityIndex(key: String, slots: Int = 8): Int {
            var hash = 0x811c9dc5L
            for (ch in key) {
                hash = hash xor ch.code.toLong()
                hash = (hash * 0x01000193L) and 0xFFFFFFFFL
            }
            return (hash % slots).toInt()
        }

        val LIGHT = DshColors(
            textTertiary = Color(0xFF646974.toInt()),
            textDisabled = Color(0xFFA1A5AC.toInt()),
            success = Color(0xFF337250.toInt()),
            onSuccess = Color(0xFFF7FBF9.toInt()),
            successContainer = Color(0xFFD9F0E1.toInt()),
            onSuccessContainer = Color(0xFF153F29.toInt()),
            warning = Color(0xFF936123.toInt()),
            onWarning = Color(0xFFFCFAF6.toInt()),
            warningContainer = Color(0xFFF9E9CE.toInt()),
            onWarningContainer = Color(0xFF55350D.toInt()),
            danger = Color(0xFFA54743.toInt()),
            onDanger = Color(0xFFFDF9F8.toInt()),
            dangerContainer = Color(0xFFFFE2E0.toInt()),
            onDangerContainer = Color(0xFF642724.toInt()),
            info = Color(0xFF2971A7.toInt()),
            infoContainer = Color(0xFFDBECFC.toInt()),
            onInfoContainer = Color(0xFF123B5A.toInt()),
            diffAddBg = Color(0xFFDCF4E3.toInt()),
            diffAddFg = Color(0xFF1F613C.toInt()),
            diffDelBg = Color(0xFFFFE4E2.toInt()),
            diffDelFg = Color(0xFF923A37.toInt()),
            diffHunkFg = Color(0xFF4F5562.toInt()),
            codeWellBg = Color(0xFFEDF0F6.toInt()),
            codeWellHeader = Color(0xFFE7EBF3.toInt()),
            codeWellFg = Color(0xFF1E232E.toInt()),
            codeWellBorder = Color(0xFFDBDEE5.toInt()),
            lineNumberFg = Color(0xFF7D8088.toInt()),
            ansi = listOf(
                Color(0xFF1E232E.toInt()),
                Color(0xFF903C39.toInt()),
                Color(0xFF1B6C36.toInt()),
                Color(0xFF775300.toInt()),
                Color(0xFF2E5A9A.toInt()),
                Color(0xFF774382.toInt()),
                Color(0xFF006770.toInt()),
                Color(0xFF494D55.toInt()),
                Color(0xFF666970.toInt()),
                Color(0xFFA14B46.toInt()),
                Color(0xFF2D7B44.toInt()),
                Color(0xFF876114.toInt()),
                Color(0xFF3C69AA.toInt()),
                Color(0xFF865192.toInt()),
                Color(0xFF007781.toInt()),
                Color(0xFF2A2E36.toInt()),
            ),
            identity = listOf(
                Color(0xFFDAECFF.toInt()),
                Color(0xFFE9E6FF.toInt()),
                Color(0xFFF9E1F3.toInt()),
                Color(0xFFFFE2E0.toInt()),
                Color(0xFFF8E6D1.toInt()),
                Color(0xFFE0EFD8.toInt()),
                Color(0xFFD3F1E9.toInt()),
                Color(0xFFD1F0F8.toInt()),
            ),
            onIdentity = listOf(
                Color(0xFF173F65.toInt()),
                Color(0xFF3E3463.toInt()),
                Color(0xFF562B4E.toInt()),
                Color(0xFF602A2A.toInt()),
                Color(0xFF563500.toInt()),
                Color(0xFF2A4618.toInt()),
                Color(0xFF00483D.toInt()),
                Color(0xFF004552.toInt()),
            ),
            toolContainers = listOf(
                Color(0xFFE6EAF2.toInt()),
                Color(0xFFDAECFF.toInt()),
                Color(0xFFFAE6CD.toInt()),
                Color(0xFFEDE5FE.toInt()),
                Color(0xFFD7F1E2.toInt()),
                Color(0xFFF9E2F0.toInt()),
                Color(0xFFD0F1F0.toInt()),
                Color(0xFFE7E9EF.toInt()),
            ),
            onToolContainers = listOf(
                Color(0xFF343D51.toInt()),
                Color(0xFF173F65.toInt()),
                Color(0xFF543600.toInt()),
                Color(0xFF443261.toInt()),
                Color(0xFF034A2E.toInt()),
                Color(0xFF582B4A.toInt()),
                Color(0xFF004747.toInt()),
                Color(0xFF363D4C.toInt()),
            ),
        )

        val DARK = DshColors(
            textTertiary = Color(0xFF9A9EA9.toInt()),
            textDisabled = Color(0xFF656971.toInt()),
            success = Color(0xFF8BCCA6.toInt()),
            onSuccess = Color(0xFF0C2518.toInt()),
            successContainer = Color(0xFF233F2F.toInt()),
            onSuccessContainer = Color(0xFFC9E7D4.toInt()),
            warning = Color(0xFFE6BD7C.toInt()),
            onWarning = Color(0xFF2F1E06.toInt()),
            warningContainer = Color(0xFF4C371D.toInt()),
            onWarningContainer = Color(0xFFF4E2C3.toInt()),
            danger = Color(0xFFE69089.toInt()),
            onDanger = Color(0xFF331513.toInt()),
            dangerContainer = Color(0xFF542C29.toInt()),
            onDangerContainer = Color(0xFFF8D9D7.toInt()),
            info = Color(0xFF8CBDE8.toInt()),
            infoContainer = Color(0xFF253C4F.toInt()),
            onInfoContainer = Color(0xFFD1E4F4.toInt()),
            diffAddBg = Color(0xFF1C3424.toInt()),
            diffAddFg = Color(0xFF98D5AC.toInt()),
            diffDelBg = Color(0xFF422423.toInt()),
            diffDelFg = Color(0xFFF2A7A1.toInt()),
            diffHunkFg = Color(0xFFB6BBC5.toInt()),
            codeWellBg = Color(0xFF14171E.toInt()),
            codeWellHeader = Color(0xFF1A1E26.toInt()),
            codeWellFg = Color(0xFFE6E9F0.toInt()),
            codeWellBorder = Color(0xFF2F333A.toInt()),
            lineNumberFg = Color(0xFF71747D.toInt()),
            ansi = listOf(
                Color(0xFF7C8089.toInt()),
                Color(0xFFDE958E.toInt()),
                Color(0xFF81BB8D.toInt()),
                Color(0xFFC9A567.toInt()),
                Color(0xFF87ADE4.toInt()),
                Color(0xFFC499CE.toInt()),
                Color(0xFF5DBBC6.toInt()),
                Color(0xFFCED1D8.toInt()),
                Color(0xFF9A9EA7.toInt()),
                Color(0xFFF9AEA7.toInt()),
                Color(0xFF9AD5A5.toInt()),
                Color(0xFFE3BE80.toInt()),
                Color(0xFFA0C6FF.toInt()),
                Color(0xFFDEB2E9.toInt()),
                Color(0xFF78D5E0.toInt()),
                Color(0xFFF0F2F6.toInt()),
            ),
            identity = listOf(
                Color(0xFF243A50.toInt()),
                Color(0xFF38334F.toInt()),
                Color(0xFF472E42.toInt()),
                Color(0xFF4E2E2D.toInt()),
                Color(0xFF47341A.toInt()),
                Color(0xFF2D3E24.toInt()),
                Color(0xFF174038.toInt()),
                Color(0xFF153E47.toInt()),
            ),
            onIdentity = listOf(
                Color(0xFFC5DEF8.toInt()),
                Color(0xFFDBD6F7.toInt()),
                Color(0xFFEFD0E7.toInt()),
                Color(0xFFF7D0CD.toInt()),
                Color(0xFFEED7BB.toInt()),
                Color(0xFFCEE2C4.toInt()),
                Color(0xFFBCE5DB.toInt()),
                Color(0xFFBAE3ED.toInt()),
            ),
            toolContainers = listOf(
                Color(0xFF303540.toInt()),
                Color(0xFF21374E.toInt()),
                Color(0xFF443116.toInt()),
                Color(0xFF39304B.toInt()),
                Color(0xFF1D3D2D.toInt()),
                Color(0xFF452C3D.toInt()),
                Color(0xFF0F3D3D.toInt()),
                Color(0xFF32353D.toInt()),
            ),
            onToolContainers = listOf(
                Color(0xFFD1D8E5.toInt()),
                Color(0xFFC0DBF8.toInt()),
                Color(0xFFEBD3B4.toInt()),
                Color(0xFFDCD1F3.toInt()),
                Color(0xFFBDE2CD.toInt()),
                Color(0xFFEDCCE1.toInt()),
                Color(0xFFB3E2E1.toInt()),
                Color(0xFFD3D7E1.toInt()),
            ),
        )

        fun forAccent(darkTheme: Boolean, accent: DshAccent): DshColors {
            val base = if (darkTheme) DARK else LIGHT
            val n = NeutralTones.forAccent(accent)
            if (n === NeutralTones.DEFAULTS) return base
            return if (darkTheme) {
                base.copy(
                    textTertiary = n.paperFaint,
                    textDisabled = n.paperGhost,
                    diffHunkFg = n.paperMuted,
                    codeWellBg = n.codeWellDark,
                    codeWellHeader = n.codeWellHeaderDark,
                    codeWellFg = n.paper,
                    codeWellBorder = n.codeWellBorderDark,
                    lineNumberFg = n.lineNumberDark,
                )
            } else {
                base.copy(
                    textTertiary = n.inkFaint,
                    textDisabled = n.inkGhost,
                    diffHunkFg = n.inkMuted,
                    codeWellBg = n.codeWell,
                    codeWellHeader = n.codeWellHeader,
                    codeWellFg = n.ink,
                    codeWellBorder = n.codeWellBorder,
                    lineNumberFg = n.lineNumber,
                )
            }
        }
    }
}

/** Applies a theme pack's brightness-specific colour overrides to a Material 3 [ColorScheme]. */
fun applyThemePackScheme(base: ColorScheme, pack: ThemePack?, darkTheme: Boolean): ColorScheme {
    if (pack == null) return base
    val o = if (darkTheme) pack.palette.dark else pack.palette.light
    if (o.isEmpty) return base
    return base.copy(
        primary = o.primary?.let { Color(it) } ?: base.primary,
        onPrimary = o.onPrimary?.let { Color(it) } ?: base.onPrimary,
        primaryContainer = o.primaryContainer?.let { Color(it) } ?: base.primaryContainer,
        onPrimaryContainer = o.onPrimaryContainer?.let { Color(it) } ?: base.onPrimaryContainer,
        surface = o.surface?.let { Color(it) } ?: base.surface,
        background = o.surface?.let { Color(it) } ?: base.background,
        onSurface = o.onSurface?.let { Color(it) } ?: base.onSurface,
        onBackground = o.onSurface?.let { Color(it) } ?: base.onBackground,
        onSurfaceVariant = o.onSurfaceVariant?.let { Color(it) } ?: base.onSurfaceVariant,
        outline = o.outline?.let { Color(it) } ?: base.outline,
        outlineVariant = o.outlineVariant?.let { Color(it) } ?: base.outlineVariant,
    )
}

/** Applies a theme pack's brightness-specific overrides to semantic [DshColors]. */
fun applyThemePackColors(base: DshColors, pack: ThemePack?, darkTheme: Boolean): DshColors {
    if (pack == null) return base
    val o = if (darkTheme) pack.palette.dark else pack.palette.light
    if (o.isEmpty) return base
    return base.copy(
        codeWellBg = o.codeWellBg?.let { Color(it) } ?: base.codeWellBg,
        codeWellHeader = o.codeWellHeader?.let { Color(it) } ?: base.codeWellHeader,
        codeWellFg = o.codeWellFg?.let { Color(it) } ?: base.codeWellFg,
        codeWellBorder = o.codeWellBorder?.let { Color(it) } ?: base.codeWellBorder,
        textTertiary = o.textTertiary?.let { Color(it) } ?: base.textTertiary,
        success = o.success?.let { Color(it) } ?: base.success,
        warning = o.warning?.let { Color(it) } ?: base.warning,
        danger = o.danger?.let { Color(it) } ?: base.danger,
        info = o.info?.let { Color(it) } ?: base.info,
    )
}

fun contrastRatio(a: Color, b: Color): Double = contrastRatioArgb(a.toArgb(), b.toArgb())
