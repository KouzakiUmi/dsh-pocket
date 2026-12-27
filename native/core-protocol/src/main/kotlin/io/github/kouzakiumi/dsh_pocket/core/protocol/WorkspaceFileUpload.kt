package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.io.InputStream
import java.util.Base64
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/**
 * Optional live Remote plugin session. The workspace.upload.* methods run on
 * the authenticated tunnel itself, never as ordinary /api/ Gateway endpoints.
 * A reconnect must expose a different connection object, a disconnect null.
 */
interface WorkspaceFileUploadCarrier : DshCarrier {
    val workspaceFileConnection: WorkspaceFileConnection?

    /** Check the negotiated request budget before allocating the base64 payload. */
    fun canStagePromptFile(sessionId: String, name: String, size: Int): Boolean = true
}

interface WorkspaceFileConnection {
    val capabilities: Set<String>
    suspend fun request(method: String, args: JsonObject, timeout: Duration): JsonElement?
}

private val reserved = Regex("""^(con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\.|$)""", RegexOption.IGNORE_CASE)

fun validWorkspaceUploadName(name: String, maxBytes: Int = 220): Boolean =
    name.length in 1..maxBytes && name.encodeToByteArray().size <= maxBytes &&
        name.none { it.isISOControl() || it in "/\\<>:\"|?*" } && !name.endsWith('.') &&
        !name.endsWith(' ') && !name.startsWith(".dsh-upload-") && !reserved.containsMatchIn(name)

/** Pin one explicit selection and its entire batch to the original live link. */
class WorkspaceFileUpload private constructor(
    private val owner: WorkspaceFileUploadCarrier,
    private val connection: WorkspaceFileConnection,
    private val sessionId: String,
    private val current: () -> Boolean,
) {
    companion object {
        private const val CAPABILITY = "workspace.upload.v1"

        fun capture(carrier: DshCarrier, sessionId: String, current: () -> Boolean = { true }): WorkspaceFileUpload? {
            if (carrier !is WorkspaceFileUploadCarrier || sessionId.isBlank() || sessionId.length > 512) return null
            val connection = carrier.workspaceFileConnection ?: return null
            if (CAPABILITY !in connection.capabilities) return null
            return WorkspaceFileUpload(carrier, connection, sessionId, current)
        }
    }

    val active: Boolean get() = current() && owner.workspaceFileConnection === connection && CAPABILITY in connection.capabilities

    private suspend fun checkCurrent() {
        currentCoroutineContext().ensureActive()
        if (!active) throw DshClosedException()
    }

    private suspend fun send(method: String, args: JsonObject): JsonObject {
        checkCurrent()
        val result = connection.request("workspace.upload.$method", args, 120.seconds)
        checkCurrent()
        return result as? JsonObject ?: invalid()
    }

    /** Caller owns [source]. A refusal or a lost acknowledgement never replays a mutation. */
    suspend fun upload(
        name: String,
        totalBytes: Long,
        source: InputStream,
        progress: (Long) -> Unit = {},
    ): String {
        require(validWorkspaceUploadName(name))
        require(totalBytes in 0..WORKSPACE_FILE_TRANSFER_LIMIT)
        checkCurrent()
        // The Remote protocol uses UUIDv7 for transfer handles.
        val random = UUID.randomUUID()
        val uploadId = UUID((System.currentTimeMillis() shl 16) or 0x7000L or (random.mostSignificantBits and 0xfffL),
            random.leastSignificantBits).toString()
        val scope = buildJsonObject {
            put("sessionId", sessionId)
            put("uploadId", uploadId)
        }
        var committed = false
        try {
            val opened = send("open", buildJsonObject {
                scope.forEach { (key, value) -> put(key, value) }
                put("name", name)
                put("totalBytes", totalBytes)
            })
            val size = (opened["chunkBytes"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                ?.takeIf { it in 1..64 * 1024 } ?: invalid()
            if (opened["uploadId"] != JsonPrimitive(uploadId)) invalid()
            var offset = 0L
            val buffer = ByteArray(size)
            while (offset < totalBytes) {
                checkCurrent()
                val length = minOf(size.toLong(), totalBytes - offset).toInt()
                var read = 0
                while (read < length) {
                    currentCoroutineContext().ensureActive()
                    val count = source.read(buffer, read, length - read)
                    if (count <= 0) invalid()
                    read += count
                }
                val part = if (length == size) buffer else buffer.copyOf(length)
                val ack = send("chunk", buildJsonObject {
                    scope.forEach { (key, value) -> put(key, value) }
                    put("offset", offset)
                    put("data", Base64.getEncoder().encodeToString(part))
                })
                offset += length
                if (ack["uploadId"] != JsonPrimitive(uploadId) || ack["receivedBytes"] != JsonPrimitive(offset)) invalid()
                progress(offset)
            }
            if (source.read() != -1) invalid()
            val result = send("commit", scope)
            val finalName = (result["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid()
            if (!validWorkspaceUploadName(finalName, 227) || result["path"] != JsonPrimitive("./$finalName") ||
                result["bytes"] != JsonPrimitive(totalBytes)
            ) invalid()
            committed = true
            return finalName
        } finally {
            if (!committed) {
                // Opening may have timed out after allocation. Never abort on a
                // new connection, and never hide the original error.
                withContext(NonCancellable) {
                    withTimeoutOrNull(5_000L) {
                        try { connection.request("workspace.upload.abort", scope, 5.seconds) } catch (_: Exception) { }
                    }
                }
            }
        }
    }

    private fun invalid(): Nothing = throw DshProtocolException("Invalid workspace upload acknowledgement or byte count")
}
