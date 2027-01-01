package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentInitialSessionTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val calls = mutableListOf<Pair<String, String?>>()
    private val session = """{"key":"codex/s","backendId":"codex","sessionId":"s","instanceId":"old"}"""
    private var list: suspend () -> String = { """{"live":[$session]}""" }
    private var attached = session
    private var preview: suspend (JsonObject) -> String = { "null" }
    private var opening: (suspend () -> String)? = null
    private val entry = AgentRouteEntry()
    private var handled = 0
    private fun controller() = AgentController(
        AgentOperations(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                calls += op to args.text("key")
                return Json.parseToJsonElement(
                    when (op) {
                        "list" -> list()
                        "attach" -> attached
                        "open" -> opening?.invoke() ?: attached
                        "preview" -> preview(args)
                        else -> "{}"
                    },
                )
            }
        }),
        emptyFlow(),
        scope,
        "zh",
    )

    @After fun close() = scope.cancel()

    @Test fun onlyExplicitNewChatCanReplaceAnOpeningOrConnectedChatOnTheSameBackend() {
        val model = controller()
        list = { """{"backends":[{"id":"codex","installed":true}]}""" }
        fun pick() = entry.enter(model, null, AgentEntryTarget("codex", browseOnly = true, embedded = true) { true }) {}
        fun create() = entry.enter(model, null, AgentEntryTarget("codex", embedded = true) { true }, newChat = true) {}
        pick()
        assertNull(model.state.value.chat)
        val gate = CompletableDeferred<String>()
        opening = { gate.await() }
        create()
        val draft = checkNotNull(model.state.value.chat).draftKey
        pick()
        assertEquals(AgentConnection.Opening, model.state.value.chat?.connection)
        gate.complete(attached)
        pick()
        assertEquals(AgentConnection.Connected, model.state.value.chat?.connection)
        assertEquals(draft, model.state.value.chat?.draftKey)
        assertEquals(1, calls.count { it.first == "open" })
        assertEquals(0, calls.count { it.first == "detach" || it.first == "attach" })

        opening = null
        attached = """{"key":"codex/new","backendId":"codex","sessionId":"new","instanceId":"next"}"""
        create()
        pick()
        assertEquals("codex/new", model.state.value.chat?.key)
        assertTrue(draft != model.state.value.chat?.draftKey)
        assertEquals(2, calls.count { it.first == "open" })
    }

    @Test fun failedRevalidationDoesNotDiscardTheCurrentEditor() {
        val model = controller()
        list = { """{"backends":[{"id":"codex","installed":true}]}""" }
        val target = AgentEntryTarget("codex", embedded = true) { true }
        entry.enter(model, null, target, newChat = true) {}
        val draft = checkNotNull(model.state.value.chat).draftKey
        list = { """{"backends":[]}""" }
        entry.enter(model, null, target, newChat = true) {}
        assertEquals(draft, model.state.value.chat?.draftKey)
        assertEquals(1, calls.count { it.first == "open" })
        assertEquals(0, calls.count { it.first == "detach" })
    }

    @Test fun reusedControllerEntersADifferentBackendOnlyOnce() {
        val model = controller()
        list = { """{"backends":[{"id":"codex","installed":true},{"id":"claude","installed":true}]}""" }
        entry.enter(model, null, AgentEntryTarget("codex", browseOnly = true) { true }) {}
        attached = """{"key":"claude/new","backendId":"claude","sessionId":"new","instanceId":"new"}"""
        repeat(2) { entry.enter(model, null, AgentEntryTarget("claude") { true }) {} }
        assertEquals("claude/new", model.state.value.chat?.key)
        assertEquals(listOf("list", "list", "open"), calls.map { it.first })
    }

    @Test fun repeatedlyBrowsingAnInstalledBackendNeverStartsAnAgentOrAttachesToItsLiveChat() {
        list = { """{"backends":[{"id":"codex","installed":true}],"live":[$session]}""" }
        repeat(4) {
            val model = controller()
            val target = AgentEntryTarget("codex", browseOnly = true) { true }
            val visit = AgentRouteEntry()
            visit.enter(model, null, target) {}
            visit.enter(model, null, target) {}
            assertNull(model.state.value.chat)
            assertEquals("s", model.state.value.live.single().sessionId)
        }
        assertEquals(List(4) { "list" }, calls.map { it.first })
    }

    @Test fun goPanelsRequireTheLiveBackendIdAndAttachmentAndDoNotFollowTheInputTurn() {
        val chat = AgentChat("acp:agy", sessionId = "s/1", key = "acp:agy/s/1", instanceId = "a",
            connection = AgentConnection.Connected)
        fun ticket(shown: AgentChat?) = AgentUiState(chat = shown).pluginSession()
        val original = checkNotNull(ticket(chat))
        assertEquals("acp:agy", original.backend)
        assertEquals("s/1", original.sessionId)
        assertNull(ticket(null))
        assertNull(ticket(chat.copy(sessionId = null)))
        assertNull(ticket(chat.copy(key = null)))
        assertNull(ticket(chat.copy(sessionId = " ", key = "acp:agy/ ")))
        assertNull(ticket(chat.copy(backendId = "dsh", key = "dsh/s/1")))
        assertNull(ticket(chat.copy(key = "codex/s/1")))
        assertNull(AgentUiState(chat = chat, history = AgentHistory("acp:agy")).pluginSession())
        for (state in AgentConnection.entries.filterNot { it == AgentConnection.Connected }) {
            assertNull(ticket(chat.copy(connection = state)))
        }
        assertEquals(original, ticket(chat.copy(activity = chat.activity.copy(inputTurn = AgentWorkId()))))
        assertTrue(ticket(chat.copy(instanceId = "b")) != original)
        assertTrue(ticket(chat.copy(activity = AgentActivityState())) != original)
        assertTrue(ticket(chat.copy(backendId = "codex", key = "codex/s/1")) != original)
        assertTrue(ticket(chat.copy(sessionId = "next", key = "acp:agy/next")) != original)
    }

    @Test fun newMemberEntryNeverBorrowsTheBackendsExistingChatOrLoadsHistory() {
        list = { """{"backends":[{"id":"codex","installed":true}],"live":[$session]}""" }
        attached = """{"key":"codex/new","backendId":"codex","sessionId":"new","instanceId":"new"}"""
        val selected = controller()
        val keys = mutableListOf<String>()
        val seat = AgentEntryTarget("codex", created = { keys.add(it) }) { true }
        entry.enter(selected, null, seat) {}
        assertEquals("codex/new", selected.state.value.chat?.key)
        assertEquals(listOf("codex/new"), keys)
        assertEquals(listOf("open"), calls.map { it.first }.filterNot { it == "list" })
    }

    @Test fun delayedPrivateCreationCannotBindAfterASeatOrBackendChange() {
        list = { """{"backends":[{"id":"codex","installed":true}]}""" }
        for (switchBackend in listOf(false, true)) {
            val result = CompletableDeferred<String>()
            opening = { result.await() }
            var current = true
            val selected = controller()
            val keys = mutableListOf<String>()
            AgentRouteEntry().enter(selected, null,
                AgentEntryTarget("codex", created = { keys.add(it) }) { current }) {}
            assertEquals(AgentConnection.Opening, selected.state.value.chat?.connection)
            opening = null
            if (switchBackend) selected.startNew("codex") else current = false
            result.complete(session.replace("codex/s", "codex/new").replace("\"s\"", "\"new\""))
            assertTrue(keys.isEmpty())
        }
    }

    @Test fun settingsChoiceChecksFreshDetectionAndNeverSubmitsText() {
        val detected = """{"backends":[{"id":"codex","installed":true}]}"""
        val target = AgentEntryTarget("codex") { true }
        list = { detected.replace("true", "false") }
        val missing = controller()
        AgentRouteEntry().enter(missing, null, target) {}
        assertNull(missing.state.value.chat)
        list = { detected.replace("true", "true,\"auth\":\"missing\"") }
        val signedOut = controller()
        AgentRouteEntry().enter(signedOut, null, target) {}
        assertNull(signedOut.state.value.chat)
        val pending = CompletableDeferred<String>()
        var current = true
        list = { pending.await() }
        AgentRouteEntry().enter(controller(), null, AgentEntryTarget("codex") { current }) {}
        current = false
        pending.complete(detected)
        assertTrue(calls.all { it.first == "list" })
        list = { detected }
        val ready = controller()
        entry.enter(ready, null, target) {}
        entry.enter(ready, null, target) {}
        assertEquals("codex", ready.state.value.chat?.backendId)
        assertEquals(listOf("open"), calls.map { it.first }.filter { it != "list" })
    }

    @Test fun inSessionLoginCapabilityDoesNotConsentToAnInitialOpen() {
        list = { """{"backends":[{"id":"codex","installed":true,"auth":"missing","loginInSession":true}]}""" }
        val unconfirmed = controller()
        AgentRouteEntry().enter(unconfirmed, null, AgentEntryTarget("codex") { true }) {}
        assertNull(unconfirmed.state.value.chat)
        assertTrue(calls.all { it.first == "list" })
        val confirmed = controller()
        val target = AgentEntryTarget("codex", fromLogin = true) { true }
        entry.enter(confirmed, null, target) {}
        entry.enter(confirmed, null, target) {}
        assertEquals("codex", confirmed.state.value.chat?.backendId)
        assertEquals(listOf("open"), calls.map { it.first }.filterNot { it == "list" })
    }

    @Test fun explicitLoginChoiceOnlyAttemptsOneOrdinaryOpenForAnInstalledAgent() {
        val missing = """{"backends":[{"id":"codex","installed":true,"auth":"missing"}]}"""
        val target = AgentEntryTarget("codex", fromLogin = true) { true }
        list = { missing.replace("true", "false") }
        AgentRouteEntry().enter(controller(), null, target) {}
        list = { missing }
        AgentRouteEntry().enter(controller(), null, AgentEntryTarget("codex", fromLogin = true) { false }) {}
        assertTrue(calls.all { it.first == "list" })
        val chosen = controller()
        entry.enter(chosen, null, target) {}
        entry.enter(chosen, null, target) {}
        entry.enter(controller(), null, target) {}
        assertEquals(listOf("open"), calls.map { it.first }.filter { it != "list" })
    }

    @Test fun liveRowCannotAttachAReplacementThatPredatesTheRouteRead() {
        val row = AgentLiveSession("codex/s", "codex", "s", "", "idle", instanceId = "gone")
        val selected = controller()
        entry.enter(selected, null, AgentEntryTarget("codex", row) { true }) {}
        assertNull(selected.state.value.chat)
        assertEquals(AgentNotice.SessionChanged, selected.state.value.notice)
        assertTrue(calls.all { it.first == "list" })
    }

    @Test fun oneUniqueLiveMemberIsAttachedOnceEvenAcrossRotationAndAReplacementCarrier() {
        val first = controller()
        val pending = CompletableDeferred<String>()
        list = { pending.await() }
        entry.enter(first, "codex/s") { handled++ }
        entry.enter(first, "codex/s") { handled++ }
        assertEquals(1, handled)
        pending.complete("""{"live":[$session]}""")
        assertEquals(AgentConnection.Connected, first.state.value.chat?.connection)
        val replacement = controller()
        entry.enter(replacement, "codex/s") { handled++ }
        assertEquals(1, handled)
        assertNull(replacement.state.value.chat)
        assertEquals(listOf("list" to null, "attach" to "codex/s", "list" to null), calls)
    }

    @Test fun roomHistoryIsReadWithoutWakingTheAgentUntilTheFirstExplicitSend() {
        list = { """{"live":[]}""" }
        val saved = AgentSessionSummary("s", "Review", "/room")
        preview = {
            assertEquals("s", it.text("sessionId"))
            assertEquals("codex", it.text("backend"))
            assertEquals("/room", it.text("cwd"))
            """{"events":[{"type":"assistant.message","attemptId":"a","blocks":[{"type":"text","text":"Saved."}]}]}"""
        }
        val selected = controller()
        entry.enter(selected, "codex/s", AgentEntryTarget("codex", room = saved) { true }) {}
        val chat = requireNotNull(selected.state.value.chat)
        assertEquals(AgentConnection.Ended, chat.connection)
        assertEquals("codex/s", chat.key)
        assertEquals(1, chat.timeline.items.size)
        assertEquals(listOf("list", "preview"), calls.map { it.first })
        selected.send("continue")
        assertEquals("open", calls[2].first)
        assertEquals("codex/s", selected.state.value.chat?.key)
        assertEquals(AgentConnection.Connected, selected.state.value.chat?.connection)
    }

    @Test fun aSleepingMemberCannotBorrowAnIdenticalKeyFromAnotherAccountsRoster() {
        val selected = controller()
        list = { """{"backends":[{"id":"codex","catalogScope":"first"}],"live":[]}""" }
        selected.refresh()
        list = { """{"backends":[{"id":"codex","catalogScope":"second"}],"live":[]}""" }
        val room = AgentEntryTarget("codex", room = AgentSessionSummary("s", "", "/room")) { true }
        entry.enter(selected, "codex/s", room) {}
        assertNull(selected.state.value.chat)
        assertEquals(AgentNotice.SessionChanged, selected.state.value.notice)
        assertEquals(listOf("list", "list"), calls.map { it.first })
    }

    @Test fun aSleepingMemberUsesTheOriginalCatalogAndNeverPublishesAfterLeavingItsRoom() {
        list = { """{"backends":[{"id":"codex","catalogScope":"room-a"}],"live":[]}""" }
        val delayed = CompletableDeferred<String>()
        preview = {
            assertEquals("room-a", it.text("catalogScope"))
            delayed.await()
        }
        var current = true
        val room = AgentEntryTarget("codex", room = AgentSessionSummary("s", "", "/room")) { current }
        val selected = controller()
        entry.enter(selected, "codex/s", room) {}
        current = false
        delayed.complete("""{"events":[{"type":"assistant.message","blocks":[{"type":"text","text":"old room"}]}]}""")
        val chat = requireNotNull(selected.state.value.chat)
        assertTrue(chat.timeline.items.isEmpty())
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals(AgentNotice.SessionChanged, selected.state.value.notice)
        selected.send("never sent")
        assertEquals(listOf("list", "preview"), calls.map { it.first })
    }

    @Test fun sleepingRoomEntryRejectsReusedKeysAndLatePreviewsCannotReplaceANewVisit() {
        val room = AgentEntryTarget("codex", room = AgentSessionSummary("s", "", "")) { true }
        list = { """{"live":[$session,$session]}""" }
        val selected = controller()
        entry.enter(selected, "codex/s", room) {}
        assertNull(selected.state.value.chat)
        assertEquals(listOf("list"), calls.map { it.first })
        val result = CompletableDeferred<String>()
        list = { """{"live":[]}""" }
        preview = { result.await() }
        val first = controller()
        AgentRouteEntry().enter(first, "codex/s", room) {}
        first.startNew("codex")
        val replacement = first.state.value.chat
        result.complete("""{"events":[]}""")
        assertEquals(replacement, first.state.value.chat)
        assertEquals(AgentConnection.Connected, replacement?.connection)
    }

    @Test fun ambiguousMissingOrMismatchedKeysNeverStartOrResumeAChat() {
        val invalid = listOf(
            "",
            "$session,$session",
            session.replace("codex/s", "codex/other"),
            session.replace("\"sessionId\":\"s\"", "\"sessionId\":\"other\""),
        )
        for (rows in invalid) {
            val next = controller()
            list = { """{"live":[$rows]}""" }
            AgentRouteEntry().enter(next, "codex/s") { handled++ }
            assertNull(next.state.value.chat)
            assertEquals(AgentNotice.SessionChanged, next.state.value.notice)
        }
        assertEquals(4, handled)
        assertTrue(calls.all { it.first == "list" })
    }

    @Test fun aReusedSessionKeyCannotAdoptTheNewProcess() {
        val first = controller()
        attached = session.replace("old", "new")
        entry.enter(first, "codex/s") { handled++ }
        assertNull(first.state.value.chat)
        assertEquals(AgentNotice.SessionChanged, first.state.value.notice)
        assertEquals("detach" to "codex/s", calls.last())
        assertEquals(1, handled)
    }

    @Test fun aListFailureConsumesTheHandoffAndManualRefreshDoesNotReplayIt() {
        val first = controller()
        list = { throw DshTransportException("offline") }
        entry.enter(first, "codex/s") { handled++ }
        assertTrue(first.state.value.listFailed)
        list = { """{"live":[$session]}""" }
        first.refresh()
        assertEquals(1, handled)
        assertNull(first.state.value.chat)
        assertEquals(listOf("list", "list"), calls.map { it.first })
    }

    @Test fun aLateListCannotStealNavigationAfterTheUserOpenedHistory() {
        val first = controller()
        val pending = CompletableDeferred<String>()
        list = { pending.await() }
        entry.enter(first, "codex/s") { handled++ }
        first.openHistory("claude")
        first.closeHistory()
        pending.complete("""{"live":[$session]}""")
        assertNull(first.state.value.chat)
        assertEquals(listOf("list", "sessions"), calls.map { it.first })
    }

    @Test fun defaultBackendOnlyPersistsAfterConnectedAndPrioritizesRememberedReadyEngine(): Unit = runBlocking {
        val base = AgentChat("codex", connection = AgentConnection.Connected)
        for (state in AgentConnection.entries.filterNot { it == AgentConnection.Connected }) {
            assertNull(connectedDefaultBackend(base.copy(connection = state), overHive = false, disabled = emptySet()))
        }
        assertNull(connectedDefaultBackend(base, overHive = true, disabled = emptySet()))
        assertNull(connectedDefaultBackend(base, overHive = false, disabled = setOf("codex")))
        assertNull(connectedDefaultBackend(base.copy(backendId = "  "), overHive = false, disabled = emptySet()))
        assertEquals("codex", connectedDefaultBackend(base, overHive = false, disabled = emptySet()))

        val prefs = mutableMapOf<String, String>()
        val office = AgentModeDefaults("ssh.office", prefs::get, { k, v -> prefs[k] = v; true }, Dispatchers.Unconfined)
        val home = AgentModeDefaults("local.local", prefs::get, { k, v -> prefs[k] = v; true }, Dispatchers.Unconfined)
        assertEquals(false, office.saveDefaultBackend("codex") { false })
        assertEquals(false, office.saveDefaultBackend("bad@id") { true })
        assertTrue(prefs.isEmpty())
        assertTrue(office.saveDefaultBackend("codex") { true })
        assertEquals("codex", prefs["agent_default_backend.ssh.office"])
        assertEquals("codex", office.loadDefaultBackend())
        assertNull(home.loadDefaultBackend())
        val broken = AgentModeDefaults("ssh.office", { error("disk error") }, { _, _ -> false }, Dispatchers.Unconfined)
        assertNull(broken.loadDefaultBackend())

        val engines = (1..9).map { AgentBackendInfo("engine$it", "Agent $it", false, true) }
        val promoted = prioritizeDefaultBackend(engines, "engine9")
        assertEquals("engine9", promoted.first().id)
        assertEquals((1..8).map { "engine$it" }, promoted.drop(1).map { it.id })
        assertEquals(engines, prioritizeDefaultBackend(engines, null))
        assertEquals(engines, prioritizeDefaultBackend(engines, "missing"))
        assertEquals(engines, prioritizeDefaultBackend(engines, "engine1"))
    }
}
