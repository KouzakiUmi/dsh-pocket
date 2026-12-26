package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.Closeable
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.json.JSONArray
import org.json.JSONObject

/**
 * A physical mux generation on an authenticated, non-HTTP carrier. The parent
 * login owns the carrier. A watch only owns its link and its own page requests.
 * All frame delivery and watch mutations still run on SessionTransport's queue.
 */
internal class CarrierSessionLink(
    private val carrier: DshCarrier,
    private val readyTimeoutMs: Long,
    private val pageTimeoutMs: Long,
    private val post: (() -> Unit) -> Unit,
    private val deliver: (JsonObject) -> Unit,
    private val lost: (Int?) -> Unit,
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var link: DshMuxLink? = null

    fun open(ready: () -> Unit) {
        scope.launch {
            try {
                val current = carrier.openLink(DshMuxOptions(readyTimeout = readyTimeoutMs.milliseconds))
                try {
                    ensureActive()
                    current.start(deliver) { _, cause -> post { lost(status(cause)) } }
                    link = current
                    post(ready)
                    awaitCancellation()
                } finally {
                    link = null
                    withContext(NonCancellable) { runCatching { current.close() } }
                }
            } catch (failure: Exception) {
                if (isActive) post { lost(status(failure)) }
            }
        }
    }

    /** Only the serial owner calls send. Never repeat a failed open on this or a new link. */
    fun send(frame: JSONObject) {
        val current = link ?: return lost(null)
        try {
            val id = frame.getString("streamId")
            when (frame.getString("type")) {
                "open" -> {
                    val endpoint = frame.getString("endpoint")
                    if (!carrier.allowsEndpoint(endpoint)) {
                        if (endpoint == "\$events") return lost(400)
                        deliver(buildJsonObject {
                            put("streamId", id)
                            put("type", "error")
                            putJsonObject("error") { put("code", "not-supported") }
                        })
                        return
                    }
                    current.open(id, endpoint, Json.parseToJsonElement(frame.getJSONObject("payload").toString()).jsonObject)
                }
                "cancel" -> current.cancel(id)
                else -> lost(null)
            }
        } catch (failure: Exception) {
            lost(status(failure))
        }
    }

    fun page(action: SessionWatch.Action.Page, done: (Int?, JSONObject?) -> Unit): () -> Unit {
        val job = scope.launch {
            var code: Int? = null
            val response = try {
                val args = action.body.getJSONObject("payload").getJSONObject("args")
                if (!carrier.allowsEndpoint("session/page")) throw DshCarrierRefusedException("unavailable", "No history")
                val value = withTimeout(pageTimeoutMs) {
                    carrier.call("session/page", Json.parseToJsonElement(args.toString()).jsonObject, pageTimeoutMs.milliseconds)
                }
                val result = when (value) {
                    is DshRpcResult.Ok -> JSONObject().put("ok", true).put("value", value.value?.toWireValue())
                    is DshRpcResult.Error -> JSONObject().put("ok", false)
                        .put("error", JSONObject().put("code", value.error.code))
                }
                code = 200
                JSONObject().put("type", "server-response").put("rpcId", action.rpcId).put("result", result)
            } catch (failure: Exception) {
                code = status(failure)
                null
            }
            if (isActive) post { done(code, response) }
        }
        return { job.cancel() }
    }

    override fun close() = scope.cancel()

    private fun status(failure: Throwable?): Int? = when (failure) {
        is DshHttpException -> failure.statusCode
        is DshCarrierRefusedException -> 400
        else -> null
    }
}

/** Preserve strings and numeric types without serializing an entire large history again. */
internal fun JsonElement.toWireValue(depth: Int = 0): Any {
    require(depth <= 128) { "Session frame is too deeply nested" }
    return when (this) {
        JsonNull -> JSONObject.NULL
        is JsonObject -> JSONObject().also { out -> for ((key, value) in this) out.put(key, value.toWireValue(depth + 1)) }
        is JsonArray -> JSONArray().also { out -> for (value in this) out.put(value.toWireValue(depth + 1)) }
        is JsonPrimitive -> if (isString) content else booleanOrNull ?: longOrNull
            ?: doubleOrNull?.takeIf { it.isFinite() } ?: error("Unsupported session value")
    }
}
