package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import kotlin.time.Duration
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpSettingsLogicTest {

    private class Watch(
        private val snapshot: JsonElement? = null, private val error: JsonObject? = null,
        private val expected: String = "connectors/watchServers",
        private val op: (suspend (String, JsonObject) -> DshRpcResult)? = null,
    ) : DshCarrier, DshMuxLink {
        override val kind = "remote-relay"
        private lateinit var frame: DshMuxFrameHandler
        private lateinit var lost: DshMuxLossHandler
        private var stream = ""
        var cancelled = false
        var released = false
        val opened = CompletableDeferred<Unit>()
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
            op?.invoke(endpoint, args) ?: error("watch endpoints must never use unary RPC")
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = this
        override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { frame = onFrame; lost = onLost }
        fun disconnect() = lost(DshCarrierLostException("offline"), null)
        fun deny() = frame(buildJsonObject {
            put("type", "error"); put("streamId", stream)
            putJsonObject("error") { put("code", "forbidden") }
        })
        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            assertEquals(expected, endpoint)
            assertEquals(Json.parseToJsonElement("""{"args":{}}"""), payload)
            stream = streamId
            opened.complete(Unit)
            frame(buildJsonObject { put("streamId", "another"); put("type", "end") })
            snapshot?.let(::emit)
            error?.let { frame(buildJsonObject { put("streamId", stream); put("type", "error"); put("error", it) }) }
        }
        fun emit(row: JsonElement) {
            frame(buildJsonObject { put("streamId", stream); put("type", "item"); put("value", row) })
        }
        override fun sendItem(streamId: String, value: JsonElement?) = error("no uplink")
        override fun endUplink(streamId: String) = error("no uplink")
        override fun cancel(streamId: String) { assertEquals(stream, streamId); cancelled = true }
        override suspend fun close(code: Int, reason: String) { released = true }
    }

    @Test(timeout = 10_000) fun snapshotsUseTheOwnedStreamAndCleanUpOnReadAndCancellation(): Unit = runBlocking {
        val row = Watch(Json.parseToJsonElement("""{"available":true,"revision":"r","servers":[]}""").jsonObject)
        assertEquals("r", CarrierMcpSettingsGateway(row).listCustomServers()?.revision)
        assertTrue(row.cancelled && row.released)
        val idle = Watch()
        val pending = async { CarrierMcpSettingsGateway(idle).listCustomServers() }
        idle.opened.await()
        pending.cancel()
        pending.join()
        assertTrue(idle.cancelled && idle.released)
    }

    @Test(timeout = 10_000) fun missingExportAndPermissionRefusalAreDistinctAndNeverEnableOnRead(): Unit = runBlocking {
        fun failure(remote: Boolean) = Watch(error = buildJsonObject {
            put("code", "METHOD_NOT_ALLOWED")
            putJsonObject("details") { put("remote", remote); put("endpoint", "connectors/watchServers") }
        })
        assertEquals(null, CarrierMcpSettingsGateway(failure(true)).listCustomServers())
        assertTrue(runCatching { CarrierMcpSettingsGateway(failure(false)).listCustomServers() }
            .exceptionOrNull() is DshRemoteException)
        val bad = Watch(Json.parseToJsonElement("""{"available":true,"revision":"r","servers":[{}]}""").jsonObject)
        assertTrue(runCatching { CarrierMcpSettingsGateway(bad).listCustomServers() }
            .exceptionOrNull() is DshProtocolException)
    }

    @Test(timeout = 10_000) fun managerConsumesFullSnapshotsAndGuardsExplicitActions(): Unit = runBlocking {
        val calls = mutableListOf<String>()
        val snapshot = Json.parseToJsonElement(
            """[{"name":"mail","configured":true,"status":{"state":"connected","toolCount":2,"lastError":"SECRET"}}]"""
        )
        val watch = Watch(snapshot, expected = "mcpManager/watch") { method, args ->
            calls.add(method)
            assertEquals(Json.parseToJsonElement("""{"name":"mail"}"""), args)
            DshRpcResult.Ok(Json.parseToJsonElement(
                """{"ok":true,"durationMs":4.2,"closeConfirmed":true,"serverInfo":{"name":"Mail"},"toolNames":["read"],"truncated":false}"""
            ))
        }
        val supervisor = SupervisorJob(coroutineContext.job)
        var current = true
        val runtime = McpRuntime(watch, CoroutineScope(coroutineContext + supervisor)) { current }
        try {
            runtime.load()
            watch.opened.await()
            yield()
            val row = runtime.rows.getValue("mail")
            assertEquals(2, row.toolCount)
            assertFalse(row.toString().contains("SECRET"))
            assertTrue(calls.isEmpty())
            runtime.act(row, true)
            runtime.act(row, true)
            yield()
            assertEquals("Mail", runtime.result?.info)
            assertEquals(listOf("read"), runtime.result?.tools)
            assertEquals(4L, runtime.result?.duration)
            runtime.dismiss()
            runtime.act(row, false)
            yield()
            watch.emit(JsonArray(emptyList()))
            yield()
            assertTrue(runtime.rows.isEmpty())
            watch.emit(snapshot)
            yield()
            runtime.act(row, false)
            current = false
            runtime.act(runtime.rows.getValue("mail"), true)
            yield()
            assertEquals(listOf("mcpManager/probe", "mcpManager/restart"), calls)
            assertEquals(null, runtime.result)
        } finally {
            supervisor.cancel()
            supervisor.join()
        }
        assertTrue(watch.released && watch.cancelled)
    }

    @Test(timeout = 10_000) fun managerAuthorizationIsManualAndRetiresWithTheAttemptAndLogin(): Unit = runBlocking {
        fun waiting(id: String, url: String) = Json.parseToJsonElement(
            """[{"name":"mail","configured":true,"status":{"state":"waiting-authorization"},
                 "authorization":{"id":"$id","phase":"pending","authorizationUrl":"$url"}}]"""
        )
        val original = "https://auth.example.test/?code=SECRET"
        val watch = Watch(waiting("private-id", original), expected = "mcpManager/watch")
        val owner = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + owner)
        val opened = mutableListOf<String>()
        var live = true
        var safe = false
        var unchanged = true
        fun accounts(carrier: DshCarrier) = ConnectorAccounts(PresetHost(carrier) { live }, scope, { safe }) {
            opened.add(it)
        }
        val account = accounts(watch)
        val runtime = McpRuntime(watch, scope, { unchanged }) { live }
        try {
            runtime.load()
            watch.opened.await()
            yield()
            val row = runtime.rows.getValue("mail")
            assertTrue(opened.isEmpty())
            assertEquals("private-id", row.authorization?.id)
            assertEquals("pending", row.authorization?.phase)
            assertFalse("$row ${row.authorization}".contains("SECRET"))
            assertFalse("$row ${row.authorization}".contains("private-id"))
            assertFalse(runtime.openAuthorization(row, accounts(Watch())))
            safe = true
            assertFalse(runtime.openAuthorization(row, account))
            safe = false
            unchanged = false
            assertFalse(runtime.openAuthorization(row, account))
            unchanged = true
            assertTrue(runtime.openAuthorization(row, account))
            watch.emit(waiting("replaced", "https://auth.example.test/next"))
            yield()
            assertFalse(runtime.openAuthorization(row, account))
            val next = runtime.rows.getValue("mail")
            assertTrue(runtime.canAuthorize(next, account))
            live = false
            assertFalse(runtime.openAuthorization(next, account))
            live = true
            watch.emit(waiting("unsafe", "http://not-local.example.test/invalid"))
            yield()
            assertFalse(runtime.openAuthorization(runtime.rows.getValue("mail"), account))
            assertEquals(listOf(original), opened)
        } finally {
            account.dispose()
            owner.cancel()
            owner.join()
        }
    }

    @Test fun malformedProbeNeverLooksLikeACompletedConnection() {
        val invalid = Json.parseToJsonElement(
            """{"ok":true,"durationMs":4.2,"closeConfirmed":true,"toolNames":[1],"truncated":false}"""
        )
        assertTrue(runCatching { McpProbe.parse("mail", invalid) }.exceptionOrNull() is DshProtocolException)
        val badCleanup = Json.parseToJsonElement(
            """{"ok":true,"durationMs":4.2,"closeConfirmed":true,"cleanupError":"SECRET","toolNames":[],"truncated":false}"""
        )
        val result = McpProbe.parse("mail", badCleanup)
        assertTrue(result.ok)
        assertFalse(result.closed)
        assertFalse(result.toString().contains("SECRET"))
    }

    @Test(timeout = 10_000) fun importsRequireThisLoginsExactPreviewAndOnlySendIdsAndDigests(): Unit = runBlocking {
        val source = Json.parseToJsonElement(
            """[
              {"kind":"codex","path":"/home/config.toml","state":"read","servers":[
                {"id":"a","digest":"da","name":"DOC-S","disabled":false},
                {"id":"b","digest":"db","name":"disabled","disabled":true}]},
              {"kind":"claude-code","path":"/home/.claude.json","state":"read","servers":[
                {"id":"c","digest":"dc","name":"local","command":"node server.mjs","disabled":false,"project":"/work/app"},
                {"id":"d","digest":"dd","name":"doc_s","disabled":false},
                {"id":"e","digest":"de","name":"blocked","disabled":false,"blocked":{"kind":"transport","detail":"sse"}}]}
            ]"""
        )
        val calls = mutableListOf<String>()
        val carrier = Watch(Json.parseToJsonElement("""{"available":true,"revision":"1","servers":[]}""")) { method, args ->
            calls.add(method)
            when (method) {
                "connectors/scanImports" -> DshRpcResult.Ok(source)
                "connectors/importServers" -> {
                    assertEquals(Json.parseToJsonElement("""{"picks":[{"id":"c","digest":"dc"},{"id":"d","digest":"dd"}]}"""), args)
                    DshRpcResult.Ok(Json.parseToJsonElement("""[{"id":"c","status":"imported"},{"id":"d","status":"skipped"}]"""))
                }
                else -> error("unexpected call")
            }
        }
        var current = true
        val gateway = CarrierMcpSettingsGateway(carrier) { current }
        val plan = gateway.scanImports()
        assertEquals(setOf("a"), plan.defaults)
        val byId = plan.all.associateBy { it.id }
        val first = plan.toggle(plan.defaults, byId.getValue("d"))
        assertEquals(setOf("d"), first)
        assertEquals(first, plan.toggle(first, byId.getValue("e")))
        val picked = plan.toggle(first, byId.getValue("c"))
        assertTrue(runCatching { gateway.importServers(plan, picked + "a") }.isFailure)
        assertTrue(runCatching { gateway.importServers(plan, picked + "e") }.isFailure)
        assertTrue(runCatching { CarrierMcpSettingsGateway(carrier).importServers(plan, picked) }.isFailure)
        assertEquals("skipped", gateway.importServers(plan, picked)["d"])
        assertTrue(runCatching { gateway.importServers(plan, picked) }.isFailure)
        val second = gateway.scanImports()
        current = false
        assertTrue(runCatching { gateway.importServers(second, picked) }.isFailure)
        assertEquals(listOf("connectors/scanImports", "connectors/importServers", "connectors/scanImports"), calls)
    }

    @Test fun importRescanRetainsOnlyTheSameCheckedSourcesAndNeverAddsFreshDefaults() {
        val raw = """[{"kind":"codex","path":"one","state":"read","servers":[
            {"id":"a","digest":"a1","name":"auto","disabled":false},
            {"id":"b","digest":"b1","name":"manual","disabled":true},
            {"id":"c","digest":"c1","name":"change","disabled":false}]}]"""
        fun scan(json: String) = McpImportPlan.fromJson(Json.parseToJsonElement(json))
        val old = scan(raw)
        val pick = setOf("b", "c") // removed the default and manually checked the disabled row
        val fresh = scan(raw.replace("c1", "c2"))
        assertEquals(setOf("a", "c"), fresh.defaults)
        assertEquals(setOf("b"), fresh.retainPicks(old, pick))
        assertEquals(emptySet<String>(), scan(raw.replace("one", "another")).retainPicks(old, pick))
        assertEquals(emptySet<String>(), scan(raw.replace("codex", "zcode")).retainPicks(old, pick))
        assertEquals(setOf("c"), scan(raw.replace("manual", "renamed")).retainPicks(old, pick))
        assertEquals(setOf("c"), scan(raw.replace("true}", """true,"blocked":{"kind":"name-taken"}}"""))
            .retainPicks(old, pick))
    }

    @Test fun importAcceptsAllRc1SourcesAndDistinguishesAlreadyAddedServers() {
        val kinds = listOf("codex", "claude-code", "kimi-code", "zcode", "antigravity")
        val raw = kinds.joinToString(",", "[", "]") {
            """{"kind":"$it","path":"config","state":"read","held":3,"servers":[]}"""
        }
        val plan = McpImportPlan.fromJson(Json.parseToJsonElement(raw))
        assertEquals(kinds, plan.sources.map { it.kind })
        assertTrue(plan.sources.all { it.held == 3 })
        assertTrue(plan.defaults.isEmpty())
    }

    @Test fun importRejectsAmbiguousSourceAndMismatchedOutcomes() {
        val item = """{"id":"a","digest":"d","name":"work","disabled":false}"""
        fun plan(rows: String) = McpImportPlan.fromJson(Json.parseToJsonElement(
            """[{"kind":"codex","path":"cfg","state":"read","servers":[$rows]}]"""
        ))
        assertTrue(runCatching { plan("$item,$item") }.exceptionOrNull() is DshProtocolException)
        val valid = plan(item)
        val wrong = Json.parseToJsonElement("""[{"id":"another","status":"imported"}]""")
        assertTrue(runCatching { valid.results(valid.defaults, wrong) }.exceptionOrNull() is DshProtocolException)
    }

    @Test(timeout = 10_000) fun aDroppedAccountWatchCannotInsertARetryIntoUnrelatedSettings(): Unit = runBlocking {
        val snapshot = Json.parseToJsonElement("""{"accounts":[
            {"key":"mcp:mail","packageName":"example-mail","copy":{},"display":{"phase":"connected"}}
        ]}""")
        val owner = SupervisorJob(coroutineContext.job)
        val watch = Watch(snapshot, expected = "connectorAccounts/watch")
        val accounts = ConnectorAccounts(PresetHost(watch) { true }, CoroutineScope(coroutineContext + owner), { false }) {
            error("watch must not open a browser")
        }
        try {
            accounts.load()
            withTimeout(2_000) { while (accounts.rows.isEmpty()) yield() }
            watch.disconnect()
            withTimeout(2_000) { while (!accounts.failed) yield() }
            assertTrue(accounts.rows.isEmpty())
            assertTrue(accounts.retryForPlugin("example-mail"))
            assertTrue(accounts.retryForPlugin(OfficialConnector.Linear.pkg))
            assertFalse(accounts.retryForPlugin("dsh-unified-router"))
            assertFalse(accounts.retryForMcp("stdio", oauth = false))
            assertTrue(accounts.retryForMcp("mail", oauth = false))
            assertTrue(accounts.retryForMcp("calendar", oauth = true))

            accounts.load()
            assertTrue(accounts.retrying)
            assertTrue(accounts.retryForPlugin("example-mail"))
            withTimeout(2_000) { while (accounts.retrying) yield() }
            assertFalse(accounts.failed)
            assertTrue(accounts.rows.isNotEmpty())
            watch.deny()
            withTimeout(2_000) { while (!accounts.failed) yield() }
            assertTrue(accounts.rows.isEmpty())
            assertFalse(accounts.retryForPlugin("example-mail"))
            assertFalse(accounts.retryForMcp("mail", oauth = false))
            accounts.dispose()
            assertFalse(accounts.retryForPlugin(OfficialConnector.Linear.pkg))
        } finally {
            owner.cancelAndJoin()
        }
    }

    @Test(timeout = 10_000) fun connectorActionsMustBelongToTheCurrentDisplayAndOnlyOpenTheirOwnBrowserOnce(): Unit = runBlocking {
        fun account(operation: String? = null) = Json.parseToJsonElement(
            """{"accounts":[{"key":"mcp:mail","copy":{"title":"Mail"},"display":{
                "phase":"disconnected","buttons":[{"label":"Sign in","confirm":{"title":"Continue?","body":"Sign in","label":"OK"},
                    "command":{"kind":"start","operation":"connect"}}]}
                ${operation?.let { ""","operation":{"id":"$it","authorizationUrl":"https://auth.example.test/login"}""" }.orEmpty()}
            }]}"""
        )
        val calls = mutableListOf<String>()
        val launched = mutableListOf<String>()
        val reply = CompletableDeferred<Unit>()
        val watch = Watch(account("other-device"), expected = "connectorAccounts/watch") { method, args ->
            calls += method
            when (method) {
                "connectorAccounts/start" -> {
                    assertEquals(Json.parseToJsonElement("""{"key":"mcp:mail","operation":"connect"}"""), args)
                    reply.await()
                    DshRpcResult.Ok(JsonPrimitive("mine"))
                }
                "connectorAccounts/cancel" -> {
                    assertEquals(Json.parseToJsonElement("""{"key":"mcp:mail","id":"mine"}"""), args)
                    DshRpcResult.Ok(null)
                }
                else -> error("Unexpected operation")
            }
        }
        val owner = SupervisorJob(coroutineContext.job)
        var current = true
        val accounts = ConnectorAccounts(PresetHost(watch) { current }, CoroutineScope(coroutineContext + owner), { false }) {
            launched.add(it)
        }
        try {
            accounts.load()
            watch.opened.await()
            yield()
            val other = accounts.rows.getValue("mcp:mail")
            accounts.press(other, null)
            assertTrue(launched.isEmpty())
            watch.emit(account())
            yield()
            val idle = accounts.rows.getValue("mcp:mail")
            accounts.press(idle, other.buttons.single(), true)
            accounts.press(idle, idle.buttons.single())
            yield()
            assertTrue(calls.isEmpty())
            accounts.press(idle, idle.buttons.single(), true)
            accounts.press(idle, idle.buttons.single(), true)
            yield()
            watch.emit(account("other-device"))
            yield()
            assertTrue(launched.isEmpty())
            watch.emit(account("mine"))
            yield()
            assertTrue(launched.isEmpty())
            reply.complete(Unit)
            yield()
            repeat(2) { watch.emit(account("mine")); yield() }
            val mine = accounts.rows.getValue("mcp:mail")
            assertTrue(accounts.mine(mine))
            assertEquals(listOf("https://auth.example.test/login"), launched)
            accounts.press(mine, null)
            yield()
            current = false
            accounts.press(mine, mine.buttons.single(), true)
            yield()
            assertEquals(listOf("connectorAccounts/start", "connectorAccounts/cancel"), calls)
        } finally {
            accounts.dispose()
            owner.cancel()
            owner.join()
        }
    }

    @Test fun officialTargetsUseThePublishedConnectorBundleVersionAndNeverAcceptArbitrarySpecs() {
        val strings = L10n.of(L10nLocale.En)
        val bundle = PluginBundle(CarrierMcpSettingsGateway.CONNECTORS, official = true, availability = "installation",
            optional = true, installed = false, version = "0.3.0-rc.4")
        val names = OfficialConnector.entries.map { it.install(listOf(bundle), strings)?.entry?.target?.spec }
        assertEquals(7, names.distinct().size)
        assertEquals("@deepseek-ai/dsh-feishu@0.3.0-rc.4", names.first())
        assertEquals("@deepseek-ai/dsh-linear@0.3.0-rc.4", names.last())
        assertEquals(null, OfficialConnector.Feishu.install(emptyList(), strings))
        assertEquals(null, OfficialConnector.Feishu.install(listOf(bundle.copy(version = "https://example.test")), strings))
        assertEquals(null, OfficialConnector.Feishu.install(listOf(bundle,
            PluginBundle(OfficialConnector.Feishu.pkg, installed = true, version = "0.3.0-rc.2")), strings))
    }

    @Test(timeout = 10_000) fun connectorActivationIsRequestedOnlyForAnEnabledUnchangedInstall(): Unit = runBlocking {
        var enabled = false
        var version = "0.3.0-rc.4"
        var writes = 0
        val carrier = Watch { method, args ->
            when (method) {
                "pluginManager/listBundles" -> DshRpcResult.Ok(Json.parseToJsonElement(
                    """[{"name":"@deepseek-ai/dsh-client-ui-connectors","version":"$version","availability":"installation"},
                       {"name":"@deepseek-ai/dsh-notion","version":"0.3.0-rc.4","installed":true,"enabled":$enabled}]"""
                ))
                "pluginManager/setBundleEnabled" -> {
                    assertEquals(Json.parseToJsonElement("""{"name":"@deepseek-ai/dsh-notion","enabled":true}"""), args)
                    enabled = true
                    writes++
                    DshRpcResult.Ok(Json.parseToJsonElement("""{"application":"applied"}"""))
                }
                else -> error("Unexpected host action")
            }
        }
        val catalog = OfficialConnectors(CarrierPluginSettingsGateway(carrier), this, true, false) { true }
        catalog.load()
        yield()
        val old = catalog.bundles.last()
        assertEquals(null, catalog.offer)
        version = "0.4.0"
        catalog.toggle(old, true)
        yield()
        assertEquals(0, writes)
        assertTrue(catalog.failed)
        catalog.load()
        yield()
        catalog.toggle(old, true)
        yield()
        assertEquals(0, writes)
        catalog.toggle(catalog.bundles.last(), true)
        yield()
        assertEquals(1, writes)
        assertEquals(OfficialConnector.Notion.pkg, catalog.offer)
    }

    @Test fun connectorHandoffRejectsUntrustedSchemesAndCredentialBearingUrls() {
        for (value in listOf("intent://app", "file:///private", "https://key@auth.example", "http://auth.example/login")) {
            assertEquals(null, connectorAuthorizationUrl(value))
        }
        val local = "http://127.0.0.1:8080/login"
        assertEquals(local, connectorAuthorizationUrl(local))
    }

    @Test fun advancedCustomUpdatesOnlyEditedLeavesAndChecksTheInheritedReconnectWindow() {
        val s = L10n.of(L10nLocale.En)
        val detail = PluginConfigEntryDetail.fromJson(Json.parseToJsonElement(
            """{"v":1,"entryId":"docs","revision":"r","schema":{},"writable":true,
                "value":{"toolLoading":"eager","startupTimeoutMs":30000,"oauth":{},"reconnect":{"initialDelayMs":800,"maxDelayMs":1000}},
                "base":{"reconnect":{"maxDelayMs":500}}}"""
        ))!!
        val initial = McpHostDraft.from(McpHostServer("docs", detail.value, false))
        assertTrue(initial.advancedOps(detail, s).isEmpty())
        val draft = initial.copy(onDemand = true).text("startupTimeoutMs", "").text("requestTimeoutMs", "5")
        val operations = draft.advancedOps(detail, s)
        assertEquals(Json.parseToJsonElement(
            """[{"op":"set","path":["toolLoading"],"value":"on-demand"},{"op":"unset","path":["startupTimeoutMs"]},
                {"op":"set","path":["oauth","requestTimeoutMs"],"value":5000}]"""
        ), JsonArray(operations.map { it.toJson() }))
        assertTrue(runCatching { draft.text("maxDelayMs", "").advancedOps(detail, s) }.exceptionOrNull() is McpHostProblem)
        assertTrue(runCatching { draft.advancedOps(detail.copy(writable = false), s) }.exceptionOrNull() is McpHostProblem)
        assertTrue(runCatching { draft.text("toolCallTimeoutMs", "0.0001").advancedOps(detail, s) }.isFailure)
    }

    @Test fun advancedRecoveryKeepsOnlyEditedControlsAndRejectsAReplacementEndpoint() {
        fun detail(url: String, timeout: Int) = PluginConfigEntryDetail("docs", "r$timeout", buildJsonObject {},
            value = buildJsonObject {
                put("transport", "streamable-http")
                put("url", url)
                put("startupTimeoutMs", timeout)
            })
        val old = detail("https://one.example.test", 1000)
        val original = McpHostDraft.from(McpHostServer(old.entryId, old.value, false))
        val mine = original.copy(onDemand = true).text("closeTimeoutMs", "9")
        val fresh = detail("https://one.example.test", 3000)
        val restored = checkNotNull(restoreAdvancedEdits(old, mine, fresh))
        assertEquals("3", restored["startupTimeoutMs"])
        assertEquals("9", restored["closeTimeoutMs"])
        assertTrue(restored.onDemand)
        assertEquals(null, restoreAdvancedEdits(old, mine, detail("https://two.example.test", 1000)))
        assertEquals(null, restoreAdvancedEdits(old, mine, old.copy(entryId = "other")))
    }

    @Test(timeout = 10_000) fun advancedUpdatesRebaseOnlyAnUnchangedBasicForm(): Unit = runBlocking {
        fun row(url: String, seconds: Int) = CustomMcpServer("i", "docs", false, "on", Json.parseToJsonElement(
            """{"transport":"streamable-http","url":"https://$url","startupTimeoutMs":${seconds * 1000}}"""
        ).jsonObject)
        val original = row("a.example", 1)
        var rows = CustomMcpServerList(true, "1", listOf(original))
        var retire = false
        var current = true
        val controller = McpSettingsController(FakeGateway(onList = {
            if (retire) current = false
            rows
        }), this)
        controller.load()
        yield()
        controller.startEdit(original)
        val advanced = row("a.example", 2)
        rows = CustomMcpServerList(true, "2", listOf(advanced))
        retire = true
        controller.refreshAdvanced(original) { current }
        assertFalse(current)
        assertEquals("1", controller.state.value.revision)
        assertTrue(controller.state.value.servers.single() === original)
        retire = false
        controller.refreshAdvanced(original)
        assertEquals("2", controller.state.value.revision)
        rows = CustomMcpServerList(true, "3", listOf(row("another.example", 3)))
        controller.refreshAdvanced(advanced)
        assertEquals("2", controller.state.value.revision)
        assertEquals("https://a.example", controller.state.value.draft.url)
        controller.cancel()
    }

    @Test fun hostEntriesKeepUneditedArgumentsAndOptionsAndValidateTimeouts() {
        val strings = L10n.of(L10nLocale.En)
        val raw = Json.parseToJsonElement(
            """{"transport":"stdio","command":"tool","args":["--sep"," ",""],"env":{"PAD":"  padded  "},"expandTemplates":true}"""
        ).jsonObject
        val row = McpHostServer("tool", raw, true)
        val draft = McpHostDraft.from(row).copy(onDemand = true).text("toolCallTimeoutMs", "45")
            .text("initialDelayMs", "0.5").text("maxAttempts", "3")
        val saved = draft.build(row, listOf("tool"), strings)
        assertFalse(draft.toString().contains("padded"))
        assertEquals(raw["args"], saved["args"])
        assertEquals(raw["env"], saved["env"])
        assertEquals(raw["expandTemplates"], saved["expandTemplates"])
        assertEquals(JsonPrimitive("on-demand"), saved["toolLoading"])
        assertEquals(JsonPrimitive(45000), saved["toolCallTimeoutMs"])
        assertEquals(Json.parseToJsonElement("""{"enabled":true,"initialDelayMs":500,"maxAttempts":3}"""), saved["reconnect"])
        for ((key, value) in listOf("maxDelayMs" to "0.2", "closeTimeoutMs" to "2147484", "maxAttempts" to "-1")) {
            assertTrue(runCatching { draft.text(key, value).build(row, emptyList(), strings) }.exceptionOrNull() is McpHostProblem)
        }
        val new = McpHostDraft(name = "my_tools", oauth = true).text("url", "https://example.test/mcp")
        assertTrue(runCatching { new.build(null, listOf("MY-TOOLS"), strings) }.isFailure)
        assertTrue(runCatching { new.text("headers", "Authorization: abc").build(null, emptyList(), strings) }.isFailure)
        assertEquals(JsonPrimitive("mcp-client/my_tools"),
            new.build(null, emptyList(), strings).getValue("oauth").jsonObject["credentialKey"])
    }

    @Test(timeout = 10_000) fun hostMutationsReadBackAndRejectReplacedEntriesOrLogins(): Unit = runBlocking {
        var current = true
        var revision = 1
        var command = "tool"
        var enabled = true
        var writes = 0
        val carrier = Watch { method, args ->
            when (method) {
                "settings/describe" -> DshRpcResult.Ok(Json.parseToJsonElement(
                    """{"namespaces":[{"ns":"mcp-manager","revision":$revision,
                         "value":{"servers":{"tool":{"transport":"stdio","command":"$command","enabled":$enabled}}},
                         "user":{"servers":{"tool":{}}},"base":{"servers":{"tool":{}}}}]}"""
                ))
                "settings/mutate" -> {
                    assertEquals(Json.parseToJsonElement(
                        """{"ns":"mcp-manager","expectedRevision":1,"ops":[{"op":"set","path":["servers","tool","enabled"],"value":false}]}"""
                    ), args)
                    writes++
                    enabled = false
                    revision++
                    DshRpcResult.Ok(null)
                }
                else -> error("Unexpected host action")
            }
        }
        val api = McpHostSettings(PresetHost(carrier) { current })
        val before = checkNotNull(api.read())
        assertFalse(before.rows.single().own)
        assertTrue(runCatching { api.write(before, "tool", null) }.isFailure)
        val after = api.write(before, "tool", JsonPrimitive(false))
        assertFalse(after.rows.single().enabled)
        assertEquals(2L, after.revision)
        val stale = after.rows.single().entry
        command = "another"
        revision++
        assertEquals(PresetIssue.Conflict, runCatching { api.write(after, "tool", stale) }.exceptionOrNull()?.presetIssue())
        current = false
        assertEquals(PresetIssue.Changed, runCatching { api.write(after, "tool", stale) }.exceptionOrNull()?.presetIssue())
        assertEquals(1, writes)
    }

    @Test(timeout = 10_000) fun anEditorCannotOverwriteChangesEvenWhenTheListRefreshed(): Unit = runBlocking {
        val old = CustomMcpServer("i", "work", false, "on",
            Json.parseToJsonElement("""{"transport":"stdio","command":"one"}""").jsonObject)
        var rows = CustomMcpServerList(true, "r1", listOf(old))
        val gateway = FakeGateway(onList = { rows })
        val controller = McpSettingsController(gateway, this)
        controller.load()
        yield()
        controller.startEdit(old)
        assertTrue(controller.state.value.acceptsRuntime("work"))
        assertFalse(controller.state.value.acceptsRuntime("other"))
        controller.updateDraft { it.copy(command = "edited") }
        assertFalse(controller.state.value.acceptsRuntime("work"))
        rows = CustomMcpServerList(true, "r2", listOf(old.copy(raw =
            Json.parseToJsonElement("""{"transport":"stdio","command":"new"}""").jsonObject)))
        controller.saveDraft()
        yield()
        assertTrue(controller.state.value.conflict)
        assertTrue(gateway.saves.isEmpty())
        assertEquals("edited", controller.state.value.draft.command)
        controller.navigateBack()
        yield()
        assertEquals("", controller.state.value.draft.command)
        controller.removeServer(old)
        yield()
        assertTrue(gateway.removes.isEmpty())
        controller.cancel()
    }

    private class FakeGateway(
        var caps: McpHostCapabilities = McpHostCapabilities(
            canListCustom = true,
            canSave = true,
            canRemove = true,
            canToggle = true,
            canRestartManaged = true,
        ),
        var onList: suspend () -> CustomMcpServerList? = { CustomMcpServerList(available = true, revision = "rev-1") },
        var onSave: suspend (McpServerDraft, String, String?) -> Unit = { _, _, _ -> },
        var onRemove: suspend (String, String) -> Unit = { _, _ -> },
        var onToggle: suspend (String, Boolean, String) -> Unit = { _, _, _ -> },
    ) : McpSettingsGateway {
        val saves = mutableListOf<Triple<McpServerDraft, String, String?>>()
        val removes = mutableListOf<Pair<String, String>>()
        val toggles = mutableListOf<Triple<String, Boolean, String>>()

        override fun capabilities(): McpHostCapabilities = caps
        override suspend fun listCustomServers() = onList()
        override suspend fun saveServer(draft: McpServerDraft, revision: String, id: String?) {
            saves.add(Triple(draft, revision, id))
            onSave(draft, revision, id)
        }
        override suspend fun removeServer(id: String, revision: String) {
            removes.add(id to revision)
            onRemove(id, revision)
        }
        override suspend fun setServerEnabled(id: String, enabled: Boolean, revision: String) {
            toggles.add(Triple(id, enabled, revision))
            onToggle(id, enabled, revision)
        }
    }

    @Test
    fun draftFromEntryPreservesCredentialRefsAndRedactsToString() {
        val raw = Json.parseToJsonElement(
            """
            {
              "transport": "streamable-http",
              "url": "https://example.com/mcp",
              "headers": {
                "Authorization": "Bearer ${'$'}{credential:MCP_TOKEN}",
                "X-Api-Key": "${'$'}{credential:MCP_KEY}",
                "X-Plain": "hello"
              },
              "env": {
                "API_SECRET": "${'$'}{credential:ENV_SECRET}"
              }
            }
            """.trimIndent(),
        ).jsonObject
        val draft = McpServerDraft.fromEntry("my-server", raw)
        assertEquals(McpAuthentication.Token, draft.auth)
        assertEquals("MCP_TOKEN", draft.tokenRef)
        assertEquals(2, draft.headers.size)
        assertTrue(draft.headers.first { it.key == "X-Api-Key" }.secret)
        assertEquals("MCP_KEY", draft.headers.first { it.key == "X-Api-Key" }.ref)
        assertEquals("hello", draft.headers.first { it.key == "X-Plain" }.value)
        assertTrue(draft.env.single().secret)
        assertEquals("ENV_SECRET", draft.env.single().ref)

        val sensitive = draft.copy(token = "SUPER-SECRET-TOKEN", headers = listOf(McpDraftRow("X-Api-Key", "SUPER-SECRET-KEY", secret = true)))
        assertFalse(sensitive.toString().contains("SUPER-SECRET-TOKEN"))
        assertFalse(sensitive.toString().contains("SUPER-SECRET-KEY"))
        assertFalse(sensitive.headers.single().toString().contains("SUPER-SECRET-KEY"))
        assertNotNull(sensitive.toJson())
    }

    @Test
    fun validationCatchesNamingUrlAuthHeaderReservedKeysAndSecrets() {
        val bad = McpServerDraft(
            name = "My_OAuth",
            transport = McpTransport.StreamableHttp,
            url = "ftp://bad",
            auth = McpAuthentication.OAuth,
            headers = listOf(
                McpDraftRow("Authorization", "Bearer raw"),
                McpDraftRow("__jsExpr", "1"),
                McpDraftRow("X-A", "1"),
                McpDraftRow("x_a", "2"),
                McpDraftRow("X-Sec", "", secret = true),
            ),
        )
        val problems = validateMcpDraft(bad, existingNames = setOf("other"))
        assertTrue(McpDraftProblem.NameOAuthInvalid in problems)
        assertTrue(McpDraftProblem.UrlInvalid in problems)
        assertTrue(McpDraftProblem.AuthorizationHeaderConflict in problems)
        assertTrue(McpDraftProblem.RowKeyReserved in problems)
        assertTrue(McpDraftProblem.RowKeyDuplicate in problems)
        assertTrue(McpDraftProblem.RowSecretMissing in problems)

        val dupName = McpServerDraft(name = "my_srv", transport = McpTransport.Stdio, command = "npx")
        assertTrue(McpDraftProblem.NameTaken in validateMcpDraft(dupName, existingNames = setOf("MY-SRV")))
        assertFalse(McpDraftProblem.NameTaken in validateMcpDraft(dupName, existingNames = setOf("MY-SRV"), editingName = "my_srv"))
    }

    @Test(timeout = 30_000)
    fun controllerTracksRevisionsProtectsInheritedAndNeverAutoRetriesConflicts(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        val inherited = CustomMcpServer(id = "inh", name = "builtin", inherited = true, state = "on")
        val custom = CustomMcpServer(id = "c1", name = "custom", inherited = false, state = "off")
        var currentList = CustomMcpServerList(available = true, revision = "rev-1", servers = listOf(inherited, custom))
        var failConflict = false
        val gateway = FakeGateway(
            onList = { currentList },
            onToggle = { _, _, _ ->
                currentList = currentList.copy(revision = "rev-2", servers = listOf(inherited, custom.copy(state = "on")))
            },
            onSave = { _, _, _ ->
                if (failConflict) throw DshRemoteException("connectors/conflict", "Changed elsewhere")
                currentList = currentList.copy(revision = "rev-3", servers = currentList.servers +
                    CustomMcpServer("c2", "srv2", false, "on"))
            },
            onRemove = { _, _ ->
                currentList = currentList.copy(revision = "rev-4", servers = listOf(inherited))
            },
        )
        val controller = McpSettingsController(gateway, scope)
        try {
            controller.load()
            yield()
            assertEquals("rev-1", controller.state.value.revision)

            // Inherited rows MUST never be removed.
            controller.removeServer(inherited)
            yield()
            assertTrue(gateway.removes.isEmpty())

            // Toggle advances revision via fresh readback.
            controller.toggleServer(custom, true)
            yield()
            assertEquals(listOf(Triple("c1", true, "rev-1")), gateway.toggles)
            assertEquals("rev-2", controller.state.value.revision)

            // Save conflict surfaces conflict flag with zero auto-retry.
            failConflict = true
            controller.startAdd()
            controller.updateDraft { McpServerDraft(name = "srv2", transport = McpTransport.Stdio, command = "echo") }
            controller.saveDraft()
            yield()
            assertEquals(1, gateway.saves.size)
            assertTrue(controller.state.value.conflict)

            // Retry after clearing conflict succeeds and reloads rev-3.
            failConflict = false
            controller.saveDraft()
            yield()
            assertEquals(2, gateway.saves.size)
            assertEquals("rev-3", controller.state.value.revision)
            assertEquals(McpPageMode.List, controller.state.value.page)
            assertTrue(controller.state.value.savedNotice)

            // Delete non-inherited server sends latest revision.
            controller.removeServer(controller.state.value.servers.single { it.id == "c1" })
            yield()
            assertEquals(listOf("c1" to "rev-3"), gateway.removes)
            assertEquals("rev-4", controller.state.value.revision)
        } finally {
            controller.cancel()
            supervisor.cancel()
        }
    }

    @Test(timeout = 30_000)
    fun cancelDropsLateLoadAndUnavailableHostHandledCleanly(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        val gate = CompletableDeferred<CustomMcpServerList?>()
        val gateway = FakeGateway(onList = { gate.await() })
        val controller = McpSettingsController(gateway, scope)
        try {
            controller.load()
            yield()
            controller.cancel()
            gate.complete(CustomMcpServerList(available = true, revision = "late", servers = listOf(CustomMcpServer("x", "x", false, "on"))))
            yield()
            assertTrue(controller.state.value.servers.isEmpty())
        } finally {
            supervisor.cancel()
        }

        val unavail = McpSettingsController(
            FakeGateway(caps = McpHostCapabilities()),
            this,
        )
        unavail.load()
        yield()
        assertFalse(unavail.state.value.available)
        unavail.cancel()
    }
}
