package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class JobsLogicTest {
    private val selected = BackgroundJob("j", "build", "running", started = 90L)

    @Test fun handlesSplitProgressAnsiAndCrLf() {
        val buffer = JobOutputBuffer()
        buffer.append("hel")
        buffer.append("lo\na\rb\r")
        assertEquals(listOf("hello", "b"), buffer.lines)
        buffer.append("\n\u001b[3")
        buffer.append("1mred\u001b[0m\n\u001b]8;;https://example.com")
        buffer.append("\u0007link\u001b]8;;\u001b")
        buffer.append("\\\nnext")
        assertEquals(listOf("hello", "b", "red", "link", "next"), buffer.lines)
        assertFalse(buffer.trimmed)
    }

    @Test fun unfinishedLineCountsAgainstLimitAndEachLineIsBounded() {
        val buffer = JobOutputBuffer()
        repeat(1500) { buffer.append(it.toString() + "\n") }
        assertEquals(1000, buffer.lines.size)
        assertEquals("500", buffer.lines.first())
        assertEquals("1499", buffer.lines.last())
        buffer.append("x".repeat(5000))
        assertEquals("501", buffer.lines.first())
        assertEquals(4000, buffer.lines.last().length)
        assertTrue(buffer.trimmed)
    }

    @Test fun worktreeFollowIsScopedToTheCurrentChatAndNeverUsesTheJobEnvelope() = runBlocking {
        val carrier = JobsFixture()
        carrier.frames = listOf("""{"checkout":{"state":"ready"},"worktree":{
            "editable":true,"failure":{"phase":"fetch"},"waiting":"creation"}}""")
        val snapshots = mutableListOf<WorktreeReading>()
        WorktreeClient(PresetHost(carrier) { true }, "s").follow { snapshots.add(it) }
        assertEquals("worktreeUi/follow", carrier.endpoint)
        assertEquals(Json.parseToJsonElement("""{"args":{"sessionId":"s"}}"""), carrier.payload)
        assertTrue(WorktreeAction.Fetched in snapshots.single().actions)
        assertEquals(0, carrier.writes)
        assertTrue(carrier.cancelled && carrier.closed && !carrier.hostClosed)
    }

    @Test fun listsWholeSnapshotsWithLiveFirstThenLatestStart() = runBlocking {
        val carrier = JobsFixture()
        carrier.frames = listOf(
            """{"jobs":[{"id":"ended","startedAt":200.0,"status":"completed"},
                {"id":"hidden","attached":true},{"id":"a","startedAt":9},
                {"id":"b","description":"Compile","label":"make","status":"stopping","startedAt":90.0}]}""",
            """{"jobs":[]}""",
        )
        val snapshots = mutableListOf<List<String>>()
        val client = JobsClient(PresetHost(carrier) { true }, "s")
        client.watch { jobs ->
            jobs.firstOrNull()?.let {
                assertEquals("Compile", it.displayName)
                assertEquals("make", it.label)
            }
            snapshots.add(jobs.map { it.id })
        }
        assertEquals(listOf(listOf("b", "a", "ended"), emptyList()), snapshots)
        assertEquals("job/list", carrier.endpoint)
        assertEquals(Json.parseToJsonElement("""{"args":{"request":{"sessionId":"s"}}}"""), carrier.payload)
        assertTrue(carrier.cancelled && carrier.closed)
    }

    @Test fun outputReportsGapsAndTerminalStateOnTheOriginalJob() = runBlocking {
        val carrier = JobsFixture()
        carrier.frames = listOf(
            """{"type":"opened","job":{"id":"j","label":"build","startedAt":90}}""",
            """{"type":"output","chunks":[{"text":"one\n"},{"text":"tw","gapBefore":true}]}""",
            """{"type":"output","lossy":true,"chunks":[{"text":"o\n"}]}""",
            """{"type":"status","job":{"id":"j","label":"build","startedAt":90,"status":"completed","exitCode":2}}""",
        )
        val updates = mutableListOf<JobTranscript>()
        JobsClient(PresetHost(carrier) { true }, "s").follow(selected) { updates.add(it) }
        assertEquals("job/follow", carrier.endpoint)
        assertEquals(Json.parseToJsonElement("""{"args":{"request":{"sessionId":"s","jobId":"j"}}}"""), carrier.payload)
        assertTrue(updates[1].trimmed)
        assertEquals(listOf("one", "two"), updates.last().lines)
        assertFalse(updates.last().job.live)
        assertEquals(2L, updates.last().job.exitCode)
        assertTrue(carrier.cancelled && carrier.closed)
    }

    @Test fun fastOutputPreservesSplitTextEvenWhenTheUiSkipsIntermediateSnapshots() = runBlocking {
        val carrier = JobsFixture()
        carrier.frames = List(96) { """{"type":"output","chunks":[{"text":"x"}]}""" } +
            """{"type":"status","job":{"id":"j","status":"completed"}}"""
        var latest: JobTranscript? = null
        JobsClient(PresetHost(carrier) { true }, "s").follow(selected) { latest = it }
        assertEquals(listOf("x".repeat(96)), latest?.lines)
        assertEquals("completed", latest?.job?.status)
    }

    @Test fun rejectsAReusedJobIdAndReleasesTheLink() = runBlocking {
        val carrier = JobsFixture()
        carrier.frames = listOf("""{"type":"opened","job":{"id":"j","startedAt":777}}""")
        val client = JobsClient(PresetHost(carrier) { true }, "s")
        val failure = runCatching { client.follow(selected) { fail("Unexpected transcript") } }.exceptionOrNull()
        assertTrue(failure is DshProtocolException)
        assertTrue(carrier.cancelled && carrier.closed)
    }

    @Test fun cancelClosesTheWatchWithoutClosingTheSharedHost() = runBlocking {
        val carrier = JobsFixture()
        carrier.end = false
        val client = JobsClient(PresetHost(carrier) { true }, "s")
        val watching = launch { client.watch {} }
        withTimeout(4000) { carrier.opened.await() }
        watching.cancelAndJoin()
        assertTrue(carrier.cancelled && carrier.closed)
        assertFalse(carrier.hostClosed)
    }

    @Test fun stopRechecksLiveJobAndOwnerAndUsesOneUnaryRequest() = runBlocking {
        val carrier = JobsFixture()
        var current = true
        val client = JobsClient(PresetHost(carrier) { current }, "s")
        assertFalse(client.stop(selected, selected.copy(status = "killed")))
        assertFalse(client.stop(selected, selected.copy(started = 91)))
        assertFalse(client.stop(selected, selected.copy(label = "replacement")))
        assertEquals(0, carrier.writes)
        assertTrue(client.stop(selected, selected))
        assertEquals(Json.parseToJsonElement("""{"request":{"sessionId":"s","jobId":"j"}}"""), carrier.payload)
        carrier.outcome = "already-finished"
        assertFalse(client.stop(selected, selected))
        carrier.outcome = "unknown"
        assertTrue(runCatching { client.stop(selected, selected) }.exceptionOrNull() is DshProtocolException)
        current = false
        assertFalse(client.canStop(selected))
        assertTrue(runCatching { client.stop(selected, selected) }.isFailure)
        assertEquals(3, carrier.writes)
    }

    @Test fun unsupportedStopNeverCallsTheCarrier() = runBlocking {
        val carrier = JobsFixture()
        carrier.kill = false
        val client = JobsClient(PresetHost(carrier) { true }, "s")
        assertFalse(client.canStop(selected))
        assertTrue(runCatching { client.stop(selected, selected) }.isFailure)
        assertEquals(0, carrier.writes)
    }

    @Test fun summaryKeepsLiveProgressAndCompletedDetail() {
        val s = L10n.of(L10nLocale.Zh)
        val live = selected.copy(progress = "1/3", detail = "done")
        assertEquals("运行中 · 已运行 1 分 05 秒 · 1/3", live.summary(s, 65090L))
        val ended = live.copy(kind = "pwsh", status = "completed", exitCode = 3, finished = 1590)
        assertEquals("已完成 · PowerShell · 退出码 3 · 用时 1.5 秒 · done", ended.summary(s))
    }
}

private class JobsFixture : DshCarrier {
    override val kind = "fixture"
    var frames = emptyList<String>()
    var endpoint = ""
    var payload: JsonObject? = null
    var outcome = "requested"
    var writes = 0
    var kill = true
    var end = true
    var cancelled = false
    var closed = false
    var hostClosed = false
    val opened = CompletableDeferred<Unit>()

    override fun allowsEndpoint(endpoint: String) = endpoint != "job/kill" || kill
    override suspend fun close() { hostClosed = true }

    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        assertEquals("job/kill", endpoint)
        writes++
        payload = args
        return DshRpcResult.Ok(buildJsonObject { put("outcome", outcome) })
    }

    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = object : DshMuxLink {
        private lateinit var deliver: DshMuxFrameHandler
        override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { deliver = onFrame }
        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            this@JobsFixture.endpoint = endpoint
            this@JobsFixture.payload = payload
            opened.complete(Unit)
            frames.forEach { data ->
                deliver(buildJsonObject {
                    put("streamId", streamId)
                    put("type", "item")
                    put("value", Json.parseToJsonElement(data))
                })
            }
            if (end) deliver(buildJsonObject { put("type", "end"); put("streamId", streamId) })
        }
        override fun sendItem(streamId: String, value: JsonElement?) = error("No uplink")
        override fun endUplink(streamId: String) = error("No uplink")
        override fun cancel(streamId: String) { cancelled = true }
        override suspend fun close(code: Int, reason: String) { closed = true }
    }
}
