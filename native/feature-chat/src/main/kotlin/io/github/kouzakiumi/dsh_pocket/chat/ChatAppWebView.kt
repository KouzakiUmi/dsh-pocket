package io.github.kouzakiumi.dsh_pocket.chat

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.*
import androidx.compose.runtime.*
import java.util.UUID
import org.json.JSONObject

/** Keep a separate budget from plugin WebViews, as in dsh_ui_app_budget.dart. */
internal class ChatAppBudget(private val limit: Int) {
    private val active = linkedSetOf<ChatAppSession>()

    fun acquire(session: ChatAppSession, user: Boolean): Boolean {
        if (session in active) return true
        if (active.size >= limit) {
            val victim = active.firstOrNull { !it.fullscreen && !it.visible }
                ?: active.firstOrNull { user && !it.fullscreen }
                ?: return false
            victim.close()
        }
        active.add(session)
        return true
    }

    fun release(session: ChatAppSession) { active.remove(session) }
}

private var liveApps: ChatAppBudget? = null

internal fun deviceAppBudget(context: Context): ChatAppBudget {
    liveApps?.let { return it }
    val manager = context.getSystemService(ActivityManager::class.java)
    val bytes = ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }.totalMem
    return ChatAppBudget(when {
        manager?.isLowRamDevice != false || bytes < 5_905_580_032L -> 1
        bytes < 10_200_547_328L -> 2
        else -> 3
    }).also { liveApps = it }
}

/** One document per code fence. Reparent the same view on fullscreen transitions.
 * No JavaScript interface, file chooser, permission grant or authenticated client. */
internal class ChatAppSession(val source: String, private val budget: ChatAppBudget) {
    private val origin = miniAppOrigin(source)
    var web by mutableStateOf<WebView?>(null)
        private set
    var height by mutableIntStateOf(220)
    var visible by mutableStateOf(false)
    var fullscreen by mutableStateOf(false)
    var ready by mutableStateOf(false)
    var stopped by mutableStateOf(false)
    var link by mutableStateOf<String?>(null)
    var left by mutableStateOf(false)
    val errors = mutableStateListOf<String>()
    @Volatile private var document: ByteArray? = null
    private var nonce = ""
    private var style = ""
    private var lastLeft = 0L
    private var paused = false

    fun close() {
        document = null
        val old = web
        web = null
        stopped = true
        fullscreen = false
        link = null
        budget.release(this)
        if (old != null) {
            (old.parent as? ViewGroup)?.removeView(old)
            old.destroy()
        }
    }

    fun quiet(value: Boolean) {
        if (paused == value) return
        paused = value
        web?.let { view ->
            view.evaluateJavascript("window.__dshApp&&window.__dshApp.quiet($value)", null)
            if (paused) view.onPause() else view.onResume()
        }
    }

    fun restyle(css: String, zoom: Int) {
        val view = web ?: return
        if (view.settings.textZoom != zoom) view.settings.textZoom = zoom
        if (style == css) return
        style = css
        view.evaluateJavascript("(function(){var s=document.querySelector('style[data-dsh-app]');" +
            "if(s)s.textContent=" + JSONObject.quote(css) + "})()", null)
    }

    private fun load(view: WebView) {
        nonce = UUID.randomUUID().toString()
        ready = false
        errors.clear()
        // Serve the entry document in memory at its real per-fence origin. A
        // synthetic data: top-level navigation is rejected by the navigation guard.
        document = miniAppDocument(source, nonce, style, paused).encodeToByteArray()
        if (view.url == origin.toString()) view.reload() else view.loadUrl(origin.toString())
        val token = nonce
        view.postDelayed({ if (view === web && token == nonce) ready = true }, 8000)
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun start(context: Context, user: Boolean, css: String, zoom: Int) {
        if (!budget.acquire(this, user)) return
        if (web != null) {
            load(checkNotNull(web))
            return
        }
        try {
            val view = WebView(context)
            web = view
            stopped = false
            left = false
            style = css
            paused = false
            view.setBackgroundColor(0)
            view.overScrollMode = WebView.OVER_SCROLL_NEVER
            view.settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                setGeolocationEnabled(false)
                javaScriptCanOpenWindowsAutomatically = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                mediaPlaybackRequiresUserGesture = true
                domStorageEnabled = true
                textZoom = zoom
                javaScriptEnabled = true
            }
            CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
            view.setDownloadListener { _, _, _, _, _ -> }
            view.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                    if (v !== web) return true
                    if (!request.isForMainFrame) return false
                    val url = request.url.toString()
                    return when (miniAppNavigation(origin, url)) {
                        AppNavigation.Stay -> false
                        AppNavigation.Confirm -> {
                            if (link == null && (visible || fullscreen)) link = url
                            true
                        }
                        AppNavigation.Block -> true
                    }
                }
                override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val u = request.url
                    if (request.isForMainFrame && request.method == "GET" && u.toString() == origin.toString()) {
                        document?.let { bytes ->
                            return WebResourceResponse("text/html", "UTF-8", 200, "OK",
                                mapOf("Cache-Control" to "no-store", "Content-Security-Policy" to APP_POLICY),
                                bytes.inputStream())
                        }
                    }
                    if (!request.isForMainFrame && (u.scheme in listOf("data", "blob") ||
                        miniAppNavigation(origin, u.toString()) == AppNavigation.Confirm)) return null
                    return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), null)
                }
                override fun onPageStarted(v: WebView, url: String, icon: Bitmap?) {
                    if (web !== v || url == "about:blank" || miniAppNavigation(origin, url) == AppNavigation.Stay) return
                    v.stopLoading()
                    val now = SystemClock.elapsedRealtime()
                    if (lastLeft != 0L && now - lastLeft < 3000) close() else {
                        lastLeft = now
                        left = true
                        load(v)
                    }
                }
                override fun onPageFinished(v: WebView, url: String) {
                    val token = nonce
                    v.postDelayed({ if (v === web && token == nonce) ready = true }, 800)
                }
                override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (web === v) close()
                    return true
                }
            }
            view.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    if (web !== view) return true
                    val raw = message.message().orEmpty()
                    val prefix = "$APP_SIGNAL$nonce:"
                    when {
                        raw.startsWith(prefix + "h:") -> raw.substring(prefix.length + 2).toIntOrNull()?.let {
                            height = it.coerceIn(160, 480)
                        }
                        raw == prefix + "p:1" -> ready = true
                        raw.startsWith(prefix + "e:") -> errorLine(raw.substring(prefix.length + 2))
                        !raw.startsWith(APP_SIGNAL) && message.messageLevel() == ConsoleMessage.MessageLevel.ERROR ->
                            errorLine(raw)
                    }
                    return true
                }
            }
            load(view)
        } catch (_: Exception) {
            close()
        }
    }

    private fun errorLine(message: String) {
        if (errors.size >= 5) return
        val text = miniAppError(message) ?: return
        if (text !in errors) errors.add(text)
    }
}
