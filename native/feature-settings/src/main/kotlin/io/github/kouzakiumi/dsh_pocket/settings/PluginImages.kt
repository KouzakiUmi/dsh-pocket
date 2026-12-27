package io.github.kouzakiumi.dsh_pocket.settings

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*

private val dataSource = Regex("""^data:image/(png|jpeg|jpg|webp|gif);base64,""", RegexOption.IGNORE_CASE)
private val assetPart = Regex("[a-zA-Z0-9_~-][a-zA-Z0-9._~-]*")
private val formats = setOf("png", "jpg", "jpeg", "gif", "webp")
private val imageGate = Semaphore(2)

private fun checkedAsset(source: String): String {
    require(source.startsWith("asset:") && source.length <= 512)
    val path = source.removePrefix("asset:")
    require(path.substringAfterLast('.', "").lowercase() in formats && path.split('/').all(assetPart::matches))
    return path
}

internal fun pluginAssetPath(pkg: String, source: String): String {
    require(validPluginName(pkg))
    val path = checkedAsset(source)
    return "dsh-go/v1/assets/$pkg/$path"
}

internal suspend fun pluginImageBytes(source: String, asset: (suspend (String) -> ByteArray)?): ByteArray {
    if (source.startsWith("asset:")) {
        checkedAsset(source)
        return requireNotNull(asset)(source)
    }
    require(source.length <= 65536 && dataSource.containsMatchIn(source))
    return Base64.getDecoder().decode(source.substringAfter(',').filterNot(Char::isWhitespace))
}

internal fun validPluginPicture(width: Int, height: Int) =
    width in 1..4096 && height in 1..4096 && width.toLong() * height <= 4_000_000L

private suspend fun picture(source: String, drafts: PluginDrafts, side: Int): ImageBitmap = imageGate.withPermit {
    withContext(Dispatchers.Default) {
        val bytes = pluginImageBytes(source, drafts.asset)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(options.outMimeType in setOf("image/png", "image/jpeg", "image/webp", "image/gif"))
        require(validPluginPicture(options.outWidth, options.outHeight))
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > side) options.inSampleSize *= 2
        ensureActive()
        requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)).asImageBitmap()
    }
}

private data class PluginImage(val src: String, val alt: String, val caption: String?, val action: JsonElement?)

@Composable
private fun Picture(
    item: PluginImage, drafts: PluginDrafts, side: Int, modifier: Modifier, crop: Boolean = false,
) = key(drafts, item.src, side) {
    val image by produceState<Result<ImageBitmap>?>(null) {
        value = runCatching { picture(item.src, drafts, side) }
    }
    val bitmap = image?.getOrNull()
    Box(modifier, contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap, item.alt, Modifier.fillMaxSize(),
            contentScale = if (crop) ContentScale.Crop else ContentScale.Fit)
        else if (image == null) CircularProgressIndicator(Modifier.size(24.dp))
        else Text(drafts.strings.plugViewImageUnavailable, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun PluginImages(node: ControlNode, drafts: PluginDrafts) {
    val gallery = node.type == "gallery"
    val raw = node.raw
    val s = drafts.strings
    val bound = gallery && raw["items"] !is JsonArray
    val rows = if (gallery) (drafts.resolve(raw["items"]) as? JsonArray).orEmpty().take(24)
        .filterIsInstance<JsonObject>() else listOf(raw)
    val items = rows.mapIndexed { i, row ->
        fun value(key: String) = if (bound) row[key] else drafts.resolve(row[key])
        PluginImage(value("src").presetString().orEmpty(), value("alt").panelText(200) ?: s.plugViewGalleryPicture(i + 1L),
            value("caption").panelText(if (gallery) 40 else 200), if (gallery && !bound) row["action"] else null)
    }
    if (items.isEmpty()) return
    if (node.type == "avatar") {
        Picture(items.first(), drafts, 160, Modifier.size(48.dp).clip(MaterialTheme.shapes.medium), crop = true)
        return
    }
    var preview by remember(items) { mutableStateOf<Int?>(null) }
    val columns = if (gallery) raw["columns"].panelNumber(3.0).toInt().coerceIn(2, 4) else 1
    val ratio = if (gallery) 1f else raw["aspect"].panelNumber(1.5).takeIf { it in 0.25..4.0 }?.toFloat() ?: 1.5f
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(columns).forEachIndexed { y, row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEachIndexed { x, item ->
                    val index = y * columns + x
                    val path = node.path + "." + index
                    Column(Modifier.weight(1f).testTag("plugin-image:$path")
                        .clickable(enabled = drafts.busy[path] != true) {
                            if (item.action == null) preview = index else drafts.tap(path, item.action)
                        }) {
                        Picture(item, drafts, if (gallery) 320 else 1024,
                            Modifier.fillMaxWidth().aspectRatio(ratio).clip(MaterialTheme.shapes.medium), gallery)
                        item.caption?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        drafts.errors[path]?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    preview?.let { selected ->
        Dialog(onDismissRequest = { preview = null }) {
            val pager = rememberPagerState(initialPage = selected) { items.size }
            Surface(shape = MaterialTheme.shapes.large) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f)) { i ->
                        var zoom by remember { mutableFloatStateOf(1f) }
                        var offset by remember { mutableStateOf(Offset.Zero) }
                        val transform = rememberTransformableState { scale, pan, _ ->
                            zoom = (zoom * scale).coerceIn(1f, 4f)
                            offset = if (zoom > 1f) offset + pan else Offset.Zero
                        }
                        Picture(items[i], drafts, 4096, Modifier.fillMaxSize()
                            .transformable(transform, canPan = { zoom > 1f })
                            .graphicsLayer {
                                scaleX = zoom
                                scaleY = zoom
                                translationX = offset.x
                                translationY = offset.y
                            })
                    }
                    items[pager.currentPage].caption?.let { Text(it, Modifier.padding(horizontal = 12.dp)) }
                    TextButton(onClick = { preview = null }) { Text(s.commonClose) }
                }
            }
        }
    }
}
