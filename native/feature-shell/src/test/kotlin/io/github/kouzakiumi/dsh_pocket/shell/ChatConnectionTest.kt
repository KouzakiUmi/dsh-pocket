package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionCreated
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionReadRecord
import io.github.kouzakiumi.dsh_pocket.agent.subagentLineage
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionDirectory
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame.Phase
import kotlin.time.Duration
import kotlinx.serialization.json.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ChatConnectionTest {
    @Test fun readingMarksWaitForReceiptAndNeverClearNewRemoteReminders() {
        val first = Any()
        val second = Any()
        val manual = SessionReadRecord("s", 3, 3, true)
        val incoming = manual.copy(completedTurn = 4)
        val entry = ReadingVisit()
        entry.observe(manual)
        assertNull(entry.take(first, manual, 2))
        assertEquals(true, entry.take(first, manual, 3))
        assertNull(entry.take(first, manual, 3))
        assertNull(entry.take(second, manual, 3))
        val open = ReadingVisit()
        open.observe(null)
        open.observe(manual)
        assertNull(open.take(first, manual, 3))
        assertEquals(false, open.take(first, incoming, 4))
        assertNull(open.take(first, incoming, 4))
        assertEquals(false, open.take(second, incoming, 4))
    }

    @Test fun executionChannelRequiresTheOriginalLiveManagedProcess(): Unit = runBlocking {
        var live = true
        val run = ManagedEngineRun("http://127.0.0.1:3080/", "engine") { live }
        val local = ChatConnection.local(3080, "dsh-auth-3080=spec", run)
        val manual = ChatConnection.local(3080, "dsh-auth-3080=spec", null)
        try {
            assertNull(manual.localExecCarrier())
            assertNull(manual.pluginWeb())
            assertNotNull(local.pluginWeb())
            assertSame(local.carrier, local.localExecCarrier())
            live = false
            assertNull(local.pluginWeb())
            assertNull(local.localExecCarrier())
        } finally {
            local.close()
            manual.close()
        }
        live = true
        assertNull(local.pluginWeb())
        assertNull(local.localExecCarrier())
    }

    @Test(timeout = 20_000) fun sessionReaderUsesTheLoginAuthorityAndCookieUntilThePortIsRetired(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val lost = MutableStateFlow(false)
            var releases = 0
            val login = ChatConnection.forwarded(RemoteProfile("ssh", "box"), server.port, 3080,
                "dsh-auth-3080=spec", lost, { true }, { releases++ })
            assertNull(login.run)
            assertNotNull(login.pluginWeb())
            assertNull(login.localExecCarrier())
            assertNull(login.defaultCwd)
            assertFalse(login.toString().contains("spec"))
            server.enqueue(MockResponse().setResponseCode(403))
            login.reader("s", 1) { true }.use {
                val upgrade = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("/api/remote.mux", upgrade.path)
                assertEquals("127.0.0.1:3080", upgrade.getHeader("Host"))
                assertEquals("dsh-auth-3080=spec", upgrade.getHeader("Cookie"))
                lost.value = true
                assertNull(login.pluginWeb())
                assertFalse(login.current())
                assertThrows(IllegalArgumentException::class.java) { login.reader("s", 2) { true } }
            }
            login.close()
            login.close()
            assertEquals(1, releases)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun noMainReaderForAnAgentOnlyMachineAndNoLocalProfileForRemoteConnections(): Unit = runBlocking {
        for ((kind, id) in listOf("local" to "local", "computer" to "this", "ssh" to " ", "relay" to "bad\nid")) {
            assertThrows(IllegalArgumentException::class.java) { RemoteProfile(kind, id) }
        }
        var closed = 0
        val backing = HttpWsCarrier("http://127.0.0.1:1/")
        val agent = object : DshCarrier by backing {
            override suspend fun close() { closed++; backing.close() }
        }
        val login = ChatConnection.forwarded(RemoteProfile("computer", "desktop"), 0, 0,
            "", MutableStateFlow(false), { true }, { assertEquals(1, closed) }, hasDsh = false,
            agents = { assertNull(it); agent })
        assertSame(agent, login.carrier)
        assertSame(agent, login.agentCarrier)
        assertFalse(login.hasDsh)
        assertNull(login.pluginWeb())
        assertThrows(IllegalArgumentException::class.java) { login.reader("s", 3) { true } }
        login.close()
        login.close()
        assertEquals(1, closed)
        assertFalse(login.current())
    }

    @Test fun pairedDesktopUsesIndependentServicesAndRetiresBothBeforeTheForwarder(): Unit = runBlocking {
        val agent = HttpWsCarrier("http://127.0.0.1:2/", "agents=own")
        var authority: DshCarrier? = null
        var closed = 0
        val login = ChatConnection.forwarded(RemoteProfile("computer", "desk"), 1, 3080,
            "dsh-auth-3080=other", MutableStateFlow(false), { true }, {
                for (service in listOf(checkNotNull(authority), agent)) {
                    val failure = runCatching { service.openLink() }.exceptionOrNull()
                    assertTrue(failure is io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException)
                }
                closed++
            }, agents = { authority = it; agent })
        assertSame(login.carrier, authority)
        assertNull(login.pluginWeb())
        assertSame(agent, login.agentCarrier)
        assertNotSame(agent, login.carrier)
        login.close()
        assertEquals(1, closed)
    }

    @Test fun relayHasNoImplicitHttpFallbackAndTheOwningSessionIsReleasedOnce(): Unit = runBlocking {
        val lost = MutableStateFlow(false)
        var closed = 0
        val carrier = HttpWsCarrier("http://127.0.0.1:1/")
        val login = ChatConnection.relay("device", carrier, lost, { true }) { closed++; carrier.close() }
        assertSame(carrier, login.carrier)
        assertEquals("relay", login.remote?.kind)
        assertNull(login.pluginWeb())
        assertNull(login.run)
        val bindings = SessionBindings()
        assertEquals(login.binding(bindings), login.binding(bindings))
        login.close()
        login.close()
        assertEquals(1, closed)
        assertThrows(IllegalArgumentException::class.java) { login.reader("s", 4) { true } }
    }

    @Test fun remoteDefaultDirectoriesNeverInheritTheAndroidGuestPath(): Unit = runBlocking {
        for (path in listOf(null, "/home/guest", "C:\\Users\\Guest")) {
            val calls = mutableListOf<Pair<String?, String?>>()
            val value = createInWorkspace("old", {}, defaultCwd = path) { id, cwd ->
                calls.add(id to cwd)
                if (id != null) throw DshRemoteException("workspace/not-found", "removed")
                SessionCreated("new")
            }
            assertEquals("new", value.sessionId)
            assertEquals(listOf("old" to null, null to path), calls)
            createInWorkspace(null, {}, defaultCwd = path) { id, cwd ->
                assertNull(id)
                assertEquals(path, cwd)
                SessionCreated("other")
            }
        }
    }

    @Test fun blankTerminalHonorsTheDisplayedWorkspaceAndReusesOnlyItsOwnLegacyDraft(): Unit = runBlocking {
        val workspaces = listOf(Workspace("a", "/alpha", "Alpha", emptyList()),
            Workspace("b", "/beta", "Beta", emptyList(), java.time.Instant.ofEpochSecond(1)))
        val folder = checkNotNull(draftTerminalFolder("b", "/default", workspaces, emptyList()))
        assertEquals("/beta", folder.cwd)
        assertEquals("b", folder.id)
        assertFalse(folder.matches("a", workspaces))
        assertFalse(folder.matches("b", listOf(workspaces.last().copy(path = "/moved"))))
        assertNull(draftTerminalFolder("gone", "/default", workspaces, emptyList()))
        assertNull(draftTerminalFolder("b", "/default", workspaces + workspaces.last(), emptyList()))
        assertEquals("/default", draftTerminalFolder(null, "/default", workspaces, emptyList())?.cwd)
        assertEquals("/beta", draftTerminalFolder(null, null, workspaces, emptyList())?.cwd)
        val calls = mutableListOf<String>()
        var modern = true
        var live = true
        var retireDuringHandshake = false
        var directory = "/beta"
        val carrier = object : DshCarrier {
            override val kind = "fake"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no streams before showing the terminal")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls += endpoint
                val reply = when (endpoint) {
                    "hostTerminal/capabilities" -> {
                        if (retireDuringHandshake) live = false
                        buildJsonObject { put("hostTerminal", modern) }
                    }
                    "session/create" -> {
                        assertEquals(buildJsonObject { put("workspaceId", "b") }, args.getValue("request"))
                        buildJsonObject { put("sessionId", "draft-owner") }
                    }
                    "session/list" -> Json.parseToJsonElement(
                        """{"items":[{"sessionId":"draft-owner","cwd":"$directory"}]}""")
                    else -> error("unexpected operation: $endpoint")
                }
                return DshRpcResult.Ok(reply)
            }
        }
        val draft = NewConversation("unsent")
        folder.open(carrier, draft) { live }
        assertEquals(listOf("hostTerminal/capabilities"), calls)
        modern = false
        retireDuringHandshake = true
        assertTrue(runCatching { folder.open(carrier, draft) { live } }.isFailure)
        assertFalse("session/create" in calls)
        live = true
        retireDuringHandshake = false
        repeat(2) { folder.open(carrier, draft) { live } }
        assertEquals(1, calls.count { it == "session/create" })
        assertEquals(2, calls.count { it == "session/list" })
        assertEquals("draft-owner", draft.allocate("b", null) { error("first send must reuse its owner") })
        assertEquals("unsent", draft.field.text.toString())
        directory = "/alpha"
        assertTrue(runCatching { folder.open(carrier, draft) { live } }.isFailure)
        assertEquals(1, calls.count { it == "session/create" })
    }

    @Test fun sameCarrierGrantReplacementInvalidatesThePluginDirectoryAndWebBridgeTogether() {
        val session = PluginEntrySession()
        val first = checkNotNull(session.grant(ChatHomeStatus.Ready))
        val allowed = { session.grant(ChatHomeStatus.Ready) === first }
        val oldWeb = io.github.kouzakiumi.dsh_pocket.settings.PluginWebHost(12345, "old-grant")
        assertSame(oldWeb, first.web.accept(oldWeb))
        assertTrue(allowed())
        session.renew()
        assertFalse(allowed())
        val replacement = checkNotNull(session.grant(ChatHomeStatus.Ready))
        assertNotSame(first.directory, replacement.directory)
        assertNull(replacement.web.locked)
        // A late completion from the old grant cannot install the old bridge in the new one.
        first.web.accept(oldWeb)
        assertNull(replacement.web.locked)
    }

    @Test fun longPressCommandsWaitForTheSameSessionAndGrantAfterTheMenuCloses(): Unit = runBlocking {
        val session = PluginEntrySession()
        val grant = checkNotNull(session.grant(ChatHomeStatus.Ready))
        var selected = true
        var commands = 0
        var failures = 0
        val allowed = { session.grant(ChatHomeStatus.Ready) === grant && selected }
        suspend fun dispatch(phases: kotlinx.coroutines.flow.Flow<Phase>) =
            dispatchSessionPluginCommand(phases, allowed, { failures++ }) { commands++ }
        dispatch(flowOf(Phase.LOADING, Phase.READY))
        dispatch(flowOf(Phase.LOADING, Phase.REFUSED))
        dispatch(flow {
            emit(Phase.LOADING)
            selected = false
            emit(Phase.READY)
        })
        selected = true
        dispatch(flow {
            emit(Phase.LOADING)
            session.renew()
            emit(Phase.READY)
        })
        dispatch(flow { error("An old grant cannot even start waiting for a new session") })
        assertEquals(1, commands)
        assertEquals(1, failures)
    }

    @Test fun directorySignInRefusalBlocksPluginReentryUntilANewLoginEvenOnALiveCarrier() {
        val session = PluginEntrySession()
        var status = ChatHomeStatus.Ready
        val grant = checkNotNull(session.grant(status))
        val oldWeb = io.github.kouzakiumi.dsh_pocket.settings.PluginWebHost(12345, "old-grant")
        assertSame(oldWeb, grant.web.accept(oldWeb))
        val captured = { session.grant(status) === grant }
        // A normal reload or temporary failure is not a revoked login.
        assertSame(grant, session.grant(ChatHomeStatus.Loading))
        assertSame(grant, session.grant(ChatHomeStatus.Failed))
        assertTrue(captured())
        status = ChatHomeStatus.SignInRequired
        assertFalse(captured())
        assertNull(session.grant(status))
        session.retire()
        status = ChatHomeStatus.Ready
        session.renew()
        assertFalse(captured())
        assertNull(session.grant(status))
        val replacement = checkNotNull(PluginEntrySession().grant(status))
        assertNotSame(grant.directory, replacement.directory)
        assertNull(replacement.web.locked)
    }

    @Test fun stablePluginWebLocksFirstNonNullBridgeAndNeverReplacesIt() {
        val holder = StablePluginWeb()
        assertNull(holder.accept(null))
        assertNull(holder.locked)
        val first = io.github.kouzakiumi.dsh_pocket.settings.PluginWebHost(12345, "cookie-a")
        val second = io.github.kouzakiumi.dsh_pocket.settings.PluginWebHost(12345, "cookie-b")
        assertSame(first, holder.accept(first))
        assertSame(first, holder.accept(second))
        assertSame(first, holder.accept(null))
        assertSame(first, holder.locked)
    }

    @Test fun subagentVisitRoutePreservesIdentityAndTeamMemberFlagVerbatim() {
        val team = io.github.kouzakiumi.dsh_pocket.agent.SubagentNode(
            parent = "root", id = "member-session", label = "Builder", title = "Build task",
            mode = "team", depth = 1, running = true, model = "m", teamMember = true, provider = "chosen",
        )
        val teamRoundTrip = subagentRouteOf("root", team).subagentAddress()
        assertEquals(team, teamRoundTrip)
        assertEquals("chosen · m", teamRoundTrip.modelLabel(null))
        assertTrue(teamRoundTrip.teamMember)
        val plain = team.copy(teamMember = false, mode = "live")
        assertEquals(plain, subagentRouteOf("root", plain).subagentAddress())
        assertFalse(subagentRouteOf("root", plain).subagentAddress().teamMember)
    }

    @Test fun nestedPanelAndTerminalUseTheVerifiedChildAndNeverTheRootOrASibling(): Unit = runBlocking {
        val calls = mutableListOf<String>()
        val roster = """{"items":[{"sessionId":"root","cwd":"/root"},
            {"sessionId":"parent","origin":"subagent","parentSessionId":"root","cwd":"/parent",
              "projections":{"values":{"title":"Builder","subagent":{"mode":"continuable"}}}},
            {"sessionId":"child","origin":"subagent","parentSessionId":"parent","cwd":"/child",
              "projections":{"values":{"subagent":{"mode":"continuable"}}}}]}"""
        var data = roster
        var active = true
        var retire = false
        var team = """{"values":{"agentTeam":{"enabled":true,"members":[{"id":"parent"}]}}}"""
        val carrier = object : DshCarrier {
            override val kind = "fake"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("only read ownership")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls += endpoint
                if (retire) active = false
                return DshRpcResult.Ok(Json.parseToJsonElement(when (endpoint) {
                    "session/list" -> data
                    "session/projections" -> {
                        assertEquals("root", args.getValue("request").jsonObject.getValue("sessionId").jsonPrimitive.content)
                        team
                    }
                    else -> error("unexpected call: $endpoint")
                }))
            }
        }
        val rows = SessionDirectory.from(carrier).listSessions()
        val nodes = subagentLineage("root", rows)
        val route = subagentRouteOf("root", nodes.single { it.id == "child" })
        val member = subagentRouteOf("root", nodes.single { it.id == "parent" }.copy(teamMember = true))
        assertEquals("Builder", route.parentTitle(nodes, rows, "Main"))
        assertEquals("Main", member.parentTitle(nodes, rows, "Main"))
        assertEquals("/child", route.childRow(rows)?.cwd)
        assertNull(route.childRow(rows.filterNot { it.sessionId == "child" }))
        assertTrue(route.canOfferTerminal(carrier, rows))
        assertFalse(route.copy(mode = "one-shot").canOfferTerminal(carrier, rows))
        assertEquals("child", route.readTerminalOwner(carrier, "/child") { active })
        assertEquals("parent", member.readTerminalOwner(carrier, "/parent") { active })
        team = """{"values":{"agentTeam":{"enabled":false}}}"""
        assertTrue(runCatching { member.readTerminalOwner(carrier, "/parent") { active } }.isFailure)
        suspend fun refused() = assertTrue(runCatching {
            route.readTerminalOwner(carrier, "/child") { active }
        }.isFailure)
        for (other in listOf(
            roster.replace("/child", "/sibling"),
            roster.replace(""""parentSessionId":"parent"""", """"parentSessionId":"other""""),
            roster.replace(""""parentSessionId":"root"""", """"parentSessionId":"elsewhere""""),
            roster.replace(""""items":[""", """"items":[{"sessionId":"child"},"""),
            roster.replace("continuable", "external"),
        )) {
            data = other
            refused()
        }
        data = roster
        retire = true
        refused()
        assertTrue(calls.all { it == "session/list" || it == "session/projections" })
    }
}
