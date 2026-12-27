package io.github.kouzakiumi.dsh_pocket.shell

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.webkit.*
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.settings.PluginWebHost

internal const val REMOTE_CONSOLE = "https://dsh.r2049.cn/app"

internal fun consoleUrl(raw: String?): Boolean = raw != null && runCatching {
    java.net.URI(raw).let {
        it.scheme == "https" && it.host == "dsh.r2049.cn" && it.port in listOf(-1, 443) &&
            it.rawUserInfo == null && it.rawAuthority == it.authority
    }
}.getOrDefault(false)

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun RemoteConsole(s: L10n, back: () -> Unit) {
    val context = LocalContext.current
    val platform = PluginWebHost.views
    var renderer by remember { mutableStateOf<WebView?>(null) }
    var failed by remember { mutableStateOf(false) }
    var stopped by remember { mutableLongStateOf(0L) }
    fun close() {
        val view = renderer
        if (view?.canGoBack() == true) view.goBack() else back()
    }
    fun external(url: String) {
        if (!url.startsWith("https://")) return
        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)) }
        catch (_: Exception) { Toast.makeText(context, s.webBrowserUnavailable, Toast.LENGTH_SHORT).show() }
    }
    BackHandler { close() }
    LifecycleStartEffect(Unit) {
        renderer?.onResume()
        if (stopped > 0L && SystemClock.elapsedRealtime() - stopped >= 60_000L) renderer?.reload()
        stopped = 0
        onStopOrDispose {
            stopped = SystemClock.elapsedRealtime()
            renderer?.onPause()
        }
    }
    DshSettingsScaffold(title = s.remoteConsole, onNavigateBack = ::close,
        backContentDescription = s.commonBack, actions = {
            TextButton(onClick = { external(renderer?.url?.takeIf(::consoleUrl) ?: REMOTE_CONSOLE) }) {
                Text(s.webOpenInBrowser)
            }
        }) {
        item {
            if (failed) {
                DshSettingsRow(s.commonRetry, subtitle = s.commonFailedTryAgain, onClick = { failed = false })
            } else {
                // Third-party console only. Never add native interfaces or copy a host cookie.
                AndroidView(modifier = Modifier.fillParentMaxSize().fillMaxSize(), factory = { ctx ->
                    WebView(ctx).apply {
                        renderer = this
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (!request.isForMainFrame || consoleUrl(request.url.toString())) return false
                                if (request.hasGesture()) external(request.url.toString())
                                return true
                            }
                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (view === renderer && request.isForMainFrame) failed = true
                            }
                            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                if (view === renderer) failed = true
                                return true
                            }
                        }
                        loadUrl(REMOTE_CONSOLE)
                    }
                }, onRelease = {
                    if (renderer === it) renderer = null
                    if (platform == null) it.destroy() else platform.destroy(it)
                }, update = {})
            }
        }
    }
}
