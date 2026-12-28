// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatCommandCompactionBusy
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatCommandCompactionStorage
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionCommandNotice
import java.io.ByteArrayInputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

internal const val REMOTE_V3 = "harness.remote.v3"

internal class FakeRpc(
    private val respond: suspend (String, JsonObject) -> RpcReply = { _, _ -> RpcReply(EMPTY) },
) : TunnelRpc {
    override val lost = MutableStateFlow(false)
    override val mode = "relay"
    override var onEvent: ((String, JsonObject, Int) -> Unit)? = null
    val calls = CopyOnWriteArrayList<Pair<String, JsonObject>>()

    override suspend fun request(method: String, params: JsonObject, timeout: Duration): RpcReply {
        calls.add(method to params)
        return respond(method, params)
    }

    override fun close() { lost.value = true }
}

class RelayCarrierTest {
    @Test fun rc1StreamsAndWritesAreNeverRetriedAsReads() {
        val reads = listOf("agentPresets/label", "agentPresets/composed", "worktreeUi/worktreeBases",
            "pluginManager/readBundleDetail", "schedule/view", "schedule/deliveryLimits", "session/events",
            "workspace/checkResources", "workspaceFiles/search")
        val streams = listOf("execHostOption/watchHosts", "execHostOption/connect", "session/searchStream",
            "userQuestions/watchTimeout", "worktreeUi/follow")
        val writes = listOf("execHostOption/listDirectories", "execHostOption/createWorkspace", "schedule/create",
            "schedule/deleteInactive", "session/resumeQueue", "subagents/selectModelByUser", "userQuestions/holdTimeout",
            "worktreeUi/cancelWorktree", "worktreeUi/continueInProject", "worktreeUi/requestWorktree",
            "worktreeUi/restoreWorktree", "worktreeUi/retryWorktree", "worktreeUi/revisit", "worktreeUi/stopCreation",
            "worktreeUi/worktreeCleanup", "workspace/archiveAllSessions", "workspace/updateEnvironment")
        for (endpoint in reads + streams + writes) {
            assertTrue(endpoint, endpoint in ALLOWED)
            assertEquals(endpoint, endpoint in streams, endpoint in STREAMS)
            assertEquals(endpoint, endpoint in reads, mayReplay(endpoint, EMPTY))
        }
    }

    @Test fun onlyCurrentIcePairProvidesRouteLatencyAndAddressFamilies() {
        val transport = IceRow("transport", mapOf("selectedCandidatePairId" to "current"))
        val pair = IceRow("candidate-pair", mapOf("state" to "succeeded", "currentRoundTripTime" to 0.0126,
            "localCandidateId" to "local", "remoteCandidateId" to "remote"))
        fun host(ip: String, protocol: String) = IceRow("remote-candidate",
            mapOf("candidateType" to "host", "address" to ip, "protocol" to protocol))
        val rows = mapOf("transport" to transport, "current" to pair,
            "old" to IceRow("candidate-pair", mapOf("state" to "succeeded", "nominated" to true,
                "currentRoundTripTime" to 0.999)),
            "local" to IceRow("local-candidate", mapOf("candidateType" to "host", "address" to "192.168.1.2",
                "protocol" to "udp")),
            "remote" to host("fd00::2", "UDP"))
        val measured = checkNotNull(selectedNetwork(rows))
        assertEquals("lan", measured.path)
        assertEquals(12L, measured.latencyMs)
        assertEquals("IPv4", measured.localIp)
        assertEquals("IPv6", measured.remoteIp)
        assertEquals("UDP", measured.protocol)
        val hidden = checkNotNull(selectedNetwork(rows + ("remote" to host("hidden.local", "TCP"))))
        assertNull(hidden.remoteIp)
        assertNull(hidden.protocol)
        assertNull(selectedNetwork(rows - "current"))
        assertNull(selectedNetwork(rows + ("other" to IceRow("transport", mapOf("selectedCandidatePairId" to "old")))))
        assertNull(selectedNetwork(rows + ("current" to IceRow("candidate-pair", mapOf("state" to "failed")))))
        for (invalid in listOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0, 3601.0)) {
            val bad = IceRow("candidate-pair", pair.fields + ("currentRoundTripTime" to invalid))
            assertNull(selectedNetwork(rows + ("current" to bad))?.latencyMs)
        }
    }

    @Test fun diagnosticsRejectLateSamplesAndNeverProbeTheRelay(): Unit = runBlocking {
        var active = true
        val pending = CompletableDeferred<RelayIce>()
        val selected = RelayNetwork(false, 24L, null, RelayIce("p2p", 18L, null, null, "UDP")) { pending.await() }
        val read = async(start = CoroutineStart.UNDISPATCHED) { selected.refresh { active } }
        active = false
        pending.complete(RelayIce("lan", 2L, null, null, "UDP"))
        assertFalse(read.await())
        assertEquals("p2p", selected.state.value.path)
        val relay = RelayNetwork(true, 31L, RelayFallback.DirectTimeout, null) { error("never probe") }
        assertFalse(relay.refresh { true })
        assertEquals("relay", relay.state.value.path)
        assertNull(relay.state.value.ice)
    }

    @Test fun largeAttachmentsUseWorkspaceUntilTheCurrentTunnelHasIssuedAReceipt(): Unit = runBlocking {
        val rpc = FakeRpc { _, _ -> RpcReply(buildJsonObject {
            put("ok", true)
            putJsonObject("value") { put("receiptId", "receipt") }
        }) }
        val carrier = RelayCarrier(rpc, setOf(REMOTE_V3, "workspace.upload.v1", TRANSFER), null)
        val size = 2 * 1024 * 1024
        assertTrue(carrier.canStagePromptFile("s", "a.txt", 1))
        assertFalse(carrier.canStagePromptFile("s", "a.txt", size))
        assertTrue(rpc.calls.isEmpty())
        assertTrue(carrier.call("fileUploads/upload", EMPTY) is DshRpcResult.Ok)
        assertTrue(carrier.canStagePromptFile("s", "a.txt", size))
        assertFalse(carrier.canStagePromptFile("s", "a.txt", 31 * 1024 * 1024))
        carrier.close()
        assertFalse(carrier.canStagePromptFile("s", "a.txt", 1))
        val direct = RelayCarrier(FakeRpc(), setOf(REMOTE_V3), null)
        assertFalse(direct.canStagePromptFile("s", "a.txt", size))
        direct.close()
    }

    private val compactPeer = BackupPeer("https://example.invalid", "host", "Host", "test", "phone")
    private val compactCaps = setOf(REMOTE_V3, COMPACTION_CAPABILITY)
    private val strings = L10n.forTag("en")
    private fun compactReply(state: String, session: String = "s") = RpcReply(buildJsonObject {
        put("sessionId", session); put("operationId", "op"); put("state", state)
    })

    @Test fun compactionRequiresBothTheExactCapabilityAndVerifiedPeer(): Unit = runBlocking {
        val rpc = FakeRpc()
        val legacy = RelayCarrier(rpc, setOf(REMOTE_V3, "remote.history.compact.v1"), null, backupPeer = compactPeer)
        assertFalse(legacy.tracksCompaction("/compact"))
        assertNull(legacy.relayCompaction("s", MemorySecrets(), this, { strings }, { true }) {})
        assertTrue(legacy.call(CompactMethod.Submit.wire, EMPTY) is DshRpcResult.Error)
        assertTrue(runCatching { legacy.compact(CompactMethod.Submit, "s", "id") }.isFailure)
        assertTrue(rpc.calls.isEmpty())
        legacy.close()
        val unknown = RelayCarrier(FakeRpc(), compactCaps, null)
        assertTrue(unknown.tracksCompaction(" /compact  "))
        assertFalse(unknown.tracksCompaction("/compact now"))
        assertFalse(unknown.tracksCompaction("/compaction"))
        assertNull(unknown.relayCompaction("s", MemorySecrets(), this, { strings }, { true }) {})
        unknown.close()
    }

    @Test fun remoteCancelSupersedesLateStatusAndForegroundOnlyObservesTheVerifiedOperation(): Unit = runBlocking {
        val secrets = MemorySecrets()
        val rows = mutableListOf<SessionCommandNotice>()
        val late = CompletableDeferred<RpcReply>()
        var polled = false
        val rpc = FakeRpc { method, params ->
            assertEquals("s", params.str("sessionId"))
            when (method) {
                CompactMethod.Submit.wire -> {
                    val saved = Json.parseToJsonElement(secrets.records.values.single()).obj()
                    assertEquals(params.str("requestId"), saved.str("requestId"))
                    assertFalse("operationId" in saved)
                    compactReply("accepted")
                }
                CompactMethod.Cancel.wire -> compactReply("cancelling")
                CompactMethod.Status.wire -> {
                    assertEquals("op", params.str("operationId"))
                    if (polled) compactReply("cancelled") else { polled = true; late.await() }
                }
                else -> error(method)
            }
        }
        val carrier = RelayCarrier(rpc, compactCaps, null, backupPeer = compactPeer)
        val scope = CoroutineScope(coroutineContext + Dispatchers.Unconfined)
        val controller = checkNotNull(carrier.relayCompaction("s", secrets, scope, { strings }, { true }) { rows += it })
        controller.submit()
        controller.submit()
        assertEquals(2, rpc.calls.size)
        val stop = checkNotNull(rows.last().action)
        stop.invoke()
        late.complete(compactReply("running"))
        stop.invoke()
        assertNull(rows.last().action)
        assertFalse(rows.last().done)
        assertEquals("cancelling", Json.parseToJsonElement(secrets.records.values.single()).obj().str("state"))
        controller.foreground(false)
        assertEquals(3, rpc.calls.size)
        controller.foreground(true)
        assertEquals(listOf("submit", "status", "cancel", "status"), rpc.calls.map { it.first.substringAfterLast('.') })
        assertTrue(rows.last().neutral && rows.last().done)
        assertEquals(1, rows.map { it.id }.distinct().size)
        assertTrue(secrets.records.isEmpty())
        controller.foreground(false)
        carrier.close()
    }

    @Test fun lostSubmitOnlyResumesTheStoredIdWithinTheOriginalWindow(): Unit = runBlocking {
        val key = compactRecordKey(compactPeer, "s")
        assertNotEquals(key, compactRecordKey(compactPeer.copy(deviceId = "other"), "s"))
        assertNotEquals(key, compactRecordKey(compactPeer.copy(hostId = "other"), "s"))
        assertNotEquals(key, compactRecordKey(compactPeer, "other"))
        for (age in listOf(120_000L, 120_001L, -1L)) {
            val secrets = MemorySecrets()
            val rows = mutableListOf<SessionCommandNotice>()
            val rpc = FakeRpc { method, _ ->
                if (rows.size == 1) throw DshTransportException("RPC_TIMEOUT")
                if (method == CompactMethod.Submit.wire) compactReply("accepted") else compactReply("succeeded")
            }
            val carrier = RelayCarrier(rpc, compactCaps, null, backupPeer = compactPeer)
            var time = 500_000L
            val scope = CoroutineScope(coroutineContext + Dispatchers.Unconfined)
            fun controller() = RelayCompaction(carrier, key, "s", secrets, scope, { strings }, { true }, { rows += it }, { time })
            val first = controller()
            first.submit()
            val resume = checkNotNull(rows.last().action)
            first.foreground(false)
            resume.invoke()
            assertEquals(1, rpc.calls.size)
            time += age
            val next = controller()
            next.foreground(true)
            if (age == 120_000L) {
                assertEquals(3, rpc.calls.size)
                assertEquals(rpc.calls[0], rpc.calls[1])
                assertTrue(rows.last().success)
            } else {
                assertEquals(1, rpc.calls.size)
                assertTrue(rows.last().neutral)
            }
            assertTrue(secrets.records.isEmpty())
            next.foreground(false)
            carrier.close()
        }
    }

    @Test fun storageFailureRefusalAndForeignStatusNeverTriggerAFallbackOrBlindResubmit(): Unit = runBlocking {
        val secret = MemorySecrets()
        val broken = object : SecretStore by secret {
            override suspend fun write(key: String, value: String): Unit = error("locked")
        }
        val rows = mutableListOf<SessionCommandNotice>()
        var refused = true
        val rpc = FakeRpc { method, _ ->
            if (refused) throw CompactRefusal("AGENT_BUSY", false)
            if (method == CompactMethod.Submit.wire) compactReply("accepted") else compactReply("succeeded", "other")
        }
        val carrier = RelayCarrier(rpc, compactCaps, null, backupPeer = compactPeer)
        val scope = CoroutineScope(coroutineContext + Dispatchers.Unconfined)
        var current = true
        fun connect(store: SecretStore) = checkNotNull(carrier.relayCompaction("s", store, scope, { strings }, { current }) { rows += it })
        connect(broken).submit()
        assertEquals(strings.chatCommandCompactionStorage, rows.last().text)
        assertTrue(rpc.calls.isEmpty())
        val controller = connect(secret)
        controller.submit()
        assertEquals(strings.chatCommandCompactionBusy, rows.last().text)
        assertTrue(secret.records.isEmpty())
        refused = false
        controller.submit()
        assertTrue(rows.last().neutral && !rows.last().success)
        val check = checkNotNull(rows.last().action)
        check.invoke()
        assertEquals(listOf("submit", "submit", "status", "status"), rpc.calls.map { it.first.substringAfterLast('.') })
        current = false
        checkNotNull(rows.last().action).invoke()
        assertEquals(4, rpc.calls.size)
        assertTrue(secret.records.isNotEmpty())
        controller.foreground(false)
        carrier.close()
    }

    @Test fun lateReplyAfterLoginChangeCannotReplaceCurrentReceiptOrOfferACancel(): Unit = runBlocking {
        val secrets = MemorySecrets()
        val old = mutableListOf<SessionCommandNotice>()
        val active = mutableListOf<SessionCommandNotice>()
        val late = CompletableDeferred<RpcReply>()
        val rpc = FakeRpc { method, _ ->
            if (method == CompactMethod.Submit.wire) compactReply("accepted") else late.await()
        }
        val next = FakeRpc { _, _ -> compactReply("failed") }
        val scope = CoroutineScope(coroutineContext + Dispatchers.Unconfined)
        var current = true
        val one = RelayCarrier(rpc, compactCaps, null, valid = { current }, backupPeer = compactPeer)
        val two = RelayCarrier(next, compactCaps, null, backupPeer = compactPeer)
        val previous = checkNotNull(one.relayCompaction("s", secrets, scope, { strings }, { current }) { old += it })
        previous.submit()
        val running = old.last()
        current = false
        val replacement = checkNotNull(two.relayCompaction("s", secrets, scope, { strings }, { true }) { active += it })
        replacement.foreground(true)
        late.complete(compactReply("succeeded"))
        checkNotNull(running.action).invoke()
        assertSame(running, old.last())
        assertEquals(2, rpc.calls.size)
        assertEquals(listOf(CompactMethod.Status.wire), next.calls.map { it.first })
        assertEquals(running.id, active.last().id)
        assertTrue(active.last().done && !active.last().success && !active.last().neutral)
        assertTrue(secrets.records.isEmpty())
        previous.foreground(false)
        replacement.foreground(false)
        one.close()
        two.close()
    }

    @Test fun freshV3DescriptorAndNegotiatedLimitsAreRequired() = runBlocking {
        val limit = fixture("protocol-v1/negotiation/secure-message-limit.json").obj()
        val rpc = FakeRpc { method, params ->
            when (method) {
                "harness.transport.describe" -> RpcReply(buildJsonObject {
                    putJsonArray("capabilities") { add(REMOTE_V3); add(SECURE_CAPABILITY); add("remote.history.compact.v1") }
                })
                "remote.secure.negotiate" -> {
                    assertEquals(limit["request"].obj()["payload"].obj()["params"], params)
                    RpcReply(limit["accepted"].obj()["payload"].obj()["result"])
                }
                "remote.history.configure" -> RpcReply(params)
                else -> error(method)
            }
        }
        assertTrue(REMOTE_V3 in describe(rpc, true))
        assertEquals(listOf("harness.transport.describe", "remote.secure.negotiate", "remote.history.configure"),
            rpc.calls.map { it.first })
        val conflicting = FakeRpc { _, _ ->
            RpcReply(wireObject("""{"capabilities":["harness.remote.v3","harness.remote.v1"]}"""))
        }
        assertTrue(runCatching { describe(conflicting, false) }.isFailure)
        assertEquals(1, conflicting.calls.size)
    }

    @Test fun allowlistRelocationsAndNoMutationReplay() = runBlocking {
        val rpc = FakeRpc { _, _ -> throw DshRemoteException("RESPONSE_TOO_LARGE", "RESPONSE_TOO_LARGE") }
        val carrier = RelayCarrier(rpc, setOf(REMOTE_V3, TRANSFER), "0.2.2")
        try {
            assertFalse(carrier.supportsUplink)
            // RC1 added a unary hold and a watch stream, without granting the whole namespace.
            assertTrue(carrier.allowsEndpoint("userQuestions/holdTimeout"))
            assertFalse(carrier.allowsEndpoint("userQuestions/unknown"))
            assertFalse(carrier.allowsEndpoint("workspace.upload.open"))
            assertTrue(carrier.call("session/follow") is DshRpcResult.Error)
            assertTrue(carrier.call("bogus") is DshRpcResult.Error)
            assertTrue(rpc.calls.isEmpty())
            assertTrue(carrier.call("models/initializeDefaultModel") is DshRpcResult.Error)
            assertEquals("session/initializeDefaultModel", rpc.calls.single().second.str("endpoint"))
            assertEquals("harness.remote.call", rpc.calls.single().first)
            assertTrue(carrier.call("userQuestions/holdTimeout") is DshRpcResult.Error)
            assertEquals(listOf("session/initializeDefaultModel", "userQuestions/holdTimeout"),
                rpc.calls.map { it.second.str("endpoint") })
            assertTrue(rpc.calls.all { it.first == "harness.remote.call" })
            assertEquals("models/catalog", hostEndpoint("models/catalog", "0.2.3-alpha.4"))
            assertFalse(mayReplay("dsBot/call", wireObject("""{"endpoint":"memory-view","payload":{"regenerate":true}}""")))
            assertTrue(mayReplay("session/list", EMPTY))
        } finally { carrier.close() }
    }

    @Test fun streamIdsAreIndependentAndOneLinkCannotCloseItsSibling() = runBlocking {
        val rpc = FakeRpc()
        val carrier = RelayCarrier(rpc, setOf(REMOTE_V3, STREAM_TRANSFER), "0.2.3")
        try {
            val chat = carrier.openLink()
            val workspace = carrier.openLink()
            val frames = Channel<JsonObject>(2)
            val lost = Channel<String>(2)
            chat.start({ frames.trySend(it) }, { _, _ -> lost.trySend("chat") })
            workspace.start({ frames.trySend(it) }, { _, _ -> lost.trySend("workspace") })
            chat.open("same", "session/follow", EMPTY)
            workspace.open("same", "workspace/follow", EMPTY)
            assertEquals(2, rpc.calls.size)
            val first = rpc.calls[0].second.str("streamId")
            val second = rpc.calls[1].second.str("streamId")
            assertNotEquals(first, second)
            assertTrue(rpc.calls[0].second["transferFrames"].flag() == true)
            chat.close()
            fun event(wire: String, value: String) = buildJsonObject {
                put("streamId", wire)
                put("hasValue", true)
                put("value", value)
            }
            rpc.onEvent!!("harness.remote.frame", event(first, "retired"), 64)
            rpc.onEvent!!("harness.remote.frame", event(second, "active"), 64)
            val frame = withTimeout(3000L) { frames.receive() }
            assertEquals("same", frame.str("streamId"))
            assertEquals("active", frame.str("value"))
            rpc.close()
            assertEquals("workspace", withTimeout(3000L) { lost.receive() })
            assertTrue(lost.tryReceive().isFailure)
        } finally { carrier.close() }
    }

    @Test fun transferReadReleasesHandleOnMalformedResult() = runBlocking {
        val rpc = FakeRpc { method, data ->
            when (method) {
                "harness.remote.call" -> throw DshRemoteException("RESPONSE_TOO_LARGE", "oversize")
                "harness.remote.transfer.commit" -> RpcReply(buildJsonObject {
                    put("transferId", data.str("transferId"))
                    put("kind", "chunked")
                    put("totalBytes", 3)
                    put("totalChunks", 1)
                })
                "harness.remote.transfer.read" -> RpcReply(buildJsonObject {
                    put("transferId", data.str("transferId"))
                    put("index", 1)
                    put("data", "e30K")
                })
                else -> RpcReply(EMPTY)
            }
        }
        val carrier = RelayCarrier(rpc, setOf(REMOTE_V3, TRANSFER), null)
        try {
            assertTrue(runCatching { carrier.call("session/list") }.exceptionOrNull() is DshProtocolException)
            assertEquals("harness.remote.transfer.close", rpc.calls.last().first)
            assertEquals(1, rpc.calls.drop(1).map { it.second.str("transferId") }.distinct().size)
        } finally { carrier.close() }
    }

    @Test fun workspaceUploadIsTopLevelAndPinnedToOneLiveConnection() = runBlocking {
        val rpc = FakeRpc { method, data ->
            val id = data.str("uploadId")
            RpcReply(buildJsonObject {
                when (method) {
                    "workspace.upload.open" -> { put("uploadId", id); put("chunkBytes", 3) }
                    "workspace.upload.chunk" -> { put("uploadId", id); put("receivedBytes", 3) }
                    "workspace.upload.commit" -> { put("name", "x.txt"); put("path", "./x.txt"); put("bytes", 3) }
                    else -> error(method)
                }
            })
        }
        val carrier = RelayCarrier(rpc, setOf(REMOTE_V3, "workspace.upload.v1"), null)
        try {
            val connection = carrier.workspaceFileConnection!!
            val upload = WorkspaceFileUpload.capture(carrier, "session")!!
            assertTrue(runCatching { connection.request("session/prompt", EMPTY, 5.seconds) }.isFailure)
            assertEquals("x.txt", upload.upload("x.txt", 3, ByteArrayInputStream(byteArrayOf(1, 2, 3))))
            assertEquals(listOf("workspace.upload.open", "workspace.upload.chunk", "workspace.upload.commit"),
                rpc.calls.map { it.first })
            rpc.close()
            assertFalse(upload.active)
            assertNull(carrier.workspaceFileConnection)
        } finally { carrier.close() }
    }
}
