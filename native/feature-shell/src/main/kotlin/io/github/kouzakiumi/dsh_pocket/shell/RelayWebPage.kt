package io.github.kouzakiumi.dsh_pocket.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Message
import android.view.View
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.relay.RelayWebError
import io.github.kouzakiumi.dsh_pocket.relay.RelayWebGrant
import io.github.kouzakiumi.dsh_pocket.relay.RelayWebService
import io.github.kouzakiumi.dsh_pocket.settings.PluginWebHost
import io.github.kouzakiumi.dsh_pocket.settings.PluginWebViews
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.*

internal fun L10n.relayWebProblem(code: String): String = when (code) {
    "RATE_LIMITED", "HTTP_429" -> remoteWebBusy
    "TUNNEL_UNAVAILABLE" -> remoteWebUnavailable
    "MEMBERSHIP_REQUIRED", "DEVICE_REVOKED", "DEVICE_NOT_FOUND" -> remoteWebPairingRequired
    "FEATURE_NOT_SUPPORTED", "DSH_WEB_NOT_READY" -> remoteWebHostNotReady
    "CONNECTION_NOT_FOUND", "TRANSPORT_CLOSED", "CLIENT_CLOSED", "HOST_OFFLINE" -> remoteWebReconnect
    "UNTRUSTED_WEB_URL", "UNSAFE_WEB_NAVIGATION" -> remoteWebUnsafeUrl
    "WEB_EXCHANGE_REJECTED" -> remoteWebExchangeRejected
    "GRANT_EXPIRED", "GRANT_CONSUMED", "WEB_SESSION_EXPIRED" -> remoteWebSessionExpired
    "WEB_PLATFORM_UNAVAILABLE" -> remoteWebPlatformUnavailable
    else -> remoteWebTryAgain
}

internal fun relayHttpError(path: String, status: Int): String? = when {
    path != "/" && path != "/__remote/session" -> null
    status == 429 -> "HTTP_429"
    status == 400 || status == 403 || status == 405 -> "WEB_EXCHANGE_REJECTED"
    status in listOf(401, 404, 410, 425) -> "WEB_SESSION_EXPIRED"
    else -> "WEB_LOAD_FAILED"
}

/** This isolated browser has no native bridge, login cookie, file handoff, target script
 * or external intent. Only the authenticated session may supply the root and form. */
private class RelayBrowser(
    private val web: RelayWebService, private val platform: PluginWebViews, private val current: () -> Boolean,
) {
    private val profile = "pocket-relay-" + UUID.randomUUID()
    private val ended = CompletableDeferred<Unit>()
    private var view: WebView? = null
    private var cookies: CookieManager? = null
    @Volatile private var grant: RelayWebGrant? = null
    var ready by mutableStateOf(false)
        private set
    var document by mutableStateOf<WebView?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private fun live() = !ended.isCompleted && web.connected && current()
    private fun fail(code: String) {
        if (!ended.isCompleted) {
            error = code
            ended.complete(Unit)
        }
    }

    private fun retire() {
        ended.complete(Unit)
        ready = false
        document = null
        grant = null
        val page = view ?: return
        view = null
        // Never clear the default store: it may contain unrelated sign-ins.
        runCatching { cookies?.removeAllCookies(null) }
        cookies = null
        runCatching { platform.destroy(page) }
        runCatching { ProfileStore.getInstance().deleteProfile(profile) }
    }

    fun refresh() {
        val root = grant?.root ?: return
        if (ready && live()) {
            // Reload could replay the exchange. An explicit refresh is always a GET of '/'.
            try { view?.loadUrl(root) } catch (_: Exception) { fail("WEB_LOAD_FAILED") }
        }
    }

    private fun allows(url: String): Boolean = live() && grant != null &&
        (grant?.allows(url) == true || !ready && (url == "about:blank" || url.startsWith("data:")))

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure(page: WebView, dark: Boolean) {
        WebViewCompat.setProfile(page, profile)
        cookies = WebViewCompat.getProfile(page).cookieManager.also { it.setAcceptThirdPartyCookies(page, false) }
        page.isSaveEnabled = false
        page.isSaveFromParentEnabled = false
        page.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        page.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        page.setDownloadListener { _, _, _, _, _ -> }
        page.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams,
            ): Boolean {
                callback.onReceiveValue(null)
                return true
            }
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
        }
        page.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                !live() || grant?.allows(request.url.toString()) != true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                // This callback runs off the UI thread. It never reads Compose state.
                val valid = !ended.isCompleted && (!request.isForMainFrame || grant?.allows(request.url.toString()) == true)
                return if (valid) null else WebResourceResponse("text/plain", "UTF-8", null)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                // Android can skip shouldOverrideUrlLoading on POST navigations.
                if (!ended.isCompleted && !allows(url)) {
                    view.stopLoading()
                    fail("UNSAFE_WEB_NAVIGATION")
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (!live() || grant?.allows(url) != true) return
                val uri = URI(url)
                if (uri.rawPath == "/" && uri.rawQuery == null && !ready) {
                    view.clearHistory()
                    ready = true
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) fail("WEB_LOAD_FAILED")
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                if (grant?.allows(request.url.toString()) == true)
                    relayHttpError(request.url.encodedPath.orEmpty(), errorResponse.statusCode)?.let(::fail)
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                fail("WEB_LOAD_FAILED")
            }
            override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
                handler.cancel()
                fail("WEB_SESSION_EXPIRED")
            }
            override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest) = request.cancel()
            override fun onFormResubmission(view: WebView, dontResend: Message, resend: Message) = dontResend.sendToTarget()
        }
        platform.guard(page) { fail("WEB_RENDERER_GONE") }
        platform.setDark(page, dark)
        platform.setTextZoom(page, 100)
    }

    suspend fun show(context: Context, dark: Boolean) {
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                fail("WEB_PLATFORM_UNAVAILABLE")
                return
            }
            // Configure the view before requesting a short-lived grant.
            val page = WebView(context)
            view = page
            configure(page, dark)
            web.withLease(::live) { lease ->
                try {
                    grant = lease
                    page.loadDataWithBaseURL(lease.bootstrap, lease.takeExchangePage(), "text/html", "UTF-8", null)
                    document = page
                    if (withTimeoutOrNull(30_000) { ended.await() } == null && !ready) fail("WEB_LOAD_FAILED")
                    ended.await()
                } finally { retire() }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (problem: RelayWebError) {
            // An exception during redemption already retired the view in the lease's finally.
            if (error == null) error = problem.code
        } catch (_: Exception) {
            if (error == null) error = "WEB_LOAD_FAILED"
        } finally { retire() }
    }
}

@Composable
internal fun RelayWebPage(carrier: DshCarrier, s: L10n, current: () -> Boolean, onClose: (() -> Unit)?) {
    val context = LocalContext.current
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    val owner by rememberUpdatedState(current)
    val service = remember(carrier) { RelayWebService.from(carrier) }
    val lost = service?.lost?.collectAsState()?.value == true
    val platform = PluginWebHost.views
    val reason = when {
        service == null || lost || !service.connected || !owner() -> "CONNECTION_NOT_FOUND"
        !service.supported -> "FEATURE_NOT_SUPPORTED"
        platform == null -> "WEB_PLATFORM_UNAVAILABLE"
        else -> null
    }
    var attempt by remember(service) { mutableIntStateOf(0) }
    val browser = remember(service, platform, attempt, reason) {
        if (reason == null && service != null && platform != null) RelayBrowser(service, platform) { owner() } else null
    }
    if (browser != null) LaunchedEffect(browser) {
        withContext(Dispatchers.Main.immediate) { browser.show(context, dark) }
    }
    if (onClose != null) BackHandler(onBack = onClose)
    val problem = reason ?: browser?.error
    val insets = if (onClose == null) Modifier else Modifier.safeDrawingPadding().imePadding()
    Column(Modifier.fillMaxSize().then(insets)) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onClose == null) Spacer(Modifier.width(68.dp))
            else IconButton(onClick = onClose) { Icon(DshIcons.ArrowBack, s.commonBack) }
            Text(s.remoteWebTitle, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { browser?.refresh() }, enabled = problem == null && browser?.ready == true,
                modifier = Modifier.testTag("relay-web-refresh")) { ChatGlyph(0xe024, s.remoteWebRefresh) }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val page = browser?.document
            if (problem != null) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ChatGlyph(0xe07c, size = 36, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(s.remoteWebFailed, style = MaterialTheme.typography.titleMedium)
                    Text(s.relayWebProblem(problem), textAlign = TextAlign.Center)
                    if (reason == null && problem != "WEB_PLATFORM_UNAVAILABLE") {
                        Button(onClick = { if (owner() && service?.supported == true) attempt++ }) { Text(s.commonRetry) }
                    }
                }
            } else {
                if (page != null && browser != null && platform != null) key(page) {
                    AndroidView(factory = { page }, modifier = Modifier.fillMaxSize()) {
                        it.visibility = if (browser.ready) View.VISIBLE else View.INVISIBLE
                        platform.setDark(it, dark)
                    }
                    LifecycleStartEffect(page) {
                        if (browser.document === page) page.onResume()
                        onStopOrDispose { if (browser.document === page) page.onPause() }
                    }
                }
                if (browser?.ready != true) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text(s.remoteWebOpening)
                }
            }
        }
    }
}
