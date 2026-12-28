package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlin.time.Duration
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal const val SESSION_EVENTS = "session/events"
internal const val LEGACY_SESSION_PAGE = "session/page"

/** A remote business error or a denial for a different endpoint never implies an absent export. */
fun DshCarrier.optionalEndpointAbsent(endpoint: String, error: Throwable): Boolean = when (error) {
    is DshHttpException -> error.statusCode == 404
    is DshRemoteException -> error.details?.get("endpoint") == JsonPrimitive(endpoint) &&
        (error.code == "gateway/invocation-unavailable" ||
            kind == "remote-relay" && error.code == "METHOD_NOT_ALLOWED" && error.details["remote"] == JsonPrimitive(true))
    else -> false
}

fun DshCarrier.allowsSessionHistory() = allowsEndpoint(SESSION_EVENTS) || allowsEndpoint(LEGACY_SESSION_PAGE)

/** Both endpoint names read the same durable window. Never reinterpret a business error as an empty page. */
suspend fun DshCarrier.sessionEvents(
    args: JsonObject, timeout: Duration? = null, current: () -> Boolean = { true },
): DshRpcResult {
    suspend fun read(endpoint: String): DshRpcResult {
        currentCoroutineContext().ensureActive()
        if (!current()) throw DshClosedException()
        if (!allowsEndpoint(endpoint)) throw DshCarrierRefusedException("unavailable", "No history")
        return call(endpoint, args, timeout)
    }
    if (allowsEndpoint(SESSION_EVENTS)) {
        val result = try {
            read(SESSION_EVENTS)
        } catch (error: DshException) {
            if (!optionalEndpointAbsent(SESSION_EVENTS, error) || !allowsEndpoint(LEGACY_SESSION_PAGE)) throw error
            return read(LEGACY_SESSION_PAGE)
        }
        if (result !is DshRpcResult.Error || !optionalEndpointAbsent(SESSION_EVENTS, result.error) ||
            !allowsEndpoint(LEGACY_SESSION_PAGE)) return result
    }
    return read(LEGACY_SESSION_PAGE)
}
