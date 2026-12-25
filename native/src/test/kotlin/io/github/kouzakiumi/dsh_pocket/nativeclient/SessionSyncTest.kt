package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Event buffering and lossless sync projection over the real follow fold. */
class SessionSyncTest {
    private fun event(seq: Int, data: JSONObject = JSONObject().put("value", seq)): JSONObject = JSONObject()
        .put("type", "event")
        .put(
            "event",
            JSONObject().put("type", "test/$seq").put("seq", seq).put("time", 1_000L + seq)
                .put("data", data).put("sourceEventSeqs", JSONArray().put(seq)),
        )

    private fun snapshot(
        vararg records: JSONObject,
        cursor: Int = records.size - 1,
        hasMore: Boolean = true,
    ): JSONObject = JSONObject()
        .put("type", "snapshot")
        .put("header", JSONObject().put("id", "s").put("title", "kept"))
        .put("cursor", cursor)
        .put("hasMore", hasMore)
        .put("projections", JSONObject().put("title", "projection"))
        .put("records", JSONArray().also { array -> records.forEach(array::put) })
        .put("assistantStream", JSONObject().put("revision", 7))

    private fun follow(): SessionFollow = SessionFollow("s").also { follow ->
        assertEquals(SessionFollow.Result.APPLIED, follow.begin().accept(snapshot()))
    }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.events(): List<Map<String, Any?>> = get("events") as List<Map<String, Any?>>

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.snapshot(): Map<String, Any?> = get("snapshot") as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.draft(): Map<String, Any?> = get("draft") as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.assistantDisplay(): List<Map<String, Any?>> =
        get("assistantDisplay") as List<Map<String, Any?>>

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.messageLayout(): List<Map<String, Any?>> =
        get("messageLayout") as List<Map<String, Any?>>

    private fun assistantEvent(
        seq: Int,
        text: String,
        id: String = "m$seq",
        saidAtUtc: Long? = null,
        finalAnswer: Boolean = false,
        reasoning: String? = null,
        toolCall: Boolean = false,
        interrupted: Boolean = false,
    ): JSONObject {
        val source = JSONObject().put("kind", "model").apply {
            if (finalAnswer) {
                val signature = JSONObject().put("v", 1).put("phase", "final_answer").put("id", "final-$seq").toString()
                put(
                    "replayState",
                    JSONObject()
                        .put("response", JSONObject().put("kind", "pi-ai").put("version", 2))
                        .put("blocks", JSONArray().put(JSONObject().put("type", "text").put("textSignature", signature))),
                )
            }
        }
        val content = JSONArray().apply {
            if (text.isNotEmpty() || (reasoning == null && !toolCall)) {
                put(JSONObject().put("type", "text").put("text", text))
            }
            if (reasoning != null) put(JSONObject().put("type", "reasoning").put("text", reasoning))
            if (toolCall) {
                put(
                    JSONObject().put("type", "tool-call").put("id", "c$seq")
                        .put("name", "bash").put("arguments", "{}"),
                )
            }
        }
        val data = JSONObject().put("turn", 1).put("step", seq).put(
            "message",
            JSONObject().put("id", id).put("role", "assistant")
                .put("content", content)
                .put("source", source),
        ).apply {
            if (saidAtUtc != null) put("saidAtUtc", saidAtUtc)
            if (interrupted) put("interrupted", true)
        }
        return JSONObject().put("type", "event").put(
            "event",
            JSONObject().put("type", "assistant/message").put("seq", seq).put("time", 1_000L + seq).put("data", data),
        )
    }

    private fun userEvent(seq: Int, content: JSONArray, human: Boolean = true): JSONObject {
        val message = JSONObject().put("id", "user-$seq").put("role", "user")
            .put("source", JSONObject().put("kind", if (human) "user" else "peer"))
            .put("content", content)
        return JSONObject().put("type", "event").put(
            "event",
            JSONObject().put("type", "user/message").put("seq", seq).put("time", 1_000L + seq).put("data", message),
        )
    }

    private fun assistantContentEvent(seq: Int, content: JSONArray, id: String = "m$seq"): JSONObject {
        val data = JSONObject().put("turn", 1).put("step", seq).put(
            "message",
            JSONObject().put("id", id).put("role", "assistant").put("content", content)
                .put("source", JSONObject().put("kind", "model")),
        )
        return JSONObject().put("type", "event").put(
            "event",
            JSONObject().put("type", "assistant/message").put("seq", seq).put("time", 1_000L + seq).put("data", data),
        )
    }

    private fun toolResultEvent(seq: Int, content: JSONArray): JSONObject {
        val data = JSONObject().put("turn", 1).put("step", seq).put("callId", "call-$seq").put(
            "message",
            JSONObject().put("id", "tool-$seq").put("role", "tool").put("content", content)
                .put("source", JSONObject().put("kind", "tool")),
        )
        return JSONObject().put("type", "event").put(
            "event",
            JSONObject().put("type", "tool/result").put("seq", seq).put("time", 1_000L + seq).put("data", data),
        )
    }

    private fun textPart(text: String = "secret-text") = JSONObject().put("type", "text").put("text", text)

    @Test
    fun firstSnapshotIsAResyncBaselineAndAnEmptyIncrementalReadKeepsItsCursor() {
        val follow = follow()
        val baseline = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        assertEquals(true, baseline["baseline"])
        assertEquals(-1, baseline["cursor"])
        assertTrue(baseline.events().isEmpty())
        val snapshot = baseline.snapshot()
        assertEquals(true, snapshot["isResync"])
        assertEquals(true, snapshot["hasMore"])
        assertEquals("kept", (snapshot["header"] as Map<*, *>)["title"])
        assertEquals("projection", (snapshot["projections"] as Map<*, *>)["title"])
        assertEquals(7, ((snapshot["assistantStream"] as Map<*, *>)["revision"]))
        assertFalse((snapshot["assistantStream"] as Map<*, *>).containsKey("activeAttempt"))
        assertEquals(-1, baseline.draft()["durableCursor"])
        assertEquals(false, baseline.draft()["truncated"])
        assertTrue((baseline.draft()["items"] as List<*>).isEmpty())

        val empty = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        assertEquals(false, empty["baseline"])
        assertEquals(-1, empty["cursor"])
        assertNull(empty["snapshot"])
        assertTrue(empty.events().isEmpty())
    }

    @Test
    fun incrementalEventsRetainRawFieldsNestedNullsAndTheLastCursor() {
        val follow = follow()
        val epoch = follow.begin()
        // begin retires the previous epoch; establish the real baseline again.
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot()))
        val raw = event(0, JSONObject().put("nested", JSONArray().put(JSONObject.NULL).put("value")))
            .getJSONObject("event")
        val frame = JSONObject().put("type", "event").put("event", raw)
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(frame))
        val result = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        // The first read after this snapshot is a baseline, including its raw record.
        assertEquals(true, result["baseline"])
        val records = result.snapshot()["records"] as List<*>
        val record = records.single() as Map<*, *>
        val wire = record["event"] as Map<*, *>
        assertEquals(listOf(0), wire["sourceEventSeqs"])
        val data = wire["data"] as Map<*, *>
        val nested = data["nested"] as List<*>
        assertNull(nested[0])
        assertEquals("value", nested[1])

        val next = event(1)
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(next))
        val incremental = checkNotNull(follow.sync.read(0, follow.transcript, follow.revision, follow.ready))
        assertEquals(false, incremental["baseline"])
        assertEquals(1, incremental["cursor"])
        assertNull(incremental["snapshot"])
        val event = incremental.events().single()
        val expected = next.getJSONObject("event")
        assertEquals(expected.getInt("seq"), event["seq"])
        assertEquals(expected.getLong("time"), (event["time"] as Number).toLong())
        assertEquals(expected.getString("type"), event["type"])
        assertEquals(listOf(1), event["sourceEventSeqs"])
        assertEquals(mapOf("value" to 1), event["data"])
    }

    @Test
    fun explicitBaselineSnapshotsAnAdvancedCursorWhetherBufferedOrAlreadyDrained() {
        val follow = follow()
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(event(0), cursor = 0)))
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(event(1)))
        val buffered = checkNotNull(follow.sync.read(0, follow.transcript, follow.revision, follow.ready, requestBaseline = true))
        assertEquals(true, buffered["baseline"])
        assertEquals(1, buffered["cursor"])
        assertTrue(buffered.events().isEmpty())
        assertEquals(2, (buffered.snapshot()["records"] as List<*>).size)

        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(event(2)))
        val incremental = checkNotNull(follow.sync.read(1, follow.transcript, follow.revision, follow.ready))
        assertEquals(false, incremental["baseline"])
        assertEquals(2, incremental["cursor"])
        assertEquals(1, incremental.events().size)

        val drained = checkNotNull(follow.sync.read(1, follow.transcript, follow.revision, follow.ready, requestBaseline = true))
        assertEquals(true, drained["baseline"])
        assertEquals(2, drained["cursor"])
        assertTrue(drained.events().isEmpty())
        assertEquals(3, (drained.snapshot()["records"] as List<*>).size)
    }

    @Test
    fun gapsAheadBehindAndRepeatedOldCursorsRequestAFreshBaseline() {
        val follow = follow()
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(event(0), cursor = 0)))
        val first = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        assertEquals(true, first["baseline"])

        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(event(1)))
        val ahead = checkNotNull(follow.sync.read(2, follow.transcript, follow.revision, follow.ready))
        assertEquals(true, ahead["baseline"])
        assertEquals(1, ahead["cursor"])
        assertTrue(ahead.events().isEmpty())

        val repeated = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        assertEquals(true, repeated["baseline"])
        val records = repeated.snapshot()["records"] as List<*>
        assertEquals(2, records.size)
    }

    @Test
    fun reconnectsDiscardBufferedEventsAndMarkTheNextReadAsBaseline() {
        val follow = follow()
        val first = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, first.accept(snapshot(event(0), cursor = 0)))
        assertEquals(SessionFollow.Result.APPLIED, first.accept(event(1)))
        val second = follow.begin()
        assertEquals(
            SessionFollow.Result.APPLIED,
            second.accept(snapshot(*(0..5).map { event(it) }.toTypedArray(), cursor = 5)),
        )
        val result = checkNotNull(follow.sync.read(1, follow.transcript, follow.revision, follow.ready))
        assertEquals(true, result["baseline"])
        assertEquals(5, result["cursor"])
        assertTrue(result.events().isEmpty())
        assertEquals(6, (result.snapshot()["records"] as List<*>).size)
    }

    @Test
    fun eventCountOverflowFallsBackToBaselineAndThenRecovers() {
        val follow = follow()
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(hasMore = false)))
        checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        repeat(SessionSync.MAX_EVENTS + 1) { seq ->
            assertEquals(SessionFollow.Result.APPLIED, epoch.accept(event(seq)))
        }
        val baseline = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        assertEquals(true, baseline["baseline"])
        assertEquals(SessionSync.MAX_EVENTS, baseline["cursor"])
        assertTrue(baseline.events().isEmpty())
        val records = baseline.snapshot()["records"] as List<*>
        assertEquals(SessionSync.MAX_BASELINE_EVENTS, records.size)
        val first = (records.first() as Map<*, *>)["event"] as Map<*, *>
        assertEquals(SessionSync.MAX_EVENTS - SessionSync.MAX_BASELINE_EVENTS + 1, first["seq"])
        assertEquals(true, baseline.snapshot()["hasMore"])

        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(event(SessionSync.MAX_EVENTS + 1)))
        val incremental = checkNotNull(
            follow.sync.read(SessionSync.MAX_EVENTS, follow.transcript, follow.revision, follow.ready),
        )
        assertEquals(false, incremental["baseline"])
        assertEquals(SessionSync.MAX_EVENTS + 1, incremental["cursor"])
        assertEquals(1, incremental.events().size)
    }

    @Test
    fun encodedByteOverflowFallsBackToBaseline() {
        val follow = follow()
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot()))
        checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(event(0, JSONObject().put("text", "x".repeat(SessionSync.MAX_BYTES)))),
        )
        val baseline = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        assertEquals(true, baseline["baseline"])
        assertEquals(0, baseline["cursor"])
        assertTrue(baseline.events().isEmpty())
    }

    @Test
    fun baselineByteWindowStopsBeforeOlderEventsAndMarksHistory() {
        val follow = follow()
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(hasMore = false)))
        val chunk = "x".repeat(16 * 1024)
        repeat(64) { seq ->
            assertEquals(SessionFollow.Result.APPLIED, epoch.accept(event(seq, JSONObject().put("text", chunk))))
        }
        val baseline = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        val records = baseline.snapshot()["records"] as List<*>
        assertTrue(records.isNotEmpty())
        assertTrue(records.size < 64)
        assertEquals(63, ((records.last() as Map<*, *>)["event"] as Map<*, *>)["seq"])
        assertEquals(true, baseline.snapshot()["hasMore"])
    }

    @Test
    fun unreadyFollowsCannotReadAndMapsAreCodecSafeAndImmutable() {
        assertNull(SessionFollow("s").sync.read(-1, ChatTranscript(), null, false))
        val follow = follow()
        val baseline = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        assertThrows(UnsupportedOperationException::class.java) {
            (baseline.snapshot() as MutableMap<String, Any?>).clear()
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (baseline.draft()["items"] as MutableList<*>).clear()
        }
    }

    // Detect an accidental read of the full UI list without adding production
    // instrumentation or relying on device-specific heap/timing assertions.
    private fun cachedItems(follow: SessionFollow): Any? =
        ChatTranscript::class.java.getDeclaredField("durableItems").apply {
            isAccessible = true
        }.get(follow.transcript)

    @Test
    fun messageLayoutUsesReturnedHumanAndAssistantPartsWithoutLeakingContent() {
        val image = JSONObject().put("type", "image").put(
            "attachment",
            JSONObject().put("attachmentId", "secret-image").put("mediaType", "image/png"),
        )
        val file = JSONObject().put("type", "file").put(
            "attachment",
            JSONObject().put("attachmentId", "secret-file").put("name", "secret-name"),
        )
        val toolCall = JSONObject().put("type", "tool-call").put("id", "secret-call")
            .put("name", "secret-tool").put("arguments", "secret-args")
        val allParts = JSONArray().apply {
            put(textPart())
            put(JSONObject().put("type", "reasoning").put("text", "secret-reasoning"))
            put(image)
            put(file)
            put(toolCall)
            put(JSONObject().put("type", "future-part").put("text", "secret-unknown"))
        }
        val records = listOf(
            userEvent(0, JSONArray().put(textPart()), human = false),
            userEvent(1, JSONArray().apply { put(textPart()); put(image); put(file) }),
            assistantContentEvent(2, allParts),
            assistantContentEvent(3, JSONArray().put(toolCall)),
            assistantContentEvent(4, JSONArray()),
            toolResultEvent(5, JSONArray().put(textPart())),
        )
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(*records.toTypedArray())))
        val baseline = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        val expected = listOf(
            mapOf("seq" to 1, "parts" to "tif"),
            mapOf("seq" to 2, "parts" to "trifcx"),
            mapOf("seq" to 3, "parts" to "c"),
        )
        assertEquals(expected, baseline.messageLayout())
        assertEquals(listOf(2), baseline.assistantDisplay().map { it["seq"] })
        assertNull(cachedItems(follow))
        baseline.messageLayout().forEach { assertEquals(setOf("seq", "parts"), it.keys) }
        val rendered = baseline.messageLayout().toString()
        for (secret in listOf("secret-text", "secret-image", "secret-file", "secret-name", "secret-call", "secret-tool", "secret-args", "secret-reasoning", "secret-unknown")) {
            assertFalse(rendered, rendered.contains(secret))
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (baseline.messageLayout() as MutableList<*>).clear()
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (baseline.messageLayout().first() as MutableMap<*, *>).clear()
        }

        val incrementalRecords = listOf(
            assistantContentEvent(6, JSONArray().put(textPart())),
            userEvent(7, JSONArray().put(textPart())),
            userEvent(8, JSONArray().put(textPart()), human = false),
            assistantContentEvent(9, JSONArray()),
        )
        incrementalRecords.forEach { assertEquals(SessionFollow.Result.APPLIED, epoch.accept(it)) }
        val incremental = checkNotNull(follow.sync.read(5, follow.transcript, follow.revision, follow.ready))
        assertEquals(
            listOf(mapOf("seq" to 6, "parts" to "t"), mapOf("seq" to 7, "parts" to "t")),
            incremental.messageLayout(),
        )
        assertEquals(listOf(6), incremental.assistantDisplay().map { it["seq"] })
        assertNull(cachedItems(follow))

        val history = SessionSync.history(
            HistoryPage(records.map { SessionLogEvent.fromJson(it.getJSONObject("event")) }, hasMore = true),
        )
        assertEquals(expected, history.messageLayout())
        assertEquals(listOf(2), history.assistantDisplay().map { it["seq"] })
    }

    @Test
    fun incrementalMessageLayoutUsesParsedPartsAndOnlyTheReturnedEvents() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(snapshot(userEvent(0, JSONArray().put(textPart())), cursor = 0)),
        )
        val baseline = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        assertEquals(listOf(mapOf("seq" to 0, "parts" to "t")), baseline.messageLayout())

        val parsed = SessionLogEvent.fromJson(
            assistantContentEvent(1, JSONArray().put(textPart())).getJSONObject("event"),
        )
        val raw = assistantContentEvent(
            1,
            JSONArray().put(JSONObject().put("type", "reasoning").put("text", "secret-raw")),
        ).getJSONObject("event")
        follow.sync.add(parsed, raw)
        val incremental = checkNotNull(follow.sync.read(0, follow.transcript, follow.revision, follow.ready))
        assertEquals(listOf(mapOf("seq" to 1, "parts" to "t")), incremental.messageLayout())
        assertFalse(incremental.messageLayout().toString().contains("secret-raw"))
        assertNull(cachedItems(follow))
    }

    @Test
    fun messageLayoutOmitsWhenNoEligiblePartsRemain() {
        val records = listOf(
            userEvent(0, JSONArray().put(textPart()), human = false),
            assistantContentEvent(1, JSONArray()),
            toolResultEvent(2, JSONArray().put(textPart())),
        )
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(*records.toTypedArray())))
        val baseline = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        assertFalse(baseline.containsKey("messageLayout"))
        val history = SessionSync.history(
            HistoryPage(records.map { SessionLogEvent.fromJson(it.getJSONObject("event")) }, hasMore = false),
        )
        assertFalse(history.containsKey("messageLayout"))

        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(assistantContentEvent(3, JSONArray())))
        val incremental = checkNotNull(follow.sync.read(2, follow.transcript, follow.revision, follow.ready))
        assertFalse(incremental.containsKey("messageLayout"))
    }

    @Test
    fun messageLayoutCapsTheLatestEventsAndStopsAtThePartBudget() {
        val records = (0..500).map { seq ->
            when (seq) {
                0 -> userEvent(seq, JSONArray().put(textPart()))
                1 -> userEvent(seq, JSONArray().put(textPart()))
                else -> event(seq)
            }
        }
        val capped = SessionSync.history(
            HistoryPage(records.map { SessionLogEvent.fromJson(it.getJSONObject("event")) }, hasMore = true),
        )
        assertEquals(listOf(mapOf("seq" to 1, "parts" to "t")), capped.messageLayout())

        fun futureParts(count: Int) = JSONArray().apply {
            repeat(count) { put(JSONObject().put("type", "future-part")) }
        }
        val older = SessionLogEvent.fromJson(userEvent(0, JSONArray().put(textPart())).getJSONObject("event"))
        val exact = SessionLogEvent.fromJson(assistantContentEvent(1, futureParts(8192)).getJSONObject("event"))
        val exactResult = SessionSync.history(HistoryPage(listOf(older, exact), hasMore = false))
        val exactLayout = exactResult.messageLayout().single()
        assertEquals(1, exactLayout["seq"])
        assertEquals(8192, (exactLayout["parts"] as String).length)

        val over = SessionLogEvent.fromJson(assistantContentEvent(1, futureParts(8193)).getJSONObject("event"))
        val overResult = SessionSync.history(HistoryPage(listOf(older, over), hasMore = false))
        assertFalse(overResult.containsKey("messageLayout"))
    }

    @Test
    fun replyKeysAndFinalAnswersUseDartWhitespaceRules() {
        fun reply(seq: Int, text: String, reasoning: String? = null, interrupted: Boolean = false): AssistantMessageEvent {
            val wire = assistantEvent(seq, text, finalAnswer = true, reasoning = reasoning, interrupted = interrupted)
                .getJSONObject("event")
            wire.getJSONObject("data").put("step", 1)
            return SessionLogEvent.fromJson(wire) as AssistantMessageEvent
        }

        val blanks = "\t\n\u000B\u000C\r \u0085\u00A0\u1680" +
            (0x2000..0x200A).map { it.toChar() }.joinToString("") + "\u2028\u2029\u202F\u205F\u3000\uFEFF"
        for (char in blanks) {
            assertFalse(reply(1, char.toString()).hasVisibleReply())
            assertFalse(reply(1, "", reasoning = char.toString()).hasVisibleReply())
        }
        for (char in "\u001C\u001D\u001E\u001F\u180E\u200B") {
            assertTrue(reply(1, char.toString()).hasVisibleReply())
            assertTrue(reply(1, "", reasoning = char.toString()).hasVisibleReply())
        }

        val events = listOf(
            reply(1, "\uFEFF"),
            reply(2, "", reasoning = "\u0085"),
            reply(3, "\u001C"),
            reply(4, "\uFEFF", interrupted = true),
            reply(5, "visible"),
        )
        val transcript = ChatTranscript()
        events.forEach { transcript.apply(it) }
        val rows = transcript.items.filterIsInstance<AssistantChatItem>()
        assertEquals(listOf("m1.1", "a4", "a5"), rows.map { it.key })
        assertEquals(listOf(true, false, true), rows.map { it.isFinalAnswer })
        val display = SessionSync.history(HistoryPage(events, hasMore = false)).assistantDisplay()
        assertEquals(listOf(3, 4, 5), display.map { it["seq"] })
        assertEquals(listOf(true, false, true), display.map { it["isFinalAnswer"] })
    }

    @Test
    fun assistantDisplayReportsReturnedWindowMetadataWithoutLeakingText() {
        val whitelist = setOf("seq", "time", "screenLine", "isFinalAnswer")
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(
                snapshot(
                    assistantEvent(0, "secret-screen", id = "screen:brief", saidAtUtc = 42_000L),
                    assistantEvent(1, "secret-plain", id = "m1", saidAtUtc = 99_000L, finalAnswer = true),
                ),
            ),
        )
        val baseline = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        assertEquals(true, baseline["baseline"])
        assertNull(cachedItems(follow))
        val initialDisplay = baseline.assistantDisplay()
        assertEquals(
            listOf(
                mapOf("seq" to 0, "time" to 42_000L, "screenLine" to true, "isFinalAnswer" to false),
                mapOf("seq" to 1, "time" to 1_001L, "screenLine" to false, "isFinalAnswer" to true),
            ),
            initialDisplay,
        )
        initialDisplay.forEach { assertEquals(whitelist, it.keys) }
        assertFalse(initialDisplay.toString().contains("secret-"))

        // No new durable rows omits assistantDisplay.
        val empty = checkNotNull(follow.sync.read(1, follow.transcript, follow.revision, follow.ready))
        assertFalse(empty.containsKey("assistantDisplay"))

        // A draft-only update also omits assistantDisplay.
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(
                JSONObject().put("type", "assistant-stream").put(
                    "frame",
                    JSONObject().put("type", "start").put("attemptId", "draft")
                        .put("revision", 8).put("turn", 2).put("step", 1).put("startedAfterSeq", 1),
                ),
            ),
        )
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(
                JSONObject().put("type", "assistant-stream").put(
                    "frame",
                    JSONObject().put("type", "chunk").put("attemptId", "draft").put("revision", 9).put("index", 0)
                        .put("chunk", JSONObject().put("type", "text-delta").put("index", 0).put("text", "secret-draft")),
                ),
            ),
        )
        val draftOnly = checkNotNull(follow.sync.read(1, follow.transcript, follow.revision, follow.ready))
        assertEquals(false, draftOnly["baseline"])
        assertTrue(draftOnly.events().isEmpty())
        assertEquals(1, (draftOnly.draft()["items"] as List<*>).size)
        assertFalse(draftOnly.containsKey("assistantDisplay"))
        assertNull(cachedItems(follow))

        // Incremental reads report only the newly returned durable assistant rows.
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(assistantEvent(2, "secret-inc-screen", id = "screen:follow", saidAtUtc = 77_000L)),
        )
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(assistantEvent(3, "secret-inc-plain", id = "m3", saidAtUtc = 88_000L, finalAnswer = true)),
        )
        val incremental = checkNotNull(follow.sync.read(1, follow.transcript, follow.revision, follow.ready))
        assertEquals(false, incremental["baseline"])
        assertEquals(2, incremental.events().size)
        assertNull(cachedItems(follow))
        val incDisplay = incremental.assistantDisplay()
        assertEquals(
            listOf(
                mapOf("seq" to 2, "time" to 77_000L, "screenLine" to true, "isFinalAnswer" to false),
                mapOf("seq" to 3, "time" to 1_003L, "screenLine" to false, "isFinalAnswer" to true),
            ),
            incDisplay,
        )
        incDisplay.forEach { assertEquals(whitelist, it.keys) }
        assertFalse(incDisplay.toString().contains("secret-"))

        // Snapshot baseline caps assistantDisplay to the latest 500 durable rows.
        val windowedFollow = SessionFollow("s")
        assertEquals(
            SessionFollow.Result.APPLIED,
            windowedFollow.begin().accept(
                snapshot(*(0..500).map { seq -> assistantEvent(seq, "msg-$seq") }.toTypedArray()),
            ),
        )
        val windowed = checkNotNull(
            windowedFollow.sync.read(-1, windowedFollow.transcript, windowedFollow.revision, windowedFollow.ready),
        )
        val winDisplay = windowed.assistantDisplay()
        assertEquals(500, winDisplay.size)
        assertEquals(1, winDisplay.first()["seq"])
        assertEquals(500, winDisplay.last()["seq"])
        winDisplay.forEach { assertEquals(whitelist, it.keys) }
    }

    @Test
    fun syncAndRowsCountToolPlaceholdersWithoutMaterializingTheFullList() {
        val records = (0..501).map { seq ->
            if (seq <= 2 || seq == 501) assistantEvent(seq, "reply-$seq")
            else event(seq, JSONObject().put("callId", "call-$seq").put("name", "read").put("arguments", "{}"))
                .apply { getJSONObject("event").put("type", "tool/call") }
        }
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(*records.toTypedArray())))
        val baseline = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        assertNull(cachedItems(follow))
        assertEquals(listOf(2, 501), baseline.assistantDisplay().map { it["seq"] })

        val result = event(502, JSONObject().put("message", JSONObject()
            .put("role", "tool").put("toolCallId", "call-500")
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "done")))))
        result.getJSONObject("event").put("type", "tool/result").put("sourceEventSeqs", JSONArray().put(500))
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(result))
        val update = checkNotNull(follow.sync.read(501, follow.transcript, follow.revision, follow.ready))
        assertEquals(502, update["cursor"])
        assertFalse(update.containsKey("assistantDisplay"))
        assertNull(cachedItems(follow))

        val rows = checkNotNull(SessionRows.snapshot(1, "s", follow.transcript, follow.revision ?: 0, follow.ready))
        assertNull(cachedItems(follow))
        assertEquals(502, rows["totalLength"])
        assertEquals(2, rows["windowStart"])
        val items = rows["items"] as List<*>
        assertEquals(500, items.size)
        assertEquals("done", (items[498] as Map<*, *>)["resultText"])
        assertEquals("done", (follow.transcript.items[500] as ToolChatItem).resultText)
        assertNotNull(cachedItems(follow))
    }

    @Test
    fun rowsStopAtTheFirstDraftThatDoesNotFitEvenWhenOlderHistoryWouldFit() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(assistantEvent(0, "short"))))
        val transcript = follow.transcript
        val text = "x".repeat(SessionRows.MAX_FIELD_UTF16)
        repeat(4) { i ->
            val id = "draft-$i"
            transcript.apply(AssistantStreamStarted(id, 8 + i * 2, turn = i + 2, step = 1, startedAfterSeq = 0))
            transcript.apply(AssistantChunkEvent(id, 9 + i * 2, 0, 0L, TextDeltaChunk(0, text)))
        }
        val draft = checkNotNull(SessionRows.draft(transcript))
        val rows = checkNotNull(SessionRows.snapshot(1, "s", transcript, 15, true))
        assertEquals(1, rows["durableLength"])
        assertEquals(5, rows["totalLength"])
        assertEquals(2, rows["windowStart"])
        assertEquals(true, rows["truncated"])
        assertEquals(draft["items"], rows["items"])
        assertEquals(listOf("m3.1", "m4.1", "m5.1"), (rows["items"] as List<*>).map { (it as Map<*, *>)["key"] })
        assertNull(cachedItems(follow))
    }

    @Test
    fun scrollbackReturnsContiguousWindowsWithoutSplittingAnEventOrAForkLookup() {
        val text = "文".repeat(120_000)
        val events = (0..5).map { SessionLogEvent.fromJson(assistantEvent(it, text).getJSONObject("event")) }
        val full = HistoryPage(events, hasMore = false)
        assertNull(SessionSync.historyWindow(full, HistoryMode.FORK, "s"))
        assertNull(SessionSync.historyWindow(full, HistoryMode.RECEIPTS, "s"))
        var before = events.size
        while (before > 0) {
            val older = HistoryPage(events.take(before), hasMore = false)
            val page = checkNotNull(SessionSync.historyWindow(older, HistoryMode.SCROLLBACK, "s"))
            val wire = SessionSync.history(page)
            assertTrue(CodecPayloadBudget.fits(wire))
            val first = before - page.events.size
            assertTrue(first in 0 until before)
            val seqs = (first until before).toList()
            assertEquals(seqs, wire.events().map { it["seq"] })
            assertEquals(seqs, wire.assistantDisplay().map { it["seq"] })
            assertEquals(seqs, wire.messageLayout().map { it["seq"] })
            assertEquals(first > 0, wire["hasMore"])
            before = first
        }
        val huge = SessionLogEvent.fromJson(assistantEvent(6, text.repeat(5)).getJSONObject("event"))
        assertNull(SessionSync.historyWindow(HistoryPage(events + huge, false), HistoryMode.SCROLLBACK, "s"))
    }

    @Test
    fun largeHistoryTransfersKeepLookupBoundariesAndRejectReplayedOffsets() {
        val text = "文".repeat(8191) + "🙂" + "\"\\\n\t".repeat(85_000)
        val wire = event(1, JSONObject().put("text", text).put("extra", JSONArray().put(JSONObject.NULL)))
        val events = listOf(event(0), wire).map { SessionLogEvent.fromJson(it.getJSONObject("event")) }
        val full = HistoryPage(events, hasMore = false)
        for (mode in HistoryMode.values()) {
            val sync = SessionSync().apply { snapshot(JSONObject()) }
            val through = if (mode == HistoryMode.RECEIPTS) 1 else 2
            fun next(id: String?, offset: Int, registration: Int = 3, cut: Int = through) =
                sync.historyPart(if (id == null) full else null, mode, registration, 2, cut, id, offset)
            val encoded = StringBuilder()
            var part = checkNotNull(next(null, 0))
            val id = part.first["transfer"] as String
            while (true) {
                assertTrue(CodecPayloadBudget.fits(part.first))
                assertEquals(id, part.first["transfer"])
                assertEquals(encoded.length, part.first["offset"])
                encoded.append(part.first["chunk"] as String)
                if (part.first["done"] == true) break
                assertNull(part.second)
                assertNull(next(id, encoded.length - 1))
                assertNull(next(id, encoded.length, registration = 4))
                assertNull(next(id, encoded.length, cut = through + 1))
                assertNull(next("other", encoded.length))
                part = checkNotNull(next(id, encoded.length))
            }
            val result = JSONArray(encoded.toString())
            val scroll = mode == HistoryMode.SCROLLBACK
            assertEquals(if (scroll) 1 else 2, result.length())
            assertEquals(scroll, part.first["hasMore"])
            assertEquals(if (scroll) events.takeLast(1) else events, checkNotNull(part.second).events)
            val last = result.getJSONObject(result.length() - 1)
            assertEquals(1, last.getInt("seq"))
            assertEquals(text, last.getJSONObject("data").getString("text"))
            assertTrue(last.getJSONObject("data").getJSONArray("extra").isNull(0))
            assertNull(next(id, encoded.length))
            val stale = checkNotNull(next(null, 0)).first
            sync.snapshot(JSONObject())
            assertNull(next(stale["transfer"] as String, (stale["chunk"] as String).length))
        }
    }

    @Test
    fun historyCapsAssistantDisplayWhileKeepingAllRawEvents() {
        val whitelist = setOf("seq", "time", "screenLine", "isFinalAnswer")
        val events = (0..500).map { seq ->
            SessionLogEvent.fromJson(assistantEvent(seq, "secret-$seq").getJSONObject("event"))
        }
        val result = SessionSync.history(HistoryPage(events, hasMore = true))
        assertEquals(true, result["hasMore"])
        assertEquals(501, result.events().size)
        assertEquals(0, result.events().first()["seq"])
        assertEquals(500, result.events().last()["seq"])
        val display = result.assistantDisplay()
        assertEquals(SessionRows.MAX_ROWS, display.size)
        assertEquals(1, display.first()["seq"])
        assertEquals(500, display.last()["seq"])
        display.forEach { assertEquals(whitelist, it.keys) }
        assertFalse(display.toString().contains("secret-"))
        assertThrows(UnsupportedOperationException::class.java) {
            (display as MutableList<*>).clear()
        }
    }

    @Test
    fun historyAssistantDisplayFiltersEmptyRowsAndKeepsReasoningOrInterruptedWithoutText() {
        val whitelist = setOf("seq", "time", "screenLine", "isFinalAnswer")
        val omitted = listOf(
            assistantEvent(0, "   \n\t "),
            assistantEvent(1, "", toolCall = true),
            assistantEvent(2, " \t ", toolCall = true),
        ).map { SessionLogEvent.fromJson(it.getJSONObject("event")) }
        val emptyResult = SessionSync.history(HistoryPage(omitted, hasMore = false))
        assertEquals(false, emptyResult["hasMore"])
        assertEquals(3, emptyResult.events().size)
        assertFalse(emptyResult.containsKey("assistantDisplay"))

        val mixed = listOf(
            assistantEvent(0, "   \n ", id = "m0"),
            assistantEvent(1, "", id = "m1", toolCall = true),
            assistantEvent(2, "secret-screen", id = "screen:brief", saidAtUtc = 42_000L),
            assistantEvent(3, "secret-plain", id = "m3", saidAtUtc = 99_000L, finalAnswer = true),
            assistantEvent(4, "", id = "m4", reasoning = "secret-reasoning"),
            assistantEvent(5, "", id = "m5", toolCall = true, interrupted = true),
        ).map { SessionLogEvent.fromJson(it.getJSONObject("event")) }
        val result = SessionSync.history(HistoryPage(mixed, hasMore = true))
        assertEquals(true, result["hasMore"])
        assertEquals(listOf(0, 1, 2, 3, 4, 5), result.events().map { it["seq"] })
        val display = result.assistantDisplay()
        assertEquals(
            listOf(
                mapOf("seq" to 2, "time" to 42_000L, "screenLine" to true, "isFinalAnswer" to false),
                mapOf("seq" to 3, "time" to 1_003L, "screenLine" to false, "isFinalAnswer" to true),
                mapOf("seq" to 4, "time" to 1_004L, "screenLine" to false, "isFinalAnswer" to false),
                mapOf("seq" to 5, "time" to 1_005L, "screenLine" to false, "isFinalAnswer" to false),
            ),
            display,
        )
        display.forEach { assertEquals(whitelist, it.keys) }
        assertFalse(display.toString().contains("secret-"))
    }

    @Test
    fun handBuiltMetadataDoesNotShareMutableContainersWithBaselineReaders() {
        val labels = arrayOf("original")
        val extra = mutableListOf("first")
        val metadata = mutableMapOf<String, Any>("labels" to labels, "extra" to extra)
        // Use the Object overload, bypassing any automatic Map conversion.
        val frame = snapshot().put("custom", metadata as Any)
        val follow = SessionFollow("s")
        assertEquals(SessionFollow.Result.APPLIED, follow.begin().accept(frame))
        fun read() = checkNotNull(
            follow.sync.read(-1, follow.transcript, follow.revision, follow.ready, requestBaseline = true),
        ).snapshot()["custom"] as Map<*, *>
        val first = read()
        labels[0] = "changed"
        extra.clear()
        metadata.clear()
        val expected = mapOf("labels" to listOf("original"), "extra" to listOf("first"))
        assertEquals(expected, first)
        assertEquals(expected, read())
        assertThrows(UnsupportedOperationException::class.java) {
            (first["extra"] as MutableList<*>).clear()
        }
    }

    @Test
    fun snapshotTemplateIsolatesNestedUnknownMetadataAndUpdatesRevisionAcrossBaselines() {
        val frame = object : JSONObject(snapshot(event(0)).toString()) {
            override fun toString(): String = error("Do not re-encode the entire snapshot")
        }
        val header = frame.getJSONObject("header")
            .put("extra", JSONObject().put("flag", true).put("items", JSONArray().put("v1")))
        frame.getJSONObject("projections").put("custom", JSONObject().put("tier", "beta"))
        frame.put("meta", JSONObject().put("note", "keep"))
        val stream = frame.getJSONObject("assistantStream")
            .put("extra", JSONObject().put("mode", "fast"))
            .put(
                "activeAttempt",
                JSONObject().put("attemptId", "draft").put("startedAfterSeq", 0)
                    .put("turn", 1).put("step", 1).put("nextIndex", 0).put("stream", JSONArray()),
            )

        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(frame))

        // Mutating the accepted frame must not leak into subsequent reads.
        header.put("title", "mutated").getJSONObject("extra").put("flag", false).getJSONArray("items").put("mutated")
        stream.put("revision", 99).getJSONObject("extra").put("mode", "mutated")
        frame.getJSONObject("meta").put("note", "mutated")

        val first = checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
        val firstSnap = first.snapshot()
        val firstHeader = firstSnap["header"] as Map<*, *>
        val firstStream = firstSnap["assistantStream"] as Map<*, *>
        assertEquals("kept", firstHeader["title"])
        assertEquals(mapOf("flag" to true, "items" to listOf("v1")), firstHeader["extra"])
        assertEquals(mapOf("tier" to "beta"), (firstSnap["projections"] as Map<*, *>)["custom"])
        assertEquals(mapOf("note" to "keep"), firstSnap["meta"])
        assertEquals(7, firstStream["revision"])
        assertEquals(mapOf("mode" to "fast"), firstStream["extra"])
        assertFalse(firstStream.containsKey("activeAttempt"))

        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(
                JSONObject().put("type", "assistant-stream").put(
                    "frame",
                    JSONObject().put("type", "chunk").put("attemptId", "draft").put("revision", 8).put("index", 0)
                        .put("chunk", JSONObject().put("type", "text-delta").put("index", 0).put("text", "hi")),
                ),
            ),
        )
        val second = checkNotNull(
            follow.sync.read(-1, follow.transcript, follow.revision, follow.ready, requestBaseline = true),
        )
        val secondSnap = second.snapshot()
        assertEquals(firstSnap - "assistantStream", secondSnap - "assistantStream")
        assertEquals(1, (secondSnap["records"] as List<*>).size)
        assertEquals(1, (second.draft()["items"] as List<*>).size)
        val secondStream = secondSnap["assistantStream"] as Map<*, *>
        assertEquals(8, secondStream["revision"])
        assertEquals(mapOf("mode" to "fast"), secondStream["extra"])
        assertFalse(secondStream.containsKey("activeAttempt"))

        // The earlier baseline response remains unchanged and immutable.
        assertEquals(7, firstStream["revision"])
        assertTrue((first.draft()["items"] as List<*>).isEmpty())
        assertThrows(UnsupportedOperationException::class.java) {
            (firstStream as MutableMap<String, Any?>).clear()
        }
    }
}
