package io.github.kouzakiumi.dsh_pocket.settings

import android.annotation.SuppressLint
import android.view.View
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

// The two 2.3.25 mirrors, verified against both repositories' 11.4.1 file manifests.
internal val mermaidUrls = listOf(
    "https://cdn.jsdelivr.net/npm/mermaid@11.4.1/dist/mermaid.min.js",
    "https://unpkg.com/mermaid@11.4.1/dist/mermaid.min.js",
)
private const val scriptBytes = 2_571_900L
private const val scriptIntegrity = "pDvBr9RG+cTMZqxd1F0C6NZeJvxTROwO94f4jW3bb54="

internal fun verifiedMermaid(bytes: ByteArray): Boolean = bytes.size.toLong() == scriptBytes &&
    Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes)) == scriptIntegrity

// No host, login, cookie jar, referrer, chart text or document URL is given to this client.
private val scriptClient by lazy {
    OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(12, TimeUnit.SECONDS).build()
}

private suspend fun fetchMermaid(url: String): String? = suspendCancellableCoroutine { continuation ->
    require(url in mermaidUrls)
    val call = scriptClient.newCall(Request.Builder().url(url).build())
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resume(null)
        override fun onResponse(call: Call, response: Response) {
            val script = runCatching {
                response.use {
                    if (it.code != 200) return@use null
                    val source = it.body?.source() ?: return@use null
                    if (source.request(scriptBytes + 1)) return@use null
                    source.readByteArray().takeIf(::verifiedMermaid)?.toString(Charsets.UTF_8)
                }
            }.getOrNull()
            continuation.resume(script)
        }
    })
}

@Volatile private var cachedMermaid: String? = null
private suspend fun library(): String {
    cachedMermaid?.let { return it }
    for (url in mermaidUrls) {
        currentCoroutineContext().ensureActive()
        fetchMermaid(url)?.let { cachedMermaid = it; return it }
    }
    throw IOException()
}

/** An opaque data document with no embedded scripts, chart inputs or external resource origins. */
internal fun mermaidPage(background: Int) = """
    <!doctype html><html><head><meta charset="utf-8">
    <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'none'; style-src 'unsafe-inline'; img-src data:; font-src data:; connect-src 'none'; base-uri 'none'; form-action 'none'; frame-src 'none'; worker-src 'none'">
    <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=6, user-scalable=yes">
    <style>body{margin:0;box-sizing:border-box;background:#${(background and 0xffffff).toString(16).padStart(6, '0')};
    min-height:100vh;padding:24px 16px;display:flex;align-items:center;justify-content:center}
    img{width:100%;height:auto}</style></head><body></body></html>
""".trimIndent()

// The only variable input is encoded data. Display the result as an inert image, without installing
// the generated markup, calling bindFunctions or exposing any JavaScript interface to Android.
internal fun mermaidRender(source: String, dark: Boolean) = """
    (async function(){
      try {
        const text = new TextDecoder().decode(Uint8Array.from(atob('${Base64.getEncoder().encodeToString(source.toByteArray())}'), c => c.charCodeAt(0)));
        mermaid.initialize({startOnLoad:false,securityLevel:'strict',suppressErrorRendering:true,
          theme:'${if (dark) "dark" else "default"}',maxTextSize:50000,maxEdges:500});
        const result = await mermaid.render('dsh-chart', text);
        const image = document.createElement('img');
        image.onload = () => document.title = 'ready';
        image.onerror = () => document.title = 'syntax';
        image.src = 'data:image/svg+xml;charset=UTF-8,' + encodeURIComponent(result.svg);
        document.body.replaceChildren(image);
      } catch (_) { document.title = 'syntax'; }
    })();void 0;
""".trimIndent()

@Composable
internal fun rememberMermaidPreview(
    strings: L10n, current: () -> Boolean, platform: PluginWebViews? = PluginWebHost.views,
): (String) -> Unit {
    var selected by remember { mutableStateOf<String?>(null) }
    val live by rememberUpdatedState(current)
    val source = selected
    if (source != null && !live()) {
        SideEffect { selected = null }
    } else if (source != null) {
        Dialog(onDismissRequest = { selected = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Surface(Modifier.fillMaxSize()) {
                val clipboard = LocalClipboardManager.current
                var attempt by remember { mutableIntStateOf(0) }
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconButton(onClick = { selected = null }) { ChatGlyph(0xe000, strings.commonBack) }
                        Text(strings.chatChartPreview, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        IconButton(onClick = { if (live()) clipboard.setText(AnnotatedString(source)) }) {
                            ChatGlyph(0xe01e, strings.chatCopyCode)
                        }
                    }
                    key(source, attempt) { MermaidPage(source, strings, platform, { live() }) { attempt++ } }
                }
            }
        }
    }
    return remember { { code: String -> if (live()) selected = code } }
}

private enum class ChartState { Loading, Ready, Offline, Invalid, Gone }

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MermaidPage(source: String, s: L10n, platform: PluginWebViews?, current: () -> Boolean, retry: () -> Unit) {
    val context = LocalContext.current
    val background = MaterialTheme.colorScheme.surface
    val dark = background.luminance() < .5f
    val live by rememberUpdatedState(current)
    var state by remember { mutableStateOf(ChartState.Loading) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    LaunchedEffect(source, platform, dark) {
        if (source.isBlank() || source.length > 50_000) {
            state = ChartState.Invalid
            return@LaunchedEffect
        }
        if (platform == null) {
            state = ChartState.Gone
            return@LaunchedEffect
        }
        state = ChartState.Loading
        var active = true
        var allocated: WebView? = null
        try {
            val script = library()
            if (!live()) return@LaunchedEffect
            val chart = WebView(context)
            allocated = chart
            chart.settings.apply {
                blockNetworkLoads = true
                allowFileAccess = false
                allowContentAccess = false
                domStorageEnabled = false
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                setGeolocationEnabled(false)
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode = WebSettings.LOAD_NO_CACHE
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                javaScriptEnabled = true
            }
            chart.setOnLongClickListener { true }
            chart.setBackgroundColor(background.toArgb())
            chart.webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView, title: String?) {
                    if (!active || !live() || state != ChartState.Loading) return
                    when (title) {
                        "ready" -> state = ChartState.Ready
                        "syntax" -> state = ChartState.Invalid
                    }
                }
            }
            chart.webViewClient = object : WebViewClient() {
                var started = false
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    if (request.url.scheme == "data") return null
                    return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), null)
                }
                override fun onPageFinished(view: WebView, url: String?) {
                    if (!active || started || !live()) return
                    started = true
                    view.evaluateJavascript(script + "\n;void 0;") {
                        if (active && live() && state == ChartState.Loading) view.evaluateJavascript(mermaidRender(source, dark), null)
                    }
                }
            }
            platform.guard(chart) { if (active) state = ChartState.Gone }
            browser = chart
            chart.loadDataWithBaseURL(null, mermaidPage(background.toArgb()), "text/html", "UTF-8", null)
            snapshotFlow { state }.first { it == ChartState.Gone || it == ChartState.Invalid }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            state = if (error is IOException) ChartState.Offline else ChartState.Gone
        } finally {
            active = false
            browser = null
            allocated?.let { runCatching { platform.destroy(it) } }
        }
    }
    LaunchedEffect(browser) {
        if (browser != null) {
            delay(15_000)
            if (state == ChartState.Loading) state = ChartState.Gone
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val view = browser
        if (view != null && state != ChartState.Gone && state != ChartState.Invalid) key(view) {
            AndroidView(factory = { view }, modifier = Modifier.fillMaxSize()) {
                it.visibility = if (state == ChartState.Ready) View.VISIBLE else View.INVISIBLE
            }
        }
        when (state) {
            ChartState.Loading -> CircularProgressIndicator(Modifier.size(22.dp))
            ChartState.Ready -> Unit
            ChartState.Invalid -> Text(s.chatMermaidSyntaxError)
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (state == ChartState.Offline) s.chatMermaidNeedsNetwork else s.chatChartClosed)
                TextButton(onClick = retry) { Text(if (state == ChartState.Offline) s.commonRetry else s.webReopen) }
            }
        }
    }
}
