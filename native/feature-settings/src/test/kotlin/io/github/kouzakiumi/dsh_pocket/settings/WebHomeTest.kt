package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShareFile
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class WebHomeTest {
    @Test fun feedbackAndMailLinksLeaveThePageWithoutHandingOffLocalOrUnsafeTargets() {
        val root = "http://127.0.0.1:4567/"
        assertTrue(webExternalLink(root, "https://forms.example.org/form?q=ok"))
        assertTrue(webExternalLink(root, "mailto:feedback@example.org"))
        for (url in listOf(root, root + "?token=fixture", "http://localhost:12/", "https://[::1]/",
            "https://user:pass@example.org", "intent://settings", "javascript:alert(1)", "file:///test", "/c/one")) {
            assertFalse(url, webExternalLink(root, url))
        }
    }

    @Test fun forwardedBrowserUsesItsOwnAuthorityAndNeverReusesTheNativeCookie(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            var count = 0
            val host = PluginWebHost(server.port, "dsh-auth-native=remote", 4100) {
                "dsh-auth-web=visit-${++count}"
            }
            repeat(2) { index ->
                server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html/>"))
                val page = host.prepareBrowser(false, { true }) { "opener" to null }
                assertEquals("dsh-auth-web=visit-${index + 1}", page.browserCookie)
                val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("127.0.0.1:${server.port}", request.getHeader("Host"))
                assertEquals(page.browserCookie, request.getHeader("Cookie"))
                assertEquals("/", request.path)
            }
            assertTrue(runCatching { host.prepareBrowser(true, { true }) { "" to null } }.isFailure)
            assertTrue(runCatching { host.prepareBrowser(false, { false }) { "" to null } }.isFailure)
            assertEquals(2, count)
            var live = true
            val stale = PluginWebHost(server.port, "dsh-auth-native=remote", 4100) {
                live = false
                "dsh-auth-web=expired"
            }
            assertTrue(runCatching { stale.prepareBrowser(false, { live }) { "" to null } }.isFailure)
            val missing = PluginWebHost(server.port, "dsh-auth-native=remote", 4100)
            assertTrue(runCatching { missing.prepareBrowser(false, { true }) { "" to null } }.isFailure)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun localBrowserStillRequiresBothGuardChecksBeforeReadingTheDocument(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val cookie = "dsh-auth-native=local"
            val host = PluginWebHost(server.port, cookie) { error("unexpected SSH exchange") }
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setBody("""{"routeGuard":true}"""))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html/>"))
            val page = host.prepareBrowser(true, { true }) { "opener" to null }
            assertEquals(cookie, page.browserCookie)
            val requests = List(3) { checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
            assertEquals(listOf("/dsh-go/v1/inventory", "/dsh-go/v1/inventory", "/"), requests.map { it.path })
            assertEquals(listOf(null, cookie, cookie), requests.map { it.getHeader("Cookie") })
        }
    }

    @Test fun bootReaderUsesOnlyPinnedRelativeEntriesAndRejectsReplacements() {
        val path = "assets/index-DhwETCdw.js"
        fun html(src: String) = """<script type="module" crossorigin src="$src"></script>"""
        for (src in listOf(
            "https://elsewhere.invalid/$path", "/$path", "./$path?x", "./$path#x", "./../$path",
            "./assets/index-unknown.js",
        )) assertNull(webBootModule(html(src)) { error("Unrecognized entry requested a signed read") })
        val opens = mutableListOf<String>()
        assertTrue(runCatching {
            webBootModule(html("./$path")) {
                opens += it
                "other bundle".encodeToByteArray()
            }
        }.isFailure)
        assertEquals(listOf(path), opens)
    }

    @Test fun onlyTheExactSingleCordisEvaluatorIsDeferred() {
        val eager = """new Function("ctx","expr",`
  with (ctx) {
    return eval(expr)
  }
`)"""
        val body = """const Wl=$eager;function Po(e,t){return Wl(e,t.__jsExpr)}"""
        assertEquals(body.replace(eager, "((ctx,expr)=>($eager)(ctx,expr))"), deferWebEvaluator(body))
        assertTrue(runCatching { deferWebEvaluator(body + body) }.isFailure)
        assertTrue(runCatching { deferWebEvaluator(body.replace("eval(expr)", "eval(other)")) }.isFailure)
    }

    @Test fun onlyAReportedMainFrameOfTheLiveIsolatedLoginCanAffectSelection() {
        val origin = "http://127.0.0.1:9999"
        val root = "$origin/"
        val hop = root + "?dsh-go-hop=123"
        assertTrue(webMessageAllowed(root, origin, root, true, true))
        assertTrue(webMessageAllowed(root, origin, hop, true, true))
        assertFalse(webMessageAllowed(root, origin, root, false, true))
        assertFalse(webMessageAllowed(root, origin, root, true, false))
        assertFalse(webMessageAllowed(root, "$origin.bad", root, true, true))
        assertFalse(webMessageAllowed(root, "http://127.0.0.1:9998", root, true, true))
        for (url in listOf(null, "about:blank", "$hop&more=1", root + "nested", "$root#other"))
            assertFalse(webMessageAllowed(root, origin, url, true, true))
    }

    @Test fun flutterDrawerChromeFitsCompactLandscapeAndOfficialLeadingSeat() {
        assertEquals(WebChrome.Seat, webChrome(767f, 800f, false, false))
        assertEquals(WebChrome.Bar, webChrome(768f, 800f, false, false))
        assertEquals(WebChrome.Drawer, webChrome(1023f, 800f, true, false))
        assertEquals(WebChrome.Desktop, webChrome(1024f, 800f, true, false))
        assertEquals(WebChrome.Drawer, webChrome(1280f, 479f, true, false))
        assertEquals(WebChrome.Compact, webChrome(916f, 299f, true, true))
        for (chrome in WebChrome.entries) {
            assertTrue(chrome.layout().contains("#root{position:fixed!important;inset:0!important"))
            assertTrue(chrome.layout().contains("min-height:0!important"))
            assertTrue(chrome.layout().contains("top:0!important;bottom:0!important;left:0!important;right:0!important"))
            assertTrue(chrome.layout().contains("data-dsh-app-modal"))
            assertTrue(chrome.layout(86).contains(":root #root,:root body>"))
            assertTrue(chrome.layout(86).contains("]{bottom:86px!important}"))
        }
        assertTrue(WebChrome.Drawer.layout().contains("--dsh-app-lead:108px"))
        assertTrue(WebChrome.Seat.layout().contains("--dsh-frame-leading-clearance:84px"))
        assertFalse(WebChrome.Compact.layout().contains("--dsh-app-lead:108px"))
        for (step in listOf("layer", "popup", "drawer", "panel", "page", "chat"))
            assertTrue(webTookBack(JsonPrimitive(step).toString()))
        for (step in listOf(null, "\"none\"", "true", "\"unsupported\"")) assertFalse(webTookBack(step))
    }

    @Test fun keyboardOnlyMovesTheDocumentAndDoesNotTurnATabletIntoAPhone() {
        assertEquals(WebViewport(WebChrome.Desktop, 278), webViewport(1100f, 450f, true, 18f, 12f, 290f))
        assertEquals(WebViewport(WebChrome.Compact, 182), webViewport(1100f, 449f, true, 18f, 12f, 194f))
        assertEquals(WebViewport(WebChrome.Drawer), webViewport(1100f, 449f, true, 18f, 12f, 0f))
        assertEquals(WebViewport(WebChrome.Drawer, 240), webViewport(411f, 540f, true, 26f, 24f, 264f))
        assertEquals(WebViewport(WebChrome.Compact, 241), webViewport(411f, 540f, true, 26f, 24f, 265f))
        assertEquals(WebViewport(WebChrome.Seat, 241), webViewport(411f, 540f, false, 26f, 24f, 265f))
        assertEquals(WebViewport(WebChrome.Bar, 241), webViewport(830f, 540f, false, 26f, 24f, 265f))
        assertTrue(WebChrome.Seat.layout().contains("--dsh-app-inset-top:45px"))
        assertTrue(WebChrome.Seat.layout().contains("--dsh-app-lead-h:39px"))
    }

    @Test fun explicitDestinationsUseTheSameQuotedTargetsAtHomeAndInAStandaloneDocument() {
        val session = "quoted \"id\""
        val chat = webLaunch(session = session, cordis = true)
        assertEquals(session, chat.session)
        assertEquals(JsonPrimitive("cordis"), chat.target["panel"])
        assertEquals(webSessionTarget(session, true), chat.script())
        assertTrue(chat.script().contains(JsonPrimitive(session).toString()))
        assertEquals(JsonPrimitive(true), webLaunch(sidebar = true).target["sidebar"])
        assertEquals(JsonPrimitive("plugins"), webLaunch(place = PluginWebPlace.SettingsPlugins).target["settings"])
        assertEquals(JsonPrimitive("general"), webLaunch(place = PluginWebPlace.Settings).target["settings"])
        assertEquals(JsonPrimitive(true), webLaunch(place = PluginWebPlace.NewChat).target["newSession"])
        assertTrue(webLaunch(place = PluginWebPlace.VoiceInput).script().contains("Voice input"))
        assertTrue(webLaunch(name = "sample-addon").script().contains("sample-addon"))
        assertTrue(runCatching { webLaunch(name = "https://other.invalid/") }.isFailure)
        assertEquals("", WebLaunch.home().script())
    }

    @Test fun backgroundRecoveryReloadsOnlyASuspendedForwardAfterOneMinute() {
        assertFalse(reloadWebOnResume(local = true, hiddenAt = 123, now = 100_000))
        assertFalse(reloadWebOnResume(local = false, hiddenAt = 0, now = 100_000))
        assertFalse(reloadWebOnResume(local = false, hiddenAt = 123, now = 60_123))
        assertTrue(reloadWebOnResume(local = false, hiddenAt = 123, now = 60_124))
    }

    @Test fun onlyHomeCanRestoreTheCurrentVerifiedConversationOnReopen() {
        var verified: String? = "first"
        val home = WebHomeBridge(true, { verified }) {}
        val standalone = WebHomeBridge(true)
        verified = "second"
        assertEquals("second", home.landing("first"))
        assertEquals("first", standalone.landing("first"))
        verified = null
        assertNull(home.landing("first"))
        assertNull(standalone.landing(null))
    }

    @Test fun anOutstandingFileChoiceExpiresEvenOnASameUrlReload() {
        val url = "http://127.0.0.1:6789/"
        val choice = WebPickOrigin(1, url)
        assertTrue(choice.matches(1, url))
        assertFalse(choice.matches(2, url))
        assertFalse(choice.matches(1, null))
        assertFalse(choice.matches(1, url + "?dsh-go-hop=42"))
    }

    @Test fun targetedPagesReportTheFailedStepInsteadOfAlwaysBlamingAConversation() {
        val s = L10n.forTag("en")
        val expected = mapOf(
            "session" to s.webTargetSessionMissing, "boot" to s.webTargetNotLoaded,
            "settings" to s.webTargetSettingsMissing, "pluginItem" to s.webTargetPluginMissing,
            "pluginsTab" to s.webTargetTabMissing, "rightbar" to s.webTargetSidebarFailed,
            "cordis" to s.webTargetCordisMissing, "newSession" to s.webTargetNewChatFailed,
            "unknown" to s.webTargetPageFailed,
        )
        for ((step, message) in expected) assertEquals(message, webTargetProblem(step, s))
    }

    @Test fun aSharedDraftRequiresItsOwnReceiptAndNeverSubmitsOrReplays() {
        val s = L10n.forTag("en")
        val text = "\");alert('blocked');\n"
        val item = WebHomeDraft(text, listOf(IncomingShareFile("notes.md", "text/markdown", "abc".toByteArray())))
        assertTrue(item.claim())
        assertFalse(item.claim())
        val message = item.paste()
        assertTrue(message.contains("confirmNewSession:true"))
        assertTrue(message.contains("\"requireOpenedTarget\":true"))
        assertTrue(message.contains(JsonPrimitive(text).toString()))
        assertTrue(message.contains("YWJj"))
        assertFalse(message.contains("submit"))
        assertEquals(s.webTargetNotLoaded, item.result(null, s))
        val reply = buildJsonObject { put("text", true); put("files", 1) }
        assertEquals(s.webTargetNotLoaded, item.result(reply, s))
        assertEquals(s.webAttachmentFailed, item.result(buildJsonObject {
            put("requestId", item.id); put("text", true); put("files", 0)
        }, s))
        assertNull(item.result(JsonObject(reply + ("requestId" to JsonPrimitive(item.id))), s))
    }
}
