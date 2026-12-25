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
