package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShareFile
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** Shared by Web home, standalone DSH pages and the settings preview. */
val LocalWebPhoneLayout = compositionLocalOf { true }

/** The WebView itself is inset to the safe drawing bounds and IME. Only the original heading
 * and drawer insets are applied to the page. Values match WebChromeMetrics in web_view_page. */
internal enum class WebChrome { Drawer, Desktop, Seat, Bar, Compact }

internal fun webChrome(width: Float, height: Float, adapt: Boolean, typing: Boolean): WebChrome = when {
    !adapt -> if (width < 768) WebChrome.Seat else WebChrome.Bar
    typing && height < 300 -> WebChrome.Compact
    width < 1024 || height < 480 -> WebChrome.Drawer
    else -> WebChrome.Desktop
}

internal fun WebChrome.layout(): String {
    val mode = when (this) {
        WebChrome.Drawer, WebChrome.Compact -> "drawer"
        WebChrome.Desktop -> "desktop"
        else -> ""
    }
    val lead = if (this == WebChrome.Drawer) 108 else 0
    val top = if (this == WebChrome.Drawer) 56 else 0
    val band = if (this == WebChrome.Desktop) 52 else 0
    val seat = if (this != WebChrome.Seat) "" else
        """:root:root [data-slot="root"]>[class*="_frame"][data-sidebar-drawer]{--dsh-frame-leading-clearance:84px!important}
           :root:root [data-slot="root"]>[class*="_frame"][data-sidebar-drawer]>[data-shell-leading]{left:48px!important}
           :root:root [data-sidebar-right-panel="fullscreen"] [data-dockkit-strip]{padding-left:84px!important}"""
    // The outer Compose surface already removes the system bars and IME. The browser
    // still needs a *definite* height for the nested percentage-height DSH flex panels.
    // Mirror WebPageInsets in 2.3.25 without applying those insets a second time.
    val dialog = """:where(body,body>[data-document-portal])>[role="presentation"]:has(>[role="dialog"][aria-modal="true"])"""
    val stage = """:where(body,body>[data-document-portal])>[role="dialog"][aria-modal="true"][class*="_backdrop"]>[class*="_stage"]"""
    val css = """:root{--dsh-app-inset-top:${top}px;--dsh-app-inset-bottom:0px;--dsh-app-inset-left:0px;
        --dsh-app-inset-right:0px;--dsh-app-lead:${lead}px;--dsh-app-lead-h:${maxOf(0, top - 6)}px;
        --dsh-app-status:0px;--dsh-app-band:${band}px;--dsh-app-frame-bottom:0px;}
        #root{position:fixed!important;inset:0!important;height:auto!important;min-height:0!important;margin:0!important}
        html,body{overflow:hidden!important;overscroll-behavior:none!important}
        $dialog,$stage{top:var(--dsh-app-inset-top)!important;bottom:0!important;left:0!important;right:0!important;height:auto!important}
        $dialog>[role="dialog"]{max-height:100%}
        $seat"""
    return """(function(){
        var html=document.documentElement;
        if('$mode') html.setAttribute('data-dsh-app-layout','$mode'); else html.removeAttribute('data-dsh-app-layout');
        html.toggleAttribute('data-dsh-app-compact',${this == WebChrome.Compact});
        var style=document.getElementById('dsh-app-insets') || document.createElement('style');
        style.id='dsh-app-insets'; style.textContent=${JsonPrimitive(css)};
        if (!style.parentNode) document.head.appendChild(style);
    })();"""
}

internal fun webTookBack(answer: String?) = answer in setOf(
    "\"layer\"", "\"popup\"", "\"drawer\"", "\"panel\"", "\"page\"", "\"chat\"",
)

internal fun webMessageAllowed(root: String, origin: String, url: String?, main: Boolean, active: Boolean): Boolean =
    active && main && origin.trimEnd('/') == root.removeSuffix("/") && url != null &&
        (url == root || webSessionHop(root, url))

/** One explicit share confirmation. It can only be pasted once, into a verified new editor.
 * No URI, path, auto-submit command or retry is conveyed to the document. */
class WebHomeDraft(private val text: String, files: List<IncomingShareFile>) {
    companion object { const val MAX_BYTES = 16 * 1024 * 1024 }
    private val files = files.toList()
    private val claimed = AtomicBoolean(false)
    internal val id = UUID.randomUUID().toString()
    init {
        require(files.sumOf { it.bytes.size.toLong() } <= MAX_BYTES)
        require(text.length <= 1024 * 1024)
    }
    internal fun claim() = claimed.compareAndSet(false, true)
    internal fun result(data: JsonObject?, s: L10n): String? = when {
        data == null || data["requestId"] != JsonPrimitive(id) -> s.webTargetNotLoaded
        text.isNotEmpty() && data["text"] != JsonPrimitive(true) -> s.webTargetNotLoaded
        files.isNotEmpty() && ((data["files"] as? JsonPrimitive)?.intOrNull ?: 0) < files.size -> s.webAttachmentFailed
        else -> null
    }
    internal fun paste(): String {
        val payload = buildJsonObject {
            put("requestId", id)
            put("text", text)
            put("requireOpenedTarget", true)
            put("guardTextFallback", true)
            put("composerAttachmentCount", true)
            putJsonArray("files") {
                for (file in files) addJsonObject {
                    put("name", file.name)
                    file.mime?.let { put("type", it) }
                    put("data", Base64.getEncoder().encodeToString(file.bytes))
                }
            }
        }
        return """(function(){
            if (!window.__dshAppOpen || !window.__dshAppCompose) return;
            window.__dshAppOpen({newSession:true, confirmNewSession:true});
            if (window.__dshAppOpening) window.__dshAppCompose($payload);
        })();"""
    }
}

internal class WebHomeBridge(
    private val adapt: Boolean, private val initial: String?, private val session: (String?) -> Unit,
) {
    private val backLock = Mutex()
    private var view by mutableStateOf<WebView?>(null)
    private var live: () -> Boolean = { false }
    private var chrome = WebChrome.Drawer
    private var script = ""
    private var target = initial
    private var ready = CompletableDeferred<WebView>()
    private var pending: Pair<String, CompletableDeferred<JsonObject>>? = null
    var covered by mutableStateOf(false)
        private set
    var loading by mutableStateOf(true)
        private set
    var missing by mutableStateOf(false)
        private set

    suspend fun prepare(context: Context) = withContext(Dispatchers.IO) {
        fun asset(name: String) = context.assets.open("web/dsh_web_$name").bufferedReader().use { it.readText() }
        script = buildString {
            if (adapt) {
                appendLine("""(function(){
                    if (document.getElementById('dsh-app-phone')) return;
                    var s=document.createElement('style'); s.id='dsh-app-phone';
                    s.textContent=${JsonPrimitive(asset("phone.css"))}; document.head.appendChild(s);
                })();""")
                appendLine(asset("phone.js"))
            }
            appendLine(asset("back.js"))
            appendLine(asset("sidebar.js"))
            appendLine(asset("state.js"))
        }
    }

    fun attach(page: WebView, root: String, current: () -> Boolean) {
        check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
        view = page
        target = initial
        live = current
        started()
        missing = false
        fun channel(name: String, receive: (String) -> Unit) {
            WebViewCompat.addWebMessageListener(page, name, setOf(root.removeSuffix("/"))) {
                    sender, message, origin, main, _ ->
                if (sender === page && view === page &&
                    webMessageAllowed(root, origin.toString(), page.url, main, current())) {
                    val text = runCatching { message.data }.getOrNull()
                    if (text != null && text.length <= 4096) receive(text)
                }
            }
        }
        channel("DshAppSidebar") { covered = it == "open" }
        channel("DshAppOpen") { input ->
            val event = runCatching { Json.parseToJsonElement(input).jsonObject }.getOrNull()
            if (event?.get("ok") == JsonPrimitive(false)) missing = true
            if (event?.get("ok") is JsonPrimitive) ready.complete(page)
            target = null
        }
        channel("DshAppCompose") { input ->
            val receipt = pending
            val event = runCatching { Json.parseToJsonElement(input).jsonObject }.getOrNull()
            if (receipt != null && event != null && event["requestId"] == JsonPrimitive(receipt.first))
                receipt.second.complete(event)
        }
        channel("DshAppState") { input ->
            val field = runCatching { Json.parseToJsonElement(input).jsonObject["session"] }.getOrNull()
            if (field is JsonPrimitive && (field is JsonNull || field.isString)) {
                val id = field.contentOrNull
                if (target == null || target == id) {
                    target = null
                    session(id)
                }
            }
        }
    }

    fun layout(value: WebChrome) {
        if (chrome == value) return
        chrome = value
        if (!loading && live()) view?.evaluateJavascript(value.layout(), null)
    }

    fun started() {
        loading = true
        covered = false
        if (ready.isCompleted) ready = CompletableDeferred()
        pending?.second?.complete(buildJsonObject {})
    }

    fun finished(page: WebView) {
        if (view !== page || !live()) return
        covered = false
        loading = false
        page.evaluateJavascript(chrome.layout() + "\n" + script, null)
        if (target == null) ready.complete(page)
    }

    suspend fun paste(draft: WebHomeDraft): JsonObject? = withTimeoutOrNull(30_000L) {
        val page = ready.await()
        if (view !== page || !live() || pending != null || !draft.claim()) return@withTimeoutOrNull null
        val message = withContext(Dispatchers.Default) { draft.paste() }
        if (view !== page || !live() || loading) return@withTimeoutOrNull null
        val response = CompletableDeferred<JsonObject>()
        pending = draft.id to response
        try {
            page.evaluateJavascript(message, null)
            response.await()
        } finally { pending = null }
    }

    fun detach(page: WebView) {
        if (view !== page) return
        view = null
        ready.completeExceptionally(IllegalStateException("Web page closed"))
        started()
        live = { false }
    }

    fun toggle() {
        if (!loading && live()) view?.evaluateJavascript("window.__dshApp && window.__dshApp.toggleSidebar()", null)
    }

    fun resume() {
        if (live()) view?.reload()
    }

    suspend fun back(leave: () -> Unit) = backLock.withLock {
        val page = view
        if (page == null || !live()) {
            leave()
            return@withLock
        }
        val step = if (loading) null else withTimeoutOrNull(2_000) {
            val answer = CompletableDeferred<String?>()
            page.evaluateJavascript("window.__dshAppBack ? window.__dshAppBack() : 'none'") { answer.complete(it) }
            answer.await()
        }
        if (page !== view || !live() || webTookBack(step)) return@withLock
        if (page.canGoBack()) page.goBack() else leave()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebHome(
    host: PluginWebHost?, initial: String?, newChat: Boolean, local: Boolean, relay: Boolean,
    adapt: Boolean, s: L10n, current: () -> Boolean, onSession: (String?) -> Unit,
    onNative: () -> Unit, onSettings: () -> Unit, onHost: () -> Unit, onBack: () -> Unit,
    pending: Boolean = false, retry: (() -> Unit)? = null, saveFailed: Boolean = false,
    draft: WebHomeDraft? = null, onDraftResult: (WebHomeDraft, String?) -> Unit = { _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val session by rememberUpdatedState(onSession)
    val bridge = remember(host, adapt, initial, newChat) { WebHomeBridge(adapt, initial) { session(it) } }
    val platform = PluginWebHost.views
    val remote = LocalRelayWeb.current
    LaunchedEffect(bridge, draft, pending, retry == null) {
        if (draft != null && !pending && retry == null) {
            val result = try {
                withContext(Dispatchers.Main.immediate) { bridge.paste(draft) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) { null }
            onDraftResult(draft, draft.result(result, s))
        }
    }
    var sheet by remember { mutableStateOf(false) }
    var hidden by remember(bridge) { mutableLongStateOf(0L) }
    LifecycleStartEffect(bridge) {
        if (hidden != 0L && SystemClock.elapsedRealtime() - hidden >= 60_000L && current()) bridge.resume()
        onStopOrDispose { hidden = SystemClock.elapsedRealtime() }
    }
    BackHandler(!sheet) { scope.launch(Dispatchers.Main.immediate) { bridge.back(onBack) } }
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) != 0
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            val chrome = if (relay) WebChrome.Bar else webChrome(maxWidth.value, maxHeight.value, adapt, typing)
            SideEffect { bridge.layout(chrome) }
            when {
                relay && remote != null -> remote(current, null)
                pending -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                relay || host == null || platform == null || retry != null -> Column(Modifier.align(Alignment.Center).padding(24.dp)) {
                    Text(when {
                        retry != null -> s.webPageNotOpened
                        relay -> s.webRelayUnavailable
                        else -> s.webHostUnavailable
                    })
                    if (retry != null) TextButton(onClick = retry) { Text(s.commonRetry) }
                }
                else -> Box(Modifier.fillMaxSize().padding(top = if (chrome == WebChrome.Bar) 52.dp else 0.dp)) {
                    key(bridge) {
                        PluginWebFrame(host, platform, null, initial, local, s, current,
                            place = if (newChat && initial == null) PluginWebPlace.NewChat else null, home = bridge)
                    }
                }
            }
            if (saveFailed || bridge.missing) Snackbar(Modifier.align(Alignment.BottomCenter)) {
                Text(if (saveFailed) s.commonSaveFailedRetry else s.webTargetSessionMissing)
            }
            if (!bridge.covered && chrome != WebChrome.Compact) {
                Row(Modifier.padding(start = 12.dp, top = when (chrome) {
                    WebChrome.Seat -> 11.dp
                    WebChrome.Drawer -> 10.dp
                    else -> 6.dp
                }), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val button = if (relay) 44.dp else if (chrome == WebChrome.Seat) 28.dp else 40.dp
                    val context = LocalContext.current
                    val mark = remember(context) {
                        val id = context.resources.getIdentifier("ic_launcher_foreground", "mipmap", context.packageName)
                        if (id == 0) null else BitmapFactory.decodeResource(context.resources, id)?.asImageBitmap()
                    }
                    Surface(onClick = { sheet = true }, shape = CircleShape, tonalElevation = 3.dp, shadowElevation = 1.dp,
                        modifier = Modifier.size(button).semantics { contentDescription = s.webNativeFeatures }) {
                        Box(contentAlignment = Alignment.Center) {
                            if (mark != null) Image(mark, null, Modifier.fillMaxSize())
                            else Text("DSH", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (chrome == WebChrome.Drawer && host != null && !pending && retry == null) {
                        Surface(onClick = bridge::toggle, enabled = !bridge.loading, shape = CircleShape, tonalElevation = 3.dp, shadowElevation = 1.dp,
                            modifier = Modifier.size(button).semantics { contentDescription = s.webChatsWorkspaces }) {
                            val ink = MaterialTheme.colorScheme.onSurface
                            Canvas(Modifier.padding(11.dp)) {
                                for (y in listOf(.2f, .5f, .8f)) drawLine(ink, Offset(0f, size.height * y),
                                    Offset(size.width, size.height * y), 1.8.dp.toPx(), StrokeCap.Round)
                            }
                        }
                    }
                }
            }
        }
    }
    if (sheet) DshBottomSheet({ sheet = false }, title = "DSH", closeContentDescription = s.commonClose) {
        DshSettingsSection(Modifier.padding(horizontal = 16.dp)) {
            DshSettingsRow(s.webSwitchToNative, leading = { ChatGlyph(0xe011) }, showChevron = false,
                onClick = { sheet = false; onNative() })
            DshSettingsRow(s.webAppSettings, leading = { ChatGlyph(0xe03c) }, onClick = { sheet = false; onSettings() })
            DshSettingsRow(s.webSwitchHost, leading = { ChatGlyph(if (local) 0xe079 else 0xe07b) },
                value = if (local) s.commonThisPhone else s.commonRemoteHost, onClick = { sheet = false; onHost() })
        }
    }
}
