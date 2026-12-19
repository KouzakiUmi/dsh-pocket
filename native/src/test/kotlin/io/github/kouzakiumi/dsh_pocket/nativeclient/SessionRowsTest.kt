package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Bounded native row projection over the same SessionFollow/ChatTranscript fold. */
class SessionRowsTest {
    private fun event(seq: Int, type: String, data: JSONObject): JSONObject = JSONObject()
        .put("type", "event")
        .put(
            "event",
            JSONObject().put("type", type).put("seq", seq).put("time", 1_000L + seq).put("data", data),
        )

    private fun user(seq: Int, text: String): JSONObject = event(
        seq,
        "user/message",
        JSONObject()
            .put("id", "u$seq")
            .put("role", "user")
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            .put("source", JSONObject().put("kind", "user")),
    )

    private fun snapshot(vararg records: JSONObject, revision: Int = 0): JSONObject = JSONObject()
        .put("type", "snapshot")
        .put("header", JSONObject().put("id", "s").put("createdAt", 0))
        .put("cursor", records.size - 1)
        .put("records", JSONArray().also { array -> records.forEach(array::put) })
        .put("hasMore", false)
        .put("assistantStream", JSONObject().put("revision", revision))

    private fun stream(frame: JSONObject): JSONObject = JSONObject()
        .put("type", "assistant-stream")
        .put("frame", frame)

    private fun chunk(revision: Int, index: Int, chunk: JSONObject): JSONObject = stream(
        JSONObject()
            .put("type", "chunk")
            .put("attemptId", "draft")
            .put("revision", revision)
            .put("index", index)
            .put("chunk", chunk),
    )

    private fun follow(records: List<JSONObject>): SessionFollow {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(*records.toTypedArray())))
        return follow
    }

    private fun rows(follow: SessionFollow): Map<String, Any> =
        SessionRows.snapshot(7, "s", follow.transcript, follow.revision ?: 0)

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any>.items(): List<Map<String, Any?>> = get("items") as List<Map<String, Any?>>

    @Test
    fun projectsAllDurableTypesAndTheLiveDraftTailInOrder() {
        val signature = JSONObject().put("v", 1).put("phase", "final_answer").put("id", "final").toString()
        val assistantData = JSONObject()
            .put("turn", 1)
            .put("step", 1)
            .put(
                "message",
                JSONObject()
                    .put("id", "message")
                    .put("role", "assistant")
                    .put(
                        "content",
                        JSONArray()
                            .put(JSONObject().put("type", "text").put("text", "answer"))
                            .put(JSONObject().put("type", "reasoning").put("text", "reason"))
                            .put(
                                JSONObject().put("type", "tool-call")
                                    .put("id", "call").put("name", "read").put("arguments", "{}"),
                            ),
                    )
                    .put(
                        "source",
                        JSONObject().put("kind", "model").put("model", "model-a").put(
                            "replayState",
                            JSONObject().put(
                                "response",
                                JSONObject().put("kind", "pi-ai").put("version", 2),
                            ).put(
                                "blocks",
                                JSONArray()
                                    .put(JSONObject().put("type", "text").put("textSignature", signature))
                                    .put(JSONObject().put("type", "reasoning"))
                                    .put(JSONObject().put("type", "toolCall")),
                            ),
                        ),
                    ),
            )
        val records = listOf(
            user(0, "hello"),
            event(1, "assistant/message", assistantData),
            event(2, "tool/call", JSONObject().put("turn", 1).put("step", 1)
                .put("callId", "call").put("name", "read").put("arguments", "{}")),
            event(
                3,
                "tool/result",
                JSONObject().put("turn", 1).put("step", 1).put(
                    "message",
                    JSONObject().put("id", "result").put("role", "tool").put("toolCallId", "call")
                        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "done"))),
                ),
            ).let { result ->
                // The result's source event identifies the dispatched call.
                JSONObject(result.toString()).put("sourceEventSeqs", JSONArray().put(2))
            },
            event(4, "turn/end", JSONObject().put("turn", 1)
                .put("reason", JSONObject().put("kind", "aborted"))),
        )
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(*records.toTypedArray())))
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(stream(JSONObject().put("type", "start").put("attemptId", "draft")
                .put("revision", 1).put("turn", 2).put("step", 1).put("startedAfterSeq", 4))),
        )
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(2, 0, JSONObject().put("type", "text-delta").put("index", 0).put("text", "draft"))),
        )
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(3, 1, JSONObject().put("type", "reasoning-delta").put("index", 1).put("text", "think"))),
        )
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(4, 2, JSONObject().put("type", "tool-call-delta").put("index", 2)
                .put("id", "draft-call").put("name", "write").put("argumentsDelta", "{\"x\":"))),
        )

        val rows = rows(follow)
        assertEquals(7, rows["generation"])
        assertEquals("s", rows["session"])
        assertEquals(4, rows["cursor"])
        assertEquals(4, rows["revision"])
        assertEquals(4, rows["durableLength"])
        assertEquals(false, rows["truncated"])
        val items = rows.items()
        assertEquals(listOf("user", "assistant", "tool", "notice", "assistant", "tool"), items.map { it["type"] })
        assertEquals(listOf("u0", "m1.1", "tool-call:2:call", "n4", "m2.1", "tdraft-call"), items.map { it["key"] })
        assertEquals("hello", items[0]["text"])
        assertEquals("user", items[0]["sourceKind"])
        assertEquals(1_000L, items[0]["time"])
        assertEquals("a1", items[1]["id"])
        assertEquals("answer", items[1]["text"])
        assertEquals("reason", items[1]["reasoning"])
        assertEquals(true, items[1]["isFinalAnswer"])
        assertEquals("model-a", items[1]["model"])
        assertEquals(false, items[1]["streaming"])
        assertEquals("call", items[2]["callId"])
        assertEquals("SUCCEEDED", items[2]["status"])
        assertEquals("done", items[2]["resultText"])
        assertEquals(1, items[2]["seq"])
        assertEquals("aborted", items[3]["kind"])
        assertEquals("Stopped", items[3]["text"])
        assertEquals("ddraft", items[4]["id"])
        assertEquals(true, items[4]["streaming"])
        assertEquals("think", items[4]["reasoning"])
        assertEquals("STREAMING", items[5]["status"])
        assertEquals("{\"x\":", items[5]["arguments"])
        assertThrows(UnsupportedOperationException::class.java) { (rows["items"] as MutableList<*>).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (items[0] as MutableMap<String, Any?>).clear() }
    }

    @Test
    fun emptySessionHasAnEmptyWindowAndZeroDurableLength() {
        val rows = rows(follow(emptyList()))
        assertEquals(-1, rows["cursor"])
        assertEquals(0, rows["revision"])
        assertEquals(0, rows["durableLength"])
        assertEquals(false, rows["truncated"])
        assertTrue(rows.items().isEmpty())
    }

    @Test
    fun rowLimitDropsOldestRowsAndKeepsTheOriginalDurableLength() {
        val rows = rows(follow((0..500).map { user(it, "row $it") }))
        assertEquals(500, rows.items().size)
        assertEquals(501, rows["durableLength"])
        assertEquals(true, rows["truncated"])
        assertEquals("u1", rows.items().first()["key"])
        assertEquals("u500", rows.items().last()["key"])
    }

    @Test
    fun utf16LimitDropsTheOldestRowsWithoutSplittingText() {
        val rows = rows(follow(listOf(user(0, "a".repeat(100_000)), user(1, "b".repeat(100_000)), user(2, "c".repeat(100_000)))))
        assertEquals(2, rows.items().size)
        assertEquals(3, rows["durableLength"])
        assertEquals(true, rows["truncated"])
        assertEquals("u1", rows.items().first()["key"])
        assertEquals(100_000, (rows.items().first()["text"] as String).length)

        val oversized = rows(follow(listOf(user(0, "x".repeat(SessionRows.MAX_UTF16)))))
        assertTrue(oversized.items().isEmpty())
        assertEquals(1, oversized["durableLength"])
        assertEquals(true, oversized["truncated"])
    }

    @Test
    fun closedOrUnsubscribedTransportReadReturnsNullWithoutWireSideEffects() {
        MockWebServer().use { server ->
            val transport = SessionTransport(server.url("/").toString(), onPublish = {})
            transport.use {
                val unsubscribed = CountDownLatch(1)
                var missing: SessionWatch? = SessionWatch("s")
                it.readRows(SessionWatch("s")) { watch -> missing = watch; unsubscribed.countDown() }
                assertTrue(unsubscribed.await(5, TimeUnit.SECONDS))
                assertNull(missing)
                assertEquals(0, server.requestCount)
                it.close()
                val closed = CountDownLatch(1)
                var retired: SessionWatch? = SessionWatch("s")
                it.readRows(SessionWatch("s")) { watch -> retired = watch; closed.countDown() }
                assertTrue(closed.await(5, TimeUnit.SECONDS))
                assertNull(retired)
                assertEquals(0, server.requestCount)
            }
        }
    }

    @Test
    fun queuedReadStillCompletesWhenCloseRunsBeforeTheQueueIsReleased() {
        MockWebServer().use { server ->
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            val transport = SessionTransport(
                server.url("/").toString(),
                onConnectionStarted = {
                    started.countDown()
                    release.await(5, TimeUnit.SECONDS)
                },
                onPublish = {},
            )
            transport.use {
                val watch = SessionWatch("s")
                it.subscribe(watch)
                assertTrue(started.await(5, TimeUnit.SECONDS))
                val completed = CountDownLatch(1)
                var result: SessionWatch? = SessionWatch("s")
                it.readRows(watch) { read -> result = read; completed.countDown() }
                it.close()
                release.countDown()
                assertTrue(completed.await(5, TimeUnit.SECONDS))
                assertNull(result)
                assertEquals(0, server.requestCount)
            }
        }
    }
}
