package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class PluginSettingsStartupTest {
    private class Host(val reply: (String, Int) -> DshRpcResult) : DshCarrier {
        override val kind = "test"
        val calls = mutableListOf<String>()
        var lastArgs: JsonObject? = null
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls += endpoint
            lastArgs = args
            return reply(endpoint, calls.count { it == endpoint })
        }
    }

    private val bundles = "pluginManager/listBundles"
    private val plugins = "pluginManager/listPlugins"
    private val installed = DshRpcResult.Ok(Json.parseToJsonElement("""[{"name":"tools","installed":true}]"""))

    @Test(timeout = 10_000)
    fun aColdHostRetriesEachLookupButNeverTheToggle(): Unit = runBlocking(HostReadDelay {}) {
        val toggle = "pluginManager/setBundleEnabled"
        val host = Host { endpoint, attempt ->
            when (endpoint) {
                bundles -> if (attempt <= 4) DshRpcResult.Error(DshRemoteException("gateway/not-ready", "cold")) else installed
                plugins -> if (attempt == 1) throw DshHttpException(503, "busy")
                    else DshRpcResult.Ok(Json.parseToJsonElement("""[{"entryId":"search","moduleName":"search"}]"""))
                toggle -> throw DshTransportException("lost response")
                else -> error("unexpected endpoint")
            }
        }
        val controller = PluginSettingsController(CarrierPluginSettingsGateway(host), this)
        controller.load()
        with(controller.state.first { !it.loading }) {
            assertNull(error)
            assertFalse(entriesFailed)
            assertEquals("tools", bundles.single().name)
            assertEquals("search", plugins.single().entryId)
        }
        controller.toggleBundle("tools", true)
        assertEquals(PluginNoticeKind.ToggleFailed, controller.state.first { it.busyKeys.isEmpty() }.noticeKind)
        assertEquals(List(5) { bundles } + listOf(plugins, plugins, toggle), host.calls)
    }

    @Test(timeout = 10_000)
    fun aRetiredGrantStopsThePendingReadAndCannotReopenIt(): Unit = runBlocking {
        val started = CompletableDeferred<Unit>()
        var live = true
        val host = Host { _, _ ->
            started.complete(Unit)
            throw DshHttpException(503, "cold")
        }
        val controller = PluginSettingsController(CarrierPluginSettingsGateway(host) { live }, this)
        controller.load()
        started.await()
        live = false
        coroutineContext.job.children.toList().forEach { it.join() }
        controller.load()
        assertEquals(listOf(bundles), host.calls)
        assertNull(controller.state.value.error)
        assertTrue(controller.state.value.bundles.isEmpty())
    }

    @Test(timeout = 10_000)
    fun refusalDoesNotRetryOrExposeStaleBundlesAsAPartialResult(): Unit = runBlocking {
        for (status in listOf(401, 403)) {
            val host = Host { endpoint, attempt ->
                if (endpoint == bundles) installed
                else if (attempt == 1) DshRpcResult.Ok(Json.parseToJsonElement("[]"))
                else throw DshHttpException(status, "denied")
            }
            val controller = PluginSettingsController(CarrierPluginSettingsGateway(host), this)
            controller.load()
            assertEquals("tools", controller.state.first { !it.loading }.bundles.single().name)
            controller.load()
            with(controller.state.first { !it.loading }) {
                assertEquals(if (status == 401) PluginLoadFailure.SignIn else PluginLoadFailure.Forbidden, error)
                assertTrue(bundles.isEmpty())
                assertFalse(entriesFailed)
            }
            assertEquals(listOf(bundles, plugins, bundles, plugins), host.calls)
        }
    }

    @Test(timeout = 10_000)
    fun embeddedSettingsKeepTheFullDirectoryButRecheckTheBundleAndBothGuardsOnEveryVisit(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val cookie = "dsh-auth-test=local"
            val web = PluginWebHost(server.port, cookie)
            var version = "1"
            val host = Host { endpoint, _ ->
                assertEquals(bundles, endpoint)
                DshRpcResult.Ok(Json.parseToJsonElement("""[
                    {"name":"tools","enabled":true,"installed":true,"version":"$version"},
                    {"name":"search","enabled":true,"installed":true}
                ]"""))
            }
            var scans = 0
            val api = object : PluginSettingsGateway by CarrierPluginSettingsGateway(host) {
                override fun capabilities() = PluginHostCapabilities(canListBundles = true, canConfigure = true)
                override suspend fun listPluginConfig(): List<PluginConfigEntrySummary> {
                    scans++
                    return listOf("tools", "search").map { PluginConfigEntrySummary(it, it, configurable = true) }
                }
            }
            val strings = L10n.forTag("en")
            val scope = PaneScope(PresetOwnerKey(host), "", "en", true, "test", null)
            val directory = PluginHostDirectory()
            val revision = pluginSurfaceRevision.longValue
            val id = "settings.section|tools|tools"
            val slot = """{"v":1,"routeGuard":true,"currentRev":"r1","bootRev":"r1",
                "slots":{"settings.section":[{"package":"tools","cell":"tools"}]}}"""
            fun previous() = directory.read(scope, web, false, revision)
            suspend fun visit(
                inventory: String = slot, seats: PluginSeats = PluginSeats(), html: Boolean = true,
            ): PluginHostVisit {
                val before = server.requestCount
                server.enqueue(MockResponse().setResponseCode(401))
                server.enqueue(MockResponse().setBody(inventory))
                if (html) server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html/>"))
                val enabled = api.listBundles().filter { it.canOpenInPane() }
                val result = readLocalPluginSetting(api, web, "en", { true }, enabled, enabled.size, previous(),
                    { it.embeddedSetting(id, seats, strings) }) { "open" to null }
                directory.publish(scope, web, false, revision, result.catalog, result.detailOnly)
                assertEquals(before + if (html) 3 else 2, server.requestCount)
                assertNull(server.takeRequest().getHeader("Cookie"))
                assertEquals(cookie, server.takeRequest().getHeader("Cookie"))
                if (html) assertEquals("/", server.takeRequest().path)
                return result
            }

            val complete = visit().catalog
            assertEquals(1, scans)
            repeat(2) {
                val loaded = visit()
                assertTrue(loaded.detailOnly)
                assertNotNull(loaded.firstPage)
                assertTrue(loaded.catalog.configs.isEmpty())
                assertSame(complete, previous())
                val rows = complete.rows(false, PluginSeats(), strings, true)
                assertEquals("search", rows.single { it.config != null }.pkg)
            }
            assertEquals(3, host.calls.size)
            assertEquals(1, scans)

            // Clicking a known Web tile rechecks that single installation and both guards.
            // Hosts without filtering may still send the complete inventory.
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setBody(slot))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html/>"))
            val focused = readKnownWebSetting(CarrierPluginSettingsGateway(host), web, "en", { true }, complete,
                { it.embeddedSetting(id, PluginSeats(), strings) }) { "open" to null }
            assertNotNull(focused?.firstPage)
            assertEquals("tools", checkNotNull(focused).catalog.bundles.single().name)
            assertEquals(Json.parseToJsonElement("""{"options":{"names":["tools"]}}"""), host.lastArgs)
            assertSame(complete, previous())
            assertNull(server.takeRequest().getHeader("Cookie"))
            assertEquals(cookie, server.takeRequest().getHeader("Cookie"))
            assertEquals("/", server.takeRequest().path)
            version = "next"
            assertNull(readKnownWebSetting(CarrierPluginSettingsGateway(host), web, "en", { true }, complete,
                { it.embeddedSetting(id, PluginSeats(), strings) }) { error("installation changed") })
            version = "1"
            val denied = Host { _, _ -> throw DshHttpException(403, "denied") }
            val failed = runCatching {
                readKnownWebSetting(CarrierPluginSettingsGateway(denied), web, "en", { true }, complete,
                    { it.embeddedSetting(id, PluginSeats(), strings) }) { error("not authorized") }
            }.exceptionOrNull()
            assertEquals(PluginLoadFailure.Forbidden, checkNotNull(failed).pluginLoadFailure())
            assertEquals(listOf(bundles), denied.calls)
            val before = server.requestCount
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setResponseCode(403))
            val denial = runCatching {
                readLocalPluginSetting(api, web, "en", { true }, complete.bundles, 2, previous(),
                    { it.embeddedSetting(id, PluginSeats(), strings) }) { error("must not load resources") }
            }.exceptionOrNull()
            assertEquals(PluginLoadFailure.Forbidden, checkNotNull(denial).pluginLoadFailure())
            assertNull(previous())
            assertEquals(before + 2, server.requestCount)
            assertNull(server.takeRequest().getHeader("Cookie"))
            assertEquals(cookie, server.takeRequest().getHeader("Cookie"))
            assertEquals(1, scans)

            val native = PluginSeats(mapOf(SETTINGS_SECTION to mapOf("tools" to "native")))
            val form = visit(seats = native, html = false)
            assertNull(form.firstPage)
            assertEquals(2, scans)
            assertEquals(2, form.catalog.rows(false, native, strings, true).count { it.config != null })
            version = "2"
            assertFalse(visit().detailOnly)
            assertEquals(3, scans)
            assertNotNull(visit(slot.replace("r1", "r2")).firstPage)
            assertNull(previous())
            assertFalse(visit().detailOnly)
            assertNull(visit(slot.replace("tools", "removed"), html = false).firstPage)
            assertNull(previous())
            visit()
            val unverified = runCatching { visit(slot.replace("true", "false"), html = false) }.exceptionOrNull()
            assertEquals(PluginLoadFailure.Unverified, checkNotNull(unverified).pluginLoadFailure())
            assertEquals(PluginLoadFailure.Unverified, web.panelAccess.failure)
            assertNull(previous())
        }
    }

    @Test(timeout = 10_000)
    fun configEditorStartupWaitsForTheGetOnlyAndHonorsTheHttpStatus(): Unit = runBlocking {
        MockWebServer().use { server ->
            fun response(status: Int, body: String) = MockResponse().setResponseCode(status)
                .setHeader("Content-Type", "application/json").setBody(body)
            val cold = """{"v":1,"error":{"code":"host-unavailable"}}"""
            server.enqueue(response(503, cold))
            server.enqueue(response(200, """{"v":1,"entryId":"search","revision":"1","schema":{}}"""))
            server.enqueue(response(403, cold))
            server.enqueue(response(503, cold))
            val carrier = HttpWsCarrier(server.url("/").toString(), "dsh-auth-test=fixture")
            try {
                val gateway = CarrierPluginSettingsGateway(carrier)
                val controller = PluginSettingsController(gateway, this, initialConfig = "search")
                controller.openConfig("search")
                assertEquals("1", controller.state.first { !it.configLoading }.configDetail?.revision)
                controller.openConfig("search")
                assertEquals(PluginNoticeKind.ConfigFailed, controller.state.first { !it.configLoading }.noticeKind)
                assertNull(controller.state.value.configDetail)
                assertNull(controller.state.value.noticeMessage)
                assertEquals(PluginLoadFailure.Forbidden, controller.state.value.configReadFailure)
                assertEquals(3, server.requestCount)
                val result = runCatching {
                    gateway.writePluginConfig("search", "1", listOf(PluginConfigOp.Unset(listOf("enabled"))))
                }
                assertEquals("plugin-config/host-unavailable", (result.exceptionOrNull() as DshRemoteException).code)
                assertEquals(4, server.requestCount)
                assertEquals(listOf("GET", "GET", "GET", "POST"), List(4) { server.takeRequest().method })
            } finally {
                carrier.close()
            }
        }
    }
}
