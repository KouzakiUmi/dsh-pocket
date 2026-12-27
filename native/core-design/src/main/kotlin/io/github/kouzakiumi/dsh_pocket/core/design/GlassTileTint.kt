package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import kotlin.math.*

/** GlassTint from feature_tile.dart. Use the painted Mist hue for each brightness. */
internal fun glassTint(target: Color, dark: Boolean): ColorFilter? {
    val original = if (dark) Color(0xff97b1f0) else Color(0xff4b67b4)
    val saturation = (chroma(target) / chroma(original)).coerceIn(.3, 1.0)
    val rgb = floatArrayOf(original.red, original.green, original.blue)
    val wanted = hue(target)
    fun miss(angle: Double): Double {
        val filter = tileMatrix(angle, saturation)
        fun channel(row: Int) = (0..2).sumOf { filter[row * 5 + it].toDouble() * rgb[it] }.coerceIn(0.0, 1.0).toFloat()
        val distance = abs(hue(Color(channel(0), channel(1), channel(2))) - wanted) % 360.0
        return min(distance, 360.0 - distance)
    }
    val high = maxOf(target.red, target.green, target.blue)
    val low = minOf(target.red, target.green, target.blue)
    val grey = high == low || high - low < .02 * (1 - abs(high + low - 1))
    var best = if (grey) 0.0 else wanted - hue(original)
    if (!grey) {
        var error = miss(best)
        fun tryAngle(value: Double) {
            val next = miss(value)
            if (next < error) {
                error = next
                best = value
            }
        }
        var step = 8.0
        while (step >= .05) {
            val before = best
            tryAngle(before - step)
            tryAngle(before + step)
            step *= .5
        }
        for (angle in -180 until 180 step 10) {
            if (error <= 2.0) break
            tryAngle(angle.toDouble())
        }
    }
    if (abs(best) < 1 && saturation > .98) return null
    return ColorFilter.colorMatrix(ColorMatrix(tileMatrix(best, saturation)))
}

private fun hue(color: Color): Double {
    val r = color.red.toDouble()
    val g = color.green.toDouble()
    val b = color.blue.toDouble()
    val hi = maxOf(r, g, b)
    val span = hi - minOf(r, g, b)
    if (span == 0.0) return 0.0
    val turn = when (hi) {
        r -> (g - b) / span
        g -> (b - r) / span + 2
        else -> (r - g) / span + 4
    }
    return (turn * 60 + 360) % 360
}

private fun chroma(color: Color): Double {
    fun linear(c: Float) = if (c <= .04045) c / 12.92 else ((c + .055) / 1.055).pow(2.4)
    val r = linear(color.red)
    val g = linear(color.green)
    val b = linear(color.blue)
    val l = Math.cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b)
    val m = Math.cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b)
    val s = Math.cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b)
    return hypot(1.9779984951 * l - 2.4285922050 * m + .4505937099 * s,
        .0259040371 * l + .7827717662 * m - .8086757660 * s)
}

private fun tileMatrix(degrees: Double, saturation: Double): FloatArray {
    val c = cos(degrees * PI / 180)
    val s = sin(degrees * PI / 180)
    val luminance = doubleArrayOf(.213, .715, .072)
    val hue = doubleArrayOf(
        .213 + c * .787 - s * .213, .715 - c * .715 - s * .715, .072 - c * .072 + s * .928,
        .213 - c * .213 + s * .143, .715 + c * .285 + s * .140, .072 - c * .072 - s * .283,
        .213 - c * .213 - s * .787, .715 - c * .715 + s * .715, .072 + c * .928 + s * .072,
    )
    return FloatArray(20).apply {
        this[18] = 1f
        for (row in 0..2) for (col in 0..2) {
            this[row * 5 + col] = (0..2).sumOf { i ->
                hue[row * 3 + i] * (luminance[col] * (1 - saturation) + if (i == col) saturation else 0.0)
            }.toFloat()
        }
    }
}
