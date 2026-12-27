package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize

/** The gallery and the viewer share the viewport, focal point and zoom limits of ZoomableImage. */
internal data class MediaZoom(val scale: Float = 1f, val offset: Offset = Offset.Zero) {
    val zoomed get() = scale > 1.01f

    fun bounded(size: IntSize) = copy(offset = Offset(
        offset.x.coerceIn(size.width * (1f - scale), 0f),
        offset.y.coerceIn(size.height * (1f - scale), 0f),
    ))

    fun move(size: IntSize, focus: Offset, pan: Offset, factor: Float): MediaZoom {
        val next = (scale * factor).coerceIn(1f, 8f)
        return MediaZoom(next, focus + pan - (focus - offset) * (next / scale)).bounded(size)
    }

    fun toggle(size: IntSize, focus: Offset) =
        if (zoomed) MediaZoom() else MediaZoom(2.5f, focus * -1.5f).bounded(size)
}

/** Leave a one-finger drag to HorizontalPager until a picture has been enlarged. */
@Composable
fun ZoomableMediaImage(
    onTap: () -> Unit, tapWhenZoomed: Boolean = true, onLongPress: (() -> Unit)? = null,
    onZoomChanged: (Boolean) -> Unit = {}, content: @Composable () -> Unit,
) {
    var zoom by remember { mutableStateOf(MediaZoom()) }
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onLongPress)
    val changed by rememberUpdatedState(onZoomChanged)
    LaunchedEffect(zoom.zoomed) { changed(zoom.zoomed) }
    Box(
        Modifier.fillMaxSize().clipToBounds()
            .onSizeChanged { zoom = zoom.bounded(it) }
            .pointerInput(tapWhenZoomed, onLongPress != null) {
                detectTapGestures(
                    onTap = { if (!zoom.zoomed || tapWhenZoomed) tap() },
                    onDoubleTap = { zoom = zoom.toggle(size, it) },
                    onLongPress = if (hold != null) ({ _: Offset -> hold?.invoke() }) else null,
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var transforming = false
                    var motion = Offset.Zero
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.any { it.isConsumed && it.previousPressed }) break
                        val fingers = event.changes.count { it.pressed }
                        val pan = event.calculatePan()
                        motion += pan
                        if (fingers >= 2 || zoom.zoomed && motion.getDistance() > viewConfiguration.touchSlop) {
                            transforming = true
                        }
                        if (transforming && fingers > 0) {
                            val focus = event.calculateCentroid(useCurrent = false)
                            if (focus != Offset.Unspecified) {
                                zoom = zoom.move(size, focus, pan, event.calculateZoom())
                            }
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = zoom.scale
            scaleY = zoom.scale
            translationX = zoom.offset.x
            translationY = zoom.offset.y
        }) { content() }
    }
}
