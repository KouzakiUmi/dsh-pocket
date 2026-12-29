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
    @Test fun layoutScriptSetsCompactAttributeOnlyForCompactChrome() {
        val compact = WebViewport(WebChrome.Compact, keyboard = 0).layout()
        assertTrue(compact, "html.toggleAttribute('data-dsh-app-compact',true);" in compact)
        for (chrome in listOf(WebChrome.Seat, WebChrome.Bar, WebChrome.Drawer, WebChrome.Desktop)) {
            val script = WebViewport(chrome, keyboard = 0).layout()
            assertTrue(chrome.name, "html.toggleAttribute('data-dsh-app-compact',false);" in script)
        }
    }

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

    @Test(timeout = 10_000)
    fun aColdForwardedBrowserRetriesOnlyTheReadWithTheOriginalWebLogin(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            var logins = 0
            val host = PluginWebHost(server.port, "dsh-auth-native=remote", 4100) {
                logins++
                "dsh-auth-web=browser"
            }
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html/>"))
            val page = host.prepareBrowser(false, { true }) { "opener" to null }
            assertEquals(1, logins)
            assertEquals(2, server.requestCount)
            repeat(2) {
                val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("GET", request.method)
                assertEquals("dsh-auth-web=browser", request.getHeader("Cookie"))
                assertEquals(page.browserCookie, request.getHeader("Cookie"))
            }
        }
    }

    @Test(timeout = 10_000)
    fun settingsVisitsShareOnlyTheirOwnGuardedInventoryAndNeverReuseThePreparedPage(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val cookie = "dsh-auth-test=local"
            val host = PluginWebHost(server.port, cookie)
            val replacement = PluginWebHost(server.port, cookie)
            val strings = L10n.forTag("en")
            val bundles = listOf(PluginBundle("tools", enabled = true, installed = true))
            val slot = """{"v":1,"routeGuard":true,"slots":{"settings.section":[{"package":"tools","cell":"tools"}]}}"""
            var live = true
            fun enqueue(inventory: String = slot, html: Int? = 200) {
                server.enqueue(MockResponse().setResponseCode(401))
                server.enqueue(MockResponse().setBody(inventory))
                if (html != null) server.enqueue(MockResponse().setResponseCode(html)
                    .setHeader("Content-Type", "text/html").setBody("<html/>"))
            }
            suspend fun visit() = host.prepareLocalEntry({ live }, { inventory ->
                val declarations = conversationPluginsFrom(bundles, inventory, null, "en")
                val page = PluginHostCatalog(bundles, declarations).rows(false, PluginSeats(), strings, true)
                    .singleOrNull { it.id == "settings.section|tools|tools" }?.seam?.spec
                page to page
            }) { "open" to null }

            enqueue(html = 503)
            enqueue()
            val (spec, first) = visit()
            assertNotNull(spec)
            assertEquals("open", checkNotNull(first).take(host, spec)?.opener)
            assertNull(first.take(host, spec))
            enqueue()
            assertNull(checkNotNull(visit().second).take(replacement, spec))
            enqueue()
            assertNull(checkNotNull(visit().second).take(host, checkNotNull(spec).copy(cell = "other")))
            enqueue(slot.replace("tools", "removed"), html = null)
            assertNull(visit().second)
            enqueue()
            val retired = checkNotNull(visit().second)
            live = false
            assertNull(retired.take(host, spec))
            assertEquals(17, server.requestCount)
            repeat(6) { index ->
                val path = "/dsh-go/v1/inventory"
                val anonymous = server.takeRequest()
                val signed = server.takeRequest()
                assertEquals(path, anonymous.path)
                assertNull(anonymous.getHeader("Cookie"))
                assertEquals(path, signed.path)
                assertEquals(cookie, signed.getHeader("Cookie"))
                if (index != 4) assertEquals("/", server.takeRequest().path)
            }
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

    @Test(timeout = 10_000)
    fun pluginStartupDistinguishesSignedDenialsFromAnUnverifiedGuard(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val cookie = "dsh-auth-test=fixture"
            val host = PluginWebHost(server.port, cookie)
            fun reply(status: Int, body: String = "") {
                server.enqueue(MockResponse().setResponseCode(status).setBody(body))
            }
            suspend fun refused(expected: PluginLoadFailure, signed: Boolean) {
                val before = server.requestCount
                val error = runCatching {
                    host.prepareBrowser(true, { true }) { error("must not load resources") }
                }.exceptionOrNull()
                assertEquals(expected, checkNotNull(error).pluginLoadFailure())
                assertEquals(before + if (signed) 2 else 1, server.requestCount)
                assertNull(server.takeRequest().getHeader("Cookie"))
                if (signed) assertEquals(cookie, server.takeRequest().getHeader("Cookie"))
            }
            reply(200)
            refused(PluginLoadFailure.Unverified, signed = false)
            for (body in listOf("{}", """{"routeGuard":false}""", """{"routeGuard":"true"}""")) {
                reply(401)
                reply(200, body)
                refused(PluginLoadFailure.Unverified, signed = true)
            }
            reply(403)
            reply(401, """{"error":{"code":"do-not-display"}}""")
            refused(PluginLoadFailure.SignIn, signed = true)
            reply(401)
            reply(403, "do-not-display")
            refused(PluginLoadFailure.Forbidden, signed = true)
        }
    }

    @Test(timeout = 10_000)
    fun forwardedBrowserReportsOnlyTheSignedStatusAndCanRetryWithANewLogin(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            var visits = 0
            val host = PluginWebHost(server.port, "dsh-auth-native=remote", 4100) { "dsh-auth-web=${++visits}" }
            val strings = L10n.forTag("en")
            val html = """<script type="module" crossorigin src="./assets/index-B4LutSwI.js"></script>"""
            server.enqueue(MockResponse().setResponseCode(401).setBody("do-not-display"))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody(html))
            server.enqueue(MockResponse().setResponseCode(403).setBody("do-not-display"))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html/>"))
            suspend fun open() = host.prepareBrowser(false, { true }) { "opener" to null }
            for (message in listOf(strings.pluginsHostSignIn, strings.pluginsHostForbidden)) {
                val error = checkNotNull(runCatching { open() }.exceptionOrNull())
                assertEquals(message, error.pluginLoadFailure().description(strings, "fallback"))
                assertFalse(error.toString().contains("do-not-display"))
            }
            assertEquals("dsh-auth-web=3", open().browserCookie)
            assertEquals(4, server.requestCount)
            assertEquals(listOf(1, 2, 2, 3).map { "dsh-auth-web=$it" },
                List(4) { server.takeRequest().getHeader("Cookie") })
        }
    }

    @Test fun bootReaderUsesOnlyPinnedRelativeEntriesAndRejectsReplacements() {
        fun html(src: String) = """<script type="module" crossorigin src="$src"></script>"""
        val entries = listOf("assets/index-B4LutSwI.js", "assets/index-BhM5BQUM.js", "assets/index-DhwETCdw.js")
        assertNull(webBootModule(entries.take(2).joinToString("") { html("./$it") }) {
            error("Ambiguous frontend versions requested a signed read")
        })
        for (path in entries) {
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
    }

    @Test fun externalScriptTagsDoNotCrowdOutTrailingInlineBootHashes() {
        val external = (1..70).joinToString("") { """<script src="./chunk-$it.js"></script>""" }
        val ready = "(globalThis.__DSH_BOOT_READY__ ??= Promise.withResolvers()).resolve()"
        val html = "<html><head>$external</head><body><script>$ready</script></body></html>"
        val page = PluginPage(html.encodeToByteArray(), "", "dsh-auth-test=unused")
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(ready.toByteArray())
        val expected = "'sha256-${java.util.Base64.getEncoder().encodeToString(digest)}'"
        assertEquals(expected, page.bootHashes)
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
            val flat = chrome.layout().replace(Regex("\\s+"), " ")
            assertTrue(flat.contains("#root{position:fixed!important;top:"))
            assertTrue(flat.contains("min-height:0!important;margin:0!important}"))
            assertTrue(flat.contains("left:0px!important;right:0px!important;height:auto!important"))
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
        assertEquals(WebViewport(WebChrome.Desktop, 280, 20f, 24f), webViewport(1100f, 600f, true, 20f, 24f, 280f))
        assertEquals(WebViewport(WebChrome.Desktop, 281, 20f, 24f), webViewport(1100f, 600f, true, 20f, 24f, 281f))
        assertEquals(WebViewport(WebChrome.Drawer, 0, 18f, 12f), webViewport(1100f, 449f, true, 18f, 12f, 0f))
        assertEquals(WebViewport(WebChrome.Drawer, 214, 26f, 24f), webViewport(411f, 540f, true, 26f, 24f, 214f))
        assertEquals(WebViewport(WebChrome.Compact, 215, 26f, 24f), webViewport(411f, 540f, true, 26f, 24f, 215f))
        assertEquals(WebViewport(WebChrome.Seat, 265, 26f, 24f), webViewport(411f, 540f, false, 26f, 24f, 265f))
        assertEquals(WebViewport(WebChrome.Bar, 265, 26f, 24f), webViewport(830f, 540f, false, 26f, 24f, 265f))
        assertTrue(WebChrome.Seat.layout().contains("--dsh-app-inset-top:45px"))
        assertTrue(WebChrome.Seat.layout().contains("--dsh-app-lead-h:39px"))
    }

    @Test fun portraitWebHomeUsesFullBleedRootAndSafeLayerInsetsWithoutDoubleShrinking() {
        val portrait = webViewport(411f, 890f, true, 26f, 24f, 0f)
        assertEquals(WebChrome.Drawer, portrait.chrome)
        val css = portrait.layout().replace(Regex("\\s+"), " ")
        assertTrue(css.contains("--dsh-app-inset-top:82px")) // status 26 + inline layer offset 56
        assertTrue(css.contains("--dsh-app-inset-bottom:24px"))
        assertTrue(css.contains("top:26px!important;bottom:24px!important;left:0px!important;right:0px!important"))
        assertTrue(css.contains("--dsh-app-lead:108px;--dsh-app-lead-h:50px"))

        // With no system bottom inset the 12px gesture floor still applies.
        val floor = WebViewport(WebChrome.Drawer, bottom = 4f).layout().replace(Regex("\\s+"), " ")
        assertTrue(floor.contains("--dsh-app-inset-bottom:12px"))
        assertTrue(floor.contains("top:0px!important;bottom:12px!important"))

        // Typing lifts #root by the raw keyboard height from the full-bleed bottom (not minus gesture).
        val typing = webViewport(411f, 890f, true, 26f, 24f, 312f)
        assertEquals(312, typing.keyboard)
        assertTrue(typing.layout().contains(":root #root,:root body>[class*=\\\"_overlay\\\"]{bottom:312px!important}"))

        // Desktop mode keeps #root full bleed vertically and gives the frame its status/band/bottom vars.
        val desktop = WebViewport(WebChrome.Desktop, 0, status = 20f, bottom = 24f).layout().replace(Regex("\\s+"), " ")
        assertTrue(desktop.contains("top:0px!important;bottom:0px!important"))
        assertTrue(desktop.contains("--dsh-app-status:20px;--dsh-app-band:52px;--dsh-app-frame-bottom:24px"))

        // Mirrored side insets are applied to both sides of #root and to breakpoint width.
        val mirrored = webViewport(840f, 400f, false, 20f, 24f, 0f, left = 48f, right = 48f)
        assertEquals(WebChrome.Seat, mirrored.chrome) // 840 - 96 = 744 < 768 drawer breakpoint
        val sideCss = mirrored.layout().replace(Regex("\\s+"), " ")
        assertTrue(sideCss.contains("left:48px!important;right:48px!important"))
        assertTrue(sideCss.contains("--dsh-app-inset-left:48px; --dsh-app-inset-right:48px")
            || sideCss.contains("--dsh-app-inset-left:48px;--dsh-app-inset-right:48px"))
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
