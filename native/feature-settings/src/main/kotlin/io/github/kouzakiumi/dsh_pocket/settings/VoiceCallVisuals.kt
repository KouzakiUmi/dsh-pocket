package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class CallPalette(primary: Color, dark: Boolean) {
    private val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(primary.toArgb(), it) }
    private val light = if (dark) .74f else .70f
    private val brightness = hsv[2] * (1 - hsv[1] / 2)
    private val saturation = (if (brightness <= 0f || brightness >= 1f) 0f
        else (hsv[2] - brightness) / minOf(brightness, 1 - brightness) * .62f).coerceIn(.28f, .50f)
    private fun tone(shift: Float, sat: Float, lum: Float) = Color.hsl((hsv[0] + shift + 360f) % 360f, sat, lum)
    val tones = listOf(tone(-34f, saturation * .9f, light + .05f), tone(-12f, saturation, light),
        tone(0f, saturation * 1.1f, light - .05f), tone(16f, saturation, light + .02f),
        tone(38f, saturation * .85f, light + .07f))
    val field = if (dark) tone(0f, .30f, .05f) else tone(0f, .28f, .965f)
}

internal fun callImage(directory: File, path: String): File? {
    if (path.isBlank()) return null
    val file = File(path)
    return file.takeIf {
        it.isAbsolute && it.name.startsWith("backdrop-") && it.canonicalFile == it &&
            it.parentFile == File(directory.canonicalFile, "call") && it.isFile && it.length() in 1..(30L * 1024 * 1024)
    }
}

@Composable
internal fun CallBackdrop(choices: CallChoices, dark: Boolean) {
    val primary = MaterialTheme.colorScheme.primary
    val colors = remember(primary, dark) { CallPalette(primary, dark) }
    val context = LocalContext.current
    val image by produceState<File?>(null, choices.image, choices.backdrop) {
        value = if (choices.backdrop != "image") null else withContext(Dispatchers.IO) {
            runCatching { callImage(context.filesDir, choices.image) }.getOrNull()
        }
    }
    Canvas(Modifier.fillMaxSize().background(colors.field)) {
        drawRect(Brush.radialGradient(listOf(colors.tones[2].copy(alpha = .26f), Color.Transparent),
            Offset(center.x, size.height * .40f), size.maxDimension * .68f))
        if (choices.visual == "glass") {
            drawRect(Brush.linearGradient(listOf(colors.tones[1].copy(alpha = .16f), Color.Transparent,
                Color.Transparent, colors.tones[4].copy(alpha = .18f))))
        }
    }
    if (image != null) {
        AsyncImage(image, null, Modifier.fillMaxSize().blur(12.dp), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
            Color.Black.copy(alpha = .40f), Color.Black.copy(alpha = .77f)))))
    }
}

@Composable
internal fun CallLight(
    style: String, phase: CallPhase, muted: Boolean, level: () -> Float, still: Boolean, modifier: Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val palette = remember(primary, dark) { CallPalette(primary, dark) }
    val tones = if (muted || style == "mono") List(5) { if (dark) Color.LightGray else Color.Gray } else palette.tones
    val clock = if (!still && phase != CallPhase.Ended) {
        rememberInfiniteTransition(label = "call").animateFloat(0f, (2 * PI).toFloat(),
            infiniteRepeatable(tween(if (phase == CallPhase.Thinking) 3000 else if (muted) 12000 else 8400,
                easing = LinearEasing)), label = "breath")
    } else null
    Canvas(modifier) {
        val time = clock?.value ?: 0f
        val energy = if (!muted && phase == CallPhase.Hearing) level().coerceIn(0f, 1f) else 0f
        val breath = sin(time * 2) * .03f + if (phase == CallPhase.Speaking) .05f * sin(time * 9) else 0f
        val radius = size.minDimension * .37f * (1 + breath + .16f * energy)
        if (radius <= 0f) return@Canvas
        fun orbit(angle: Float, distance: Float) = center + Offset(cos(angle), sin(angle)) * distance
        drawCircle(Brush.radialGradient(listOf(tones[2].copy(.42f), Color.Transparent), center, radius * 1.4f),
            radius * 1.4f)
        if (style == "glass") {
            val disk = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, radius)) }
            clipPath(disk) {
                drawCircle(tones[2].copy(.12f), radius)
                tones.forEachIndexed { index, color ->
                    val a = time + 1.25664f * index
                    val spot = orbit(a, radius * (.65f + .23f * sin(time * 3 + index)))
                    drawCircle(Brush.radialGradient(listOf(color.copy(.85f), Color.Transparent), spot, radius * 1.1f),
                        radius * 1.1f, spot)
                }
                drawCircle(Brush.radialGradient(listOf(Color.Transparent, Color.White.copy(.23f)), center, radius), radius)
                val glow = orbit(4f, radius * .70f)
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(.6f), Color.Transparent), glow, radius * .48f),
                    radius * .48f, glow)
            }
            drawCircle(Brush.sweepGradient(tones + tones.first()), radius, style = Stroke(2.dp.toPx()))
            drawCircle(Color.White.copy(.65f), radius - .5f, style = Stroke(.8.dp.toPx()))
        } else {
            repeat(if (style == "mono") 1 else 7) { band ->
                val ribbon = Path()
                for (i in 0..144) {
                    val angle = (2 * PI * i / 144).toFloat()
                    val ripple = sin(3 * angle + time * 2 + band * .31f) * (.06f + energy * .08f) +
                        cos(2 * angle - time + band * .45f) * .08f
                    val point = orbit(angle, radius * (.88f + ripple))
                    if (i == 0) ribbon.moveTo(point.x, point.y) else ribbon.lineTo(point.x, point.y)
                }
                ribbon.close()
                drawPath(ribbon, Brush.sweepGradient(tones + tones.first()), alpha = if (style == "mono") 1f else .52f,
                    style = Stroke(if (style == "mono") 2.dp.toPx() else 4.dp.toPx()))
            }
        }
    }
}
