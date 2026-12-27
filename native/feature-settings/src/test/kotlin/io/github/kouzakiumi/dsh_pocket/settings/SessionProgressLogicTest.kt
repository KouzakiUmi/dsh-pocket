package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeProgressTodo
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SessionProgressLogicTest {
    @Test fun aLoggedTodoFillsAnOmittedProjectionButNeverResurrectsAClearedList() {
        val logged = NativeChatProgress(todos = listOf(NativeProgressTodo("checking", "in_progress")))
        val missing = SessionProgress.parse(buildJsonObject {})
        val cleared = SessionProgress.parse(buildJsonObject { putJsonArray("todos") {} })
        assertEquals(listOf(ProgressTodo("checking", "in_progress")), missing.withLoggedTodos(logged).todos)
        assertTrue(cleared.withLoggedTodos(logged).todos.isEmpty())
        assertTrue(missing.withLoggedTodos(null).empty)
    }

    @Test fun rendersAllProjectionSectionsAndPreservesReadOnlyLegacyGoals() {
        val state = SessionProgress.parse(Json.parseToJsonElement("""
            {"goal":{"goal":{"objective":"fix","phase":"blocked","blockedReason":{"message":"approve"}}},
             "plan":{"pending":true},
             "todos":[{"content":"done","status":"completed"},{"content":"working","status":"in_progress"},{}]}
        """).jsonObject)
        assertTrue(state.planPending)
        assertFalse(state.planActive)
        assertEquals(1, state.done)
        assertEquals(3, state.todos.size)
        assertEquals("pending", state.todos.last().status)
        assertEquals("approve", state.goal?.blockedReason)
        assertFalse(state.goal!!.editable)
        assertTrue(SessionProgress.parse(buildJsonObject {}).empty)
    }

    @Test fun activationIsOnlyValidForTheExactGoalRevision() = runBlocking {
        val fixture = ProgressFixture()
        fixture.live = fixture.goal(activation = "disarmed")
        val sleeping = fixture.client.read().goal!!
        assertTrue(sleeping.disarmed)
        assertTrue(sleeping.allows(GoalAction.Resume))
        assertFalse(sleeping.allows(GoalAction.Pause))
        fixture.live = fixture.goal(revision = 9, activation = "disarmed")
        val shown = fixture.client.read().goal!!
        assertNull(shown.activation)
        assertTrue(shown.allows(GoalAction.Pause))
        assertTrue(runCatching { fixture.client.change(shown, GoalAction.Pause) }.isFailure)
        assertTrue(fixture.writes.isEmpty())
        fixture.readActivation = false
        assertTrue(fixture.client.read().goal!!.allows(GoalAction.Pause))
    }

    @Test fun pausedBlockedAndCompletedProjectionsMatchTheOriginalActionSheet() = runBlocking {
        val f = ProgressFixture()
        f.projected = f.goal(phase = "paused")
        assertTrue(f.client.read().goal!!.allows(GoalAction.Resume))
        f.projected = f.goal(phase = "blocked")
        val blocked = f.client.read().goal!!
        assertTrue(blocked.allows(GoalAction.Edit))
        assertTrue(blocked.allows(GoalAction.Clear))
        assertFalse(blocked.allows(GoalAction.Pause))
        assertFalse(blocked.allows(GoalAction.Resume))
        f.projected = f.goal(phase = "complete")
        assertFalse(f.client.read().goal!!.editable)
        assertEquals(0, f.activationReads)
    }

    @Test fun editTrimsUsesExactRefAndReconcilesAheadOfProjection() = runBlocking {
        val f = ProgressFixture()
        val initial = f.client.read().goal!!
        assertTrue(runCatching { f.client.change(initial, GoalAction.Edit, "   ") }.isFailure)
        assertTrue(runCatching { f.client.change(initial, GoalAction.Edit, " first ") }.isFailure)
        f.onWrite = { f.goal(revision = 2, text = "next\nline").also { f.live = it } }
        val edited = f.client.change(initial, GoalAction.Edit, "  next\nline  ").goal!!
        assertEquals("goals/edit", f.writes.single().first)
        assertEquals(Json.parseToJsonElement("""
            {"agentId":"s","ref":{"id":"g","revision":1},"request":{"objective":"next\nline"}}
        """), f.writes.single().second)
        assertEquals(ProgressGoalRef("g", 2), edited.ref)
        assertEquals(3, f.projectionReads)
        assertEquals("next\nline", f.client.read().goal?.objective)
        f.projected = f.goal(revision = 3, text = "newer")
        assertEquals("newer", f.client.read().goal?.objective)
    }

    @Test fun clearValidatesTombstoneHidesLateLogAndLetsANewGoalAppear() = runBlocking {
        val f = ProgressFixture()
        val before = f.client.read().goal!!
        f.onWrite = { buildJsonObject { put("id", "g"); put("revision", 2) } }
        assertNull(f.client.change(before, GoalAction.Clear).goal)
        assertNull(f.client.read().goal)
        assertEquals("goals/clear", f.writes.single().first)
        assertEquals(Json.parseToJsonElement("""{"agentId":"s","ref":{"id":"g","revision":1}}"""), f.writes.single().second)
        f.projected = f.goal(id = "replacement")
        assertEquals("replacement", f.client.read().goal?.ref?.id)
    }

    @Test fun refusesChangedReferenceRetiredLoginAndWrongAcknowledgement() = runBlocking {
        val f = ProgressFixture()
        val original = f.client.read().goal!!
        f.projected = f.goal(id = "different")
        assertTrue(runCatching { f.client.change(original, GoalAction.Clear) }.isFailure)
        assertEquals(0, f.writes.size)
        f.projected = f.goal()
        f.onWrite = { f.goal(id = "wrong", revision = 2, phase = "paused") }
        assertTrue(runCatching { f.client.change(original, GoalAction.Pause) }.isFailure)
        assertEquals(1, f.writes.size)
        f.current = false
        assertTrue(runCatching { f.client.change(original, GoalAction.Pause) }.isFailure)
        f.current = true
        assertFalse(f.client.writable)
        assertEquals(1, f.writes.size)
    }

    @Test fun pauseIsSingleFlightAndResumeReadsBackArmedActivation() = runBlocking {
        val f = ProgressFixture()
        val original = f.client.read().goal!!
        val started = CompletableDeferred<Unit>()
        val reply = CompletableDeferred<JsonObject>()
        f.onWrite = { started.complete(Unit); reply.await() }
        val first = async { f.client.change(original, GoalAction.Pause) }
        withTimeout(4000) { started.await() }
        try {
            assertTrue(runCatching { f.client.change(original, GoalAction.Clear) }.isFailure)
        } finally {
            reply.complete(f.goal(revision = 2, phase = "paused"))
        }
        val paused = first.await().goal!!
        assertEquals("paused", paused.phase)
        assertEquals(1, f.writes.size)
        f.onWrite = { f.goal(revision = 3).also { f.live = it } }
        val resumed = f.client.change(paused, GoalAction.Resume).goal!!
        assertEquals("armed", resumed.activation)
        assertEquals("goals/resume", f.writes.last().first)
        assertEquals(2, f.writes.size)
    }

    @Test fun staleProjectionOrLostOwnerDuringConfirmationNeverCompletesAgainstAnotherSession() = runBlocking {
        val f = ProgressFixture()
        val shown = f.client.read().goal!!
        f.onWrite = {
            f.projected = f.goal(id = "replacement")
            f.goal(revision = 2, phase = "paused")
        }
        assertTrue(runCatching { f.client.change(shown, GoalAction.Pause) }.isFailure)
        assertEquals("replacement", f.client.read().goal?.ref?.id)
        f.projected = f.goal()
        f.onWrite = { f.current = false; f.goal(revision = 2, phase = "paused") }
        assertTrue(runCatching { f.client.change(shown, GoalAction.Pause) }.isFailure)
        assertEquals(2, f.writes.size)
    }

    @Test fun targetedControlChangesOnlyAndLocalizedRefusals() {
        fun affects(raw: String) = affectsProgress(Json.parseToJsonElement(raw).jsonObject, "s")
        assertTrue(affects("""{"type":"baseline"}"""))
        assertTrue(affects("""{"sessionId":"s","changes":[{"key":"goal"}]}"""))
        assertTrue(affects("""{"sessionId":"s","key":"todos"}"""))
        assertFalse(affects("""{"sessionId":"other","key":"plan"}"""))
        assertFalse(affects("""{"sessionId":"s","key":"title"}"""))
        val error = DshRemoteException("GOAL_STALE_REVISION", "sensitive host detail")
        assertEquals("没能暂停：目标刚有变化，再试一次", error.progressMessage(L10n.of(L10nLocale.Zh), GoalAction.Pause))
    }
}

private class ProgressFixture : DshCarrier {
    override val kind = "fixture"
    var current = true
    val client = SessionProgressClient(PresetHost(this) { current }, "s")
    var live = goal()
    var projected = live
    var readActivation = true
    var projectionReads = 0
    var activationReads = 0
    val writes = mutableListOf<Pair<String, JsonObject>>()
    var onWrite: suspend () -> JsonObject = { error("Unexpected write") }

    fun goal(id: String = "g", revision: Int = 1, text: String = "first", phase: String = "active",
             activation: String = "armed") = buildJsonObject {
        put("id", id)
        put("revision", revision)
        put("objective", text)
        put("phase", phase)
        put("activation", activation)
    }

    override fun allowsEndpoint(endpoint: String) = endpoint != "goals/get" || readActivation

    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        val response = when (endpoint) {
            "session/projections" -> {
                assertEquals(Json.parseToJsonElement("""{"request":{"sessionId":"s"}}"""), args)
                buildJsonObject {
                    put("asOfSeq", ++projectionReads)
                    putJsonObject("values") {
                        putJsonObject("goal") { put("goal", projected); put("roundsStarted", 1) }
                    }
                }
            }
            "goals/get" -> {
                assertEquals(Json.parseToJsonElement("""{"agentId":"s"}"""), args)
                activationReads++
                live
            }
            else -> {
                writes.add(endpoint to args)
                onWrite()
            }
        }
        return DshRpcResult.Ok(response)
    }

    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No main chat subscription")
}
