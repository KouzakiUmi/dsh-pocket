package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

data class SessionReadRecord(
    val sessionId: String,
    val completedTurn: Int,
    val readTurn: Int,
    val manualUnread: Boolean,
) {
    val unread: Boolean get() = manualUnread || completedTurn > readTurn
}

class SessionReadingBoard internal constructor(
    val generation: Any,
    val records: Map<String, SessionReadRecord>,
    private val write: suspend (SessionReadingBoard, JsonObject) -> Unit,
) {
    val unreadIds = records.values.filter { it.unread }.mapTo(hashSetOf()) { it.sessionId }

    suspend fun acknowledge(record: SessionReadRecord, clearManual: Boolean) {
        if (records[record.sessionId] !== record || !record.unread) return
        write(this, buildJsonObject {
            put("sessionId", record.sessionId)
            putJsonObject("action") {
                put("type", if (clearManual) "read" else "acknowledge")
                put("throughTurn", record.completedTurn)
            }
        })
    }
}

private fun JsonElement?.record(): SessionReadRecord {
    val row = this as? JsonObject ?: invalidReading()
    fun number(key: String) = (row[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        ?.takeIf { it >= 0 } ?: invalidReading()
    return SessionReadRecord(
        (row["sessionId"] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
            ?: invalidReading(),
        number("completedTurn"), number("readTurn"),
        (row["manualUnread"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: invalidReading(),
    )
}

private fun invalidReading(): Nothing = throw DshProtocolException("Invalid session reading stream")

private const val ACCESS = "remoteAccess/follow"
private const val READING = "sessionStatus/follow"
private const val MARK = "sessionStatus/mark"
private data class ReadingEvent(val stream: String, val epoch: Long, val data: JsonObject)

/**
 * Only status metadata is subscribed here. An access baseline grants a fresh logical stream
 * on the same connection. Invalidate the last grant in the socket callback, even if a UI
 * frame or a queued baseline has yet to run. Never replay a mark on another connection.
 */
private val READING_STARTUP_RETRY_CODES = setOf(
    "gateway/not-ready", "gateway/service-unavailable", "gateway/unavailable", "unavailable", "not-ready",
)

fun sessionReadingBoards(carrier: DshCarrier, current: () -> Boolean): Flow<SessionReadingBoard?> = flow {
    if (!carrier.allowsEndpoint(ACCESS) || !carrier.allowsEndpoint(READING)) return@flow
    while (current()) {
        try {
            followReading(carrier, current) { emit(it) }
        } catch (lost: DshCarrierLostException) {
            emit(null)
        } catch (lost: DshTransportException) {
            emit(null)
        } catch (http: DshHttpException) {
            if (http.statusCode !in 502..504) throw http
            emit(null)
        } catch (remote: DshRemoteException) {
            if (remote.code !in READING_STARTUP_RETRY_CODES) throw remote
            emit(null)
        }
        delay(500)
    }
}

private suspend fun followReading(
    carrier: DshCarrier,
    current: () -> Boolean,
    publish: suspend (SessionReadingBoard?) -> Unit,
) {
    val frames = Channel<ReadingEvent>(Channel.UNLIMITED)
    val epoch = AtomicLong()
    val access = newRpcId()
    val generation = Any()
    val active = AtomicReference<String?>()
    val latest = AtomicReference<SessionReadingBoard?>()
    val args = buildJsonObject { putJsonObject("args") {} }
    fun fail(cause: Exception) {
        epoch.incrementAndGet()
        frames.close(cause)
    }
    val link = carrier.openLink()
    try {
        link.start(onFrame = frame@{ frame ->
            val id = (frame["streamId"] as? JsonPrimitive)?.content ?: return@frame
            if (id != access && id != active.get()) return@frame
            if (frame["type"] != JsonPrimitive("item")) {
                fail(DshProtocolException("Reading stream ended"))
                return@frame
            }
            val data = frame["value"] as? JsonObject
            if (data == null) {
                fail(DshProtocolException("Invalid reading stream item"))
                return@frame
            }
            if (id == access) {
                if (data["type"] != JsonPrimitive("baseline")) return@frame
                epoch.incrementAndGet()
            }
            frames.trySend(ReadingEvent(id, epoch.get(), data))
        }, onLost = { error, _ -> fail(error) })
        if (!current()) return
        link.open(access, ACCESS, args)
        for ((stream, grant, data) in frames) {
            if (!current()) return
            if (grant != epoch.get()) continue
            if (stream == access) {
                latest.set(null)
                active.getAndSet(null)?.let(link::cancel)
                publish(null)
                if (data["owner"] == JsonPrimitive(true) && grant == epoch.get() && current()) {
                    val next = newRpcId()
                    active.set(next)
                    link.open(next, READING, args)
                }
                continue
            }
            if (stream != active.get()) continue
            val rows = when (data["type"]) {
                JsonPrimitive("baseline") -> (data["items"] as? JsonArray)?.map { it.record() }
                    ?.associateBy { it.sessionId } ?: invalidReading()
                JsonPrimitive("changed") -> {
                    val row = data["state"].record()
                    (latest.get()?.records ?: invalidReading()) + (row.sessionId to row)
                }
                else -> invalidReading()
            }
            val board = SessionReadingBoard(generation, rows) { owner, body ->
                if (current() && latest.get() === owner && grant == epoch.get() && carrier.allowsEndpoint(MARK)) {
                    try {
                        if (carrier.call(MARK, body) is DshRpcResult.Error) {
                            fail(DshCarrierRefusedException("reading", "Reading mark declined"))
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Exception) {
                        fail(DshCarrierRefusedException("reading", "Reading mark unavailable"))
                    }
                }
            }
            if (grant == epoch.get()) {
                latest.set(board)
                publish(board)
            }
        }
    } finally {
        epoch.incrementAndGet()
        latest.set(null)
        frames.cancel()
        active.getAndSet(null)?.let { runCatching { link.cancel(it) } }
        runCatching { link.cancel(access) }
        withContext(NonCancellable) { runCatching { link.close(1000, "reading feed closed") } }
    }
}
