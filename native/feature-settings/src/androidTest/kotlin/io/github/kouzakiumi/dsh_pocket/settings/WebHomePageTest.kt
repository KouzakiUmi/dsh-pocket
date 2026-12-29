package io.github.kouzakiumi.dsh_pocket.settings

import android.annotation.SuppressLint
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.core.view.doOnLayout
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WebHomePageTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.of(L10nLocale.En)

    @Test fun islandOpeningSkipsTheFirstFrameAndNeverPrintsALoadingLabelAtTheOrigin() {
        compose.mainClock.autoAdvance = false
        var waiting by mutableStateOf(true)
        compose.setContent {
            DshTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize().testTag("viewport")) {
                    if (waiting) PluginOpeningIndicator(s, linear = false)
                }
            }
        }
        val mark = compose.onNodeWithTag("plugin-opening")
        compose.mainClock.advanceTimeBy(96)
        mark.assertDoesNotExist()
        compose.onNodeWithText(s.stateLoading).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(160)
        val viewport = compose.onNodeWithTag("viewport").fetchSemanticsNode().boundsInRoot
        val indicator = mark.assertIsDisplayed().assertContentDescriptionEquals(s.stateLoading)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(viewport.center.x, indicator.center.x, 1f)
        assertEquals(viewport.center.y, indicator.center.y, 1f)
        compose.runOnIdle { waiting = false }
        compose.mainClock.advanceTimeByFrame()
        mark.assertDoesNotExist()
    }

    @Test fun deniedPluginPagesKeepTheViewportAndOfferOnlyExplicitRetry() {
        var failure by mutableStateOf(PluginLoadFailure.SignIn)
        var retries = 0
        var web = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                PluginIslandViewport("Tools", s, {}) {
                    PluginSeamRecovery("Tools", s, failure, { retries++ }, { web++ })
                }
            }
        }
        val viewport = compose.onNodeWithTag("plugin-island-viewport").fetchSemanticsNode().boundsInRoot
        for ((reason, message) in listOf(
            PluginLoadFailure.SignIn to s.pluginsHostSignIn,
            PluginLoadFailure.Forbidden to s.pluginsHostForbidden,
            PluginLoadFailure.Unverified to s.pluginsHostUnverified,
        )) {
            compose.runOnIdle { failure = reason }
            compose.onNodeWithText(message).assertIsDisplayed()
            compose.onNodeWithText(s.pluginsIslandFailed).assertDoesNotExist()
            compose.onNodeWithText(s.commonOpenInWeb).assertDoesNotExist()
            compose.onNodeWithText(s.commonRetry).performScrollTo().performClick()
            assertEquals(viewport, compose.onNodeWithTag("plugin-island-viewport").fetchSemanticsNode().boundsInRoot)
        }
        compose.runOnIdle { assertEquals(3, retries); assertEquals(0, web); failure = PluginLoadFailure.Other }
        compose.onNodeWithText(s.pluginsIslandFailed).assertIsDisplayed()
        compose.onNodeWithText(s.commonOpenInWeb).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, web) }
    }

    @Test fun closingManualWebRecoveryLeavesThePluginWithoutRetryingTheFailedIsland() {
        val page = PluginSeam(PluginIsland(SETTINGS_SECTION, "tools", "options", null), "Tools")
        val bridge = WebHomeBridge(true)
        var showing by mutableStateOf(true)
        var attempts = 0
        var browsers = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                if (showing) PluginSeamDestination(page, s, true, null, { true }, { showing = false },
                    webSelected = false, browser = { close ->
                        LaunchedEffect(Unit) { browsers++ }
                        WebPage(bridge, s, local = true, onBack = close) { Text("Web settings") }
                    }) { failed ->
                    LaunchedEffect(Unit) {
                        attempts++
                        failed(PluginLoadFailure.Other)
                    }
                } else Text("Plugin list")
            }
        }
        compose.onNodeWithText(s.pluginsIslandFailed).assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, attempts); assertEquals(0, browsers) }
        compose.onNodeWithText(s.commonRetry).performScrollTo().performClick()
        compose.onNodeWithText(s.commonOpenInWeb).performScrollTo().performClick()
        compose.onNodeWithText("Web settings").assertIsDisplayed()
        compose.onNodeWithContentDescription(s.commonBack).performClick()
        compose.onNodeWithText("Plugin list").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, attempts); assertEquals(1, browsers) }
    }

    @Test fun directWebNeedsBothTheClickedLabelAndCurrentAccessAndBackReturnsToTheList() {
        val page = PluginSeam(PluginIsland(SETTINGS_SECTION, "tools", "options", null), "Tools", webOnly = true)
        val bridge = WebHomeBridge(true)
        lateinit var back: OnBackPressedDispatcher
        var showing by mutableStateOf(true)
        var selected by mutableStateOf(false)
        var available by mutableStateOf(true)
        var live by mutableStateOf(true)
        var mode by mutableStateOf<String?>("web")
        var browsers = 0
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            DshTheme(darkTheme = false) {
                if (showing) PluginSeamDestination(page, s, available, mode, { live }, { showing = false },
                    webSelected = selected, browser = { close ->
                        LaunchedEffect(Unit) { browsers++ }
                        WebPage(bridge, s, local = true, onBack = close) { Text("Web settings") }
                    }) { error("Web-only page started an embedded frame") }
                else Text("Plugin list")
            }
        }
        compose.onNodeWithText(s.commonOpenInWeb).assertExists()
        compose.runOnIdle { selected = true; mode = "hidden" }
        compose.onNodeWithText(s.catalogSeatGone).assertIsDisplayed()
        compose.runOnIdle { mode = "web"; available = false }
        compose.onNodeWithText(s.catalogSeatGone).assertIsDisplayed()
        compose.runOnIdle { available = true; live = false }
        compose.onNodeWithText(s.catalogSeatGone).assertIsDisplayed()
        compose.runOnIdle { live = true; mode = null }
        compose.onNodeWithText(s.commonOpenInWeb).assertExists()
        compose.runOnIdle { assertEquals(0, browsers); mode = "web" }
        compose.onNodeWithText("Web settings").assertIsDisplayed()
        compose.runOnIdle { back.onBackPressed() }
        compose.onNodeWithText("Plugin list").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, browsers) }
    }

    @Test fun unsupportedProfilesOfferAnUpdateAndExplicitRetry() {
        var retries = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                PluginWebError(s, unavailable = true, plugin = false) { retries++ }
            }
        }
        compose.onNodeWithText(s.webPageNotOpened).assertIsDisplayed()
        compose.onNodeWithText("Android System WebView", substring = true).assertIsDisplayed()
        compose.onNodeWithText(s.commonRetry).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test fun dshWebPageContentKeepsFullBleedWindowBoundsUnderSystemBars() {
        val bridge = WebHomeBridge(true)
        compose.setContent {
            DshTheme(darkTheme = false) {
                Box(Modifier.fillMaxSize()) {
                    WebPage(bridge, s, local = true, onBack = {}, relay = false) {
                        androidx.compose.foundation.layout.Box(
                            Modifier.fillMaxSize().testTag("web-bleed-body"),
                        )
                    }
                }
            }
        }
        val pageBounds = compose.onRoot().getUnclippedBoundsInRoot()
        val bodyBounds = compose.onNodeWithTag("web-bleed-body").getUnclippedBoundsInRoot()
        assertEquals(pageBounds, bodyBounds)
    }

    @Test fun rendererLossOffersAnExplicitReopen() {
        var reopened = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                PluginWebError(s, unavailable = false, plugin = false, gone = true) { reopened++ }
            }
        }
        compose.onNodeWithText(s.webPageClosed).assertIsDisplayed()
        compose.onNodeWithText(s.webReopen).performClick()
        compose.runOnIdle { assertEquals(1, reopened) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Test fun standaloneWebBackAndSystemBackShareOneLayerStackWithoutHomeChannels() {
        val bridge = WebHomeBridge(true)
        lateinit var back: OnBackPressedDispatcher
        val documentTitle = java.util.concurrent.atomic.AtomicReference<String>()
        val exits = java.util.concurrent.atomic.AtomicInteger()
        val root = "https://web.invalid/"
        val fixture = """
            window.steps=[];
            window.__dshApp={toggleSidebar(){
                steps=['drawer','layer'];
                document.title='menu';
            }};
            window.__dshAppBack=function(){
                const step=steps.pop();
                if(step) document.title='closed '+step;
                return step || 'none';
            };
            document.title=window.DshAppCompose || window.DshAppState ? 'leaked' : 'ready';
        """
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            DshTheme(darkTheme = false) {
                Box(Modifier.widthIn(max = 480.dp)) {
                    WebPage(bridge, s, local = true, onBack = { exits.incrementAndGet() }) {
                        AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
                            WebView(context).apply {
                                sizePluginWebView(this)
                                settings.javaScriptEnabled = true
                                settings.blockNetworkLoads = true
                                bridge.attach(this, root, null) { true }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onReceivedTitle(view: WebView, value: String?) { documentTitle.set(value) }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView, url: String) { bridge.finished(view, fixture) }
                                }
                                doOnLayout {
                                    loadDataWithBaseURL(root, "<div id='root'></div>", "text/html", "UTF-8", null)
                                }
                            }
                        }, onReset = null, onRelease = { bridge.detach(it); it.destroy() })
                    }
                }
            }
        }
        compose.waitUntil(15_000) { documentTitle.get() == "ready" || documentTitle.get() == "leaked" }
        assertEquals("ready", documentTitle.get())
        compose.onNodeWithContentDescription(s.webNativeFeatures).assertDoesNotExist()
        compose.onNodeWithContentDescription(s.webChatsWorkspaces).assertIsEnabled().performClick()
        compose.waitUntil(5_000) { documentTitle.get() == "menu" }
        compose.runOnIdle { back.onBackPressed() }
        compose.waitUntil(5_000) { documentTitle.get() == "closed layer" }
        compose.onNodeWithContentDescription(s.commonBack).performClick()
        compose.waitUntil(5_000) { documentTitle.get() == "closed drawer" }
        assertEquals(0, exits.get())
        compose.runOnIdle { back.onBackPressed() }
        compose.waitUntil(5_000) { exits.get() == 1 }
    }

    @Test fun actualWebViewExecutesTheBootModuleWithoutPermittingStringCompilation() {
        // A local, inert module only. No login, bridge, storage or network requests.
        val module = deferWebEvaluator("""const Wl=new Function("ctx","expr",`
  with (ctx) {
    return eval(expr)
  }
`);
            let blocked=false;
            try { Wl({}, "1") } catch(e) { blocked=e.name==="EvalError" }
            const blank=!$WEB_MOUNTED;
            document.getElementById("root").appendChild(document.createElement("div"));
            document.title=blocked && blank && $WEB_MOUNTED ? "booted" : "unsafe";
        """)
        assertIsolatedScript(module)
    }

    @Test fun uploadUsesTheOriginalPostPathAndNeverFollowsRedirectsOrAChangedBase() {
        assertIsolatedScript("""
            const calls = [];
            globalThis.fetch = async (url, init) => {
                calls.push({url, init});
                return {status: 200, text: async () => 'receipt'};
            };
            $WEB_UPLOAD_TRANSPORT
            (async () => {
                const post = globalThis.__DSH_FILE_UPLOAD__.fetch;
                const route = 'api/session/uploadFileBinary?sessionId=one&name=a%20file.txt';
                const controller = new AbortController();
                const file = new Blob(['fixture']);
                const init = {method: 'POST', body: file, signal: controller.signal};
                const response = await post(route, init);
                const sent = calls[0];
                let ok = await response.text() === 'receipt' && sent.url === location.origin + '/' + route &&
                    sent.init.body === file && sent.init.signal === controller.signal &&
                    sent.init.method === 'POST' && sent.init.headers['content-type'] === 'application/octet-stream' &&
                    sent.init.credentials === 'same-origin' && sent.init.mode === 'same-origin' &&
                    sent.init.redirect === 'error';
                for (const bad of ['https://other.invalid/' + route, '/' + route, '../' + route,
                    route + '#anything', 'api/session/uploadFileBinary?', 'api/session/other?sessionId=one']) {
                    try { await post(bad, init); ok = false; } catch (error) {}
                }
                try { await post(route, {method:'GET'}); ok = false; } catch (error) {}
                const base = document.createElement('base');
                base.href = 'https://other.invalid/';
                document.head.appendChild(base);
                try { await post(route, init); ok = false; } catch (error) {}
                document.title = ok && calls.length === 1 ? 'booted' : 'unsafe';
            })().catch(() => document.title = 'unsafe');
        """)
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Test fun bottomAccountMenuKeepsAllThreeRowsInsideTheViewport() {
        // The official page portals its footer menu into body, outside the fixed #root.
        // A zero CSS viewport leaves only the card padding visible on modern WebView.
        val html = """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>
            body{margin:0}#root{position:fixed;inset:0}
            [role=menu]{position:fixed;bottom:44px;left:12px;display:flex;flex-direction:column;
             padding:4px;max-height:calc(100vh - 24px);max-height:calc(100dvh - 24px)}
            section{display:flex;flex-direction:column;overflow-y:auto;min-height:0}
            button{min-height:40px}
            </style><div id="root"></div>
            <div role="menu"><section><button>Settings</button><button>Feedback</button><button>Log in</button></section></div>
            <script>
             requestAnimationFrame(function() {
               const card=document.querySelector('[role=menu]').getBoundingClientRect();
               const rows=[...document.querySelectorAll('button')].map(b=>b.getBoundingClientRect());
               document.title=card.height>=127 && card.top>=0 && card.bottom<=innerHeight &&
                rows.every(r=>r.height>=39 && r.top>=card.top && r.bottom<=card.bottom) ? 'visible' : 'clipped';
             })
            </script>"""
        val result = java.util.concurrent.atomic.AtomicReference<String>()
        compose.setContent {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
                WebView(context).apply {
                    sizePluginWebView(this)
                    settings.javaScriptEnabled = true
                    settings.blockNetworkLoads = true
                    webChromeClient = object : WebChromeClient() {
                        override fun onReceivedTitle(view: WebView, title: String?) {
                            if (title == "visible" || title == "clipped") result.set(title)
                        }
                    }
                    doOnLayout { loadDataWithBaseURL("https://web.invalid/", html, "text/html", "UTF-8", null) }
                }
            }, onReset = null, onRelease = { it.destroy() })
        }
        compose.waitUntil(15_000) { result.get() != null }
        assertEquals("visible", result.get())
    }

    @Test fun compactKeyboardShowsTheNewChatSendRowWithoutScrollingAnActiveConversation() {
        assertIsolatedScript("""
            (async function() {
                const frame=()=>new Promise(resolve=>requestAnimationFrame(resolve));
                const root=document.getElementById('root');
                root.innerHTML='<div data-conversation-content data-content-phase="hero"><div data-conversation-scroll>'+
                  '<div></div><div data-composer-card><textarea>draft</textarea><button>Send</button></div></div></div>';
                const body=root.firstElementChild, port=body.firstElementChild, card=port.lastElementChild;
                const editor=card.firstElementChild;
                port.style.cssText='display:flex;flex-direction:column;justify-content:center;overflow-y:auto;height:120px';
                port.firstElementChild.style.flex='0 0 90px';
                card.style.flex='0 0 100px';
                editor.style.cssText='display:block;height:50px';
                card.lastElementChild.style.height='40px';
                editor.focus({preventScroll:true});
                ${WebChrome.Compact.layout(96)}
                await frame();
                const revealed=card.lastElementChild.getBoundingClientRect().bottom<=port.getBoundingClientRect().bottom+1 &&
                    editor.getBoundingClientRect().top>=port.getBoundingClientRect().top-1 && port.scrollTop>0;
                body.dataset.contentPhase='active';
                port.scrollTop=0;
                const before=port.scrollTop;
                window.__dshAppReveal();
                document.title=revealed && port.scrollTop===before && editor.value==='draft' ? 'booted' : 'unsafe';
            })().catch(e=>document.title='unsafe '+e.name);
        """, afterLoad = true)
    }

    @Test fun compactKeyboardRaisesTheRootAndSettingsThenRestoresTheirBounds() {
        // Like the real bridge, inject from Android after the CSP-protected document
        // has finished loading. Measure each independent layout on its own frame.
        assertIsolatedScript("""
            (async function() {
                const frame=()=>new Promise(resolve=>requestAnimationFrame(resolve));
                const root = document.getElementById("root");
                const layer = document.createElement("div");
                layer.setAttribute("role","presentation");
                layer.style.position="fixed";
                layer.style.top="9px";
                layer.innerHTML='<div role="dialog" aria-modal="true"></div>';
                document.body.appendChild(layer);
                ${WebChrome.Seat.layout()}
                const bounds = () => [root.getBoundingClientRect().bottom, layer.getBoundingClientRect().top,
                    layer.getBoundingClientRect().bottom, document.documentElement.hasAttribute("data-dsh-app-compact")];
                await frame();
                const seat=bounds(), viewport=innerHeight;
                const portal=document.createElement("div");
                portal.setAttribute("data-document-portal","");
                document.body.appendChild(portal);
                portal.appendChild(layer);
                ${WebChrome.Compact.layout(96)}
                await frame();
                const compact=bounds();
                ${WebChrome.Drawer.layout()}
                await frame();
                const drawer=bounds();
                ${WebViewport(WebChrome.Compact, keyboard = 96, status = 26f, bottom = 24f).layout()}
                await frame();
                const insetCompact=bounds();
                ${WebViewport(WebChrome.Drawer, status = 26f, bottom = 24f).layout()}
                await frame();
                const insetDrawer=bounds();
                layer.firstElementChild.setAttribute("role","menu");
                await frame();
                const menu=bounds();
                // Rectangles use fractional CSS pixels at the emulator's non-integer density.
                const at = (value,expected) => Math.abs(value-expected)<1;
                const matches = (rect,top,bottom,isCompact) => at(rect[0],bottom) && at(rect[1],top)
                    && at(rect[2],bottom) && rect[3]===isCompact;
                // The IME covers the gesture area. Both offsets start at the full viewport edge.
                const keyboardTop=viewport-96;
                const ok=seat[0]>120 && innerHeight===viewport && matches(seat,45,viewport-12,false)
                    && matches(compact,0,keyboardTop,true) && matches(drawer,56,viewport-12,false)
                    && matches(insetCompact,26,keyboardTop,true) && matches(insetDrawer,82,viewport-24,false)
                    && at(menu[1],9);
                const style=document.getElementById("dsh-app-insets");
                document.title=ok ? "booted" : "unsafe " + JSON.stringify([seat,compact,drawer,insetCompact,insetDrawer,
                    menu,viewport,innerHeight,devicePixelRatio,
                    getComputedStyle(root).position,getComputedStyle(layer).position,style?.sheet?.cssRules?.length,
                    style?.textContent?.slice(0,60),document.compatMode]);
            })().catch(e=>document.title="unsafe "+e.name);
        """, afterLoad = true)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun assertIsolatedScript(module: String, afterLoad: Boolean = false) {
        val tag = if (afterLoad) "" else """<script type="module">$module</script>"""
        val hashes = PluginPage(tag.encodeToByteArray(), "", "dsh-auth-test=unused").bootHashes
        val html = """<!doctype html><meta http-equiv="Content-Security-Policy"
            content="default-src 'none'; script-src 'self' $hashes; style-src 'self' 'unsafe-inline'">
            <meta name="viewport" content="width=device-width,initial-scale=1"><div id="root"></div>$tag"""
        val result = java.util.concurrent.atomic.AtomicReference<String>()
        compose.setContent {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
                WebView(context).apply {
                    sizePluginWebView(this)
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.blockNetworkLoads = true
                    webChromeClient = object : WebChromeClient() {
                        override fun onReceivedTitle(view: WebView, title: String?) {
                            if (title == "booted" || title?.startsWith("unsafe") == true) result.set(title)
                        }
                    }
                    if (afterLoad) webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) {
                            view.evaluateJavascript(module, null)
                        }
                    }
                    doOnLayout { loadDataWithBaseURL("https://web.invalid/", html, "text/html", "UTF-8", null) }
                }
            }, onReset = null, onRelease = { it.destroy() })
        }
        compose.waitUntil(15_000) { result.get() != null }
        assertEquals("booted", result.get())
    }

    @Test fun explicitSubpageTargetsReturnToWebHomeWithoutOpeningAnotherBrowserOrRelay() {
        val opens = mutableListOf<WebLaunch>()
        val host = PluginWebHost(0, "unused")
        val views = object : PluginWebViews {
            override fun setDark(webView: WebView, dark: Boolean) = error("unexpected browser")
            override fun setTextZoom(webView: WebView, percent: Int) = error("unexpected browser")
            override fun guard(webView: WebView, onGone: (Boolean) -> Unit) = error("unexpected browser")
            override fun destroy(webView: WebView) = error("unexpected browser")
        }
        var route by mutableIntStateOf(0)
        compose.setContent {
            val relay: @Composable (() -> Boolean, (() -> Unit)?) -> Unit = { _, _ -> error("second lease") }
            val handoff: (WebLaunch) -> Unit = { opens += it }
            CompositionLocalProvider(LocalRelayWeb provides relay, LocalWebHomeLaunch provides handoff) {
                when (route) {
                    0 -> TextButton(onClick = { route++ }) { Text("Open plugin in Web") }
                    1 -> AuthenticatedWeb(host, views, "test-addon", null, true, s, { true }, {})
                    2 -> AuthenticatedWeb(host, views, null, "stale", true, s, { false }, {}, cordis = true)
                    3 -> SessionWeb(null, "private", false, true, s, { true }, {}, cordis = true)
                    else -> Unit
                }
            }
        }
        compose.runOnIdle { assertEquals(0, opens.size) }
        compose.onNodeWithText("Open plugin in Web").performClick()
        compose.runOnIdle {
            assertEquals(webLaunch(name = "test-addon").target, opens.single().target)
            route++
        }
        compose.runOnIdle {
            assertEquals(1, opens.size)
            route++
        }
        compose.runOnIdle {
            assertEquals(2, opens.size)
            assertEquals("", opens.last().script())
        }
    }

    @Test fun relayUsesTheLoginLauncherForHomeAndStandalonePagesWithoutAScriptTarget() {
        var standalone by mutableStateOf(true)
        compose.setContent {
            val launcher: @Composable (() -> Boolean, (() -> Unit)?) -> Unit = { current, close ->
                check(current())
                if (close == null) Text("Relay homepage")
                else TextButton(onClick = close) { Text("Close relay") }
            }
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalRelayWeb provides launcher) {
                    if (standalone) SessionWeb(null, "private-session", false, true, s,
                        current = { true }, onClose = { standalone = false }, cordis = true)
                    else WebHome(null, "private-session", false, false, true, true, s,
                        current = { true }, onSession = { error("No session script") }, onNative = {},
                        onSettings = {}, onHost = {}, onBack = {})
                }
            }
        }
        compose.onNodeWithText("Close relay").performClick()
        compose.onNodeWithText("Relay homepage").assertExists()
        compose.onNodeWithContentDescription(s.webChatsWorkspaces).assertDoesNotExist()
        compose.onNodeWithContentDescription(s.webNativeFeatures).performClick()
        compose.onNodeWithText(s.webSwitchToNative).assertExists()
    }

    @Test fun relayStaysOnTheUnavailablePageUntilAnExplicitNativeAction() {
        var native = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                WebHome(null, null, false, false, true, true, s, current = { true }, onSession = { error("No session") },
                    onNative = { native++ }, onSettings = {}, onHost = {}, onBack = {})
            }
        }
        compose.onNodeWithText(s.webRelayUnavailable).assertExists()
        compose.onNodeWithContentDescription(s.webNativeFeatures).performClick()
        compose.onNodeWithText(s.webAppSettings).assertExists()
        compose.onNodeWithText(s.webSwitchHost).assertExists()
        assertEquals(0, native)
        compose.onNodeWithText(s.webSwitchToNative).performClick()
        compose.runOnIdle { assertEquals(1, native) }
    }

    @Test fun handleDismissesBeforeOpeningTheChosenNativeDestination() {
        val visits = mutableListOf<String>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                WebHome(null, null, false, false, false, false, s, current = { true }, onSession = {},
                    onNative = { visits += "native" }, onSettings = { visits += "settings" },
                    onHost = { visits += "chooser" }, onBack = { visits += "out" })
            }
        }
        for (action in listOf(s.webSwitchHost, s.webAppSettings)) {
            compose.onNodeWithContentDescription(s.webNativeFeatures).performClick()
            compose.onNodeWithText(s.commonRemoteHost).assertExists()
            compose.onNodeWithText(action).performClick()
            compose.onNodeWithText(s.webSwitchToNative).assertDoesNotExist()
        }
        compose.runOnIdle { assertEquals(listOf("chooser", "settings"), visits) }
    }

    @Test fun directoryFailureOffersRetryWithoutResumingNativeChat() {
        var retries = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                WebHome(null, null, false, true, false, false, s, current = { true }, onSession = {},
                    onNative = { error("No implicit switch") }, onSettings = {}, onHost = {}, onBack = {},
                    retry = { retries++ })
            }
        }
        compose.onNodeWithText(s.webPageNotOpened).assertExists()
        compose.onNodeWithText(s.commonRetry).performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }
}
