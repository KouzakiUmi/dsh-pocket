package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionCommandAction
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionCommandNotice
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal const val COMPACTION_CAPABILITY = "remote.compaction.async.v1"

/** A negotiated bare command must never be sent again through commands/execute. */
fun DshCarrier.tracksCompaction(line: String): Boolean =
    this is RelayCarrier && line.trim() == "/compact" && COMPACTION_CAPABILITY in peerCapabilities

internal enum class CompactMethod(val wire: String) {
    Submit("harness.remote.compaction.submit"),
    Status("harness.remote.compaction.status"),
    Cancel("harness.remote.compaction.cancel"),
}

/** Only a validated rpc.error from the remote peer can make a submission definitively rejected. */
internal class CompactRefusal(val code: String, val retryable: Boolean) : Exception(code)

private val rejected = setOf("AGENT_BUSY", "FEATURE_NOT_SUPPORTED", "METHOD_NOT_ALLOWED", "METHOD_NOT_FOUND",
    "INVALID_MESSAGE", "PERMISSION_DENIED", "SESSION_NOT_FOUND", "UNSUPPORTED")
private val storage = Mutex()

internal fun compactRecordKey(peer: BackupPeer, session: String): String {
    val scope = buildJsonArray { add(peer.deviceId); add(peer.hostId); add(session) }.toString()
    return "compact." + MessageDigest.getInstance("SHA-256").digest(scope.toByteArray()).joinToString("") {
        (it.toInt() and 255).toString(16).padStart(2, '0')
    }
}

private class Attempt(val request: String, val time: Long, var state: String, var operation: String? = null) {
    fun encode() = buildJsonObject {
        put("requestId", request)
        put("updatedAt", time)
        put("state", state)
        operation?.let { put("operationId", it) }
    }.toString()

    companion object {
        fun read(raw: String): Attempt {
            val obj = Json.parseToJsonElement(raw).obj()
            val op = obj["operationId"]?.takeUnless { it == JsonNull }?.let { obj.str("operationId") }
            return Attempt(obj.str("requestId"), obj.num("updatedAt"), obj.str("state"), op)
        }
    }
}

/** RelayCarrier is tied to one verified peer. Neither an advertised capability on an arbitrary
 * DshCarrier nor the unrelated compressed-history preference authorizes this operation. */
fun DshCarrier.relayCompaction(
    session: String, secrets: SecretStore, scope: CoroutineScope, labels: () -> L10n,
    current: () -> Boolean, publish: (SessionCommandNotice) -> Unit,
): RelayCompaction? {
    val carrier = this as? RelayCarrier ?: return null
    val peer = carrier.compactionPeer ?: return null
    if (!carrier.current() || session.isBlank()) return null
    return RelayCompaction(carrier, compactRecordKey(peer, session), session, secrets, scope, labels, current, publish)
}

/** Owned by one conversation. Leaving and backgrounding stop observation only. A user must tap
 * the current running notice to send a cancellation. Restart/reconnect reads the encrypted receipt. */
class RelayCompaction internal constructor(
    private val carrier: RelayCarrier, private val key: String, private val session: String,
    private val secrets: SecretStore, private val scope: CoroutineScope, private val labels: () -> L10n,
    private val current: () -> Boolean, private val publish: (SessionCommandNotice) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var foreground = false
    private var epoch = 0L
    private var start = false
    private var pending: Attempt? = null
    private var task: Job? = null
    private var timer: Job? = null
    private var failures = 0
    private var shown: String? = null

    fun foreground(visible: Boolean) {
        if (foreground == visible) return
        foreground = visible
        if (visible) {
            launchStep()
        } else {
            epoch++
            task?.cancel()
            task = null
            timer?.cancel()
            start = false
            pending = null
            shown = null
        }
    }

    fun submit() {
        if (!current() || !carrier.current()) return
        foreground = true
        start = true
        launchStep()
    }

    private fun active(token: Long) = foreground && epoch == token && current() && carrier.current() && scope.isActive

    private fun launchStep(cancel: Boolean = false) {
        if (!active(epoch) || !cancel && task?.isActive == true) return
        timer?.cancel()
        val token = ++epoch
        if (cancel) {
            task?.cancel()
            shown = null
        }
        val next = scope.launch(start = CoroutineStart.LAZY) {
            try { step(token, cancel) } finally {
                if (epoch == token) {
                    task = null
                    start = false
                }
            }
        }
        task = next
        next.start()
    }

    private suspend fun step(token: Long, cancel: Boolean) {
        val s = labels()
        fun requireActive() { if (!active(token)) throw CancellationException() }
        suspend fun save(attempt: Attempt) {
            storage.withLock {
                requireActive()
                withContext(NonCancellable) { secrets.write(key, attempt.encode()) }
            }
            requireActive()
        }
        fun show(id: String, text: String, done: Boolean = true, success: Boolean = false,
                 neutral: Boolean = false, action: SessionCommandAction? = null) {
            if (!active(token)) return
            shown = text
            publish(SessionCommandNotice("compact-$id", "compact", done = done, success = success, text = text,
                tracked = true, neutral = neutral, action = action))
        }

        val attempt = try {
            pending ?: storage.withLock {
                requireActive()
                secrets.read(key)?.let { Attempt.read(it) }
            }.also { requireActive() } ?: run {
                if (!start || cancel) return
                Attempt(UUID.randomUUID().toString(), now(), "accepted").also { save(it) }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            if (start) show(UUID.randomUUID().toString(), s.chatCommandCompactionStorage)
            return
        }
        pending = attempt
        val id = attempt.request
        fun again(after: Long) {
            timer = scope.launch {
                delay(after)
                if (active(token)) launchStep()
            }
        }
        fun progress(stopping: Boolean) {
            val text = if (stopping) s.chatCommandCompactionCancelling else s.chatCommandCompactionRunning
            if (shown == text) return
            val action = if (stopping) null else SessionCommandAction(s.commonCancel) {
                if (pending === attempt && shown == text && active(epoch)) launchStep(cancel = true)
            }
            show(id, text, done = false, action = action)
        }
        suspend fun finish(text: String, success: Boolean = false, neutral: Boolean = false) {
            shown = null
            try {
                storage.withLock {
                    requireActive()
                    withContext(NonCancellable) { secrets.delete(key) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Re-read any retained key before permitting a new request. */ }
            requireActive()
            pending = null
            failures = 0
            show(id, text, success = success, neutral = neutral)
        }

        try {
            if (attempt.operation == null) {
                if (cancel) return
                // The Host may lose its deduplication ledger. Never extend the submission window.
                if (attempt.state != "accepted" || now() - attempt.time !in 0L..120_000L) {
                    finish(s.chatCommandCompactionPrevious, neutral = true)
                    return
                }
                show(id, s.chatSending, done = false)
                val receipt = carrier.compact(CompactMethod.Submit, session, id)
                requireActive()
                if ("sessionId" in receipt) enforce(receipt.str("sessionId") == session)
                if ("requestId" in receipt) enforce(receipt.str("requestId") == id)
                attempt.operation = receipt.str("operationId")
                attempt.state = receipt["state"].text() ?: "accepted"
                save(attempt)
                failures = 0
            }
            requireActive()
            progress(cancel || attempt.state == "cancelling")
            val method = if (cancel) CompactMethod.Cancel else CompactMethod.Status
            val reply = carrier.compact(method, session, checkNotNull(attempt.operation))
            requireActive()
            enforce(reply.str("sessionId") == session && reply.str("operationId") == attempt.operation)
            val state = reply.str("state")
            val message = reply["message"].text()?.trim()?.takeIf { it.isNotEmpty() }
            failures = 0
            when (state) {
                "accepted", "running", "cancelling" -> {
                    if (attempt.state != state) {
                        attempt.state = state
                        save(attempt)
                    }
                    progress(state == "cancelling")
                    again(2000)
                }
                "succeeded" -> finish(message ?: s.commonCompleted, success = true)
                "failed" -> finish(message ?: s.chatCommandCompactionFailed)
                "cancelled" -> finish(s.chatCommandCompactionCancelled, neutral = true)
                "unconfirmed", "interrupted" -> finish(s.chatCommandCompactionPrevious, neutral = true)
                else -> invalid()
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            if (!active(token)) return
            val submitting = attempt.operation == null
            if (submitting && error is CompactRefusal && error.code in rejected) {
                finish(if (error.code == "AGENT_BUSY") s.chatCommandCompactionBusy else s.stateCommandFailed)
                return
            }
            val label = if (submitting) s.chatCommandCompactionResume else s.chatCommandCompactionCheck
            show(id, s.chatCommandCompactionUnconfirmed, neutral = true, action = SessionCommandAction(label) {
                if (active(token)) launchStep()
            })
            val retryable = error is CompactRefusal && error.retryable ||
                error is DshTransportException && error.message == "RPC_TIMEOUT"
            if (retryable && ++failures < 3) again((if (submitting) 500L else 2000L) * failures)
        }
    }
}
