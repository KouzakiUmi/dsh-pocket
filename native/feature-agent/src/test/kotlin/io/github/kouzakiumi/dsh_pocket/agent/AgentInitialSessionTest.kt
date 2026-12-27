package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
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
    private val entry = AgentRouteEntry()
    private var handled = 0
    private fun controller() = AgentController(
        AgentOperations(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                calls += op to args.text("key")
                return Json.parseToJsonElement(
                    when (op) {
                        "list" -> list()
                        "attach", "open" -> attached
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

    @Test fun newMemberEntryNeverBorrowsTheBackendsExistingChatOrLoadsHistory() {
        list = { """{"backends":[{"id":"codex","installed":true}],"live":[$session]}""" }
        attached = """{"key":"codex/new","backendId":"codex","sessionId":"new","instanceId":"new"}"""
        val selected = controller()
        entry.enter(selected, null, AgentEntryTarget("codex") { true }) {}
        assertEquals("codex/new", selected.state.value.chat?.key)
        assertEquals(listOf("open"), calls.map { it.first }.filterNot { it == "list" })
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
}
