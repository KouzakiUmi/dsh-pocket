package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.File
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkspaceBackupTest {
    @get:Rule val tmp = TemporaryFolder()
    private val secrets = MemorySecrets()
    private val host = BackupPeer("https://server", "one", "Host", "fingerprint", "device")
    private val bytes = "abc".encodeToByteArray()
    private val digest = sha256(bytes)
    private val row = SessionBackup(host, "w", "source", "sensitive", 1, 3, digest)
    private val pending = BackupRestore(row.id, host, "new")
    private val capabilities = setOf("session.transfer.export.v1", "session.transfer.import.v1")
    private fun reply(text: String) = RpcReply(Json.parseToJsonElement(text))
    private fun transfer(rpc: FakeRpc) = WorkspaceBackupTransfer(rpc, capabilities, host) { true }
    private fun importReply(method: String, args: JsonObject): RpcReply = when (method) {
        "session.transfer.import.open" -> {
            assertEquals("new", args.str("workspaceId"))
            assertEquals(row.sessionId, args.str("sourceSessionId"))
            assertEquals(pending.batchId, args.str("batchId"))
            reply("""{"handle":"h","chunkBytes":2,"maxBytes":8}""")
        }
        "session.transfer.import.chunk" -> {
            val offset = args.num("offset").toInt()
            assertEquals("h", args.str("handle"))
            val block = Base64.getDecoder().decode(args.str("data"))
            val end = offset + block.size
            assertArrayEquals(bytes.copyOfRange(offset, end), block)
            reply("""{"receivedBytes":$end}""")
        }
        else -> error("Unexpected RPC $method")
    }

    @Test fun exportVerifiesEachChunkAndKeepsRowsWhenCloseFails() = runBlocking {
        val rpc = FakeRpc { method, args ->
            when (method) {
                "session.transfer.export.open" -> {
                    assertEquals("workspace", args["scope"].obj().str("kind"))
                    reply("""{"handle":"h","chunkBytes":2,"sessions":[{"sessionId":"s","throughSeq":-1}]}""")
                }
                "session.transfer.export.read" -> when (args.num("offset")) {
                    0L -> reply("""{"offset":0,"data":"YWI="}""")
                    2L -> reply("""{"offset":2,"data":"Yw==","totalBytes":3,"sha256":"$digest"}""")
                    else -> error("Unexpected offset")
                }
                "session.transfer.export.close" -> throw DshTransportException("closed")
                else -> error("Unexpected request")
            }
        }
        var saved = 0
        val closed = transfer(rpc).export("w", null, { true }) { entry, data, hash ->
            assertArrayEquals(bytes, data)
            assertEquals(digest, hash)
            assertEquals(BackupEntry("s", -1), entry)
            saved++
        }
        assertFalse(closed)
        assertEquals(1, saved)
        assertEquals(4, rpc.calls.size)
    }

    @Test fun integrityAndOwnershipAreCheckedBeforeAnyMutation() = runBlocking {
        val rpc = FakeRpc()
        val transfer = transfer(rpc)
        suspend fun restore(data: ByteArray, receipt: BackupRestore) {
            transfer.restore(row, data, receipt, { true }) { fail("commit") }
        }
        assertTrue(runCatching { restore(byteArrayOf(0), pending) }.isFailure)
        assertTrue(runCatching { restore(bytes, pending.copy(target = host.copy(deviceId = "later"))) }.isFailure)
        assertTrue(runCatching { transfer.status(pending.copy(target = host.copy(fingerprint = "new"))) }.isFailure)
        assertTrue(runCatching {
            WorkspaceBackupTransfer(rpc, emptySet(), host) { true }.export("w", null, { true }) { _, _, _ -> }
        }.isFailure)
        assertTrue(rpc.calls.isEmpty())
    }

    @Test fun failedDurableWriteAbortsButNeverCommitsAndBadAcknowledgementsDoNotAdvance() = runBlocking {
        for (badAck in listOf(false, true)) {
            val rpc = FakeRpc { method, args ->
                when {
                    method.endsWith(".abort") -> RpcReply(EMPTY)
                    badAck && method.endsWith(".chunk") -> reply("""{"receivedBytes":0}""")
                    else -> importReply(method, args)
                }
            }
            assertTrue(runCatching {
                transfer(rpc).restore(row, bytes, pending, { true }) { error("storage unavailable") }
            }.isFailure)
            assertTrue(rpc.calls.last().first.endsWith(".abort"))
            assertTrue(rpc.calls.none { it.first.endsWith(".commit") })
            assertEquals(if (badAck) 1 else 2, rpc.calls.count { it.first.endsWith(".chunk") })
        }
    }

    @Test fun pendingRecordSurvivesLostCommitUnknownStatusAndDeviceChangeUntilExplicitCheck() = runBlocking {
        val directory = tmp.newFolder()
        val store = WorkspaceBackupStore.open(directory, secrets)
        store.add(row, bytes)
        var complete = false
        val rpc = FakeRpc { method, args ->
            when (method) {
                "session.transfer.import.commit" -> {
                    assertEquals(pending.requestId, args.str("requestId"))
                    assertEquals(pending, WorkspaceBackupStore.open(directory, secrets).restores.single())
                    throw DshTransportException("RPC_TIMEOUT")
                }
                "session.transfer.import.status" -> {
                    assertEquals(pending.batchId, args.str("batchId"))
                    assertEquals(pending.requestId, args.str("requestId"))
                    if (complete) reply("""{"status":"completed","sessionId":"out","workspaceAttached":false}""")
                    else reply("""{"status":"unknown"}""")
                }
                else -> importReply(method, args)
            }
        }
        val failure = runCatching {
            transfer(rpc).restore(row, bytes, pending, { true }) { store.record(pending) }
        }.exceptionOrNull()
        assertTrue(failure is BackupUnknown)
        val next = WorkspaceBackupStore.open(directory, secrets)
        assertEquals(pending, next.unresolved(row, host.copy(deviceId = "next")))
        assertNull(transfer(rpc).status(pending))
        assertTrue(runCatching { next.record(BackupRestore(row.id, host, "another-workspace")) }.isFailure)
        complete = true
        next.record(pending.completed(transfer(rpc).status(pending)!!))
        val finished = WorkspaceBackupStore.open(directory, secrets)
        assertNull(finished.unresolved(row, host))
        assertEquals(false, finished.restores.single().workspaceAttached)
        assertTrue(runCatching { store.forget(pending) }.isFailure)
        assertEquals(1, rpc.calls.count { it.first.endsWith(".commit") })
        assertFalse(rpc.calls.any { it.first.endsWith(".abort") })
    }

    @Test fun encryptedCatalogMatchesDartLayoutAndLostKeyOrDamagedBlobCannotEraseIt() = runBlocking {
        val directory = tmp.newFolder()
        val store = WorkspaceBackupStore.open(directory, secrets)
        store.add(row, bytes)
        store.record(pending)
        val partial = pending.partial(DshRemoteException("SESSION_TRANSFER_WRITE_FAILED", "detail",
            buildJsonObject { put("sessionId", "partial") }))!!
        store.record(partial)
        val catalog = File(directory, "catalog.enc")
        val encrypted = catalog.readBytes()
        val key = Base64.getDecoder().decode(secrets.records.getValue("remote.session_backup.v1.key"))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, encrypted.copyOf(12)))
        val decoded = Json.parseToJsonElement(cipher.doFinal(encrypted.copyOfRange(12, encrypted.size)).decodeToString()).obj()
        assertEquals(1L, decoded.num("version"))
        assertEquals(row.id, decoded["backups"]!!.jsonArray.single().obj().str("id"))
        val reopened = WorkspaceBackupStore.open(directory, secrets)
        assertArrayEquals(bytes, reopened.read(row))
        assertEquals(partial, reopened.unresolved(row, host))
        val blob = File(directory, row.id + ".enc")
        blob.writeBytes(blob.readBytes().also { it[0] = (it[0].toInt() xor 1).toByte() })
        assertTrue(runCatching { reopened.read(row) }.isFailure)
        secrets.records.clear()
        assertTrue(runCatching { WorkspaceBackupStore.open(directory, secrets) }.isFailure)
        assertTrue(secrets.records.isEmpty())
        assertArrayEquals(encrypted, catalog.readBytes())
    }
}
