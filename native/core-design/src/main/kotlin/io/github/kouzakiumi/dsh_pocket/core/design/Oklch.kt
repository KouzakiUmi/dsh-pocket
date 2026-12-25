package io.github.kouzakiumi.dsh_pocket.core.design

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * OKLCH colour representation (lightness [l] in 0..1, chroma [c] >= 0, hue [h] in degrees).
 *
 * All palette derivations and neutral retinting share the same perceptual lightness scale
 * so text contrast stays consistent across accents.
 */
data class Oklch(
    val l: Double,
    val c: Double,
    val h: Double,
) {
    fun toArgb(alpha: Double = 1.0): Int {
        val clampedL = l.coerceIn(0.0, 1.0)
        var chroma = max(0.0, c)
        var rgb = toLinearRgb(clampedL, chroma, h)
        if (!inGamut(rgb)) {
            var lo = 0.0
            var hi = chroma
            repeat(24) {
                val mid = (lo + hi) / 2.0
                if (inGamut(toLinearRgb(clampedL, mid, h))) {
                    lo = mid
                } else {
                    hi = mid
                }
            }
            chroma = lo
            rgb = toLinearRgb(clampedL, chroma, h)
        }
        val a = (alpha.coerceIn(0.0, 1.0) * 255.0).roundToInt().coerceIn(0, 255)
        val r = (toGamma(rgb.first.coerceIn(0.0, 1.0)) * 255.0).roundToInt().coerceIn(0, 255)
        val g = (toGamma(rgb.second.coerceIn(0.0, 1.0)) * 255.0).roundToInt().coerceIn(0, 255)
        val b = (toGamma(rgb.third.coerceIn(0.0, 1.0)) * 255.0).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    companion object {
        fun fromArgb(argb: Int): Oklch {
            val r = toLinear(((argb ushr 16) and 0xFF) / 255.0)
            val g = toLinear(((argb ushr 8) and 0xFF) / 255.0)
            val b = toLinear((argb and 0xFF) / 255.0)
            val lp = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
            val mp = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
            val sp = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
            val l = 0.2104542553 * lp + 0.7936177850 * mp - 0.0040720468 * sp
            val a = 1.9779984951 * lp - 2.4285922050 * mp + 0.4505937099 * sp
            val bb = 0.0259040371 * lp + 0.7827717662 * mp - 0.8086757660 * sp
            val c = sqrt(a * a + bb * bb)
            val h = normalizeHue(atan2(bb, a) * 180.0 / PI)
            return Oklch(l, c, h)
        }

        private fun toLinearRgb(l: Double, c: Double, h: Double): Triple<Double, Double, Double> {
            val rad = h * PI / 180.0
            val a = c * cos(rad)
            val b = c * sin(rad)
            val lp = l + 0.3963377774 * a + 0.2158037573 * b
            val mp = l - 0.1055613458 * a - 0.0638541728 * b
            val sp = l - 0.0894841775 * a - 1.2914855480 * b
            val l3 = lp * lp * lp
            val m3 = mp * mp * mp
            val s3 = sp * sp * sp
            return Triple(
                4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3,
                -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3,
                -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3,
            )
        }

        private fun inGamut(rgb: Triple<Double, Double, Double>): Boolean {
            val eps = 1e-4
            return rgb.first >= -eps && rgb.first <= 1.0 + eps &&
                rgb.second >= -eps && rgb.second <= 1.0 + eps &&
                rgb.third >= -eps && rgb.third <= 1.0 + eps
        }

        internal fun normalizeHue(degrees: Double): Double {
            val mod = degrees % 360.0
            return if (mod < 0.0) mod + 360.0 else mod
        }

        internal fun toLinear(channel: Double): Double =
            if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

        private fun toGamma(channel: Double): Double =
            if (channel <= 0.0031308) 12.92 * channel else 1.055 * channel.pow(1.0 / 2.4) - 0.055
    }
}

/** Shifts hue and scales chroma while preserving lightness and alpha. */
fun retintArgb(argb: Int, hueShift: Double, chromaScale: Double): Int {
    if (hueShift == 0.0 && chromaScale == 1.0) return argb
    val alpha = ((argb ushr 24) and 0xFF) / 255.0
    val o = Oklch.fromArgb(argb)
    return Oklch(o.l, o.c * chromaScale, Oklch.normalizeHue(o.h + hueShift)).toArgb(alpha)
}

/** Alpha-composites [foreground] over [background] in sRGB space. */
fun alphaBlendArgb(foreground: Int, background: Int): Int {
    val fa = ((foreground ushr 24) and 0xFF) / 255.0
    val ba = ((background ushr 24) and 0xFF) / 255.0
    val outA = fa + ba * (1.0 - fa)
    if (outA <= 0.0) return 0
    fun blend(shift: Int): Int {
        val fc = ((foreground ushr shift) and 0xFF) / 255.0
        val bc = ((background ushr shift) and 0xFF) / 255.0
        val c = (fc * fa + bc * ba * (1.0 - fa)) / outA
        return (c * 255.0).roundToInt().coerceIn(0, 255)
    }
    val a = (outA * 255.0).roundToInt().coerceIn(0, 255)
    return (a shl 24) or (blend(16) shl 16) or (blend(8) shl 8) or blend(0)
}

/** Replaces the alpha channel of [argb] with [alpha] in 0..1. */
fun withAlphaArgb(argb: Int, alpha: Double): Int {
    val a = (alpha.coerceIn(0.0, 1.0) * 255.0).roundToInt().coerceIn(0, 255)
    return (a shl 24) or (argb and 0x00FFFFFF)
}

/** Linear interpolation between two ARGB colours. */
fun lerpArgb(a: Int, b: Int, t: Double): Int {
    val clamped = t.coerceIn(0.0, 1.0)
    fun ch(shift: Int): Int {
        val ca = (a ushr shift) and 0xFF
        val cb = (b ushr shift) and 0xFF
        return (ca + (cb - ca) * clamped).roundToInt().coerceIn(0, 255)
    }
    return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/** Relative WCAG 2.x luminance for an opaque sRGB ARGB colour. */
fun relativeLuminanceArgb(argb: Int): Double {
    val r = Oklch.toLinear(((argb ushr 16) and 0xFF) / 255.0)
    val g = Oklch.toLinear(((argb ushr 8) and 0xFF) / 255.0)
    val b = Oklch.toLinear((argb and 0xFF) / 255.0)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

/** WCAG 2.x contrast ratio between two sRGB ARGB colours (1.0 .. 21.0). */
fun contrastRatioArgb(a: Int, b: Int): Double {
    val la = relativeLuminanceArgb(a)
    val lb = relativeLuminanceArgb(b)
    val hi = max(la, lb)
    val lo = min(la, lb)
    return (hi + 0.05) / (lo + 0.05)
}

internal fun closeDouble(a: Double, b: Double, eps: Double = 1e-6): Boolean = abs(a - b) <= eps
