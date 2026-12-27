package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.*

/** Both MCP watches emit full snapshots. Only this page's own mux link is cancelled. */
internal fun DshCarrier.mcpSnapshots(endpoint: String, current: () -> Boolean): Flow<JsonElement?> = flow {
    if (!allowsEndpoint(endpoint)) {
        emit(null)
        return@flow
    }
    fun verify() { if (!current()) throw DshClosedException() }
    verify()
    val id = UUID.randomUUID().toString()
    val frames = Channel<JsonElement>(Channel.CONFLATED)
    try {
        val link = openLink()
        try {
            verify()
            link.start({ frame ->
                if (frame["streamId"] == JsonPrimitive(id)) when (frame["type"]) {
                    JsonPrimitive("item") -> frames.trySend(frame["value"] ?: JsonNull)
                    JsonPrimitive("end") -> frames.close(DshProtocolException("MCP watch ended"))
                    JsonPrimitive("error") -> {
                        val error = frame["error"] as? JsonObject
                        val code = (error?.get("code") as? JsonPrimitive)?.contentOrNull ?: "unknown"
                        frames.close(DshRemoteException(code, code, error?.get("details") as? JsonObject))
                    }
                    else -> frames.close(DshProtocolException("Unexpected MCP frame"))
                }
            }, { loss, _ -> frames.close(loss) })
            verify()
            link.open(id, endpoint, buildJsonObject { putJsonObject("args") {} })
            val first = withTimeoutOrNull(20_000) { frames.receive() }
                ?: throw DshTransportException("MCP watch timed out")
            verify()
            emit(first)
            for (next in frames) {
                verify()
                emit(next)
            }
        } finally {
            frames.cancel()
            runCatching { link.cancel(id) }
            withContext(NonCancellable) { runCatching { link.close(1000, "MCP watch closed") } }
        }
    } catch (failure: DshException) {
        // Only an unavailable export may lead to offering the optional Connectors bundle.
        val absent = when (failure) {
            is DshHttpException -> failure.statusCode == 404
            is DshRemoteException -> failure.details?.get("endpoint") == JsonPrimitive(endpoint) &&
                (failure.code == "gateway/invocation-unavailable" || kind == "remote-relay" &&
                    failure.code == "METHOD_NOT_ALLOWED" && failure.details?.get("remote") == JsonPrimitive(true))
            else -> false
        }
        if (!absent) throw failure
        emit(null)
    }
}
