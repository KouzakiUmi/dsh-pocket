package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorktreeLogicTest {
    private class Carrier : DshCarrier {
        override val kind = "fixture"
        var enabled = true
        var allowed = true
        var revisitFails = false
        var revisits = 0
        val reads = mutableListOf<JsonObject>()
        var reply: (JsonObject) -> String = { "null" }

        override fun allowsEndpoint(endpoint: String) = allowed
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected link")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            val raw = when (endpoint) {
                "pluginManager/listBundles" -> """[{"name":"forge","enabled":$enabled,
                    "rows":[{"moduleName":"$WORKTREE_UI_MODULE"}]}]"""
                "worktreeUi/worktreeCleanup" -> {
                    reads.add(args)
                    reply(args)
                }
                "worktreeUi/revisit" -> {
                    revisits++
                    if (revisitFails) throw DshProtocolException("stale")
                    "null"
                }
                else -> error(endpoint)
            }
            return DshRpcResult.Ok(Json.parseToJsonElement(raw))
        }
    }

    @Test fun cleanupReadsOnlyScheduledRevisionAndReportsOnlyFailed(): Unit = runBlocking {
        val carrier = Carrier()
        carrier.reply = { args ->
            if ("revision" !in args) """{"revision":17,"status":"scheduled"}"""
            else """{"revision":17,"status":"failed"}"""
        }
        assertTrue(trackWorktreeCleanup(carrier, setOf("s")) { true })
        assertEquals(listOf(
            Json.parseToJsonElement("""{"sessionId":"s"}"""),
            Json.parseToJsonElement("""{"sessionId":"s","revision":17}"""),
        ), carrier.reads)
        for (status in listOf("scheduled", "done", "unknown", "failed")) {
            carrier.reads.clear()
            carrier.reply = { """{"revision":3,"status":"$status"}""" }
            assertEquals(status == "failed", trackWorktreeCleanup(carrier, setOf("s")) { true })
            assertEquals(if (status == "scheduled") 2 else 1, carrier.reads.size)
        }
    }

    @Test fun invalidReceiptsAndMissingCapabilitiesAreSkipped(): Unit = runBlocking {
        val carrier = Carrier()
        val client = WorktreeClient(PresetHost(carrier) { true }, "s")
        for (raw in listOf("null", "[]", "{}", """{"revision":1}""", """{"status":"failed"}""",
            """{"revision":1,"status":false}""", """{"revision":"1","status":"failed"}""",
            """{"revision":1.5,"status":"failed"}""")) {
            carrier.reply = { raw }
            assertNull(client.worktreeCleanup("s"))
        }
        carrier.reads.clear()
        carrier.allowed = false
        assertFalse(trackWorktreeCleanup(carrier, setOf("s")) { true })
        carrier.allowed = true
        carrier.enabled = false
        assertFalse(trackWorktreeCleanup(carrier, setOf("s")) { true })
        carrier.enabled = true
        assertFalse(trackWorktreeCleanup(carrier, setOf("s")) { false })
        assertFalse(trackWorktreeCleanup(null, setOf("s")) { true })
        assertTrue(carrier.reads.isEmpty())
        var owned = true
        carrier.reply = {
            owned = false
            """{"revision":2,"status":"scheduled"}"""
        }
        assertFalse(trackWorktreeCleanup(carrier, setOf("s")) { owned })
        assertEquals(1, carrier.reads.size)
    }

    @Test fun unavailableReceiptDoesNotHideAnotherFailure(): Unit = runBlocking {
        val carrier = Carrier()
        carrier.reply = {
            if (it["sessionId"] == JsonPrimitive("a")) throw DshProtocolException("unavailable")
            """{"revision":2,"status":"failed"}"""
        }
        assertFalse(trackWorktreeCleanup(carrier, setOf("a")) { true })
        assertTrue(trackWorktreeCleanup(carrier, setOf("a", "b")) { true })
        assertEquals(3, carrier.reads.size)
    }

    @Test(timeout = 5000) fun sheetAndResumeRefreshOneWatchUntilInvalidation(): Unit = runBlocking {
        val carrier = Carrier()
        val client = WorktreeClient(PresetHost(carrier) { true }, "s")
        val state = WorktreeReading(Json.parseToJsonElement("""{"checkout":{},"worktree":{"missing":{}}}""").jsonObject)
        var follows = 0
        var cancelled = 0
        val tree = WorktreeSession(client, this, follow = { update ->
            assertEquals(follows, cancelled)
            follows++
            update(state)
            try { awaitCancellation() } finally { cancelled++ }
        })
        val job = launch { tree.watch() }
        try {
            while (tree.reading == null) yield()
            tree.open()
            tree.open()
            yield()
            assertTrue(tree.opened)
            tree.close()
            tree.revisit()
            yield()
            assertEquals(2, carrier.revisits)
            assertEquals(1, follows)
            assertEquals(0, cancelled)
            assertSame(state, tree.reading)
            carrier.revisitFails = true
            tree.open()
            while (follows < 2) yield()
            assertEquals(1, cancelled)
            assertSame(state, tree.reading)
        } finally {
            job.cancelAndJoin()
        }
        assertEquals(2, cancelled)
    }
}
