package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlin.time.Duration
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback

/** Prepared writes are started exactly once, inside the session owner's dispatch fence. */
internal class SessionDispatch(val start: () -> Unit, val cancel: () -> Unit)

internal sealed interface SessionSender {
    suspend fun call(
        endpoint: String, args: JsonObject, timeout: Duration?, enqueue: (SessionDispatch) -> Unit,
    ): DshRpcResult

    /** Null selects the portable, bounded fileUploads endpoint before any binary dispatch. */
    suspend fun upload(
        sessionId: String, name: String, bytes: ByteArray, enqueue: (SessionDispatch) -> Unit,
    ): DshRpcResult? = null

    class Http(private val unary: HttpUnary) : SessionSender {
        private fun dispatch(call: Call, callback: Callback) =
            SessionDispatch({ call.enqueue(callback) }, call::cancel)

        override suspend fun call(
            endpoint: String, args: JsonObject, timeout: Duration?, enqueue: (SessionDispatch) -> Unit,
        ) = unary.call(endpoint, args, timeout) { call, callback -> enqueue(dispatch(call, callback)) }

        override suspend fun upload(
            sessionId: String, name: String, bytes: ByteArray, enqueue: (SessionDispatch) -> Unit,
        ) = unary.upload(sessionId, name, bytes) { call, callback -> enqueue(dispatch(call, callback)) }
    }

    class Tunnel(private val carrier: DshCarrier) : SessionSender {
        override suspend fun call(
            endpoint: String, args: JsonObject, timeout: Duration?, enqueue: (SessionDispatch) -> Unit,
        ): DshRpcResult = coroutineScope {
            requireRemoteEndpoint(endpoint)
            if (!carrier.allowsEndpoint(endpoint)) throw DshCarrierRefusedException("unavailable", "Endpoint unavailable")
            // A retired request can be cancelled even before the IO dispatcher runs it.
            val task = async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                ensureActive()
                carrier.call(endpoint, args, timeout)
            }
            try {
                enqueue(SessionDispatch({ task.start() }, { task.cancel() }))
                task.await()
            } finally {
                task.cancel()
            }
        }
    }
}
