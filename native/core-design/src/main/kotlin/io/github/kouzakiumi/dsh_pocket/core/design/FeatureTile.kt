package io.github.kouzakiumi.dsh_pocket.core.design

import android.content.res.AssetManager
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.util.Xml
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.xmlpull.v1.XmlPullParser

enum class TileStyle {
    duotone, geometric, glassy;

    companion object {
        fun from(name: String?) = entries.firstOrNull { it.name == name } ?: duotone
    }
}

enum class FeatureKind { terminal, automation, models, community, files, phone, plugins, subagents, workspace }

val LocalFeatureTileStyle = compositionLocalOf { TileStyle.duotone }

/** Same assets, 96-unit viewport and contrast thresholds as feature_tile.dart. No external SVG input. */
@Composable
fun FeatureTile(kind: FeatureKind, size: Dp = 48.dp, style: TileStyle = LocalFeatureTileStyle.current) {
    val scheme = MaterialTheme.colorScheme
    val dark = DshThemeTokens.isDark
    val assets = LocalContext.current.assets
    if (style == TileStyle.glassy) {
        val picture = remember(assets, kind) {
            assets.open("glassy/$kind.webp").use { checkNotNull(BitmapFactory.decodeStream(it)).asImageBitmap() }
        }
        val filter = remember(scheme.primary, dark) { glassTint(scheme.primary, dark) }
        Image(picture, null, Modifier.size(size), colorFilter = filter)
    } else {
        val tones = remember(scheme, dark) {
            val ink = scheme.primary
            val other = scheme.inversePrimary
            val container = scheme.primaryContainer
            val card = scheme.surfaceContainerLowest
            fun mix(a: Color, b: Color, t: Float) = Color(
                a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t,
            )
            fun readable(base: Color, minimum: Float): Color {
                val backdrop = card.luminance() + .05f
                for (step in 0..24) {
                    val color = mix(base, ink, step * .04f)
                    val tone = color.luminance() + .05f
                    if (maxOf(tone, backdrop) / minOf(tone, backdrop) >= minimum) return color
                }
                return ink
            }
            mapOf(
                "ink" to ink.toArgb(), "on" to (if (dark) scheme.onPrimary else container).toArgb(),
                "mid" to readable(if (dark) mix(ink, other, .55f) else other, 2f).toArgb(),
                "wash" to readable(mix(other, container, if (dark) .4f else .5f), 1.5f).toArgb(),
            )
        }
        val paths = remember(assets, style, kind) { tilePaths(assets, style, kind) }
        val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
        Canvas(Modifier.size(size)) {
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                val checkpoint = native.save()
                native.scale(this.size.width / 96f, this.size.height / 96f)
                for ((tone, path) in paths) {
                    paint.color = tones.getValue(tone)
                    native.drawPath(path, paint)
                }
                native.restoreToCount(checkpoint)
            }
        }
    }
}

/** Parse the small, fixed vocabulary used by the bundled SVG masters. Cache at most 18 immutable paths sets. */
private val tileCache = mutableMapOf<Pair<TileStyle, FeatureKind>, List<Pair<String, Path>>>()

private fun tilePaths(assets: AssetManager, style: TileStyle, kind: FeatureKind) = synchronized(tileCache) {
    tileCache.getOrPut(style to kind) {
        assets.open("$style/$kind.svg").use { input ->
            val xml = Xml.newPullParser()
            xml.setInput(input, "UTF-8")
            val shapes = mutableListOf<Pair<String, Path>>()
            val masks = mutableMapOf<String, MutableList<Path>>()
            var mask: MutableList<Path>? = null
            var cuts: List<Path>? = null
            fun attr(key: String) = xml.getAttributeValue(null, key)
            fun num(key: String) = attr(key)?.toFloat() ?: 0f
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType == XmlPullParser.END_TAG) {
                    if (xml.name == "mask") mask = null
                    if (xml.name == "g") cuts = null
                }
                if (xml.eventType != XmlPullParser.START_TAG) continue
                when (xml.name) {
                    "mask" -> mask = mutableListOf<Path>().also { masks[checkNotNull(attr("id"))] = it }
                    "g" -> cuts = masks.getValue(checkNotNull(attr("mask")).removePrefix("url(#").removeSuffix(")"))
                    "rect", "path", "circle" -> {
                        val classes = attr("class")?.split(' ') ?: continue // full white mask background
                        val path = when (xml.name) {
                            "path" -> PathParser().parsePathString(checkNotNull(attr("d"))).toPath().asAndroidPath()
                            "circle" -> Path().apply { addCircle(num("cx"), num("cy"), num("r"), Path.Direction.CW) }
                            else -> Path().apply {
                                val x = num("x")
                                val y = num("y")
                                addRoundRect(x, y, x + num("width"), y + num("height"), num("rx"), num("rx"),
                                    Path.Direction.CW)
                            }
                        }
                        attr("transform")?.let {
                            val (degrees, x, y) = it.removePrefix("rotate(").removeSuffix(")").split(' ').map(String::toFloat)
                            path.transform(Matrix().apply { setRotate(degrees, x, y) })
                        }
                        val painted = if (classes.size == 1) path else Path().also { filled ->
                            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                this.style = if ("line" in classes) Paint.Style.STROKE else Paint.Style.FILL_AND_STROKE
                                strokeJoin = Paint.Join.ROUND
                                strokeCap = Paint.Cap.ROUND
                                strokeWidth = num("stroke-width")
                                getFillPath(path, filled)
                            }
                        }
                        for (cut in cuts.orEmpty()) painted.op(cut, Path.Op.DIFFERENCE)
                        if (classes.last() == "cut") checkNotNull(mask).add(painted)
                        else shapes.add(classes.last() to painted)
                    }
                }
            }
            shapes
        }
    }
}
