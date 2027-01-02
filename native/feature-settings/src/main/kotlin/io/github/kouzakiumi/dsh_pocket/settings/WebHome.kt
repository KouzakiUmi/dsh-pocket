package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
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
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** Shared by Web home, standalone DSH pages and the settings preview. */
val LocalWebPhoneLayout = compositionLocalOf { true }

/** WebView keeps the same safe bounds while typing. Only the document and its layers move. */
internal enum class WebChrome { Drawer, Desktop, Seat, Bar, Compact }

internal fun webChrome(
    width: Float, height: Float, adapt: Boolean, typing: Boolean, visibleHeight: Float = height,
): WebChrome = when {
    !adapt -> if (width < 768) WebChrome.Seat else WebChrome.Bar
    width >= 1024 && height >= 480 -> WebChrome.Desktop
    typing && visibleHeight < 300 -> WebChrome.Compact
    else -> WebChrome.Drawer
}

/** Safe-area and chrome inputs in logical dp for a full-bleed DSH WebView.
 * Geometry mirrors Flutter's WebPageInsets from 2.3.25: the WebView keeps the
 * whole window bounds and #root/layers are pinned with CSS instead. */
internal data class WebViewport(
    val chrome: WebChrome, val keyboard: Int = 0, val status: Float = 0f, val bottom: Float = 0f,
    val left: Float = 0f, val right: Float = 0f,
)

/** [width]/[height] are the whole window size; [left]/[right] are already mirrored side insets. */
internal fun webViewport(
    width: Float, height: Float, adapt: Boolean, status: Float, bottom: Float, keyboard: Float,
    left: Float = 0f, right: Float = 0f,
): WebViewport {
    val contentWidth = (width - left - right).coerceAtLeast(0f)
    val chrome = webChrome(contentWidth, height, adapt, keyboard > 0, (height - status - keyboard).coerceAtLeast(0f))
    return WebViewport(chrome, keyboard.roundToInt().coerceAtLeast(0), status, bottom, left, right)
}

private fun webPx(value: Float): String =
    if (value == value.toInt().toFloat()) value.toInt().toString() else value.toString()

internal fun WebChrome.layout(keyboard: Int = 0): String = WebViewport(this, keyboard).layout()

internal fun WebViewport.layout(): String {
    val mode = when (chrome) {
        WebChrome.Drawer, WebChrome.Compact -> "drawer"
        WebChrome.Desktop -> "desktop"
        else -> ""
    }
    val gesture = maxOf(bottom, 12f)
    val typingNow = keyboard > 0
    val rootTop: Float
    val rootBottom: Float
    val layerTop: Float
    val lead: Float
    val leadHeight: Float
    val statusVar: Float
    val band: Float
    val frameBottom: Float
    when (chrome) {
        WebChrome.Seat -> {
            rootTop = status; rootBottom = gesture; layerTop = status + 45f
            lead = 0f; leadHeight = 39f; statusVar = 0f; band = 0f; frameBottom = 0f
        }
        WebChrome.Bar -> {
            rootTop = status + 52f; rootBottom = gesture; layerTop = rootTop
            lead = 0f; leadHeight = 0f; statusVar = 0f; band = 0f; frameBottom = 0f
        }
        WebChrome.Drawer -> {
            rootTop = status; rootBottom = gesture; layerTop = status + 56f
            lead = 108f; leadHeight = 50f; statusVar = 0f; band = 0f; frameBottom = 0f
        }
        WebChrome.Compact -> {
            rootTop = status; rootBottom = gesture; layerTop = status
            lead = 0f; leadHeight = 0f; statusVar = 0f; band = 0f; frameBottom = 0f
        }
        WebChrome.Desktop -> {
            // The desktop/side frame pads its own columns with --dsh-app-status and
            // --dsh-app-frame-bottom so the sidebar background runs under the bars.
            rootTop = 0f; rootBottom = 0f; layerTop = status
            lead = 0f; leadHeight = 0f; statusVar = status; band = 52f
            frameBottom = if (typingNow) 0f else gesture
        }
    }
    val seat = if (chrome != WebChrome.Seat) "" else
        """:root:root [data-slot="root"]>[class*="_frame"][data-sidebar-drawer]{--dsh-frame-leading-clearance:84px!important}
           :root:root [data-slot="root"]>[class*="_frame"][data-sidebar-drawer]>[data-shell-leading]{left:48px!important}
           :root:root [data-sidebar-right-panel="fullscreen"] [data-dockkit-strip]{padding-left:84px!important}"""
    // The WebView is full bleed; #root and fixed layers receive explicit CSS insets
    // in viewport pixels so window.innerHeight and 100dvh match the real window.
    val dialog = """:where(body,body>[data-document-portal])>[role="presentation"]:has(>[role="dialog"][aria-modal="true"])"""
    // Android 11's original WebView can drop an entire selector list containing
    // :has() / :where(). Keep the root, lightbox and legacy modal rules independent.
    val lightbox = """[role="dialog"][aria-modal="true"][class*="_backdrop"]>[class*="_stage"]"""
    val stage = "body>$lightbox,body>[data-document-portal]>$lightbox"
    val edges = "top:var(--dsh-app-inset-top)!important;bottom:var(--dsh-app-inset-bottom)!important;" +
        "left:var(--dsh-app-inset-left)!important;right:var(--dsh-app-inset-right)!important;height:auto!important"
    val css = ":root{--dsh-app-inset-top:${webPx(layerTop)}px;--dsh-app-inset-bottom:${webPx(gesture)}px;" +
        "--dsh-app-inset-left:${webPx(left)}px;--dsh-app-inset-right:${webPx(right)}px;" +
        "--dsh-app-lead:${webPx(lead)}px;--dsh-app-lead-h:${webPx(leadHeight)}px;" +
        "--dsh-app-status:${webPx(statusVar)}px;--dsh-app-band:${webPx(band)}px;--dsh-app-frame-bottom:${webPx(frameBottom)}px;}" +
        "#root{position:fixed!important;top:${webPx(rootTop)}px!important;bottom:${webPx(rootBottom)}px!important;" +
        "left:${webPx(left)}px!important;right:${webPx(right)}px!important;" +
        "height:auto!important;min-height:0!important;margin:0!important}" +
        "html,body{overflow:hidden!important;overscroll-behavior:none!important}" +
        "$dialog{$edges}" + """
        [data-dsh-app-modal],$stage{$edges}
        $dialog>[role="dialog"]{max-height:100%}
        [data-dsh-app-modal]>[role="dialog"]{max-height:100%}
        $seat"""
    val keyboardPx = webPx(keyboard.toFloat())
    val typing = if (keyboard <= 0) "" else """
        :root #root,:root body>[class*="_overlay"]{bottom:${keyboardPx}px!important}
        :root[data-dsh-app-compact] [data-conversation-content][data-content-phase="hero"] [data-conversation-scroll]{
            justify-content:flex-start!important;justify-content:safe center!important
        }
        $dialog{bottom:${keyboardPx}px!important}
        [data-dsh-app-modal],$stage{bottom:${keyboardPx}px!important}
        :root:root[data-dsh-app-layout="drawer"] [class*="_sidebarCol"] [data-slot="sidebar"]>[class*="_root"]
            {padding-bottom:${keyboardPx}px!important}
        @media (max-width:760px),(max-height:600px){
            :root:root[data-dsh-app-layout="drawer"]:not(:has([data-sidebar-drawer]))
            [class*="_panel"]:has(>nav):has([data-slot="settings.section"]){padding-bottom:${keyboardPx}px!important}
        }"""
    return """(function(){
        var html=document.documentElement;
        if (!html || !document.head) return;
        if (!'$mode') html.removeAttribute('data-dsh-app-layout');
        else if (html.getAttribute('data-dsh-app-layout') !== '$mode') html.setAttribute('data-dsh-app-layout','$mode');
        html.toggleAttribute('data-dsh-app-compact',${chrome == WebChrome.Compact});
        function sheet(id,css){
            var style=document.getElementById(id);
            if (!style) {
                if (!css) return;
                style=document.createElement('style'); style.id=id; document.head.appendChild(style);
            }
            if (style.textContent !== css) style.textContent=css;
        }
        if (!window.__dshAppModalWatch && document.body &&
                !(window.CSS && CSS.supports && CSS.supports('selector(:where(body):has(>div))'))) {
            // Mirror the direct-child modal selector for legacy Chromium. Never
            // mark a whole portal, an anchored menu or a nested plugin dialog.
            var marked=[];
            function scanModals(){
                var next=[];
                function scan(parent){
                    for (var n=parent.firstElementChild;n;n=n.nextElementSibling) {
                        if (parent===document.body && n.hasAttribute('data-document-portal')) scan(n);
                        if (n.getAttribute('role')!=='presentation') continue;
                        for (var c=n.firstElementChild;c;c=c.nextElementSibling) {
                            if (c.matches('[role="dialog"][aria-modal="true"]')) {
                                next.push(n);
                                break;
                            }
                        }
                    }
                }
                scan(document.body);
                marked.forEach(function(n){if (next.indexOf(n)<0) n.removeAttribute('data-dsh-app-modal')});
                next.forEach(function(n){if (marked.indexOf(n)<0) n.setAttribute('data-dsh-app-modal','')});
                marked=next;
            }
            var observer=new MutationObserver(function(records){
                for (var i=0;i<records.length;i++) {
                    var n=records[i].target;
                    if (n===document.body || n.parentElement===document.body ||
                        n.matches('[role="presentation"],[data-dsh-app-modal]') ||
                        n.parentElement && n.parentElement.matches('[role="presentation"],[data-document-portal]')) {
                        scanModals();
                        break;
                    }
                }
            });
            observer.observe(document.body,{subtree:true,childList:true,attributes:true,
                attributeFilter:['role','aria-modal','data-document-portal']});
            window.__dshAppModalWatch=observer;
            scanModals();
        }
        sheet('dsh-app-insets',${JsonPrimitive(css)});
        sheet('dsh-app-keyboard',${JsonPrimitive(typing)});
        window.__dshAppKeyboard=$keyboard;
        if (!window.__dshAppReveal) {
            window.__dshAppReveal=function(){
                var k=window.__dshAppKeyboard, a=document.activeElement;
                if (!(k>0) || !a || !(a.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(a.tagName))) return;
                // In the new-chat hero the input can be visible while the controls below
                // it are behind the IME. Scroll only that card's own container, never a transcript.
                if (document.documentElement.hasAttribute('data-dsh-app-compact')) {
                    var card=a.closest('[data-composer-card]');
                    var scroller=card && card.closest('[data-conversation-scroll]');
                    if (scroller && scroller.closest('[data-conversation-content][data-content-phase="hero"]')) {
                        var bounds=scroller.getBoundingClientRect(), box=card.getBoundingClientRect();
                        var hidden=box.bottom-Math.min(bounds.bottom,innerHeight-k);
                        var space=a.getBoundingClientRect().top-Math.max(0,bounds.top);
                        if (hidden>0 && space>0) scroller.scrollTop+=Math.ceil(Math.min(space,hidden));
                    }
                }
                if (a.getBoundingClientRect().bottom>innerHeight-k) a.scrollIntoView({block:'nearest'});
            };
            document.addEventListener('focusin',function(){requestAnimationFrame(window.__dshAppReveal)});
        }
        if (window.__dshAppKeyboard>0) requestAnimationFrame(window.__dshAppReveal);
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
    val adapt: Boolean, private val restore: () -> String? = { null }, private val session: ((String?) -> Unit)? = null,
) {
    val isHome get() = session != null
    private val backLock = Mutex()
    private var view by mutableStateOf<WebView?>(null)
    private var live: () -> Boolean = { false }
    private var viewport = WebViewport(WebChrome.Drawer)
    private var script = ""
    private var stateScript = ""
    private var target: String? = null
    @Volatile var openingSession = false
        private set
    private var ready = CompletableDeferred<WebView>()
    private var pending: Pair<String, CompletableDeferred<JsonObject>>? = null
    var covered by mutableStateOf(false)
        private set
    var loading by mutableStateOf(true)
        private set
    var missing by mutableStateOf<String?>(null)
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
        }
        if (isHome) stateScript = asset("state.js")
    }

    /** Only the shell's host-verified selection can be carried into a new profile. */
    fun landing(sessionId: String?): String? = if (isHome) restore() else sessionId

    fun attach(page: WebView, root: String, initial: String?, current: () -> Boolean) {
        check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
        view = page
        target = initial
        openingSession = false
        live = current
        started()
        missing = null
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
            val ok = (event?.get("ok") as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
            if (ok != null) {
                missing = if (ok) null else (event["step"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                openingSession = false
                ready.complete(page)
                target = null
            }
        }
        // Standalone pages have no right to select native sessions or receive shares.
        if (session == null) return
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

    fun layout(value: WebViewport) {
        if (viewport == value) return
        viewport = value
        if (!loading && live()) view?.evaluateJavascript(value.layout(), null)
    }

    fun started() {
        loading = true
        covered = false
        if (ready.isCompleted) ready = CompletableDeferred()
        pending?.second?.complete(buildJsonObject {})
    }

    fun finished(page: WebView, opener: String) {
        if (view !== page || !live()) return
        // The sidebar target calls __dshApp.toggleSidebar. Install the layout and
        // phone/back scripts together, then send the target once, then observe the session.
        page.evaluateJavascript(viewport.layout() + "\n" + script, null)
        page.evaluateJavascript(opener, null)
        if (isHome) page.evaluateJavascript(stateScript, null)
        loading = false
        if (target == null) ready.complete(page)
    }

    /** Dispatch once, after any initial selection has completed. The numeric
     * same-origin session hop remains closed for targets without a session. */
    suspend fun open(request: WebLaunch): Boolean {
        if (!isHome || loading || !live()) return false
        if (request.target.isEmpty()) return true
        val page = withTimeoutOrNull(30_000L) { ready.await() }
        if (page == null) {
            missing = "boot"
            return true
        }
        if (view !== page || loading || !live()) return false
        target = request.session
        openingSession = target != null
        missing = null
        ready = CompletableDeferred()
        page.evaluateJavascript(request.script(), null)
        return true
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
        openingSession = false
        ready.completeExceptionally(IllegalStateException("Web page closed"))
        started()
        live = { false }
    }

    fun toggle() {
        if (!loading && live()) view?.evaluateJavascript("window.__dshApp && window.__dshApp.toggleSidebar()", null)
    }

    fun pause() {
        if (live()) view?.onPause()
    }

    fun resume(reload: Boolean) {
        if (!live()) return
        view?.onResume()
        if (reload) view?.reload()
    }

    suspend fun back(leave: () -> Unit) = backLock.withLock {
        val page = view
        if (page == null || !live()) {
            leave()
            return@withLock
        }
        val step = if (loading) null else withTimeoutOrNull(2_000) {
            val answer = CompletableDeferred<String?>()
            try {
                page.evaluateJavascript("window.__dshAppBack ? window.__dshAppBack() : 'none'") { answer.complete(it) }
            } catch (_: RuntimeException) { return@withTimeoutOrNull null }
            answer.await()
        }
        if (page !== view || !live() || webTookBack(step)) return@withLock
        if (page.canGoBack()) page.goBack() else leave()
    }
}

internal fun webTargetProblem(step: String, s: L10n): String = when (step) {
    "session" -> s.webTargetSessionMissing
    "boot" -> s.webTargetNotLoaded
    "settings" -> s.webTargetSettingsMissing
    "pluginItem" -> s.webTargetPluginMissing
    "pluginsTab" -> s.webTargetTabMissing
    "rightbar" -> s.webTargetSidebarFailed
    "cordis" -> s.webTargetCordisMissing
    "newSession" -> s.webTargetNewChatFailed
    else -> s.webTargetPageFailed
}

internal fun reloadWebOnResume(local: Boolean, hiddenAt: Long, now: Long): Boolean =
    !local && hiddenAt > 0L && now - hiddenAt > 60_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebHome(
    host: PluginWebHost?, initial: String?, newChat: Boolean, local: Boolean, relay: Boolean,
    adapt: Boolean, s: L10n, current: () -> Boolean, onSession: (String?) -> Unit,
    onNative: () -> Unit, onSettings: () -> Unit, onHost: () -> Unit, onBack: () -> Unit,
    pending: Boolean = false, retry: (() -> Unit)? = null, saveFailed: Boolean = false,
    onRetrySave: (() -> Unit)? = null,
    draft: WebHomeDraft? = null, onDraftResult: (WebHomeDraft, String?) -> Unit = { _, _ -> },
    restore: () -> String? = { initial },
    launch: WebLaunch? = null, onLaunched: (WebLaunch) -> Unit = {},
) {
    val session by rememberUpdatedState(onSession)
    val reopen by rememberUpdatedState(restore)
    val bridge = remember(host, adapt, initial, newChat) { WebHomeBridge(adapt, { reopen() }) { session(it) } }
    val platform = PluginWebHost.views
    val remote = LocalRelayWeb.current
    if (!relay && launch != null && !bridge.loading) LaunchedEffect(bridge, launch) {
        try {
            if (bridge.open(launch)) onLaunched(launch)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: IllegalStateException) {
            // A detached browser has no authority to consume the pending request.
        }
    }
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
    var sheet by remember(bridge) { mutableStateOf(false) }
    WebPage(bridge, s, local, onBack, handle = { sheet = true }, backEnabled = !sheet, relay = relay,
        sidebar = host != null && !pending && retry == null, saveFailed = saveFailed, onRetrySave = onRetrySave) {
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
            else -> PluginWebFrame(host, platform, null, initial, local, s, current,
                place = if (newChat && initial == null) PluginWebPlace.NewChat else null, bridge = bridge)
        }
    }
    if (sheet) DshBottomSheet({ sheet = false }, title = "DSH", closeContentDescription = s.commonClose) {
        DshSettingsSection {
            DshSettingsRow(s.webSwitchToNative, leading = { ChatGlyph(0xe011) }, showChevron = false,
                onClick = { sheet = false; onNative() })
            DshSettingsRow(s.webAppSettings, leading = { ChatGlyph(0xe03c) }, onClick = { sheet = false; onSettings() })
            DshSettingsRow(s.webSwitchHost, leading = { ChatGlyph(if (local) 0xe079 else 0xe07b) },
                value = if (local) s.commonThisPhone else s.commonRemoteHost, onClick = { sheet = false; onHost() })
        }
    }
}

/** Home and standalone DSH use the same page. Only the leading action differs. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WebPage(
    bridge: WebHomeBridge, s: L10n, local: Boolean, onBack: () -> Unit, handle: (() -> Unit)? = null,
    backEnabled: Boolean = true, relay: Boolean = false, sidebar: Boolean = true, saveFailed: Boolean = false,
    onRetrySave: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val back: () -> Unit = { scope.launch(Dispatchers.Main.immediate) { bridge.back(onBack) } }
    var hidden by remember(bridge) { mutableLongStateOf(0L) }
    LifecycleStartEffect(bridge) {
        bridge.resume(reloadWebOnResume(local, hidden, SystemClock.elapsedRealtime()))
        hidden = 0L
        onStopOrDispose {
            hidden = SystemClock.elapsedRealtime()
            bridge.pause()
        }
    }
    BackHandler(backEnabled, back)
    val messages = remember(bridge) { SnackbarHostState() }
    val message = bridge.missing?.let { webTargetProblem(it, s) }
    LaunchedEffect(message) { if (message != null) messages.showSnackbar(message) }
    // DSH Web keeps a full-bleed WebView: CSS #root/layers receive the safe-area insets
    // (WebPageInsets in 2.3.25) so window.innerHeight and 100dvh match the window.
    // Only the platform-view bottom edge follows the IME animation target.
    val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val status = safe.getTop(density) / density.density
    val bottom = safe.getBottom(density) / density.density
    val left = safe.getLeft(density, layoutDirection) / density.density
    val right = safe.getRight(density, layoutDirection) / density.density
    // MirroredSideInsets in Flutter mirrors max(left, right) onto both sides.
    val side = maxOf(left, right)
    val keyboard = (WindowInsets.imeAnimationTarget.getBottom(density) / density.density).coerceAtLeast(0f)
    val padding = if (relay) Modifier.safeDrawingPadding().imePadding() else Modifier
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().then(padding)) {
            val viewport = if (relay) WebViewport(WebChrome.Bar)
                else webViewport(maxWidth.value, maxHeight.value, bridge.adapt, status, bottom, keyboard, side, side)
            val chrome = viewport.chrome
            SideEffect { bridge.layout(viewport) }
            key(bridge) { Box(Modifier.fillMaxSize(), content = content) }
            val snackBottom = (maxOf(viewport.keyboard.toFloat(), bottom)).coerceAtLeast(12f)
            val messageBox = Modifier.align(Alignment.BottomCenter).padding(bottom = snackBottom.dp)
            if (saveFailed) Snackbar(
                modifier = messageBox,
                action = onRetrySave?.let { action ->
                    { TextButton(onClick = action) { Text(s.commonRetry) } }
                },
            ) { Text(s.commonSaveFailedRetry) }
            else SnackbarHost(messages, messageBox)
            if (chrome != WebChrome.Compact && !(chrome == WebChrome.Seat && bridge.covered)) {
                WebControls(
                    chrome, s, handle, back, if (sidebar) bridge else null,
                    topInset = if (relay) 0.dp else status.dp,
                    startInset = if (relay) 0.dp else side.dp,
                )
            }
        }
    }
}

@Composable
private fun WebControls(
    chrome: WebChrome, s: L10n, handle: (() -> Unit)?, back: () -> Unit, sidebar: WebHomeBridge?,
    topInset: androidx.compose.ui.unit.Dp = 0.dp, startInset: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val seat = chrome == WebChrome.Seat
    val button = when (chrome) {
        WebChrome.Seat -> 28.dp
        WebChrome.Bar -> 44.dp
        else -> 40.dp
    }
    val top = when (chrome) {
        WebChrome.Seat -> 11.dp
        WebChrome.Drawer -> 10.dp
        WebChrome.Bar -> 4.dp
        else -> 6.dp
    }
    val start = if (chrome == WebChrome.Desktop) 8.dp else 12.dp
    Row(Modifier.padding(start = startInset + start, top = topInset + top),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val label = if (handle == null) s.commonBack else s.webNativeFeatures
        Surface(onClick = handle ?: back, shape = CircleShape, tonalElevation = 3.dp, shadowElevation = 1.dp,
            modifier = Modifier.size(button).semantics { contentDescription = label }) {
            Box(contentAlignment = Alignment.Center) {
                if (seat || handle != null) {
                    val context = LocalContext.current
                    val mark = remember(context) {
                        val id = context.resources.getIdentifier("ic_launcher_foreground", "mipmap", context.packageName)
                        if (id == 0) null else BitmapFactory.decodeResource(context.resources, id)?.asImageBitmap()
                    }
                    if (mark != null) Image(mark, null, Modifier.fillMaxSize())
                    else Text("DSH", style = MaterialTheme.typography.labelSmall)
                } else ChatGlyph(0xe000)
            }
        }
        if (chrome == WebChrome.Drawer && sidebar != null) {
            Surface(onClick = sidebar::toggle, enabled = !sidebar.loading, shape = CircleShape,
                tonalElevation = 3.dp, shadowElevation = 1.dp,
                modifier = Modifier.size(button).semantics { contentDescription = s.webChatsWorkspaces }) {
                Box(contentAlignment = Alignment.Center) { ChatGlyph(0xe003) }
            }
        }
    }
}
