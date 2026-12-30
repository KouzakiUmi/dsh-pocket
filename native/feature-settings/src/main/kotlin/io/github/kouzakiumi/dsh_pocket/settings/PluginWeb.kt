package io.github.kouzakiumi.dsh_pocket.settings

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import androidx.core.view.doOnLayout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrierRefusedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.Proxy
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocketListener
import okio.BufferedSink

/** Implemented by the existing Android SelectedFileBudget. No file capability without that host policy. */
interface PluginFileBudget {
    fun metadata(sizes: List<Long?>)
    fun chunkSize(handle: String): Int
    fun accept(handle: String, bytes: Int)
}

/** Implemented by the host's existing IslandWebViews. A preview without this binding has no web entry. */
interface PluginWebViews {
    fun setDark(webView: WebView, dark: Boolean)
    fun setTextZoom(webView: WebView, percent: Int)
    fun guard(webView: WebView, onGone: (Boolean) -> Unit)
    fun destroy(webView: WebView)
    fun acceptedTypes(raw: List<String>): List<String> = listOf("*/*")
    fun acceptsDocument(uri: Uri): Boolean = false
    val pluginFileBudget: ((Int, Int, Int) -> PluginFileBudget)? get() = null
    val pluginMedia: PluginMediaHost? get() = null
}

// Compose fills its parent but AndroidView otherwise defaults to WRAP_CONTENT.
// In that mode Chromium can report all viewport height units as zero, clipping
// the sidebar account menu, mode picker and other portalled surfaces to padding.
internal fun sizePluginWebView(view: WebView) {
    view.layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
    )
}

internal fun webExternalLink(root: String, url: String): Boolean {
    val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
    return when (uri.scheme?.lowercase()) {
        "mailto" -> !uri.rawSchemeSpecificPart.isNullOrBlank()
        "http", "https" -> !uri.host.isNullOrBlank() && uri.userInfo == null &&
            uri.host.lowercase() !in setOf("127.0.0.1", "localhost", "[::1]") &&
            !url.startsWith(root, ignoreCase = true)
        else -> false
    }
}

internal const val WEB_MOUNTED = "Boolean(document.querySelector('#root > *'))"

/** An optional subresource of a mounted page island is not the page. Never mask a
 * main-document failure or an authentication failure of the protected bridge. */
internal fun fatalPluginHttpError(
    mainFrame: Boolean, status: Int, path: String?, mountedPageIsland: Boolean,
) = mainFrame || status == 401 && !(mountedPageIsland && (path == "/favicon.ico" || path?.startsWith("/assets/") == true))

/** Only these local categories cross into UI state. Never display a response body or login error. */
enum class PluginLoadFailure { SignIn, Forbidden, Unverified, Other }

private class PluginGuardFailure : Exception()

private fun pluginHttpFailure(status: Int) = when (status) {
    401 -> PluginLoadFailure.SignIn
    403 -> PluginLoadFailure.Forbidden
    else -> PluginLoadFailure.Other
}

internal fun Throwable.pluginLoadFailure() = when (this) {
    is DshHttpException -> pluginHttpFailure(statusCode)
    is DshCarrierRefusedException -> PluginLoadFailure.Forbidden
    is DshRemoteException -> pluginAccessFailure(code)
    is PluginFailure -> pluginAccessFailure(code)
    is PluginGuardFailure -> PluginLoadFailure.Unverified
    else -> PluginLoadFailure.Other
}

internal fun pluginAccessFailure(code: String) = when (code.substringAfterLast('/')) {
    "unauthorized", "unauthenticated" -> PluginLoadFailure.SignIn
    "forbidden", "owner-required", "access-denied", "permission-denied" -> PluginLoadFailure.Forbidden
    "unverified" -> PluginLoadFailure.Unverified
    else -> PluginLoadFailure.Other
}

internal fun PluginLoadFailure?.description(strings: L10n, fallback: String): String = when (this) {
    PluginLoadFailure.SignIn -> strings.pluginsHostSignIn
    PluginLoadFailure.Forbidden -> strings.pluginsHostForbidden
    PluginLoadFailure.Unverified -> strings.pluginsHostUnverified
    else -> fallback
}

internal class PluginPage(
    val html: ByteArray, val opener: String, val browserCookie: String,
    val island: IslandAssets? = null, val module: WebBootModule? = null,
) {
    // DSH embeds its boot state and the bridge's compatibility scripts in the authenticated
    // document. Hash just those scripts instead of allowing arbitrary inline code or eval.
    val bootHashes = Regex("(?is)<script(?:\\s[^>]*)?>(.*?)</script\\s*>")
        .findAll(html.toString(Charsets.UTF_8).replace("\r\n", "\n"))
        .map { it.groupValues[1] }.filter { it.isNotBlank() }.take(64).joinToString(" ") {
            val hash = MessageDigest.getInstance("SHA-256").digest(it.toByteArray())
            "'sha256-${Base64.getEncoder().encodeToString(hash)}'"
        }
}

/** One local settings visit. Never publish the document or its cookie in the tile directory. */
internal class PluginFirstPage(
    private val host: PluginWebHost, private val island: PluginIsland, private val current: () -> Boolean,
    page: PluginPage,
) {
    private var pending: PluginPage? = page

    fun take(owner: PluginWebHost, target: PluginIsland?): PluginPage? {
        val first = pending
        pending = null
        return first?.takeIf { owner === host && island == target && current() }
    }
}

internal fun pluginBrowserResources(context: Context, island: PluginIsland?): Pair<String, IslandAssets?> {
    val opener = context.assets.open("web/dsh_web_open.js").bufferedReader().use { it.readText() }
    return opener to island?.let { IslandAssets(context, it) }
}

/** The returning picker result belongs to one document, even on a same-URL reload. */
internal data class WebPickOrigin(val generation: Int, val url: String) {
    fun matches(document: Int, current: String?) = generation == document && url == current
}

/** Only the one-time second load from the original dsh_web_open.js can replace the document. */
internal fun webSessionHop(root: String, candidate: String): Boolean {
    val prefix = root + "?dsh-go-hop="
    if (!candidate.startsWith(prefix)) return false
    val stamp = candidate.removePrefix(prefix)
    return stamp.length in 1..19 && stamp.all { it in '0'..'9' }
}

/** A native page may request one of DSH's own controls, never a URL or arbitrary script. */
class WebLaunch internal constructor(internal val target: JsonObject) {
    internal val session get() = target.field("session")
    internal fun script() = if (target.isEmpty()) "" else "window.__dshAppOpen && window.__dshAppOpen($target);"

    companion object {
        fun home() = WebLaunch(buildJsonObject {})
    }
}

val LocalWebHomeLaunch = compositionLocalOf<((WebLaunch) -> Unit)?> { null }

internal fun webLaunch(
    name: String? = null, session: String? = null, cordis: Boolean = false, sidebar: Boolean = false,
    place: PluginWebPlace? = null, landing: PluginIsland? = null,
): WebLaunch {
    if (landing != null) {
        check(name == null && session == null)
        return WebLaunch(landing.openTarget())
    }
    return WebLaunch(buildJsonObject {
        when {
            name != null -> {
                require(validPluginName(name))
                putJsonArray("pluginItem") { add(name) }
            }
            !session.isNullOrBlank() -> {
                put("session", session)
                if (cordis) put("panel", "cordis")
            }
            sidebar -> put("sidebar", true)
            place == PluginWebPlace.VoiceInput -> putJsonArray("pluginItem") { add("语音输入"); add("Voice input") }
            place == PluginWebPlace.Settings -> put("settings", "general")
            place == PluginWebPlace.SettingsPlugins -> put("settings", "plugins")
            place == PluginWebPlace.NewChat -> put("newSession", true)
            else -> Unit
        }
    })
}

internal fun webSessionTarget(id: String, cordis: Boolean = false) = webLaunch(session = id, cordis = cordis).script()

/** The shell supplies a live local or SSH login, never a URL coming from the market. */
class PluginWebHost(
    private val port: Int, private val cookie: String, private val remotePort: Int? = null,
    private val webLogin: (suspend () -> String)? = null,
) {
    companion object {
        var views: PluginWebViews? = null
    }

    private val root = "http://127.0.0.1:$port/"
    private val http = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    // A local or SSH-forwarded server may have expired the socket since the last
    // snapshot. Use a fresh connection for a write that cannot safely be replayed.
    private val writes = http.newBuilder()
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .callTimeout(8, TimeUnit.SECONDS)
        .build()
    private val cacheLock = Any()

    // OkHttp can follow a 503 with Retry-After: 0 even with connection retries disabled.
    // The bridge may already have acted on a command, file upload or picker completion.
    private fun oneShot(body: RequestBody) = object : RequestBody() {
        override fun isOneShot() = true
        override fun contentType() = body.contentType()
        override fun contentLength() = body.contentLength()
        override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
    }

    private data class CatalogCacheKey(
        val owner: PresetOwnerKey, val locale: String, val local: Boolean,
        val preferenceHost: String?, val backend: String?, val revision: Long,
    )

    private data class CachedCatalog(val panes: ConversationPlugins, val hasExtensions: Boolean, val readAt: Long)

    private data class PanelCacheKey(
        val owner: PresetOwnerKey, val session: String, val backend: String?,
        val locale: String, val panelKey: String, val revision: Long,
    )

    private val catalogCache = object : LinkedHashMap<CatalogCacheKey, CachedCatalog>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CatalogCacheKey, CachedCatalog>?) = size > 16
    }

    private class CachedPanel(var document: PluginDocument?)
    private val panelCache = object : LinkedHashMap<PanelCacheKey, CachedPanel>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PanelCacheKey, CachedPanel>?) = size > 16
    }

    internal fun cachedPanes(
        scope: PaneScope, revision: Long, panelsOnly: Boolean, now: Long = System.nanoTime(),
    ): ConversationPlugins? =
        synchronized(cacheLock) {
            val key = CatalogCacheKey(scope.owner, scope.locale, scope.local, scope.preferenceHost, scope.backend, revision)
            val entry = catalogCache[key] ?: return null
            if (!panelsOnly && !entry.hasExtensions) return null
            val panes = entry.panes
            // The plugin service and individual handlers start after login. A missing
            // declaration must not hide a panel for the entire lifetime of the login.
            if (panes.awaitingCatalog || panes.pendingPanels.isNotEmpty()) return null
            val empty = if (panelsOnly) panes.panels.none { it.sessionScoped } else panes.choices == 0 &&
                panes.pluginPanels.isEmpty() && panes.actions.isEmpty() && panes.turnNotes.isEmpty() &&
                panes.overlays.isEmpty() && panes.modelOptions.isEmpty()
            val age = now - entry.readAt
            if (age < 0L || age >= TimeUnit.SECONDS.toNanos(if (empty) 2L else 60L)) return null
            panes
        }

    internal fun cachePanes(scope: PaneScope, revision: Long, panelsOnly: Boolean, panes: ConversationPlugins) {
        synchronized(cacheLock) {
            val key = CatalogCacheKey(scope.owner, scope.locale, scope.local, scope.preferenceHost, scope.backend, revision)
            val existing = catalogCache[key]
            val hasExtensions = !panelsOnly
            if (existing != null && existing.hasExtensions && !hasExtensions) return
            catalogCache[key] = CachedCatalog(panes, hasExtensions, System.nanoTime())
        }
    }

    internal fun cachedPanel(scope: PaneScope, panel: ConversationPanelEntry, revision: Long): PluginDocument? =
        synchronized(cacheLock) {
            val session = scope.session.takeIf { panel.sessionScoped }.orEmpty()
            val key = PanelCacheKey(scope.owner, session, scope.backend, scope.locale, panel.key, revision)
            panelCache[key]?.document
        }

    /** Allocate before the GET. Revisions are opaque: an older GET or subscription can
     * only write to its own displaced slot, even after a retry or access revocation. */
    internal fun beginPanelRead(
        scope: PaneScope, panel: ConversationPanelEntry, revision: Long,
    ): (PluginDocument?) -> Unit {
        val slot = synchronized(cacheLock) {
            val session = scope.session.takeIf { panel.sessionScoped }.orEmpty()
            val key = PanelCacheKey(scope.owner, session, scope.backend, scope.locale, panel.key, revision)
            CachedPanel(panelCache[key]?.document).also { panelCache[key] = it }
        }
        return { document -> synchronized(cacheLock) { slot.document = document } }
    }

    internal class PanelAccess(val failure: PluginLoadFailure? = null)
    internal var panelAccess by mutableStateOf(PanelAccess())
        private set

    internal fun clearPanelAccess(failure: PluginLoadFailure = PluginLoadFailure.Unverified) {
        synchronized(cacheLock) {
            catalogCache.clear()
            panelCache.clear()
        }
        visiblePanes = null
        selectedPane = null
        panelAccess = PanelAccess(failure)
    }

    /** Retry a read-only GET once after evicting stale pooled connections.
     * Never retries HTTP/guard/plugin failures, cancellations, or POST calls. */
    private inline fun <T> readWithSingleRecovery(current: () -> Boolean, block: () -> T): T {
        try {
            return block()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: IOException) {
            if (!current()) throw CancellationException("Plugin read cancelled", error)
            http.connectionPool.evictAll()
            return block()
        }
    }

    /** Scoped to this login and cleared when the details tab leaves composition. */
    internal var visiblePanes: VisibleConversationPlugins? = null
    internal var selectedPane: String? = null
    private val channels = mutableMapOf<Pair<Boolean, String>, PluginStream>()

    internal fun stream(local: Boolean, locale: String) = channels.getOrPut(local to locale) {
        PluginStream(locale, onDenied = ::clearPanelAccess) { listener, current ->
            var socket: okhttp3.WebSocket? = null
            try {
                withContext(Dispatchers.IO) { Reader(local, current).connect(listener).also { socket = it } }
            } catch (cancel: CancellationException) {
                socket?.cancel()
                throw cancel
            }
        }
    }

    internal fun sameHost(url: String): Boolean = url.startsWith(root)

    /** Retry only catalogue and browser bootstrap GETs. Every attempt creates a new
     * reader and must pass both local guard checks again before using the results. */
    private suspend fun <T> startupRead(
        local: Boolean, current: () -> Boolean, browserCookie: String? = null, read: (Reader) -> T,
    ): T = readWhenReady(current) {
        read(Reader(local, current, browserCookie, starting = true))
    }

    /** Bridge reads keep the native login. Browser reads share the local guard
     * but use the browser's own authority and cookie on SSH forwards.
     * Callers outside PluginWebHost cannot supply a URL or obtain the authenticated client. */
    private inner class Reader(
        local: Boolean, private val current: () -> Boolean, private val browserCookie: String? = null,
        private val starting: Boolean = false,
    ) {
        val inventory: JsonObject?

        private fun request(path: String, signed: Boolean, query: Map<String, String> = emptyMap()) =
            Request.Builder().url((root + path).toHttpUrl().newBuilder().apply {
                query.forEach { (key, value) -> addQueryParameter(key, value) }
            }.build()).apply {
                // WebView supplies the forwarder's authority for subresources and
                // WebSockets. Its bootstrap must use the same browser login.
                if (browserCookie == null) remotePort?.let { header("Host", "127.0.0.1:$it") }
                if (signed) header("Cookie", browserCookie ?: cookie)
            }

        private fun <T> read(
            path: String, signed: Boolean, query: Map<String, String> = emptyMap(),
            consume: (okhttp3.Response) -> T,
        ): T = try {
            http.newCall(request(path, signed, query).build()).also { check(current()) }.execute().use { response ->
                // The anonymous probe must be refused. Only classify a refusal after sending credentials.
                if (signed && (response.code == 401 || response.code == 403)) {
                    throw DshHttpException(response.code, "Plugin access denied")
                }
                if (starting && response.code in 502..504) {
                    throw DshHttpException(response.code, "Plugin host unavailable")
                }
                consume(response)
            }
        } catch (error: IOException) {
            // An idle SSH forward can disappear before headers (IOException) or in the body
            // (ProtocolException). Retry the guarded startup sequence, never uploads or commands.
            if (!starting || error is InterruptedIOException || !current()) throw error
            http.connectionPool.evictAll()
            throw DshTransportException("Plugin host unavailable", error)
        }

        fun connect(listener: WebSocketListener): okhttp3.WebSocket {
            val request = request("dsh-go/v1/stream", true).build()
            check(current())
            val socketClient = http.newBuilder().callTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS).build()
            return socketClient.newWebSocket(request, listener)
        }

        fun clip(pkg: String, source: PluginMediaEffect, file: File): String {
            require(validPluginName(pkg) && source.type == "audio" && source.op == "play")
            val id = checkNotNull(source.resource)
            require(id.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,39}")) && source.lease.length in 1..256)
            val params = buildMap {
                put("lease", source.lease)
                source.key?.let { put("key", it) }
            }
            val request = request("dsh-go/v1/media/$pkg/$id", true, params).build()
            val client = http.newBuilder().callTimeout(35, TimeUnit.SECONDS).readTimeout(35, TimeUnit.SECONDS).build()
            check(current())
            return client.newCall(request).execute().use { reply ->
                check(current() && reply.code == 200)
                val type = checkNotNull(reply.header("Content-Type")).substringBefore(';').trim().lowercase()
                check(type in pluginClipTypes)
                val body = checkNotNull(reply.body)
                check(body.contentLength() <= pluginClipBytes)
                body.byteStream().use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var total = 0
                        while (true) {
                            check(current())
                            val size = input.read(buffer)
                            if (size < 0) break
                            total += size
                            check(total <= pluginClipBytes)
                            output.write(buffer, 0, size)
                        }
                        check(total > 0 && current())
                    }
                }
                type
            }
        }

        private fun errorCode(response: okhttp3.Response): String? =
            runCatching {
                val source = checkNotNull(response.body).source()
                check(!source.request(8193L))
                val error = Json.parseToJsonElement(source.readUtf8()).jsonObject
                error.nested("error").field("code") ?: error.field("code")
            }.getOrNull()

        private fun requireSuccess(response: okhttp3.Response) {
            if (response.code == 200) return
            if (response.code == 401 || response.code == 403) throw DshHttpException(response.code, "Plugin access denied")
            val code = errorCode(response)
            if (code != null) throw PluginFailure(code)
            if (response.code == 504) throw PluginFailure("timeout")
            error("Plugin request failed")
        }

        fun invoke(body: JsonObject): JsonObject {
            val payload = body.toString().toRequestBody("application/json".toMediaType())
            val request = request("dsh-go/v1/invoke", true).post(oneShot(payload)).build()
            // Repeating a POST could execute the same command twice.
            check(current())
            return writes.newCall(request).execute().use {
                check(current())
                requireSuccess(it)
                val source = checkNotNull(it.body).source()
                check(!source.request(96L * 1024 + 1))
                val text = source.readUtf8()
                check(current())
                if (text.isBlank() || text == "null") JsonObject(emptyMap()) else Json.parseToJsonElement(text).jsonObject
            }
        }

        // Legacy hosts may send a bare 404 for an absent route. A bridge advertising
        // native-ui is reporting a resource failure, never an empty plugin directory.
        private fun verifyMissingRoute(path: String, response: okhttp3.Response) {
            if (path != "dsh-go/v1/contributions" && path != "dsh-go/v1/capabilities") return
            when (val code = errorCode(response)) {
                "route-not-found" -> return
                null -> if (path == "dsh-go/v1/capabilities") return
                else -> throw PluginFailure(code)
            }
            val bridge = document("dsh-go/v1/capabilities", optional = true) ?: return
            val capabilities = checkNotNull(bridge["capabilities"] as? JsonArray)
            check(bridge["v"] == JsonPrimitive(1) && bridge.field("bridge") != null &&
                capabilities.all { it.presetString() != null })
            if (JsonPrimitive("native-ui") in capabilities) throw PluginFailure("not-found")
        }

        fun document(path: String, query: Map<String, String> = emptyMap(), optional: Boolean = false): JsonObject? =
            read(path, true, query) {
                check(current())
                if (it.code == 404 && optional) {
                    verifyMissingRoute(path, it)
                    return@read null
                }
                requireSuccess(it)
                val source = checkNotNull(it.body).source()
                check(!source.request(4L * 1024 * 1024 + 1))
                Json.parseToJsonElement(source.readUtf8()).jsonObject.also { check(current()) }
            }

        fun asset(pkg: String, src: String): ByteArray = read(pluginAssetPath(pkg, src), true) {
            check(current() && it.code == 200)
            val source = checkNotNull(it.body).source()
            check(!source.request(4L * 1024 * 1024 + 1))
            source.readByteArray().also { check(current()) }
        }

        fun picked(token: String, stream: String, status: String?, file: PluginUpload?): JsonObject {
            require(pluginRequestToken.matches(token) && stream.isNotBlank() && stream.length <= 256)
            val query = mutableMapOf("stream" to stream)
            val operation = if (file != null) "upload" else "complete"
            val payload = if (file != null) {
                require(status == null && file.bytes.size <= 8 * 1024 * 1024)
                query["name"] = file.name
                query["mediaType"] = file.type
                file.bytes.toRequestBody("application/octet-stream".toMediaType())
            } else {
                require(status in setOf("selected", "cancelled", "error"))
                JsonObject(mapOf("status" to JsonPrimitive(status))).toString().toRequestBody("application/json".toMediaType())
            }
            val request = request("dsh-go/v1/files/$token/$operation", true, query).post(oneShot(payload)).build()
            val client = if (file == null) writes else writes.newBuilder().callTimeout(30, TimeUnit.SECONDS).build()
            check(current())
            return client.newCall(request).execute().use {
                check(current() && it.code == 200)
                val source = checkNotNull(it.body).source()
                check(!source.request(if (file != null) 4097L else 96L * 1024 + 1))
                val result = Json.parseToJsonElement(source.readUtf8()).jsonObject
                if (file != null) check(result["v"] == JsonPrimitive(1) && result["file"] is JsonObject)
                check(current())
                result
            }
        }

        init {
            check(port in 1..65535 && if (local) remotePort == null else remotePort != null && remotePort in 1..65535)
            val auth = Regex("""dsh-auth-[a-zA-Z0-9_-]+=[^\s;,]+""")
            check(cookie.matches(auth) && (browserCookie == null || browserCookie.matches(auth)))
            inventory = if (local) {
                // A bridge self-report alone does not prove other apps on this phone are fenced out.
                val path = "dsh-go/v1/inventory"
                read(path, false) {
                    // A missing route during startup proves nothing. Never send a cookie
                    // until this exact request has actually been denied.
                    if (starting && it.code == 404) throw DshRemoteException("gateway/not-ready", "Plugin route unavailable")
                    if (it.isSuccessful) throw PluginGuardFailure()
                    check(it.code == 401 || it.code == 403)
                }
                checkNotNull(document(path)).also {
                    if (it["routeGuard"] != JsonPrimitive(true)) throw PluginGuardFailure()
                }
            } else null
        }

        fun module(path: String): ByteArray = read(path, true) {
            check(current() && it.code == 200)
            check(it.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase() in
                setOf("text/javascript", "application/javascript"))
            val source = checkNotNull(it.body).source()
            check(!source.request(1024L * 1024 + 1))
            source.readByteArray().also { check(current()) }
        }

        fun html() = read("", true) {
            check(it.code == 200 && it.header("Content-Type")?.substringBefore(';') == "text/html")
            val source = checkNotNull(it.body).source()
            check(!source.request(4L * 1024 * 1024 + 1))
            source.readByteArray().also { check(current()) }
        }
    }

    internal suspend fun conversationPlugins(
        local: Boolean, locale: String, bundles: List<PluginBundle>, version: String? = null,
        extensions: Boolean = false, backend: String? = null, current: () -> Boolean,
    ): ConversationPlugins = withContext(Dispatchers.IO) {
        require(validPluginSession(null, backend))
        startupRead(local, current) { reader ->
            val inventory = if (!backend.isNullOrEmpty() && backend != "dsh") null
                else reader.inventory ?: reader.document("dsh-go/v1/inventory", optional = true)
            val query = panelQuery(locale, version = version).toMutableMap()
            if (extensions) query["surfaces"] = (extensionSurfaces + listOf("panels", "plugin", TURN_NOTE)).joinToString(",")
            val path = "dsh-go/v1/contributions"
            val initial = reader.document(path, query, optional = true)
            val features = pluginFeatures(initial, bundles.filter { it.canOpenInPane() }.map { it.name }.toSet(), backend = backend)
            val native = if (features.isEmpty()) initial else {
                query["features"] = features.sorted().joinToString(",")
                reader.document(path, query)
            }
            conversationPluginsFrom(bundles, inventory, native, locale, "files" in features, features - "files", backend)
        }
    }

    internal suspend fun conversationView(
        local: Boolean, locale: String, panel: ConversationPanelEntry, session: String,
        version: String? = null, current: () -> Boolean,
    ): List<PanelLine> = withContext(Dispatchers.IO) {
        val path = panel.bridgePath()
        val query = panelQuery(locale, pluginScope(session.takeIf { panel.sessionScoped }), version, panel.offered)
        readWithSingleRecovery(current) {
            panel.lines(checkNotNull(Reader(local, current).document(path, query)))
        }
    }

    /** A static view works without a stream. Only try a passive connection when
     * this bridge explicitly advertises it, and never block the first view on it. */
    internal suspend fun supportsPanelStream(local: Boolean, current: () -> Boolean): Boolean =
        withContext(Dispatchers.IO) {
            try {
                if (!current()) return@withContext false
                val info = readWithSingleRecovery(current) {
                    Reader(local, current).document("dsh-go/v1/capabilities", optional = true)
                } ?: return@withContext false
                info["v"] == JsonPrimitive(1) &&
                    (info["capabilities"] as? JsonArray)?.contains(JsonPrimitive("native-stream")) == true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                false
            }
        }

    internal suspend fun pluginView(
        scope: PaneScope, panel: ConversationPanelEntry, current: () -> Boolean,
    ): PluginDocument = withContext(Dispatchers.IO) {
        val path = panel.bridgePath()
        val query = panelQuery(scope.locale, scope.target(panel), scope.version, panel.offered)
        readWithSingleRecovery(current) {
            val response = checkNotNull(Reader(scope.local, current).document(path, query))
            panel.document(response)
        }
    }

    internal suspend fun pluginInvoke(
        local: Boolean, call: PluginInvocation, current: () -> Boolean,
    ): JsonObject = withContext(Dispatchers.IO) {
        val body = call.body()
        Reader(local, current).invoke(body).also { check(current()) }
    }

    internal suspend fun pluginClip(
        local: Boolean, pkg: String, source: PluginMediaEffect, file: File, current: () -> Boolean,
    ): String = withContext(Dispatchers.IO) {
        Reader(local, current).clip(pkg, source, file)
    }

    /** The URL is derived from the owning contribution, never from a remote image URL. */
    internal fun pluginAssets(local: Boolean, pkg: String, current: () -> Boolean): suspend (String) -> ByteArray {
        val reader by lazy { Reader(local, current) }
        return { src -> withContext(Dispatchers.IO) { check(current()); reader.asset(pkg, src) } }
    }

    internal suspend fun picked(
        local: Boolean, token: String, stream: String, status: String?, file: PluginUpload?, current: () -> Boolean,
    ): JsonObject = withContext(Dispatchers.IO) {
        check(current())
        Reader(local, current).picked(token, stream, status, file)
    }

    internal suspend fun pluginInventory(local: Boolean, current: () -> Boolean): JsonObject? = withContext(Dispatchers.IO) {
        startupRead(local, current) { reader ->
            reader.inventory ?: reader.document("dsh-go/v1/inventory", optional = true)
        }
    }

    internal suspend fun prepare(context: Context, local: Boolean, current: () -> Boolean, island: PluginIsland? = null): PluginPage =
        prepareBrowser(local, current, island) { pluginBrowserResources(context, island) }

    private fun Reader.page(cookie: String, assets: Pair<String, IslandAssets?>): PluginPage {
        val html = html()
        val module = webBootModule(html.decodeToString(), this::module)
        return PluginPage(html, assets.first, cookie, assets.second, module)
    }

    /** Resolve the clicked registration and prepare its browser from the same fresh guarded GETs.
     * A startup retry starts at the anonymous guard again. SSH browser authority is separate. */
    internal suspend fun <T> prepareLocalEntry(
        current: () -> Boolean, resolve: (JsonObject) -> Pair<T, PluginIsland?>,
        resources: (PluginIsland) -> Pair<String, IslandAssets?>,
    ): Pair<T, PluginFirstPage?> = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        startupRead(true, { job.isActive && current() }) { reader ->
            val inventory = checkNotNull(reader.inventory)
            val (declarations, island) = resolve(inventory)
            val first = island?.let {
                check(it.valid(inventory))
                PluginFirstPage(this@PluginWebHost, it, current, reader.page(cookie, resources(it)))
            }
            declarations to first
        }
    }

    internal suspend fun prepareBrowser(
        local: Boolean, current: () -> Boolean, island: PluginIsland? = null,
        resources: () -> Pair<String, IslandAssets?>,
    ): PluginPage = withContext(Dispatchers.IO) {
        check(current() && local == (remotePort == null))
        val browserCookie = if (local) cookie else checkNotNull(webLogin).invoke()
        check(current())
        val assets by lazy(resources)
        startupRead(local, current, browserCookie) { reader ->
            if (island != null) {
                check(island.valid(checkNotNull(reader.inventory ?: reader.document("dsh-go/v1/inventory"))))
            }
            reader.page(browserCookie, assets)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    internal fun open(
        view: WebView, platform: PluginWebViews, cookies: CookieManager, name: String?, page: PluginPage,
        session: String?, cordis: Boolean, sidebar: Boolean, place: PluginWebPlace?, landing: PluginIsland?,
        bridge: WebHomeBridge?, current: () -> Boolean,
        theme: () -> JsonObject, onReady: (Boolean) -> Unit, onGone: () -> Unit,
        onLoad: () -> Unit, onFailure: (PluginLoadFailure) -> Unit,
    ) {
        fun fail() = onFailure(PluginLoadFailure.Other)
        check(current() && (name == null || validPluginName(name)))
        val island = page.island
        check(island == null || landing == null)
        val destination = webLaunch(name, session, cordis, sidebar, place, landing)
        val target = destination.session
        val fragment = island?.spec?.fragment.orEmpty()
        fun withoutFragment(url: String) = if (fragment.isEmpty()) url else url.removeSuffix(fragment)
        fun sessionHop(url: String) = (target != null || bridge?.openingSession == true) &&
            webSessionHop(root, withoutFragment(url))
        fun matches(url: String) = withoutFragment(url) == root || sessionHop(url)
        var load = 0
        var mountedPageIsland = false
        if (bridge != null) {
            check(island == null && (!bridge.isHome || (name == null && landing == null)))
            bridge.attach(view, root, target, current)
        }
        if (island != null) {
            check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
            view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            WebViewCompat.addWebMessageListener(view, "DshGoIsland", setOf(root.removeSuffix("/"))) {
                    _, message, origin, mainFrame, _ ->
                if (mainFrame && origin.toString().trimEnd('/') == root.removeSuffix("/") && current()) {
                    val frame = runCatching {
                        message.data?.takeIf { it.length <= 8192 }?.let { Json.parseToJsonElement(it) as? JsonObject }
                    }.getOrNull()
                    if (frame != null && frame["load"].presetNumber() == load.toLong() && load > 0) {
                        when (frame.field("t")) {
                            "ready" -> if (island.spec.accepts(frame, load)) {
                                mountedPageIsland = !island.spec.chat && !island.spec.overlay && island.spec.probeBoot == null
                                onReady(true)
                            } else fail()
                            "hit" -> if (view is PluginOverlayView) view.regions = frame.overlayRects().orEmpty()
                            "error", "empty" -> fail()
                        }
                    }
                }
            }
        }
        cookies.setAcceptThirdPartyCookies(view, false)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        // The authenticated document is fixed. Also restrict WebSockets, workers and form targets:
        // WebViewClient does not intercept every kind of request and cookies alone ignore the port.
        val policy = "default-src 'self'; script-src 'self' ${page.bootHashes}; style-src 'self' 'unsafe-inline'; " +
            "img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self' ws://127.0.0.1:$port; " +
            "object-src 'none'; frame-src 'none'; base-uri 'self'; worker-src 'none'; form-action 'self'"
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!current() || !request.isForMainFrame || request.method != "GET") return true
                val url = request.url.toString()
                if (sessionHop(url)) return false
                // Feedback is window.open(..., "_blank"). Only a user gesture on the
                // active first-party page can leave its isolated WebView.
                if (bridge != null && name == null && island == null && landing == null && request.hasGesture() &&
                    !request.isRedirect && webExternalLink(root, url)
                ) view.context.forumBrowser(url)
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                if (current() && sameHost(url)) {
                    if (!request.isForMainFrame) {
                        if (island?.spec?.blocksWorkspaceBootstrap(request.method, request.url.path) == true) {
                            // Refuse the implicit write. A fabricated success would attach a nonexistent session.
                            return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), null)
                        }
                        val module = page.module
                        if (module != null && request.method == "GET" && url == root + module.path) {
                            return WebResourceResponse(
                                "text/javascript", "UTF-8", 200, "OK",
                                mapOf("Cache-Control" to "no-store"), module.bytes.inputStream(),
                            )
                        }
                        return null
                    }
                    if (matches(url) && request.method == "GET") return WebResourceResponse(
                        "text/html", "UTF-8", 200, "OK",
                        mapOf("Content-Security-Policy" to policy, "Referrer-Policy" to "no-referrer", "Cache-Control" to "no-store"),
                        page.html.inputStream(),
                    )
                }
                return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), null)
            }

            private var opened = false

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (!current()) return
                if (view is PluginOverlayView) view.regions = emptyList()
                load++
                mountedPageIsland = false
                bridge?.started()
                onReady(false)
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (!current() || !matches(url)) return fail()
                if (page.module == null || island != null) finish(view)
                else checkMount(view, load, retry = true)
            }

            // An HTTP 200 and onPageFinished can still mean a blank WebView after
            // an unsupported JavaScript feature or a failed module evaluation.
            // These pinned clients synchronously mount their boot UI under #root.
            private fun checkMount(view: WebView, generation: Int, retry: Boolean) {
                if (!current() || generation != load) return
                view.evaluateJavascript(WEB_MOUNTED) { result ->
                    if (!current() || generation != load) return@evaluateJavascript
                    when {
                        result == "true" -> finish(view)
                        retry -> view.postDelayed({ checkMount(view, generation, retry = false) }, 1_000)
                        else -> fail()
                    }
                }
            }

            private fun finish(view: WebView) {
                if (island == null) onReady(true)
                val open = when {
                    island != null -> island.script(++load, theme())
                    !opened -> destination.script()
                    else -> ""
                }
                opened = true
                val opener = page.opener + "\n" + open
                if (bridge != null) bridge.finished(view, opener) else view.evaluateJavascript(opener, null)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) fail()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (!current() || !fatalPluginHttpError(request.isForMainFrame, response.statusCode,
                        request.url.path, mountedPageIsland)) return
                // A synthetic 403 for blocked navigation is not evidence about the user's login.
                val url = request.url.toString()
                val hostRequest = if (request.isForMainFrame) matches(url) && request.method == "GET"
                    else sameHost(url) && request.url.path?.startsWith("/dsh-go/v1/") == true
                onFailure(if (hostRequest) pluginHttpFailure(response.statusCode) else PluginLoadFailure.Other)
            }
        }
        platform.guard(view) { onGone() }
        cookies.setCookie(root, "${page.browserCookie}; Path=/; HttpOnly; SameSite=Strict") { ok ->
            if (!ok || !current()) fail()
            else view.doOnLayout {
                if (!current()) return@doOnLayout
                onLoad()
                view.loadUrl(root + fragment)
            }
        }
    }
}

@Composable
internal fun PluginWeb(
    host: PluginWebHost, views: PluginWebViews, name: String, local: Boolean, strings: L10n,
    current: () -> Boolean, onClose: () -> Unit,
) {
    require(validPluginName(name))
    AuthenticatedWeb(host, views, name, null, local, strings, current, onClose)
}

/** One login-scoped launcher. Remote Web always opens the root without a session or panel target. */
val LocalRelayWeb = staticCompositionLocalOf<(@Composable (() -> Boolean, (() -> Unit)?) -> Unit)?> { null }

@Composable
fun SessionWeb(
    host: PluginWebHost?, session: String?, local: Boolean, relay: Boolean, strings: L10n,
    current: () -> Boolean, onClose: () -> Unit, cordis: Boolean = false, sidebar: Boolean = false,
    voiceInput: Boolean = false,
) {
    val remote = LocalRelayWeb.current
    val launch = LocalWebHomeLaunch.current
    if (relay && launch != null) {
        // A relay cannot receive a target. Return to its one existing lease.
        LaunchedEffect(Unit) { if (current()) launch(WebLaunch.home()) }
        return
    }
    if (relay && remote != null) {
        remote(current, onClose)
        return
    }
    val platform = PluginWebHost.views
    if (relay || host == null || platform == null) {
        BackHandler(onBack = onClose)
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            TextButton(onClick = onClose) { Text(strings.commonBack) }
            Text(if (relay) strings.webRelayUnavailable else strings.webHostUnavailable)
        }
        return
    }
    AuthenticatedWeb(host, platform, null, session, local, strings, current, onClose, cordis, sidebar,
        place = if (voiceInput) PluginWebPlace.VoiceInput else null)
}

@Composable
internal fun AuthenticatedWeb(
    host: PluginWebHost, views: PluginWebViews, name: String?, session: String?, local: Boolean, strings: L10n,
    current: () -> Boolean, onClose: () -> Unit, cordis: Boolean = false, sidebar: Boolean = false,
    place: PluginWebPlace? = null, landing: PluginIsland? = null,
) {
    val launch = LocalWebHomeLaunch.current
    if (launch != null) {
        // Only explicit full-page destinations pass here. Embedded plugin frames
        // and configuration controls remain in their original native route.
        val request = remember(host, name, session, cordis, sidebar, place, landing) {
            runCatching { webLaunch(name, session, cordis, sidebar, place, landing) }.getOrNull()
        }
        if (request == null) {
            BackHandler(onBack = onClose)
            TextButton(onClick = onClose, modifier = Modifier.safeDrawingPadding()) {
                Text(strings.webTargetPageFailed)
            }
        } else LaunchedEffect(request) {
            if (current()) launch(request)
        }
        return
    }
    val adapt = LocalWebPhoneLayout.current
    val bridge = remember(host, adapt, name, session, cordis, sidebar, place, landing) { WebHomeBridge(adapt) }
    WebPage(bridge, strings, local, onClose) {
        PluginWebFrame(host, views, name, session, local, strings, current, cordis, sidebar, place = place,
            landing = landing, bridge = bridge)
    }
}

@Composable
internal fun PluginWebFrame(
    host: PluginWebHost, views: PluginWebViews, name: String?, session: String?, local: Boolean, strings: L10n,
    current: () -> Boolean, cordis: Boolean = false, sidebar: Boolean = false,
    island: PluginIsland? = null, onIslandFailure: ((PluginLoadFailure) -> Unit)? = null,
    place: PluginWebPlace? = null, landing: PluginIsland? = null, bridge: WebHomeBridge? = null,
    onIslandReady: (() -> Unit)? = null,
    firstPage: PluginFirstPage? = null,
) {
    val context = LocalContext.current
    var retry by remember { mutableIntStateOf(0) }
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val zoom = (LocalDensity.current.fontScale * 100).toInt().coerceIn(50, 300)
    val theme by rememberUpdatedState(remember(colors, dark) { islandTheme(colors, dark) })
    val owner by rememberUpdatedState(current)
    val overlay = island?.overlay == true
    if (!overlay) DisposableEffect(Unit) {
        val ticket = Any()
        foregroundPluginViews[ticket] = Unit
        onDispose { foregroundPluginViews.remove(ticket) }
    }
    Column(Modifier.fillMaxSize()) {
        key(host, name, session, cordis, sidebar, island, place, landing, retry) {
            var failure by remember { mutableStateOf<PluginLoadFailure?>(null) }
            val failed = failure != null
            var gone by remember { mutableStateOf(false) }
            var unavailable by remember { mutableStateOf(false) }
            var loaded by remember { mutableStateOf(false) }
            var requested by remember { mutableStateOf(false) }
            val visible = island == null || loaded
            var ready by remember { mutableStateOf<WebView?>(null) }
            var pending by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
            var multiple by remember { mutableStateOf(false) }
            var document by remember { mutableIntStateOf(0) }
            var pickedFrom by remember { mutableStateOf<WebPickOrigin?>(null) }
            fun deliver(result: List<Uri>) {
                val callback = pending ?: return
                pending = null
                val origin = pickedFrom
                pickedFrom = null
                val valid = result.isNotEmpty() && failure == null && loaded && owner() &&
                    origin?.matches(document, ready?.url) == true &&
                    (multiple || result.size == 1) && result.all(views::acceptsDocument)
                callback.onReceiveValue(if (valid) result.toTypedArray() else null)
            }
            val single = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { deliver(listOfNotNull(it)) }
            val many = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { deliver(it) }
            LaunchedEffect(failed) {
                if (failed) return@LaunchedEffect
                // IO preparation and file chooser callbacks may suspend. Keep the
                // entire profile lifetime, including destruction, on Android's UI looper.
                withContext(Dispatchers.Main.immediate) {
                    val profile = "pocket-plugin-" + UUID.randomUUID()
                    val live = java.util.concurrent.atomic.AtomicBoolean(true)
                    var cookies: CookieManager? = null
                    try {
                        unavailable = !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) ||
                            (bridge != null || island != null) &&
                            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
                        check(!unavailable)
                        bridge?.prepare(context)
                        check(owner())
                        val first = if (local && island != null && retry == 0) firstPage?.take(host, island) else null
                        val page = first ?: host.prepare(context, local, { live.get() && owner() }, island)
                        check(owner())
                        val view = if (overlay) PluginOverlayView(context) else WebView(context)
                        ready = view
                        WebViewCompat.setProfile(view, profile)
                        sizePluginWebView(view)
                        val isolated = WebViewCompat.getProfile(view).cookieManager
                        cookies = isolated
                        view.isSaveEnabled = false
                        view.isSaveFromParentEnabled = false
                        view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                        if (name == null && island == null) view.webChromeClient = object : WebChromeClient() {
                            override fun onShowFileChooser(
                                webView: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams,
                            ): Boolean {
                                val url = webView.url
                                if (!owner() || !live.get() || !loaded || failure != null || url == null || pending != null || webView !== view ||
                                    params.mode !in listOf(FileChooserParams.MODE_OPEN, FileChooserParams.MODE_OPEN_MULTIPLE)) {
                                    callback.onReceiveValue(null)
                                    return true
                                }
                                pickedFrom = WebPickOrigin(document, url)
                                pending = callback
                                multiple = params.mode == FileChooserParams.MODE_OPEN_MULTIPLE
                                val types = views.acceptedTypes(params.acceptTypes.toList()).toTypedArray()
                                try {
                                    if (multiple) many.launch(types) else single.launch(types)
                                } catch (_: Exception) { deliver(emptyList()) }
                                return true
                            }
                        }
                        val target = if (bridge != null) bridge.landing(session) else session
                        host.open(view, views, isolated, name, page, target, cordis, sidebar, place, landing, bridge,
                            { live.get() && owner() && failure == null }, { theme }, { readyNow ->
                                loaded = readyNow
                                if (!readyNow) document++
                            },
                            onGone = { gone = true; failure = PluginLoadFailure.Other }, onLoad = { requested = true }) {
                            if (failure == null) failure = it
                        }
                        awaitCancellation()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Exception) {
                        failure = error.pluginLoadFailure()
                    } finally {
                        live.set(false)
                        deliver(emptyList())
                        // Never clear the default profile if isolation was unavailable or setup failed.
                        runCatching { cookies?.removeAllCookies(null) }
                        ready?.let { view ->
                            bridge?.detach(view)
                            runCatching { views.destroy(view) }
                            runCatching { ProfileStore.getInstance().deleteProfile(profile) }
                            ready = null
                        }
                    }
                }
            }
            val view = ready
            if (island == null && view != null && !loaded && !failed) {
                LaunchedEffect(view) {
                    delay(30_000)
                    if (!loaded && owner() && failure == null) failure = PluginLoadFailure.Other
                }
            }
            if (island != null) {
                LaunchedEffect(requested, visible, failed) {
                    if (!visible && !failed) {
                        // Host startup and the island's own handshake are separate waits.
                        // A cold engine may spend the whole ready interval fetching assets.
                        delay(if (requested) island.timeout else 30_000L)
                        // A ready frame can arrive before Compose restarts this effect.
                        if (!loaded && owner() && failure == null) failure = PluginLoadFailure.Other
                    }
                    if (owner()) {
                        val reason = failure
                        if (reason != null) onIslandFailure?.invoke(reason)
                        else if (visible) onIslandReady?.invoke()
                    }
                }
                LaunchedEffect(view, visible, theme) {
                    if (visible && view != null && owner()) {
                        view.evaluateJavascript("window.__dshGoIsland && window.__dshGoIsland.setTheme(" + theme + ");", null)
                    }
                }
            }
            when {
                failed && onIslandFailure != null -> Unit
                failed -> PluginWebError(strings, unavailable, name != null || island != null, gone, failure) { retry++ }
                else -> Box(Modifier.fillMaxSize()) {
                    if (view != null) AndroidView(factory = { view }, modifier = Modifier.fillMaxSize()) {
                        it.visibility = if (visible) android.view.View.VISIBLE else android.view.View.INVISIBLE
                        views.setDark(it, dark)
                        views.setTextZoom(it, zoom)
                    }
                    if (!loaded && !overlay) PluginOpeningIndicator(strings, island == null)
                }
            }
        }
    }
}

/** One stable progress surface from the host lookup through the first web frame. */
@Composable
internal fun PluginOpeningIndicator(strings: L10n, linear: Boolean) {
    var waiting by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(180)
        waiting = true
    }
    if (!waiting) return
    val mark = Modifier.testTag("plugin-opening").semantics { contentDescription = strings.stateLoading }
    if (linear) LinearProgressIndicator(mark.fillMaxWidth().height(2.dp))
    else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(mark.size(28.dp))
    }
}

@Composable
internal fun PluginWebError(
    strings: L10n, unavailable: Boolean, plugin: Boolean, gone: Boolean = false,
    failure: PluginLoadFailure? = null, retry: () -> Unit,
) {
    // Leave the floating home and drawer controls clear of the retry action.
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
        Text(failure.description(strings, when {
            gone -> strings.webPageClosed
            plugin -> strings.pluginsIslandFailed
            else -> strings.webPageNotOpened
        }))
        if (unavailable) Text("${strings.commonUpdate} Android System WebView")
        Button(onClick = retry) { Text(if (gone) strings.webReopen else strings.commonRetry) }
    }
}
