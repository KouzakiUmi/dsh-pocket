package io.github.kouzakiumi.dsh_pocket.terminal

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrierLostException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrierRefusedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxFrameHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLossHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostReadDelay
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** An in-memory Host. No process, shell or socket is touched. */
private class FakeCarrier(override val supportsUplink: Boolean = true) : DshCarrier {
    override val kind = "fake"
    var denied = emptySet<String>()
    override fun allowsEndpoint(endpoint: String): Boolean = endpoint !in denied
    val calls = mutableListOf<Pair<String, JsonObject>>()
    var listed = """[{"id":"t1","title":"bash","cols":80,"rows":24}]"""
    var suspendWrite: CompletableDeferred<Unit>? = null
    var availableShells = """[{"name":"bash","path":"/bin/bash"}]"""
    var delayedShells: CompletableDeferred<String>? = null
    var shellFailure = false
    var renameFailure = false
    var createError: DshRemoteException? = null
    var hostCapability: DshRpcResult = DshRpcResult.Ok(buildJsonObject { put("hostTerminal", true) })
    val links = mutableListOf<Link>()

    class Link : DshMuxLink {
        lateinit var onFrame: DshMuxFrameHandler
        lateinit var onLost: DshMuxLossHandler
        val opened = mutableListOf<Pair<String, String>>()
        val payloads = mutableListOf<JsonObject>()
        val sent = mutableListOf<JsonObject>()
        val cancelled = mutableListOf<String>()

        override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) {
            this.onFrame = onFrame
            this.onLost = onLost
        }

        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            opened.add(streamId to endpoint)
            payloads.add(payload)
        }

        override fun sendItem(streamId: String, value: JsonElement?) {
            sent.add(value as JsonObject)
        }

        override fun endUplink(streamId: String) = Unit
        override fun cancel(streamId: String) {
            cancelled.add(streamId)
        }

        override suspend fun close(code: Int, reason: String) = Unit

        /** Delivers [value] to the newest stream of [endpoint]. */
        fun item(endpoint: String, value: String) = onFrame(
            buildJsonObject {
                put("type", "item")
                put("streamId", opened.last { it.second == endpoint }.first)
                put("value", Json.parseToJsonElement(value))
            },
        )
    }

    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        calls.add(endpoint to args)
        if (endpoint == "hostTerminal/capabilities") return hostCapability
        if (endpoint.endsWith("/write")) suspendWrite?.await()
        if (endpoint.endsWith("/create")) createError?.let { return DshRpcResult.Error(it) }
        if (endpoint.endsWith("/rename") && renameFailure) return DshRpcResult.Error(DshRemoteException("rejected", "private"))
        val reply = when {
            endpoint == "terminal/shells" -> {
                check(!shellFailure)
                delayedShells?.await() ?: availableShells
            }
            endpoint.endsWith("/list") -> listed
            endpoint.endsWith("/create") -> """{"id":"new","title":"sh","cols":80,"rows":24}"""
            else -> "{}"
        }
        return DshRpcResult.Ok(Json.parseToJsonElement(reply))
    }

    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = Link().also { links.add(it) }
}

class TerminalControllerTest {
    private class Choices(var saved: String? = "/bin/bash", var pixels: Double? = 15.5) : TerminalPreferences {
        var shellReads = 0
        override suspend fun shell() = saved.also { shellReads++ }
        override suspend fun fontSize() = pixels
        override suspend fun rememberShell(path: String) { saved = path }
        override suspend fun rememberSize(size: Double) { pixels = size }
    }

    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private lateinit var carrier: FakeCarrier
    private lateinit var controller: TerminalController

    @After fun tearDown() {
        if (::controller.isInitialized) controller.shutdown()
    }

    private fun start(uplink: Boolean = true, setup: FakeCarrier.() -> Unit = {}) {
        carrier = FakeCarrier(uplink).apply(setup)
        controller = TerminalController(TerminalApi(carrier), "session", scope, Dispatchers.Unconfined) { "new" }
        controller.load()
    }

    private val link get() = carrier.links.last()
    private val tab get() = controller.state.value.current!!
    private fun calls(endpoint: String) = carrier.calls.filter { it.first == endpoint }

    private fun snapshot(screen: String = "$ ", controllerId: String? = null) =
        """{"type":"snapshot","sequence":0,"screen":"$screen","writable":true,
            "info":{"id":"t1","title":"bash","cols":80,"rows":24${controllerId?.let { ""","controllerId":"$it"""" }.orEmpty()}}}"""

    private fun attach() {
        link.item("terminal/retain", """{"type":"retained"}""")
        link.item("terminal/attach", snapshot())
    }

    @Test fun listedTerminalsAreHeldAndTheFirstAttaches() {
        start()
        assertEquals(TerminalPhase.CONNECTING, tab.phase)
        assertEquals(listOf("terminal/retain"), link.opened.map { it.second })
        assertEquals(setOf("args"), link.payloads.single().keys)
        assertEquals(
            buildJsonObject { put("sessionId", "session"); put("id", "t1") },
            link.payloads.single()["args"],
        )
        attach()
        assertEquals(
            buildJsonObject { put("agentId", "session"); put("id", "t1") },
            link.payloads.last()["args"],
        )
        assertEquals(TerminalPhase.LIVE, tab.phase)
        assertEquals("$", controller.state.value.lines.first().text.trim())
        assertTrue(controller.input("ls\r"))
        assertEquals("ls\r", link.sent.last().text("data"))
        assertTrue(calls("terminal/create").isEmpty())
    }

    @Test fun anEmptyListStartsOneTerminal() {
        start { listed = "[]" }
        assertEquals("new", tab.id)
        assertEquals(1, calls("terminal/create").size)
    }

    @Test fun shellMenuAndAutomaticCreationShareOnlyTheCurrentHostsList() {
        val saved = Choices()
        carrier = FakeCarrier().apply { listed = "[]" }
        controller = TerminalController(TerminalApi(carrier), "session", scope, Dispatchers.Unconfined,
            preferences = saved) { "new" }
        controller.load()
        assertEquals(15.5, controller.state.value.fontSize, 0.0)
        assertEquals("/bin/bash", (calls("terminal/create").single().second["request"] as JsonObject).text("shellPath"))
        controller.loadShells()
        controller.loadShells()
        assertEquals(1, calls("terminal/shells").size)
        controller.create("/unknown")
        assertEquals(1, calls("terminal/create").size)
        controller.resizeFont(21.29)
        controller.shutdown()
        assertEquals(21.5, requireNotNull(saved.pixels), 0.0)
        assertEquals(24.0, terminalPinchSize(40.0), 0.0)
        assertEquals(8.0, terminalPinchSize(2.0), 0.0)
        assertEquals(13.0, terminalFontSize(Double.NaN), 0.0)
    }

    @Test fun aLateShellLookupCannotStartThePreviousTabOrReplaceTheNewList() {
        val deferred = CompletableDeferred<String>()
        carrier = FakeCarrier().apply { listed = "[]"; delayedShells = deferred }
        controller = TerminalController(TerminalApi(carrier), "session", scope, Dispatchers.Unconfined,
            preferences = Choices()) { "new" }
        controller.load()
        assertTrue(calls("terminal/create").isEmpty())
        carrier.delayedShells = null
        carrier.availableShells = """[{"name":"fish","path":"/usr/bin/fish"}]"""
        controller.load()
        deferred.complete("""[{"name":"bash","path":"/bin/bash"}]""")
        controller.loadShells()
        assertEquals("/usr/bin/fish", controller.state.value.shells.single().path)
        assertEquals(2, calls("terminal/shells").size)
        assertFalse("shellPath" in (calls("terminal/create").single().second["request"] as JsonObject))
    }

    @Test fun shellFailureCanBeRetriedAndAnExplicitPickIsRemembered() {
        val saved = Choices(null)
        carrier = FakeCarrier().apply { shellFailure = true }
        controller = TerminalController(TerminalApi(carrier), "session", scope, Dispatchers.Unconfined,
            preferences = saved) { "new" }
        controller.load()
        controller.loadShells()
        assertTrue(controller.state.value.shellsFailed)
        carrier.shellFailure = false
        controller.loadShells()
        assertFalse(controller.state.value.shellsFailed)
        controller.create("/bin/bash")
        assertEquals("/bin/bash", saved.saved)
        assertEquals("/bin/bash", (calls("terminal/create").single().second["request"] as JsonObject).text("shellPath"))
    }

    @Test fun hostTerminalsNeverReadOrForwardTheSavedShell() {
        val saved = Choices()
        carrier = FakeCarrier().apply { listed = "[]" }
        controller = TerminalController(TerminalApi(carrier), HOST_TERMINAL_OWNER, scope, Dispatchers.Unconfined,
            preferences = saved) { "new" }
        controller.load()
        controller.loadShells()
        controller.create("/bin/bash")
        assertEquals(0, saved.shellReads)
        assertTrue(calls("terminal/shells").isEmpty())
        assertFalse("shellPath" in (calls("hostTerminal/create").single().second["request"] as JsonObject))
    }

    private fun openAgent(origin: AgentTerminal) {
        controller = TerminalController(TerminalApi(carrier, origin.current), origin.owner, scope,
            Dispatchers.Unconfined, origin) { "new" }
        controller.load()
    }

    @Test fun verifiedChildOnlyUsesThatSessionsTerminalEndpoints() {
        carrier = FakeCarrier()
        assertTrue(runCatching { sessionTerminal(carrier, HOST_TERMINAL_OWNER) { true } }.isFailure)
        assertTrue(runCatching { sessionTerminal(carrier, "child") { false } }.isFailure)
        assertTrue(carrier.calls.isEmpty())
        openAgent(sessionTerminal(carrier, "child") { true })
        assertEquals("child", calls("terminal/environment").single().second.text("agentId"))
        assertEquals("child", calls("terminal/list").single().second.text("sessionId"))
        assertTrue(carrier.calls.none { it.first.startsWith("hostTerminal/") })
    }

    @Test fun agentLoginOnlyPrefillsThePermittedTerminalOnceWithoutSubmitting() = runBlocking {
        carrier = FakeCarrier()
        carrier.denied = setOf("hostTerminal/capabilities")
        assertFalse(carrier.canRequestAgentTerminal())
        carrier.denied = setOf("hostTerminal/write", "terminal/attach")
        assertFalse(carrier.canRequestAgentTerminal())
        carrier.denied = emptySet()
        assertTrue(carrier.canRequestAgentTerminal())
        assertTrue(carrier.calls.isEmpty())
        val target = agentTerminal(carrier, "", "claude login", { true }) { error("unneeded") }
        assertEquals("claude login", target.takeInput())
        assertEquals(null, target.takeInput())
        assertEquals(listOf("hostTerminal/capabilities"), carrier.calls.map { it.first })
    }

    @Test fun agentUsesAnExistingRunningHostTabInItsFolderOnly() = runBlocking {
        carrier = FakeCarrier().apply {
            listed = """[{"id":"old","cwd":"/work","state":"exited"},{"id":"else","cwd":"/else"},{"id":"t1","cwd":"/work"}]"""
        }
        openAgent(agentTerminal(carrier, "/work", current = { true }) { error("not a DSH session") })
        assertEquals("t1", tab.id)
        assertTrue(calls("hostTerminal/create").isEmpty())
        assertTrue(carrier.calls.all { it.first.startsWith("hostTerminal/") })
        assertTrue(link.payloads.all { it.keys == setOf("args") })
        assertTrue(link.payloads.none { payload ->
            val args = payload["args"] as? JsonObject ?: return@none true
            "agentId" in args || "sessionId" in args
        })
    }

    @Test fun agentHostCwdIsAFieldNotShellInputAndLossOfLoginPreventsWrites() = runBlocking {
        carrier = FakeCarrier()
        var live = true
        openAgent(agentTerminal(carrier, "/one's project", current = { live }) { error("no loan") })
        val args = calls("hostTerminal/create").single().second
        assertEquals(setOf("request"), args.keys)
        assertEquals("/one's project", (args["request"] as JsonObject).text("cwd"))
        link.item("hostTerminal/retain", """{"type":"retained"}""")
        assertEquals(setOf("id"), (link.payloads.first()["args"] as JsonObject).keys)
        val followArgs = link.payloads.last()["args"] as JsonObject
        assertEquals(setOf("id", "attachmentId"), followArgs.keys)
        val id = followArgs.text("attachmentId")!!
        link.item("hostTerminal/follow", snapshot(controllerId = id).replace("t1", "new"))
        assertTrue(tab.writable)
        live = false
        assertFalse(controller.input("text"))
        assertTrue(calls("hostTerminal/write").isEmpty())
    }

    @Test fun legacyDraftReusesTheRunningTabInItsVerifiedWorkspaceWithoutWritingCd() = runBlocking {
        carrier = FakeCarrier().apply {
            hostCapability = DshRpcResult.Ok(buildJsonObject { put("hostTerminal", false) })
            listed = """[{"id":"other","cwd":"/alpha"},{"id":"old","cwd":"/beta","state":"exited"},
                {"id":"t1","cwd":"/beta"}]"""
        }
        openAgent(agentTerminal(carrier, "/beta", current = { true }, legacyOwnsFolder = true) { "draft" })
        assertEquals("draft", calls("terminal/list").single().second.text("sessionId"))
        assertEquals("t1", tab.id)
        assertTrue(calls("terminal/create").isEmpty())
        assertTrue(calls("terminal/write").isEmpty())
        assertTrue(link.sent.isEmpty())
    }

    @Test fun legacyHostUsesOneFreshTabAndNeverReplaysItsQuotedFolder() = runBlocking {
        carrier = FakeCarrier().apply {
            hostCapability = DshRpcResult.Error(DshRemoteException("gateway/method-not-found", "old"))
        }
        openAgent(agentTerminal(carrier, "/one's", current = { true }) { "selected" })
        assertEquals("new", tab.id)
        assertEquals("selected", calls("terminal/create").single().second.text("agentId"))
        link.item("terminal/retain", """{"type":"retained"}""")
        link.item("terminal/attach", snapshot().replace("t1", "new"))
        assertEquals("cd '/one'\\''s'\n", link.sent.single().text("data"))
        controller.reconnect()
        link.item("terminal/attach", snapshot().replace("t1", "new"))
        assertEquals(1, link.sent.size)
    }

    @Test fun deniedInvalidAndRetiredAgentOpensCannotFallThroughToSessionCreation() = runBlocking {
        carrier = FakeCarrier()
        var borrowed = false
        suspend fun attempt(path: String, current: () -> Boolean): Boolean = runCatching {
            agentTerminal(carrier, path, current = current) { borrowed = true; "wrong" }
        }.isSuccess
        carrier.hostCapability = DshRpcResult.Error(DshRemoteException("TERMINAL_DISABLED", "disabled"))
        assertFalse(attempt("/work") { true })
        carrier.hostCapability = DshRpcResult.Ok(Json.parseToJsonElement("""{"hostTerminal":"false"}"""))
        assertFalse(attempt("/work") { true })
        carrier.hostCapability = DshRpcResult.Ok(Json.parseToJsonElement("""{"hostTerminal":false}"""))
        assertFalse(attempt("bad\npath") { true })
        var checks = 0
        assertFalse(attempt("/work") { ++checks == 1 })
        assertFalse(borrowed)
    }

    @Test fun aLimitLeavesAFailedTabThatRetriesTheSameId() {
        start {
            listed = "[]"
            createError = DshRemoteException("terminal/limit-reached", "full")
        }
        assertEquals(TerminalPhase.FAILED to TerminalFailure.LIMIT, tab.phase to tab.failure)
        carrier.createError = null
        controller.reconnect()
        val ids = calls("terminal/create").map { (it.second["request"] as JsonObject).text("id") }
        assertEquals(listOf("new", "new"), ids)
    }

    @Test fun aLostLinkNeverReplaysInput() {
        start()
        attach()
        controller.input("make deploy\r")
        val old = link
        old.onLost(DshCarrierLostException("gone"), null)
        assertEquals(TerminalPhase.DISCONNECTED, tab.phase)
        assertFalse(controller.input("lost\r"))
        controller.reconnect()
        attach()
        assertEquals(TerminalPhase.LIVE, tab.phase)
        assertTrue(link !== old && link.sent.isEmpty())
    }

    @Test fun renameKeepsTheSelectedTabAndOnlyUpdatesAfterHostAcknowledgement() = runBlocking {
        start { listed = """[{"id":"t1","title":"bash"},{"id":"t2","title":"work"}]""" }
        assertFalse(controller.rename("t2", "  "))
        assertFalse(controller.rename("gone", "x"))
        assertTrue(controller.rename("t2", "  build  "))
        assertEquals("t1", tab.id)
        assertEquals("build", controller.state.value.tabs.last().title)
        assertEquals(buildJsonObject { put("agentId", "session"); put("id", "t2"); put("title", "build") },
            calls("terminal/rename").single().second)
        carrier.renameFailure = true
        assertFalse(controller.rename("t2", "next"))
        assertEquals("build", controller.state.value.tabs.last().title)
        assertEquals("a".repeat(119), terminalTitle("a".repeat(119) + "🧭"))
        controller.shutdown()
        assertFalse(controller.rename("t2", "stale"))
        assertEquals(2, calls("terminal/rename").size)
    }

    @Test fun hostRenameCannotBorrowASessionIdentityOrFollowAReplacedLogin() = runBlocking {
        carrier = FakeCarrier().apply { listed = """[{"id":"t1","cwd":"/work"}]""" }
        var current = true
        openAgent(agentTerminal(carrier, "/work", current = { current }) { error("not a DSH session") })
        assertTrue(controller.rename("t1", "one"))
        current = false
        assertFalse(controller.rename("t1", "two"))
        assertEquals(buildJsonObject { put("id", "t1"); put("title", "one") },
            calls("hostTerminal/rename").single().second)
        assertTrue(calls("terminal/rename").isEmpty())
    }

    @Test fun returningToForegroundReattachesADroppedTerminalWithoutReplayingInput() {
        start()
        attach()
        controller.input("work\r")
        val old = link
        old.onLost(DshCarrierLostException("gone"), null)
        controller.resume()
        attach()
        controller.resume()
        assertEquals(TerminalPhase.LIVE, tab.phase)
        assertEquals(1, link.opened.count { it.second == "terminal/attach" })
        assertTrue(link !== old && link.sent.isEmpty())
        assertTrue(calls("terminal/create").isEmpty())
    }

    @Test fun closingEndsTheTerminalOnTheHost() {
        start()
        attach()
        controller.closeTerminal("t1")
        assertEquals("t1", calls("terminal/close").single().second.text("id"))
        assertTrue(controller.state.value.tabs.isEmpty())
        assertEquals(2, link.cancelled.size)
    }

    @Test fun anAgentTerminalIsNotTouchedUntilThePersonTypes() {
        start { listed = """[{"id":"t1","origin":"agent","control":"agent"}]""" }
        link.item("terminal/retain", """{"type":"retained"}""")
        link.item(
            "terminal/attach",
            """{"type":"snapshot","sequence":0,"screen":"","writable":true,
                "info":{"id":"t1","origin":"agent","control":"agent","cols":100,"rows":30}}""",
        )
        controller.resize(40, 20)
        link.item("terminal/attach", """{"type":"output","sequence":1,"data":"\u001b[6n"}""")
        assertTrue(link.sent.isEmpty())
    }

    @Test fun withoutAnUplinkInputGoesAsSingleCalls() {
        start(uplink = false)
        link.item("terminal/retain", """{"type":"retained"}""")
        assertEquals(setOf("sessionId", "id"), (link.payloads.first()["args"] as JsonObject).keys)
        val followArgs = link.payloads.last()["args"] as JsonObject
        assertEquals(setOf("agentId", "id", "attachmentId"), followArgs.keys)
        val id = followArgs.text("attachmentId")!!
        link.item("terminal/follow", snapshot(controllerId = id))
        assertEquals(TerminalPhase.LIVE, tab.phase)
        controller.input("pwd\r")
        assertEquals("pwd\r", calls("terminal/write").single().second.text("data"))
        assertTrue(tab.writable)
    }

    @Test fun followDropsWritesQueuedBehindAnUnfinishedCallWhenControlChanges() {
        val gate = CompletableDeferred<Unit>()
        start(uplink = false) { suspendWrite = gate }
        link.item("terminal/retain", """{"type":"retained"}""")
        val id = (link.payloads.last()["args"] as JsonObject).text("attachmentId")!!
        link.item("terminal/follow", snapshot(controllerId = id))
        controller.input("first")
        controller.input("stale")
        for (owner in listOf("other", id)) {
            link.item("terminal/follow", """{"type":"state","info":{"id":"t1","controllerId":"$owner"}}""")
        }
        gate.complete(Unit)
        assertEquals(listOf("first"), calls("terminal/write").map { it.second.text("data") })
        assertTrue(controller.input("fresh"))
        assertEquals(listOf("first", "fresh"), calls("terminal/write").map { it.second.text("data") })
    }

    @Test fun restoredQueriesStaySilentAndLiveKeysAndPasteUseTheLatestModes() {
        start()
        link.item("terminal/retain", """{"type":"retained"}""")
        link.item("terminal/attach", snapshot("""中\u001b[6n\u001b[?1h\u001b[?2004h"""))
        assertTrue(link.sent.isEmpty())
        assertEquals(TerminalCursor(0, 2), controller.state.value.cursor)
        controller.key(TerminalKey.UP)
        controller.paste("a\u001b[201~\nb")
        link.item("terminal/attach", """{"type":"output","sequence":1,"data":"\u001b[?1l\u001b[?2004l\u001b[6n"}""")
        controller.key(TerminalKey.UP)
        controller.paste("c\r\nd")
        assertEquals(
            listOf("\u001bOA", "\u001b[200~a\nb\u001b[201~", "\u001b[1;3R", "\u001b[A", "c\rd"),
            link.sent.map { it.text("data") },
        )
    }

    @Test fun oldCallbacksCannotTargetANewGrantOrReattachment() {
        start()
        attach()
        val original = controller.state.value.generation
        assertTrue(controller.accepts(original))
        for (grant in listOf(false, true)) {
            link.item("terminal/attach", """{"type":"state","info":{"id":"t1"},"writable":$grant}""")
        }
        assertFalse(controller.accepts(original))
        val granted = controller.state.value.generation
        assertTrue(controller.accepts(granted))
        controller.reconnect()
        assertFalse(controller.input("before snapshot"))
        link.item("terminal/attach", snapshot())
        assertFalse(controller.accepts(granted))
        assertTrue(controller.accepts(controller.state.value.generation))
        assertTrue(link.sent.isEmpty())
    }

    @Test fun switchingAwayAndBackDiscardsPendingOutputAndKeyboardModes() {
        start()
        attach()
        val original = controller.state.value.generation
        link.item("terminal/attach", """{"type":"output","sequence":1,"data":"old\u001b[?1h"}""")
        controller.create()
        assertFalse(controller.accepts(original))
        assertFalse(controller.input("stale"))
        controller.select("t1")
        link.item("terminal/attach", snapshot("fresh"))
        controller.key(TerminalKey.UP)
        assertEquals("fresh", controller.state.value.lines.first().text)
        assertEquals("\u001b[A", link.sent.single().text("data"))
    }

    @Test fun measuredSizeWaitsForAgentReleaseAndHostStatusReflowsTheScreen() {
        start()
        link.item("terminal/retain", """{"type":"retained"}""")
        controller.resize(4, 2)
        link.item(
            "terminal/attach",
            """{"type":"snapshot","screen":"abc中","writable":true,
                "info":{"id":"t1","origin":"agent","control":"agent","cols":8,"rows":2}}""",
        )
        assertTrue(link.sent.isEmpty())
        link.item(
            "terminal/attach",
            """{"type":"state","writable":true,"info":{"id":"t1","origin":"agent","control":"user","cols":8,"rows":2}}""",
        )
        assertEquals(4 to 2, link.sent.single().let { it.int("cols") to it.int("rows") })
        link.item("terminal/attach", """{"type":"state","writable":true,"info":{"id":"t1","cols":4,"rows":2}}""")
        assertEquals(listOf("abc", "中"), controller.state.value.lines.map { it.text })
        assertEquals(TerminalCursor(1, 2), controller.state.value.cursor)
        controller.resize(4, 2)
        assertEquals(1, link.sent.size)
    }

    @Test fun aDropFlushesTheLastPaintWithoutLeavingInputEnabled() {
        start()
        attach()
        link.item("terminal/attach", """{"type":"output","sequence":1,"data":"last\u001b[?25l"}""")
        link.onLost(DshCarrierLostException("gone"), null)
        assertEquals(TerminalPhase.DISCONNECTED, tab.phase)
        assertEquals("$ last", controller.state.value.lines.first().text)
        assertEquals(null, controller.state.value.cursor)
        assertFalse(controller.input("lost"))
    }

    @Test fun agentTerminalRetriesStartupUnavailableCapabilityCheck(): Unit = runBlocking {
        var calls = 0
        val carrier = object : DshCarrier {
            override val kind = "fake"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                assertEquals("hostTerminal/capabilities", endpoint)
                return if (++calls == 1) {
                    DshRpcResult.Error(DshRemoteException("gateway/not-ready", "starting"))
                } else {
                    DshRpcResult.Ok(buildJsonObject { put("hostTerminal", true) })
                }
            }
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected stream")
        }
        val terminal = withContext(HostReadDelay { }) {
            agentTerminal(carrier, "/work", current = { true }) { error("unneeded") }
        }
        assertEquals(HOST_TERMINAL_OWNER, terminal.owner)
        assertEquals(2, calls)
    }

    @Test fun agentTerminalFallsBackToLegacyOnMissingCapabilityVariantsWithoutStalling(): Unit = runBlocking {
        val cases: List<Pair<String, suspend () -> DshRpcResult>> = listOf(
            "fake" to { throw DshHttpException(404, "not found") },
            "fake" to {
                DshRpcResult.Error(
                    DshRemoteException(
                        "gateway/invocation-unavailable",
                        "absent",
                        buildJsonObject { put("endpoint", "hostTerminal/capabilities") },
                    ),
                )
            },
            "fake" to { DshRpcResult.Error(DshRemoteException("METHOD_NOT_FOUND", "absent")) },
            "fake" to { throw DshCarrierRefusedException("METHOD_NOT_ALLOWED", "absent") },
            "remote-relay" to {
                DshRpcResult.Error(
                    DshRemoteException(
                        "METHOD_NOT_ALLOWED",
                        "absent",
                        buildJsonObject {
                            put("remote", true)
                            put("endpoint", "hostTerminal/capabilities")
                        },
                    ),
                )
            },
        )
        withContext(HostReadDelay { fail("unexpected retry wait") }) {
            for ((carrierKind, reply) in cases) {
                var calls = 0
                var legacyCalls = 0
                val carrier = object : DshCarrier {
                    override val kind = carrierKind
                    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                        assertEquals("hostTerminal/capabilities", endpoint)
                        calls++
                        return reply()
                    }
                    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected stream")
                }
                val terminal = agentTerminal(carrier, "/work", current = { true }) {
                    legacyCalls++
                    "legacy-session"
                }
                assertEquals("legacy-session", terminal.owner)
                assertEquals(1, calls)
                assertEquals(1, legacyCalls)
            }
            var disabledLegacyCalls = 0
            val disabledCarrier = object : DshCarrier {
                override val kind = "fake"
                override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
                    DshRpcResult.Error(DshRemoteException("TERMINAL_DISABLED", "disabled"))
                override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected stream")
            }
            val refused = runCatching {
                agentTerminal(disabledCarrier, "/work", current = { true }) {
                    disabledLegacyCalls++
                    "should-not-run"
                }
            }.exceptionOrNull()
            assertEquals("TERMINAL_DISABLED", (refused as? DshRemoteException)?.code)
            assertEquals(0, disabledLegacyCalls)
        }
    }

    @Test fun terminalApiConnectedRetriesTransientLinkOpenFailure(): Unit = runBlocking {
        var openAttempts = 0
        val carrier = object : DshCarrier {
            override val kind = "fake"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
                error("Unexpected call: $endpoint")
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink {
                if (++openAttempts == 1) {
                    throw DshTransportException("connect", java.net.ConnectException())
                }
                return FakeCarrier.Link()
            }
        }
        val stream = withContext(HostReadDelay { }) {
            TerminalApi(carrier).retain(HOST_TERMINAL_OWNER, "t1")
        }
        stream.cancel()
        assertEquals(2, openAttempts)
    }
}
