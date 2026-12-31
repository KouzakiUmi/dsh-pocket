package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** The composer's glyphs that `:core-design` does not carry. */
internal object ChatComposerIcons {
    val Add: ImageVector by lazy {
        stroked("ChatAdd") {
            moveTo(12f, 5f)
            lineTo(12f, 19f)
            moveTo(5f, 12f)
            lineTo(19f, 12f)
        }
    }

    val Expand: ImageVector by lazy {
        stroked("ChatExpand") {
            moveTo(14f, 4f)
            lineTo(20f, 4f)
            lineTo(20f, 10f)
            moveTo(20f, 4f)
            lineTo(13f, 11f)
            moveTo(10f, 20f)
            lineTo(4f, 20f)
            lineTo(4f, 14f)
            moveTo(4f, 20f)
            lineTo(11f, 13f)
        }
    }

    val Done: ImageVector by lazy {
        stroked("ChatDone") {
            moveTo(4f, 12f)
            lineTo(9f, 17f)
            lineTo(20f, 6f)
        }
    }

    val Quote: ImageVector by lazy {
        stroked("ChatQuote") {
            for (x in listOf(3f, 13f)) {
                moveTo(x, 6f)
                lineTo(x + 7f, 6f)
                lineTo(x + 7f, 12f)
                curveTo(x + 7f, 15f, x + 5f, 17f, x + 2f, 18f)
                lineTo(x + 4f, 13f)
                lineTo(x, 13f)
                close()
            }
        }
    }

    val Gallery: ImageVector by lazy {
        stroked("ChatGallery") {
            moveTo(5f, 4f); lineTo(19f, 4f); curveTo(20f, 4f, 21f, 5f, 21f, 6f)
            lineTo(21f, 18f); curveTo(21f, 19f, 20f, 20f, 19f, 20f)
            lineTo(5f, 20f); curveTo(4f, 20f, 3f, 19f, 3f, 18f)
            lineTo(3f, 6f); curveTo(3f, 5f, 4f, 4f, 5f, 4f)
            moveTo(3f, 16f); lineTo(8f, 11f); lineTo(14f, 17f)
            moveTo(12f, 15f); lineTo(16f, 11f); lineTo(21f, 16f)
            moveTo(14f, 8f); lineTo(14.3f, 8f)
        }
    }

    val Camera: ImageVector by lazy {
        stroked("ChatCamera") {
            moveTo(4f, 7f); lineTo(7f, 7f); lineTo(9f, 4f); lineTo(15f, 4f)
            lineTo(17f, 7f); lineTo(20f, 7f); curveTo(21f, 7f, 22f, 8f, 22f, 9f)
            lineTo(22f, 18f); curveTo(22f, 19f, 21f, 20f, 20f, 20f)
            lineTo(4f, 20f); curveTo(3f, 20f, 2f, 19f, 2f, 18f)
            lineTo(2f, 9f); curveTo(2f, 8f, 3f, 7f, 4f, 7f)
            moveTo(8f, 13f); curveTo(8f, 7.7f, 16f, 7.7f, 16f, 13f)
            curveTo(16f, 18.3f, 8f, 18.3f, 8f, 13f)
        }
    }

    val File: ImageVector by lazy {
        stroked("ChatFile") {
            moveTo(5f, 2f); lineTo(14f, 2f); lineTo(19f, 7f)
            lineTo(19f, 22f); lineTo(5f, 22f); close()
            moveTo(14f, 2f); lineTo(14f, 7f); lineTo(19f, 7f)
            moveTo(9f, 12f); lineTo(15f, 12f); moveTo(9f, 16f); lineTo(13f, 16f)
        }
    }

    val Send: ImageVector by lazy {
        stroked("ChatSend") {
            moveTo(12f, 19f)
            lineTo(12f, 5f)
            moveTo(6f, 11f)
            lineTo(12f, 5f)
            lineTo(18f, 11f)
        }
    }

    val Stop: ImageVector by lazy {
        ImageVector.Builder("ChatStop", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(7f, 7f)
                lineTo(17f, 7f)
                lineTo(17f, 17f)
                lineTo(7f, 17f)
                close()
            }
        }.build()
    }

    val Mic: ImageVector by lazy {
        stroked("ChatMic") {
            moveTo(9f, 6f)
            curveTo(9f, 2f, 15f, 2f, 15f, 6f)
            lineTo(15f, 11f)
            curveTo(15f, 15f, 9f, 15f, 9f, 11f)
            close()
            moveTo(5f, 11f)
            curveTo(5f, 20f, 19f, 20f, 19f, 11f)
            moveTo(12f, 18f)
            lineTo(12f, 21f)
        }
    }

    private fun stroked(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }.build()
}
