package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import java.util.UUID

/** Wire envelopes shared by the HTTP/WebSocket carrier and its adapters. */
internal object DshWire {
    val JSON = "application/json; charset=utf-8".toMediaType()

    fun rpcRequest(rpcId: String, endpoint: String, args: JsonObject): JsonObject =
        connectionRequest(rpcId, endpoint, buildJsonObject { put("args", args) })

    fun connectionRequest(rpcId: String, method: String, payload: JsonObject): JsonObject = buildJsonObject {
        put("type", "client-request")
        put("rpcId", rpcId)
        put("method", method)
        put("payload", payload)
    }

    fun decodeRpcResponse(text: String, rpcId: String, endpoint: String): DshRpcResult {
        val envelope = parseObject(text, "$endpoint: invalid server-response envelope")
        if (envelope.string("type") != "server-response") {
            throw DshProtocolException("$endpoint: invalid server-response envelope")
        }
        val result = envelope["result"] as? JsonObject
            ?: throw DshProtocolException("$endpoint: server-response without result")
        return when (result["ok"]?.let { it as? JsonPrimitive }
            ?.takeIf { !it.isString }?.booleanOrNull) {
            true -> {
                val echoed = envelope.string("rpcId")
                if (echoed != rpcId) {
                    throw DshProtocolException("$endpoint: rpcId mismatch (sent $rpcId, got $echoed)")
                }
                DshRpcResult.Ok(result["value"]?.takeUnless { it is JsonNull })
            }
            // Gateway validation failures may echo `invalid-request` instead of rpcId.
            false -> DshRpcResult.Error(result.remoteError())
            else -> throw DshProtocolException("$endpoint: result is neither ok nor error")
        }
    }

    // The binary route responds with a result directly, without a client-request envelope.
    fun decodeUploadResponse(text: String): DshRpcResult {
        val result = parseObject(text, "Invalid upload response")
        return when (result["ok"]) {
            JsonPrimitive(true) -> DshRpcResult.Ok(result["value"] as? JsonObject
                ?: throw DshProtocolException("Missing file receipt"))
            JsonPrimitive(false) -> DshRpcResult.Error(result.remoteError())
            else -> throw DshProtocolException("Invalid upload result")
        }
    }

    fun open(streamId: String, endpoint: String, payload: JsonObject): JsonObject = buildJsonObject {
        put("type", "open")
        put("streamId", streamId)
        put("endpoint", endpoint)
        put("payload", payload)
    }

    fun item(streamId: String, value: JsonElement?): JsonObject = buildJsonObject {
        put("type", "item")
        put("streamId", streamId)
        put("value", value ?: JsonNull)
    }

    fun end(streamId: String): JsonObject = buildJsonObject {
        put("type", "end")
        put("streamId", streamId)
    }

    fun cancel(streamId: String): JsonObject = buildJsonObject {
        put("type", "cancel")
        put("streamId", streamId)
    }

    fun decodeMuxFrame(text: String): JsonObject {
        val frame = parseObject(text, "invalid Remote stream frame")
        val streamId = frame.string("streamId")
        val type = frame.string("type")
        if (streamId.isNullOrEmpty() || type == null || type !in FRAME_TYPES) {
            throw DshProtocolException("invalid Remote stream frame")
        }
        return frame
    }

    private fun parseObject(text: String, failure: String): JsonObject = try {
        Json.parseToJsonElement(text).jsonObject
    } catch (_: IllegalArgumentException) {
        throw DshProtocolException(failure)
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.remoteError(): DshRemoteException {
        val error = this["error"] as? JsonObject
        val code = error?.string("code")?.takeIf { it.isNotBlank() } ?: "unknown"
        val message = error?.string("message") ?: "Host returned an error without a message"
        return DshRemoteException(code, message, error?.get("details") as? JsonObject)
    }

    private val FRAME_TYPES = setOf("item", "end", "error")
}

internal fun httpRpcStatusMessage(status: Int, endpoint: String): String = when (status) {
    401 -> "not authenticated for $endpoint (missing/expired cookie or Host mismatch); log in again"
    403 -> "request to $endpoint refused by the Host/Origin trust fence"
    404 -> "endpoint $endpoint is not served by this Host"
    415 -> "Host rejected the content type for $endpoint"
    else -> "HTTP $status from $endpoint"
}

internal fun newRpcId(): String = UUID.randomUUID().toString()
