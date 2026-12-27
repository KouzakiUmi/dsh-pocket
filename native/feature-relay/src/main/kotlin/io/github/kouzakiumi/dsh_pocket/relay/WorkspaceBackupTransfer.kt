package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal const val BACKUP_MAX_BYTES = 8 * 1024 * 1024
private const val MAX_CHUNK = 256L * 1024

internal data class BackupPeer(
    val server: String, val hostId: String, val hostName: String, val fingerprint: String, val deviceId: String,
) {
    fun sameHost(other: BackupPeer) = server == other.server && hostId == other.hostId && fingerprint == other.fingerprint
    fun sameDevice(other: BackupPeer) = sameHost(other) && deviceId == other.deviceId
}

internal data class BackupEntry(val sessionId: String, val throughSeq: Long)
internal data class BackupReceipt(val sessionId: String, val workspaceAttached: Boolean)
internal class BackupUnknown : Exception()
internal class BackupCancelled : Exception()

internal fun verifyBackup(bytes: ByteArray, size: Long, digest: String) {
    if (bytes.size !in 1..BACKUP_MAX_BYTES || bytes.size.toLong() != size || digest != sha256(bytes)) {
        throw DshRemoteException("SESSION_TRANSFER_INTEGRITY", "SESSION_TRANSFER_INTEGRITY")
    }
}

/** Only RelayConnect constructs this for the currently authorized phone/Host pair. Each handle
 * belongs to a single encrypted connection. Never reopen handles or replay a commit after loss. */
internal class WorkspaceBackupTransfer(
    private val rpc: TunnelRpc,
    private val capabilities: Set<String>,
    val peer: BackupPeer,
    private val current: () -> Boolean,
) {
    val canExport get() = current() && "session.transfer.export.v1" in capabilities
    val canImport get() = current() && "session.transfer.import.v1" in capabilities

    private suspend fun call(method: String, params: JsonObject, cleanup: Boolean = false): JsonElement? {
        currentCoroutineContext().ensureActive()
        if (!current() || rpc.lost.value) throw DshClosedException()
        if (method.startsWith("export.")) enforce(canExport) else enforce(canImport)
        val result = rpc.request("session.transfer.$method", params, if (cleanup) 5.seconds else 30.seconds)
        if (!current() || rpc.lost.value) throw DshClosedException()
        return result.value
    }

    private suspend fun release(method: String, handle: String): Boolean = withContext(NonCancellable) {
        try {
            call(method, buildJsonObject { put("handle", handle) }, cleanup = true)
            true
        } catch (_: Exception) { false }
    }

    /** Persist one verified gzip at a time. A failed close cannot invalidate previously saved rows. */
    suspend fun export(
        workspaceId: String, sessionId: String?, live: suspend () -> Boolean,
        save: suspend (BackupEntry, ByteArray, String) -> Unit,
    ): Boolean {
        if (!live()) throw BackupCancelled()
        val opened = call("export.open", buildJsonObject {
            putJsonObject("scope") {
                if (sessionId == null) {
                    put("kind", "workspace")
                    put("workspaceId", workspaceId)
                } else {
                    put("kind", "session")
                    put("sessionId", sessionId)
                }
            }
        }).obj()
        val handle = opened.str("handle")
        var closed: Boolean
        try {
            val chunkBytes = opened.num("chunkBytes", 1, MAX_CHUNK).toInt()
            val manifest = opened["sessions"] as? JsonArray ?: invalid()
            enforce(manifest.size <= 2048)
            val entries = manifest.map {
                val row = it.obj()
                BackupEntry(row.str("sessionId"), row.num("throughSeq", -1))
            }
            for (entry in entries) {
                val bytes = ByteArrayOutputStream()
                while (true) {
                    if (!live()) throw BackupCancelled()
                    val chunk = call("export.read", buildJsonObject {
                        put("handle", handle)
                        put("sessionId", entry.sessionId)
                        put("offset", bytes.size())
                    }).obj()
                    enforce(chunk.num("offset") == bytes.size().toLong())
                    val text = chunk["data"].text() ?: invalid()
                    enforce(text.length <= ((chunkBytes + 2) / 3) * 4)
                    val block = try { Base64.getDecoder().decode(text) } catch (_: IllegalArgumentException) { invalid() }
                    enforce(block.size <= chunkBytes && Base64.getEncoder().encodeToString(block) == text)
                    if (bytes.size() + block.size > BACKUP_MAX_BYTES) tooLarge()
                    bytes.write(block)
                    if ("totalBytes" in chunk || "sha256" in chunk) {
                        val data = bytes.toByteArray()
                        val digest = chunk.str("sha256", 64)
                        verifyBackup(data, chunk.num("totalBytes"), digest)
                        if (!live()) throw BackupCancelled()
                        save(entry, data, digest)
                        break
                    }
                    enforce(block.isNotEmpty())
                }
            }
        } finally { closed = release("export.close", handle) }
        return closed
    }

    suspend fun restore(
        row: SessionBackup, bytes: ByteArray, pending: BackupRestore,
        live: suspend () -> Boolean, beforeCommit: suspend () -> Unit,
    ): BackupReceipt {
        enforce(pending.pending && pending.backupId == row.id && pending.target.sameDevice(peer))
        verifyBackup(bytes, row.totalBytes, row.sha256)
        if (!live()) throw BackupCancelled()
        val opened = call("import.open", buildJsonObject {
            put("workspaceId", pending.workspaceId)
            put("batchId", pending.batchId)
            put("sourceSessionId", row.sessionId)
            put("formatVersion", 1)
        }).obj()
        val handle = opened.str("handle")
        var commit = false
        try {
            val chunkBytes = opened.num("chunkBytes", 1, MAX_CHUNK).toInt()
            if (row.totalBytes > opened.num("maxBytes", 1, BACKUP_MAX_BYTES.toLong())) tooLarge()
            var offset = 0
            while (offset < bytes.size) {
                if (!live()) throw BackupCancelled()
                val end = minOf(offset + chunkBytes, bytes.size)
                val ack = call("import.chunk", buildJsonObject {
                    put("handle", handle)
                    put("offset", offset)
                    put("data", Base64.getEncoder().encodeToString(bytes.copyOfRange(offset, end)))
                }).obj()
                enforce(ack.num("receivedBytes") == end.toLong())
                offset = end
            }
            if (!live()) throw BackupCancelled()
            beforeCommit()
            if (!live()) throw BackupCancelled()
            commit = true
            try {
                return call("import.commit", buildJsonObject {
                    put("handle", handle)
                    put("requestId", pending.requestId)
                    put("totalBytes", row.totalBytes)
                    put("sha256", row.sha256)
                }).obj().receipt()
            } catch (failure: Exception) {
                if (failure is DshRemoteException && failure.code != "TRANSPORT_CLOSED") throw failure
                throw BackupUnknown()
            }
        } finally {
            if (!commit) release("import.abort", handle)
        }
    }

    suspend fun status(pending: BackupRestore): BackupReceipt? {
        enforce(pending.pending && pending.target.sameDevice(peer))
        val result = call("import.status", buildJsonObject {
            put("batchId", pending.batchId)
            put("requestId", pending.requestId)
        }).obj()
        return when (result.str("status")) {
            "unknown" -> null
            "completed" -> result.receipt()
            else -> invalid()
        }
    }

    private fun JsonObject.receipt() = BackupReceipt(str("sessionId"), this["workspaceAttached"].flag() ?: invalid())
    private fun tooLarge(): Nothing = throw DshRemoteException("SESSION_TRANSFER_TOO_LARGE", "SESSION_TRANSFER_TOO_LARGE")
}
