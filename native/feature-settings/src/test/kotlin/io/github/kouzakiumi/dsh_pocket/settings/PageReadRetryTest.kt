package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PageReadRetryTest {
    private class Agent : AgentChannel {
        val attempts = mutableMapOf<String, Int>()
        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
            val count = (attempts[op] ?: 0) + 1
            attempts[op] = count
            if (count == 1) throw DshRemoteException("agent-backends/not-ready", "cold")
            return when (op) {
                "list" -> buildJsonObject {
                    putJsonArray("backends") {
                        addJsonObject { put("id", "claude"); put("label", "Claude"); put("installed", true) }
                    }
                    putJsonArray("live") {}
                }
                "agy-settings" -> buildJsonObject {
                    check(args.isEmpty())
                    putJsonObject("orchestrator") { put("planner", "a"); put("executor", "b") }
                    put("useG1Credits", false)
                }
                "agy-models" -> buildJsonObject {
                    putJsonArray("models") { addJsonObject { put("id", "a"); put("label", "A") } }
                }
                "settings" -> buildJsonObject {
                    check(args.isEmpty())
                    put("idleMinutes", 30)
                    put("maxLive", 4)
                }
                else -> error(op)
            }
        }
    }

    @Test fun recoveredDetectionCannotAutoSelect(): Unit = runBlocking(HostReadDelay {}) {
        val agent = Agent()
        val controller = AgentSettingsController(agent, "en", null, this)
        controller.select("claude")
        assertNull(controller.detectInitialChoice("claude"))
        yield()
        assertEquals(AgentSettingsPhase.Ready, controller.state.value.phase)
        assertEquals(30, controller.state.value.limits?.idleMinutes)
        assertEquals(mapOf("list" to 2, "settings" to 2), agent.attempts)
    }

    @Test fun leavingDuringStartupDoesNotPublishAnErrorOrRetry(): Unit = runBlocking {
        var live = true
        val agent = Agent()
        val controller = AgentSettingsController(agent, "en", null,
            CoroutineScope(coroutineContext + HostReadDelay { live = false }))
        controller.pageCurrent = { live }
        controller.load()
        val pending = controller.state.value
        yield()
        assertEquals(mapOf("list" to 1), agent.attempts)
        assertEquals(pending, controller.state.value)
    }

    @Test fun retiredDetailCanReopenWithTheSameDetection(): Unit = runBlocking {
        val agent = Agent()
        lateinit var controller: AgentSettingsController
        var leaving = true
        val scope = CoroutineScope(coroutineContext + HostReadDelay {
            if (leaving) controller.leaveAgyDetail()
        })
        controller = AgentSettingsController(agent, "en", null, scope)
        controller.loadAgyConfig(detection = 1)
        yield()
        assertNull(controller.state.value.agySettings)
        assertNull(controller.state.value.agyCatalog)
        assertTrue(controller.needsAgyLoad(1))
        leaving = false
        controller.loadAgyConfig(detection = 1)
        yield()
        assertNotNull(controller.state.value.agySettings)
        assertNotNull(controller.state.value.agyCatalog)
        assertFalse(controller.needsAgyLoad(1))
    }

    @Test fun workspacePreservesFailureCodesAndBoundsRetries(): Unit = runBlocking {
        val waits = mutableListOf<Long>()
        withContext(HostReadDelay { waits.add(it) }) {
            val cold = WorkspacePage.Failed("gateway/not-ready")
            assertEquals(cold, readWorkspacePage({ true }) { cold })
            assertEquals(listOf(250L, 750L, 1500L, 2500L), waits)
            waits.clear()
            val denied = WorkspacePage.Failed("unauthorized")
            assertEquals(denied, readWorkspacePage({ true }) { denied })
            assertTrue(waits.isEmpty())
            var live = true
            val result = runCatching {
                readWorkspacePage({ live }) {
                    live = false
                    WorkspacePage.Changed
                }
            }
            assertTrue(result.exceptionOrNull() is DshClosedException)
        }
    }
}
