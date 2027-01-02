package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private const val TEST_TIMEOUT_MS = 2_000L

class WorkspaceFeedTest {
    @Test(timeout = 30_000)
    fun ownerReadingFollowsOnlyMetadataAndRetiresTheGrantBeforeProcessingRevocation(): Unit = runBlocking {
        val carrier = FakeCarrier()
        var current = true
        val states = Channel<SessionReadingBoard?>(Channel.UNLIMITED)
        val job = launch { sessionReadingBoards(carrier) { current }.collect { states.send(it) } }
        try {
            val link = carrier.awaitLink()
            val access = link.awaitOpen()
            assertEquals("remoteAccess/follow", access.endpoint)
            val denied = json("""{"type":"baseline","owner":false}""")
            val grant = json("""{"type":"baseline","owner":true}""")
            link.item(access.streamId, denied)
            assertEquals(null, states.receive())
            assertEquals(1, link.opens.size)
            link.item(access.streamId, grant)
            assertEquals(null, states.receive())
            val read = link.opens.last()
            assertEquals("sessionStatus/follow", read.endpoint)
            assertEquals(json("""{"args":{}}"""), read.payload)
            val baseline = json("""{"type":"baseline","items":[
                {"sessionId":"s","readTurn":1,"completedTurn":2,"manualUnread":false},
                {"sessionId":"b","readTurn":3,"completedTurn":3,"manualUnread":true}]}""")
            link.item(read.streamId, baseline)
            val first = checkNotNull(states.receive())
            assertEquals(setOf("s", "b"), first.unreadIds)
            val row = first.records.getValue("s")
            first.acknowledge(row, false)
            assertEquals("sessionStatus/mark" to
                json("""{"sessionId":"s","action":{"type":"acknowledge","throughTurn":2}}"""), carrier.lastCall)
            link.item(read.streamId, json("""{"type":"changed","state":
                {"sessionId":"s","readTurn":2,"completedTurn":2,"manualUnread":false}}"""))
            val next = checkNotNull(states.receive())
            assertEquals(setOf("b"), next.unreadIds)
            first.acknowledge(row, false)
            current = false
            next.acknowledge(next.records.getValue("b"), true)
            current = true
            assertEquals(1, carrier.calls)
            next.acknowledge(next.records.getValue("b"), true)
            assertEquals("sessionStatus/mark" to
                json("""{"sessionId":"b","action":{"type":"read","throughTurn":3}}"""), carrier.lastCall)
            link.item(access.streamId, denied)
            next.acknowledge(next.records.getValue("b"), true)
            assertEquals(null, states.receive())
            assertEquals(listOf(read.streamId), link.cancelled)
            link.item(access.streamId, grant)
            assertEquals(null, states.receive())
            link.item(read.streamId, baseline)
            link.item(link.opens.last().streamId, baseline)
            val fresh = checkNotNull(states.receive())
            link.lose(DshCarrierLostException("offline"))
            fresh.acknowledge(fresh.records.getValue("s"), false)
            assertEquals(null, states.receive())
            assertEquals(2, carrier.calls)
            assertEquals(1, carrier.links.size)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test(timeout = 30_000)
    fun malformedAccessReplacementRevokesTheOldBaselineAndLeavesRetryToTheUser(): Unit = runBlocking {
        val carrier = FakeCarrier()
        var resets = 0
        val observed = mutableListOf<WorkspaceSnapshot>()
        val result = async {
            runCatching {
                workspaceFeedWithResubscribeDelay(carrier, 5L, onReset = { resets++ }).toList(observed)
            }
        }
        val link = carrier.awaitLink()
        val id = link.awaitOpen().streamId
        link.item(id, json("""{"type":"baseline","value":{"items":[]}}"""))
        link.item(id, json("""{"type":"replace","value":{"items":false}}"""))
        val error = withTimeout(TEST_TIMEOUT_MS) { result.await().exceptionOrNull() }
        assertEquals("workspace/invalid-baseline", (error as DshCarrierRefusedException).code)
        assertEquals(1, resets)
        assertEquals(1, observed.size)
        assertEquals(1, carrier.openAttempts)
        assertEquals(1, link.closed.size)
    }

    @Test(timeout = 30_000)
    fun disconnectAndAccessReplacementRetireActionsEvenWhenTheSameIdsReturn(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val observed = Channel<String>(Channel.UNLIMITED)
        val job = launch {
            workspaceFeedWithResubscribeDelay(carrier, 5L, onReset = { observed.trySend("reset") })
                .collect { observed.send(it.pinnedIds.joinToString()) }
        }
        suspend fun next() = withTimeout(TEST_TIMEOUT_MS) { observed.receive() }
        val baseline = json("""{"type":"baseline","value":{"items":[],"pinnedSessionIds":["s"]}}""")
        val increment = json("""{"type":"pinned","pinnedSessionIds":["stale"]}""")
        val first = carrier.awaitLink()
        val id = first.awaitOpen().streamId
        first.item(id, increment)
        first.item(id, baseline)
        assertEquals("s", next())
        first.lose(DshCarrierLostException("offline"))
        assertEquals("reset", next())
        val second = carrier.awaitLink()
        val freshId = second.awaitOpen().streamId
        second.item(freshId, increment)
        second.item(freshId, baseline)
        assertEquals("s", next())
        second.item(freshId, json("""{"type":"pinned","pinnedSessionIds":[42]}"""))
        second.item(freshId, json("""{"type":"replace","value":{"items":[],"pinnedSessionIds":["s"]}}"""))
        assertEquals("reset", next())
        assertEquals("s", next())
        job.cancelAndJoin()
        assertEquals("reset", next())
        assertEquals(0, carrier.calls)
    }

    @Test(timeout = 30_000)
    fun collectionIsColdAndOpensOnlyWorkspaceFollowWithExactEmptyArgs(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val feed = workspaceFeed(carrier)
        assertTrue(carrier.links.isEmpty())

        val result = async { feed.take(1).toList() }
        val link = carrier.awaitLink()
        val open = link.awaitOpen()

        assertTrue(open.streamId.isNotBlank())
        assertEquals("workspace/follow", open.endpoint)
        assertFalse(open.endpoint == "\$events" || open.endpoint == "session/follow")
        assertEquals(buildJsonObject { putJsonObject("args") {} }, open.payload)
        assertEquals(0, carrier.calls)

        link.item(open.streamId, json("""{"type":"baseline","value":{"items":[],"archivedSessionIds":[],"pinnedSessionIds":[]}}"""))
        val snapshots = withTimeout(TEST_TIMEOUT_MS) { result.await() }

        assertEquals(1, snapshots.size)
        assertEquals(emptyList<Workspace>(), snapshots.single().workspaces)
        assertEquals(1, carrier.links.size)
        assertEquals(listOf(open.streamId), link.cancelled)
        assertEquals(listOf(1000 to "workspace feed closed"), link.closed)
    }

    @Test(timeout = 30_000)
    fun baselineAndIncrementsMirrorDartOrderingAndCompleteSetReplacement(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val result = async { workspaceFeedWithResubscribeDelay(carrier, 5L).take(7).toList() }
        val link = carrier.awaitLink()
        val open = link.awaitOpen()

        val w1 = workspace("w1", "alpha", sessions = listOf("attached"), updatedAt = "2026-12-26T01:02:03Z")
        val w2 = workspace("w2", "beta")
        val w3 = workspace("w3", "gamma")
        link.item(open.streamId, json("""
            {"type":"baseline","value":{
              "items":[$w1,$w2],
              "archivedSessionIds":["a1","a2","a1"],
              "pinnedSessionIds":["p2","p1"]
            }}
        """))
        link.item(open.streamId, json("""{"type":"upsert","workspace":$w3}"""))
        link.item(open.streamId, json("""{"type":"order","workspaceIds":["w2","w3"]}"""))
        link.item(open.streamId, json("""{"type":"pinned","pinnedSessionIds":["s9"]}"""))
        link.item(open.streamId, json("""{"type":"archived","archivedSessionIds":["a9"]}"""))
        link.item(open.streamId, json("""{"type":"remove","workspaceId":"w2"}"""))
        link.item(open.streamId, json("""{"type":"upsert","workspace":$w2}"""))
        link.item(open.streamId, json("""{"type":"pinned","pinnedSessionIds":["after-late-upsert"]}"""))

        val snapshots = withTimeout(TEST_TIMEOUT_MS) { result.await() }
        assertEquals(7, snapshots.size)

        val first = snapshots[0]
        assertEquals(listOf("w1", "w2"), first.workspaces.map { it.workspaceId })
        assertEquals(listOf("attached"), first.workspaces[0].sessionIds)
        assertEquals("/srv/w1", first.workspaces[0].path)
        assertEquals("2026-12-26T01:02:03Z", first.workspaces[0].updatedAt.toString())
        assertEquals(listOf("p2", "p1"), first.pinnedIds)
        assertEquals(setOf("a1", "a2"), first.archivedIds)

        assertEquals(listOf("w3", "w1", "w2"), snapshots[1].workspaces.map { it.workspaceId })
        assertEquals(listOf("w2", "w3", "w1"), snapshots[2].workspaces.map { it.workspaceId })
        assertEquals(listOf("s9"), snapshots[3].pinnedIds)
        assertEquals(setOf("a9"), snapshots[4].archivedIds)
        assertEquals(listOf("w3", "w1"), snapshots[5].workspaces.map { it.workspaceId })
        assertEquals(listOf("w3", "w1"), snapshots[6].workspaces.map { it.workspaceId })
        assertEquals(listOf("after-late-upsert"), snapshots[6].pinnedIds)
    }

    @Test(timeout = 30_000)
    fun environmentUpdatesAndReplacementNeverExposePartialOrRetiredResources(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val result = async { workspaceFeedWithResubscribeDelay(carrier, 5L).take(6).toList() }
        val link = carrier.awaitLink()
        val id = link.awaitOpen().streamId
        val env = """{"environmentId":"e","resources":[{"kind":"dir","path":"/a"}]}"""
        val row = """{"workspaceId":"w","defaultEnvironmentId":"e","path":"/a"}"""
        link.item(id, json("""{"type":"baseline","value":{"items":[$row],"environments":[$env]}}"""))
        link.item(id, json("""{"type":"environment","environment":{"environmentId":"e",
            "resources":[{"kind":"dir","path":"/b"},{"kind":"future"}]}}"""))
        link.item(id, json("""{"type":"environment","environment":$env}"""))
        link.item(id, json("""{"type":"environmentRemoved","environmentId":"e"}"""))
        link.item(id, json("""{"type":"environment","environment":$env}"""))
        link.item(id, json("""{"type":"replace","value":{"items":[$row]}}"""))
        val snapshots = withTimeout(TEST_TIMEOUT_MS) { result.await() }
        assertTrue(snapshots.all { it.workspaces.single().defaultEnvironmentId == "e" })
        assertEquals(listOf("/a", null, "/a", null, "/a", null),
            snapshots.map { it.environments["e"]?.directories?.single() })
    }

    @Test(timeout = 30_000)
    fun replaceFrameSwapsTheEntireSnapshot(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val result = async { workspaceFeedWithResubscribeDelay(carrier, 5L).take(2).toList() }
        val link = carrier.awaitLink()
        val open = link.awaitOpen()

        link.item(open.streamId, json("""
            {"type":"baseline","value":{
              "items":[${workspace("w1", "old")}],
              "archivedSessionIds":["old-archived"],
              "pinnedSessionIds":["old-pinned"]
            }}
        """))
        link.item(open.streamId, json("""
            {"type":"replace","value":{
              "items":[${workspace("ws-x", "x")}],
              "archivedSessionIds":[],
              "pinnedSessionIds":["s9"]
            }}
        """))

        val snapshots = withTimeout(TEST_TIMEOUT_MS) { result.await() }
        assertEquals(2, snapshots.size)
        assertEquals(listOf("w1"), snapshots[0].workspaces.map { it.workspaceId })
        assertEquals(listOf("ws-x"), snapshots[1].workspaces.map { it.workspaceId })
        assertEquals(listOf("s9"), snapshots[1].pinnedIds)
        assertEquals(emptySet<String>(), snapshots[1].archivedIds)
    }

    @Test(timeout = 30_000)
    fun foreignUnknownAndMalformedItemsAreIgnored(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val result = async { workspaceFeedWithResubscribeDelay(carrier, 5L).take(1).toList() }
        val link = carrier.awaitLink()
        val open = link.awaitOpen()

        link.item("other-stream", json("""
            {"type":"baseline","value":{"items":[${workspace("other", "other")}]}}
        """))
        link.end("other-stream")
        link.item(open.streamId, json("""{"type":"future-update"}"""))
        link.item(open.streamId, JsonPrimitive("not an object"))
        link.item(open.streamId, json("""
            {"type":"baseline","value":{"items":[],"archivedSessionIds":[],"pinnedSessionIds":[]}}
        """))

        val snapshots = withTimeout(TEST_TIMEOUT_MS) { result.await() }
        assertEquals(1, snapshots.size)
        assertEquals(emptyList<Workspace>(), snapshots.single().workspaces)
    }

    @Test(timeout = 30_000)
    fun streamErrorPropagatesTheRemoteFailureAndClosesTheDedicatedLink(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val result = async { runCatching { workspaceFeedWithResubscribeDelay(carrier, 5L).toList() } }
        val link = carrier.awaitLink()
        val open = link.awaitOpen()

        link.error(open.streamId, "workspace/not-found", "workspace stream refused")

        try {
            withTimeout(TEST_TIMEOUT_MS) { result.await().getOrThrow() }
            fail("expected the workspace stream error")
        } catch (error: DshRemoteException) {
            assertEquals("workspace/not-found", error.code)
            assertEquals("workspace stream refused", error.message)
        }
        assertEquals(listOf(open.streamId), link.cancelled)
        assertEquals(1, link.closed.size)
    }

    @Test(timeout = 30_000)
    fun transientStartupRemoteErrorResubscribesInsteadOfFailingTheFeed(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val result = async { workspaceFeedWithResubscribeDelay(carrier, 5L).take(1).toList() }
        val first = carrier.awaitLink()
        val firstOpen = first.awaitOpen()
        first.error(firstOpen.streamId, "gateway/not-ready", "starting")

        val second = carrier.awaitLink()
        val secondOpen = second.awaitOpen()
        second.item(secondOpen.streamId, json("""
            {"type":"baseline","value":{"items":[],"archivedSessionIds":[],"pinnedSessionIds":[]}}
        """))

        val snapshots = withTimeout(TEST_TIMEOUT_MS) { result.await() }
        assertEquals(1, snapshots.size)
        assertEquals(1, first.closed.size)
    }

    @Test(timeout = 30_000)
    fun streamEndResubscribesAndTreatsTheNextBaselineAsAFreshGeneration(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val result = async { workspaceFeedWithResubscribeDelay(carrier, 5L).take(2).toList() }
        val first = carrier.awaitLink()
        val firstOpen = first.awaitOpen()

        first.item(firstOpen.streamId, json("""
            {"type":"baseline","value":{
              "items":[${workspace("old", "old")}],
              "archivedSessionIds":["old-archived"],
              "pinnedSessionIds":["old-pinned"]
            }}
        """))
        first.end(firstOpen.streamId)
        val second = carrier.awaitLink()
        val secondOpen = second.awaitOpen()
        assertTrue(firstOpen.streamId != secondOpen.streamId)
        assertEquals(1, first.closed.size)
        assertEquals(0, carrier.calls)

        second.item(secondOpen.streamId, json("""
            {"type":"baseline","value":{
              "items":[${workspace("fresh", "fresh")}],
              "archivedSessionIds":[],
              "pinnedSessionIds":[]
            }}
        """))
        val snapshots = withTimeout(TEST_TIMEOUT_MS) { result.await() }

        assertEquals(2, snapshots.size)
        assertEquals(listOf("old"), snapshots[0].workspaces.map { it.workspaceId })
        assertEquals(listOf("fresh"), snapshots[1].workspaces.map { it.workspaceId })
        assertEquals(emptyList<String>(), snapshots[1].pinnedIds)
        assertEquals(emptySet<String>(), snapshots[1].archivedIds)
        assertEquals(2, carrier.links.size)
        assertEquals(listOf(secondOpen.streamId), second.cancelled)
    }

    @Test(timeout = 30_000)
    fun linkLossResubscribesWithoutCallingUnaryRpcOrReplayingWrites(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val result = async { workspaceFeedWithResubscribeDelay(carrier, 5L).take(1).toList() }
        val first = carrier.awaitLink()
        val firstOpen = first.awaitOpen()

        first.lose(DshCarrierLostException("socket lost"))
        val second = carrier.awaitLink()
        val secondOpen = second.awaitOpen()

        assertEquals(1, first.closed.size)
        assertEquals(2, carrier.links.size)
        assertEquals(0, carrier.calls)
        assertEquals("workspace/follow", secondOpen.endpoint)
        assertEquals(buildJsonObject { putJsonObject("args") {} }, secondOpen.payload)

        second.item(secondOpen.streamId, json("""
            {"type":"baseline","value":{"items":[],"archivedSessionIds":[],"pinnedSessionIds":[]}}
        """))
        val snapshots = withTimeout(TEST_TIMEOUT_MS) { result.await() }
        assertEquals(1, snapshots.size)
        assertEquals(emptyList<Workspace>(), snapshots.single().workspaces)
    }

    @Test(timeout = 30_000)
    fun transportOpenFailuresResubscribeUntilALinkConnects(): Unit = runBlocking {
        val carrier = FakeCarrier()
        carrier.transportFailuresBeforeSuccess = 2
        val result = async { workspaceFeedWithResubscribeDelay(carrier, 5L).take(1).toList() }

        val link = carrier.awaitLink()
        val open = link.awaitOpen()
        assertEquals(3, carrier.openAttempts)
        assertEquals(1, carrier.links.size)

        link.item(open.streamId, json("""
            {"type":"baseline","value":{"items":[],"archivedSessionIds":[],"pinnedSessionIds":[]}}
        """))
        val snapshots = withTimeout(TEST_TIMEOUT_MS) { result.await() }
        assertEquals(1, snapshots.size)
        assertEquals(0, carrier.calls)
    }

    @Test(timeout = 30_000)
    fun unauthorizedHttpRefusalBeforeTheFirstBaselineIsFatal(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val refusal = DshHttpException(401, "unauthorized")
        carrier.openFailures += refusal
        val result = async { runCatching { workspaceFeedWithResubscribeDelay(carrier, 5L).toList() } }

        try {
            withTimeout(TEST_TIMEOUT_MS) { result.await().getOrThrow() }
            fail("expected the HTTP refusal")
        } catch (error: DshHttpException) {
            assertSame(refusal, error)
        }
        assertEquals(1, carrier.openAttempts)
        assertEquals(0, carrier.links.size)
    }

    @Test(timeout = 30_000)
    fun nonAuthHttpOpenFailuresResubscribeUntilALinkConnects(): Unit = runBlocking {
        val carrier = FakeCarrier()
        carrier.openFailures += DshHttpException(404, "remote.mux missing")
        val result = async { workspaceFeedWithResubscribeDelay(carrier, 5L).take(1).toList() }

        val link = carrier.awaitLink()
        val open = link.awaitOpen()
        assertEquals(2, carrier.openAttempts)

        link.item(open.streamId, json("""
            {"type":"baseline","value":{"items":[],"archivedSessionIds":[],"pinnedSessionIds":[]}}
        """))
        val snapshots = withTimeout(TEST_TIMEOUT_MS) { result.await() }
        assertEquals(1, snapshots.size)
    }

    @Test(timeout = 30_000)
    fun cancellingDuringResubscribeDoesNotOpenAnotherLink(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val job = launch {
            workspaceFeedWithResubscribeDelay(carrier, 50L).collect { }
        }
        val link = carrier.awaitLink()
        val open = link.awaitOpen()

        link.end(open.streamId)
        job.cancelAndJoin()

        assertEquals(listOf(open.streamId), link.cancelled)
        assertEquals(1, link.closed.size)
        assertEquals(1, carrier.links.size)
    }

    @Test(timeout = 30_000)
    fun cancellingCollectionCancelsTheStreamAndClosesTheLink(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val job = launch {
            workspaceFeedWithResubscribeDelay(carrier, 5L).collect { }
        }
        val link = carrier.awaitLink()
        val open = link.awaitOpen()

        job.cancelAndJoin()

        assertEquals(listOf(open.streamId), link.cancelled)
        assertEquals(listOf(1000 to "workspace feed closed"), link.closed)
        assertEquals(1, carrier.links.size)
        assertEquals(0, carrier.closeCalls)
    }

    internal class FakeCarrier : DshCarrier {
        override val kind: String = "fake"
        val links = mutableListOf<FakeLink>()
        var calls = 0
        var lastCall: Pair<String, JsonObject>? = null
        var openAttempts = 0
        var closeCalls = 0
        var transportFailuresBeforeSuccess = 0
        val openFailures = mutableListOf<Throwable>()
        private val openedLinks = Channel<FakeLink>(Channel.UNLIMITED)

        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls++
            lastCall = endpoint to args
            return DshRpcResult.Ok(null)
        }

        override suspend fun close() {
            closeCalls++
        }

        override suspend fun openLink(options: DshMuxOptions): DshMuxLink {
            openAttempts++
            if (openFailures.isNotEmpty()) throw openFailures.removeAt(0)
            if (transportFailuresBeforeSuccess > 0) {
                transportFailuresBeforeSuccess--
                throw DshTransportException("offline")
            }
            val link = FakeLink()
            links += link
            openedLinks.trySend(link)
            return link
        }

        suspend fun awaitLink(): FakeLink = withTimeout(TEST_TIMEOUT_MS) { openedLinks.receive() }
    }

    internal class FakeLink : DshMuxLink {
        data class Open(val streamId: String, val endpoint: String, val payload: JsonObject)

        val opens = mutableListOf<Open>()
        val cancelled = mutableListOf<String>()
        val closed = mutableListOf<Pair<Int, String>>()
        private val opened = CompletableDeferred<Open>()
        private var frameHandler: DshMuxFrameHandler? = null
        private var lossHandler: DshMuxLossHandler? = null

        override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) {
            frameHandler = onFrame
            lossHandler = onLost
        }

        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            val open = Open(streamId, endpoint, payload)
            opens += open
            opened.complete(open)
        }

        override fun sendItem(streamId: String, value: JsonElement?) = Unit

        override fun endUplink(streamId: String) = Unit

        override fun cancel(streamId: String) {
            cancelled += streamId
        }

        override suspend fun close(code: Int, reason: String) {
            closed += code to reason
        }

        suspend fun awaitOpen(): Open = withTimeout(TEST_TIMEOUT_MS) { opened.await() }

        fun item(streamId: String, value: JsonElement?) {
            frameHandler?.invoke(buildJsonObject {
                put("type", "item")
                put("streamId", streamId)
                put("value", value ?: JsonNull)
            })
        }

        fun end(streamId: String) {
            frameHandler?.invoke(buildJsonObject {
                put("type", "end")
                put("streamId", streamId)
            })
        }

        fun error(streamId: String, code: String, message: String, details: JsonObject? = null) {
            frameHandler?.invoke(buildJsonObject {
                put("type", "error")
                put("streamId", streamId)
                putJsonObject("error") {
                    put("code", code)
                    put("message", message)
                    if (details != null) put("details", details)
                }
            })
        }

        fun lose(failure: DshCarrierLostException) {
            lossHandler?.invoke(failure, null)
        }
    }

    private companion object {
        fun json(text: String): JsonObject =
            Json.parseToJsonElement(text.trimIndent()).jsonObject

        fun workspace(
            id: String,
            title: String,
            sessions: List<String> = emptyList(),
            updatedAt: String? = null,
        ): JsonObject {
            val sessionArray = sessions.joinToString(",") { "\"$it\"" }
            val updated = updatedAt?.let { ",\"updatedAt\":\"$it\"" } ?: ""
            return json("""
                {"workspaceId":"$id","path":"/srv/$id","title":"$title","sessionIds":[$sessionArray]$updated}
            """)
        }
    }
}
