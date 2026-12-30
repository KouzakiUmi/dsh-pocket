package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSocketChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.*
import org.junit.Test

class AgentChannelCacheTest {
    /** Distinct but structurally equal connections must never exchange channel labels. */
    private class Host(val read: suspend (Int) -> String) : DshCarrier {
        override val kind = "test"
        val calls = AtomicInteger()
        @Volatile var allowed = true
        override fun equals(other: Any?) = other is Host
        override fun hashCode() = 1
        override fun allowsEndpoint(endpoint: String) = allowed
        override suspend fun openLink(options: DshMuxOptions): Nothing = error("Directory reads are unary")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            check(args.getValue("request").jsonObject.getValue("op").jsonPrimitive.content == "channels")
            val label = read(calls.incrementAndGet())
            return DshRpcResult.Ok(buildJsonObject {
                put("ok", true)
                putJsonObject("result") {
                    putJsonArray("channels") { addJsonObject { put("id", "a"); put("name", label) } }
                }
            })
        }
    }

    private fun label(result: AgentChannels?) = (result as AgentChannels.Ready).data.rows.single().name

    @Test fun revalidationSharesAReadOnlyPreviewUntilTheHostAnswersOrRevokesIt(): Unit = runBlocking {
        withTimeout(5_000) {
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val host = Host {
                when (it) {
                    1 -> "original"
                    2 -> {
                        started.complete(Unit)
                        finish.await()
                        throw DshRemoteException("agent-backends/failed", "private")
                    }
                    3 -> throw DshRemoteException("agent-backends/forbidden", "private")
                    else -> "new"
                }
            }
            val detail = AgentSocketChannel(host)
            val login = AgentSocketChannel(host)
            try {
                val grant = agentChannelGrant(detail)
                val initial = loadAgentChannels(detail) as AgentChannels.Ready
                leaveChannelManager(login)
                val first = async(start = CoroutineStart.UNDISPATCHED) { loadAgentChannels(detail) }
                started.await()
                val second = async(start = CoroutineStart.UNDISPATCHED) { loadAgentChannels(login) }
                assertEquals(initial.copy(check = ChannelCheck.Checking), displayedAgentChannels(login))
                assertNull(peekAgentChannels(detail))
                finish.complete(Unit)
                assertSame(AgentChannels.Failed, first.await())
                assertSame(AgentChannels.Failed, second.await())
                assertEquals(initial.copy(check = ChannelCheck.Failed), displayedAgentChannels(detail))
                assertNull(peekAgentChannels(login))
                assertEquals(2, host.calls.get())
                assertSame(grant, agentChannelGrant(login))
                assertSame(AgentChannels.Failed, loadAgentChannels(login, force = true))
                assertSame(AgentChannels.Failed, displayedAgentChannels(detail))
                assertNotSame(grant, agentChannelGrant(detail))
                assertEquals("new", label(loadAgentChannels(detail)))
                retireAgentChannels(host)
                assertSame(AgentChannels.Loading, displayedAgentChannels(login))
            } finally {
                finish.complete(Unit)
                detail.close()
                login.close()
            }
        }
    }

    @Test fun verifiedManagerChangesWinOverOldReadsButNeverAReplacementLogin(): Unit = runBlocking {
        withTimeout(5_000) {
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<String>()
            val host = Host {
                if (it == 2) {
                    started.complete(Unit)
                    finish.await()
                } else "route $it"
            }
            val detail = AgentSocketChannel(host)
            val manager = AgentSocketChannel(host)
            try {
                val before = (loadAgentChannels(detail) as AgentChannels.Ready).data
                val old = async(start = CoroutineStart.UNDISPATCHED) { loadAgentChannels(detail, force = true) }
                started.await()
                val edit = ChannelPublication(manager)
                edit.committed()
                assertNull(peekAgentChannels(detail))
                val after = before.copy(rows = listOf(before.rows.single().copy(name = "chosen")))
                edit.verified(after)
                leaveChannelManager(manager)
                finish.complete("late")
                assertSame(AgentChannels.Failed, old.await())
                assertEquals("chosen", label(loadAgentChannels(detail)))
                assertEquals(2, host.calls.get())
                val previousGrant = ChannelPublication(manager)
                retireAgentChannels(host)
                assertEquals("route 3", label(loadAgentChannels(detail)))
                previousGrant.committed()
                previousGrant.verified(before)
                assertEquals("route 3", label(peekAgentChannels(detail)))
            } finally {
                finish.complete("late")
                detail.close()
                manager.close()
            }
        }
    }

    @Test fun pagesShareOnlyOneConnectionAndHonorManagerExitAndReauthorization(): Unit = runBlocking {
        val host = Host { "A$it" }
        val other = Host { "B$it" }
        val login = AgentSocketChannel(host)
        val manager = AgentSocketChannel(host)
        val replacement = AgentSocketChannel(other)
        try {
            assertEquals("A1", label(loadAgentChannels(login)))
            assertEquals("A1", label(loadAgentChannels(manager, detection = 1)))
            assertEquals(1, host.calls.get())
            assertNull(peekAgentChannels(replacement))
            assertEquals("B1", label(loadAgentChannels(replacement)))
            invalidateAgentChannels(manager)
            assertNull(peekAgentChannels(login))
            assertEquals("A2", label(loadAgentChannels(login)))
            assertEquals("B1", label(peekAgentChannels(replacement)))
            assertSame(AgentChannels.Failed, loadAgentChannels(manager) { false })
            host.allowed = false
            assertNull(peekAgentChannels(login))
            assertSame(AgentChannels.Failed, loadAgentChannels(manager, force = true))
            assertEquals(2, host.calls.get())
            retireAgentChannels(host)
            host.allowed = true
            assertNull(peekAgentChannels(manager))
            assertEquals("A3", label(loadAgentChannels(login)))
            login.close()
            assertNull(peekAgentChannels(login))
            assertEquals("A3", label(loadAgentChannels(manager)))
            assertEquals(3, host.calls.get())
        } finally {
            login.close()
            manager.close()
            replacement.close()
        }
    }

    @Test fun forcedReadsShareARequestButNeverAcceptAnOlderResult(): Unit = runBlocking {
        withTimeout(5_000) {
            val started = List(3) { CompletableDeferred<Unit>() }
            val finish = List(3) { CompletableDeferred<String>() }
            val host = Host { index ->
                started[index - 1].complete(Unit)
                finish[index - 1].await()
            }
            val first = AgentSocketChannel(host)
            val second = AgentSocketChannel(host)
            try {
                val old = async(start = CoroutineStart.UNDISPATCHED) { loadAgentChannels(first, detection = 1) }
                started[0].await()
                val forced = async(start = CoroutineStart.UNDISPATCHED) { loadAgentChannels(second, true, 1) }
                started[1].await()
                val latest = async(start = CoroutineStart.UNDISPATCHED) { loadAgentChannels(first, true, 2) }
                started[2].await()
                val joined = async(start = CoroutineStart.UNDISPATCHED) { loadAgentChannels(second, true, 2) }
                finish[2].complete("selected")
                assertEquals("selected", label(joined.await()))
                assertEquals("selected", label(latest.await()))
                finish[1].complete("prior")
                finish[0].complete("original")
                assertSame(AgentChannels.Failed, forced.await())
                assertSame(AgentChannels.Failed, old.await())
                assertEquals("selected", label(peekAgentChannels(second)))
                assertEquals("selected", label(loadAgentChannels(first, detection = 2)))
                assertEquals(3, host.calls.get())
            } finally {
                first.close()
                second.close()
            }
        }
    }

    @Test fun onlyACurrentReaderMayPublishAfterAnAwait(): Unit = runBlocking {
        withTimeout(5_000) {
            val started = List(3) { CompletableDeferred<Unit>() }
            val finish = List(3) { CompletableDeferred<String>() }
            val host = Host { index ->
                started[index - 1].complete(Unit)
                finish[index - 1].await()
            }
            val first = AgentSocketChannel(host)
            val second = AgentSocketChannel(host)
            try {
                var current = true
                val retired = async(start = CoroutineStart.UNDISPATCHED) { loadAgentChannels(first) { current } }
                started[0].await()
                current = false
                finish[0].complete("retired")
                assertSame(AgentChannels.Failed, retired.await())
                assertNull(peekAgentChannels(second))
                val oldGrant = async(start = CoroutineStart.UNDISPATCHED) { loadAgentChannels(first) }
                started[1].await()
                retireAgentChannels(host)
                val leaving = async(start = CoroutineStart.UNDISPATCHED) { loadAgentChannels(first) }
                started[2].await()
                val staying = async(start = CoroutineStart.UNDISPATCHED) { loadAgentChannels(second) }
                leaving.cancelAndJoin()
                finish[2].complete("fresh")
                assertEquals("fresh", label(staying.await()))
                finish[1].complete("old grant")
                assertSame(AgentChannels.Failed, oldGrant.await())
                assertEquals("fresh", label(peekAgentChannels(second)))
                assertEquals(3, host.calls.get())
            } finally {
                first.close()
                second.close()
            }
        }
    }

    @Test fun aSurvivingPageCanFinishAfterTheOriginalSocketCloses(): Unit = runBlocking {
        withTimeout(5_000) {
            val started = CompletableDeferred<Unit>()
            val never = CompletableDeferred<String>()
            val host = Host {
                if (it == 1) {
                    started.complete(Unit)
                    never.await()
                } else "still here"
            }
            val login = AgentSocketChannel(host)
            val details = AgentSocketChannel(host)
            try {
                val first = async(start = CoroutineStart.UNDISPATCHED) { loadAgentChannels(login) }
                started.await()
                val second = async(start = CoroutineStart.UNDISPATCHED) { loadAgentChannels(details) }
                login.close()
                assertSame(AgentChannels.Failed, first.await())
                assertEquals("still here", label(second.await()))
                assertEquals("still here", label(peekAgentChannels(details)))
                assertEquals(2, host.calls.get())
            } finally {
                login.close()
                details.close()
            }
        }
    }
}
