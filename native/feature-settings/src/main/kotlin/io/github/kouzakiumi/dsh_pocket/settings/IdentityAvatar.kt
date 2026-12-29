package io.github.kouzakiumi.dsh_pocket.settings

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.*

private const val MAX_IMAGE = 512L * 1024
private val inlineIcon = Regex("""^data:image/(?:png|jpeg|webp);base64,[a-zA-Z0-9+/]+={0,2}$""")
private val allowedTypes = setOf("image/png", "image/jpeg", "image/webp")

/** A separate, anonymous transport. Neither an engine cookie nor a platform key follows an image. */
internal fun avatarUrl(raw: String?): String? {
    if (raw == null || raw.length !in 1..4096 || !raw.startsWith("https://")) return null
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (uri.rawUserInfo != null || uri.rawFragment != null || uri.port !in listOf(-1, 443) ||
        '.' !in host || host.last() !in 'a'..'z' || host.endsWith(".local") || host.endsWith(".localhost")) return null
    return raw
}

internal fun pluginPicture(raw: String?, index: String? = null): String? {
    if (raw == null || raw.length !in 1..65536) return null
    if (raw.startsWith("data:")) {
        if (!inlineIcon.matches(raw)) return null
        val data = raw.substringAfter(',')
        val padding = if (data.endsWith("==")) 2 else if (data.endsWith('=')) 1 else 0
        return raw.takeIf { data.length % 4 == 0 && data.length / 4 * 3 - padding <= 32768 }
    }
    if (raw.length > 4096) return null
    return avatarUrl(if (index == null) raw else runCatching { URI(index).resolve(raw).toString() }.getOrNull())
}

internal fun publicAvatarAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress) return false
    val bytes = address.address
    val first = bytes[0].toInt() and 255
    if (bytes.size == 16) return first and 0xfe != 0xfc
    return first in 1..223 && !(first == 100 && (bytes[1].toInt() and 255) in 64..127)
}

private val anonymousImages by lazy {
    OkHttpClient.Builder().proxy(Proxy.NO_PROXY).cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(4, TimeUnit.SECONDS).callTimeout(8, TimeUnit.SECONDS)
        .dns(object : Dns {
            override fun lookup(hostname: String) = Dns.SYSTEM.lookup(hostname)
                .filter(::publicAvatarAddress).ifEmpty { throw UnknownHostException() }
        }).build()
}

private suspend fun download(url: String): ByteArray? = suspendCancellableCoroutine { result ->
    val call = anonymousImages.newCall(Request.Builder().url(url).header("Accept", "image/png,image/jpeg,image/webp").build())
    result.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = result.resume(null)
        override fun onResponse(call: Call, response: Response) {
            val bytes = runCatching {
                response.use {
                    val body = checkNotNull(it.body)
                    check(it.code == 200 && body.contentLength() <= MAX_IMAGE)
                    val stream = body.source()
                    check(!stream.request(MAX_IMAGE + 1))
                    stream.readByteArray()
                }
            }.getOrNull()
            result.resume(bytes)
        }
    })
}

// Only public plugin pictures enter the shared LRU. A portrait belongs to a single
// confirmed profile and is released together with that profile on a credential change.
private val pluginPictures by lazy {
    object : LruCache<String, ImageBitmap>(3 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4 + key.length * 2 + 4096
    }
}
private val locks = Array(16) { Mutex() }
private val imageSlots = Semaphore(3)

internal class AccountPortrait {
    private var decoded: Pair<Int, ImageBitmap>? = null
    fun read(side: Int) = decoded?.takeIf { it.first == side }?.second
    fun store(side: Int, image: ImageBitmap) { decoded = side to image }
}

private suspend fun loadAvatar(source: String, side: Int, pluginKey: String?): ImageBitmap? = withContext(Dispatchers.IO) {
    suspend fun decode(): ImageBitmap? = imageSlots.withPermit {
        val bytes = if (source.startsWith("data:")) pluginImageBytes(source, null) else download(source) ?: return@withPermit null
        ensureActive()
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outMimeType !in allowedTypes || !validPluginPicture(opts.outWidth, opts.outHeight)) return@withPermit null
        opts.inJustDecodeBounds = false
        opts.inSampleSize = 1
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > side) opts.inSampleSize *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
    }
    val key = pluginKey ?: return@withContext decode()
    locks[key.hashCode() and 15].withLock {
        pluginPictures.get(key) ?: decode()?.also { pluginPictures.put(key, it) }
    }
}

internal fun pluginInitial(name: String, title: String): String {
    val label = title.trim().takeUnless { it.isEmpty() || it == name } ?: name.substringAfterLast('/')
        .removePrefix("dsh-plugin-").removePrefix("dsh-")
    return label.caption(1).uppercase().caption(1).ifBlank { "?" }
}

@Composable
internal fun PluginAvatar(name: String, title: String, icon: String?, size: Int = 32) {
    val glyph = pluginGlyph(icon)
    val source = remember(icon) { if (glyph == null) pluginPicture(icon) else null }
    IdentityAvatar(name, pluginInitial(name, title), glyph, source, size, plugin = true)
}

@Composable
internal fun AccountAvatar(profile: AccountProfile?, size: Int) = key(profile) {
    val initial = profile?.name?.caption(1).orEmpty()
    IdentityAvatar(profile?.id ?: profile?.contact ?: profile?.name.orEmpty(), initial,
        if (initial.isEmpty()) 0xe0bb else null, profile?.avatarUrl, size, plugin = false, portrait = profile?.portrait)
}

@Composable
private fun IdentityAvatar(
    name: String, initial: String, glyph: Int?, source: String?, size: Int, plugin: Boolean,
    portrait: AccountPortrait? = null,
) {
    val colors = DshThemeTokens.colors
    val style = DshThemeTokens.style
    val shape = if (plugin) DshShapeTokens.cornerShape(style.scaleRadius(size * .25f), style = style.shapes.cornerStyle)
        else CircleShape
    val slot = if (name.isEmpty()) 0 else DshColors.identityIndex(name, colors.identity.size)
    val side = with(LocalDensity.current) { size.dp.roundToPx().coerceIn(16, 256) }
    val image = if (source == null) null else key(name, source, side, portrait) {
        // A returning lazy item must draw the cached pixels in its very first frame.
        val pluginKey = remember { if (plugin) "$side|$source" else null }
        val initialImage = remember { pluginKey?.let { pluginPictures.get(it) } ?: portrait?.read(side) }
        val picture by produceState(initialImage) {
            if (value != null) return@produceState
            try {
                val decoded = loadAvatar(source, side, pluginKey) ?: return@produceState
                ensureActive()
                portrait?.store(side, decoded)
                value = decoded
            }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Invalid or unavailable image. Keep the local fallback. */ }
        }
        picture
    }
    val kind = if (plugin) "plugin" else "account"
    val shown = if (image != null) "image" else if (glyph != null) "glyph" else "initial"
    Box(Modifier.size(size.dp).clip(shape).background(colors.identity[slot])
        .testTag("$kind-avatar-$shown").clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        when {
            image != null -> Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            glyph != null -> DshGlyph(glyph, size = (size * .6f).toInt(), color = colors.onIdentity[slot])
            else -> {
                val unit = with(LocalDensity.current) { (size * .42f).dp.toSp() }
                Text(initial, color = colors.onIdentity[slot], fontSize = unit, lineHeight = unit,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}
