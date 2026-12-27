package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionSnapshotEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionWire
import io.github.kouzakiumi.dsh_pocket.nativeclient.TurnEndedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.parseFollowFrame
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.json.JSONObject

internal class DiagnosticCancellationFailed : Exception()

/** Never installs a chat owner, permission responder, model override or a retrying subscription. */
internal class DiagnosticSessionSender(
    private val rpcWait: Long = 10_000,
    private val turnWait: Long = 120_000,
    private val title: () -> String,
) : DiagnosticSender {
    override suspend fun send(
        carrier: DshCarrier, prompt: String, current: () -> Boolean, created: suspend (String) -> Unit,
    ) {
        suspend fun guard() {
            currentCoroutineContext().ensureActive()
            check(current())
        }
        val directory = SessionDirectory.from(carrier)
        guard()
        val session = withTimeout(rpcWait) {
            directory.createSession(cwd = "/root/workspace", agentPreset = DIAGNOSTIC_PRESET)
        }
        guard()
        val id = session.sessionId
        check(id.isNotBlank() && session.agentPreset == DIAGNOSTIC_PRESET)
        created(id)
        guard()
        val projections = withTimeout(rpcWait) { directory.projections(id) }
        guard()
        // A missing policy/preset must never fall back to the user's ordinary tools.
        check(projections?.agentPreset == DIAGNOSTIC_PRESET)
        withTimeout(rpcWait) { directory.renameSession(id, title()) }
        guard()
        check(carrier.allowsEndpoint("session/follow"))
        val stream = UUID.randomUUID().toString()
        val observer = DiagnosticObserver(id, stream)
        val link = withTimeout(rpcWait) { carrier.openLink() }
        var submission: Deferred<Unit>? = null
        var finished = false
        try {
            guard()
            link.start(observer::frame) { _, _ -> observer.lost() }
            val address = JSONObject().put("kind", "session").put("sessionId", id)
            val request = SessionWire.follow(stream, address, assistantStream = false)
            link.open(stream, "session/follow", Json.parseToJsonElement(request.getJSONObject("payload").toString()).jsonObject)
            withTimeout(rpcWait) { observer.ready.await() }
            guard()
            check(!observer.ended.isCompleted)
            // This is the sole submission. Keep its real settlement observable even if the
            // caller times out or leaves the foreground. Cancelling an idle session is a no-op.
            val raw = CoroutineScope(currentCoroutineContext() + NonCancellable).async(start = CoroutineStart.UNDISPATCHED) {
                carrier.promptDiagnostic(id, prompt, current)
            }
            submission = raw
            withTimeout(rpcWait) { raw.await() }
            check(withTimeout(turnWait) { observer.ended.await() })
            guard()
            finished = true
        } finally {
            withContext(NonCancellable) {
                runCatching { link.cancel(stream) }
                runCatching { withTimeout(rpcWait) { link.close() } }
                if (!finished) submission?.let { stopAfterSettlement(carrier, id, it) }
            }
        }
    }

    private suspend fun stopAfterSettlement(carrier: DshCarrier, id: String, submitted: Deferred<Unit>) {
        suspend fun stop() = withTimeout(rpcWait) { carrier.cancelDiagnostic(id) }
        if (withTimeoutOrNull(rpcWait) { submitted.join() } == null) {
            // A late response must still get one stop on the original carrier, never the new login.
            CoroutineScope(currentCoroutineContext() + NonCancellable).launch {
                submitted.join()
                runCatching { stop() }
            }
            throw DiagnosticCancellationFailed()
        }
        if (runCatching { stop() }.isFailure) throw DiagnosticCancellationFailed()
    }
}

private class DiagnosticObserver(private val session: String, private val stream: String) {
    val ready = CompletableDeferred<Unit>()
    val ended = CompletableDeferred<Boolean>()

    fun lost() {
        ended.complete(false)
        ready.complete(Unit)
    }

    fun frame(frame: JsonObject) {
        if (frame["streamId"] != JsonPrimitive(stream) || ended.isCompleted) return
        when (frame["type"]) {
            JsonPrimitive("end"), JsonPrimitive("error") -> lost()
            JsonPrimitive("item") -> runCatching {
                when (val event = parseFollowFrame(session, frame.getValue("value").toString())) {
                    is SessionSnapshotEvent -> {
                        check(event.header.id.isEmpty() || event.header.id == session)
                        check(event.header.agentPreset == null || event.header.agentPreset == DIAGNOSTIC_PRESET)
                        check(event.projections.agentPreset == null || event.projections.agentPreset == DIAGNOSTIC_PRESET)
                        event.events.filterIsInstance<TurnEndedEvent>().firstOrNull()?.let { ended.complete(it.reason.isCompleted) }
                        ready.complete(Unit)
                    }
                    is TurnEndedEvent -> {
                        ended.complete(event.reason.isCompleted)
                        ready.complete(Unit)
                    }
                    else -> Unit
                }
            }.onFailure { lost() }
            else -> Unit
        }
    }
}
