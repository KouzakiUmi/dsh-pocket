package io.github.kouzakiumi.dsh_pocket.computer

import java.io.Closeable
import java.io.IOException
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okio.Buffer

internal const val WINDOW = 256 * 1024
internal const val CHUNK = 16 * 1024
private const val CREDIT_BATCH = 32 * 1024

/** A local TCP connection carried as an odd-numbered Desktop v1 stream. */
internal class GatewayStream(
    private val local: Socket,
    val id: Int,
    private val send: suspend (Frame, Int, ByteArray) -> Unit,
) : Closeable {
    private val closed = AtomicBoolean()
    private val pending = Buffer()
    private val readable = Channel<Unit>(Channel.CONFLATED)
    private val writable = Channel<Unit>(Channel.CONFLATED)
    private var remoteEnd = false
    private var receiveCredit = WINDOW
    private var sendCredit = WINDOW

    /** Runs on the common reader. Never wait here for this stream's local socket. */
    @Synchronized
    fun receive(type: Frame, body: ByteBuffer): Boolean {
        if (closed.get()) return true
        when (type) {
            Frame.CREDIT -> {
                if (body.remaining() != 4) return false
                val amount = body.int
                if (amount <= 0 || amount > WINDOW - sendCredit) return false
                sendCredit += amount
                writable.trySend(Unit)
            }
            Frame.DATA -> {
                if (remoteEnd || body.remaining() !in 1..receiveCredit) return false
                receiveCredit -= body.remaining()
                pending.write(body)
                readable.trySend(Unit)
            }
            Frame.END -> {
                remoteEnd = true
                readable.trySend(Unit)
            }
            Frame.RESET -> {
                // A Desktop TCP close can follow END immediately. Drain data accepted before END.
                if (!remoteEnd) close()
            }
            else -> return false
        }
        return true
    }

    suspend fun serve(service: Service) {
        try {
            send(Frame.OPEN, id, """{"service":"${service.wire}"}""".toByteArray())
            coroutineScope {
                launch { guard { upload() } }
                guard { download() }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // A reset retires this stream alone.
        } finally {
            close()
        }
    }

    private suspend fun guard(copy: suspend () -> Unit) {
        try {
            copy()
        } catch (e: Exception) {
            if (finish()) send(Frame.RESET, id, "closed".toByteArray())
            throw e
        }
    }

    private suspend fun upload() {
        val input = local.getInputStream()
        val buffer = ByteArray(CHUNK)
        while (!closed.get()) {
            val read = input.read(buffer)
            if (read < 0) {
                send(Frame.END, id, byteArrayOf())
                return
            }
            var offset = 0
            while (offset < read) {
                val count = synchronized(this) {
                    if (closed.get()) throw IOException()
                    minOf(sendCredit, read - offset).also { sendCredit -= it }
                }
                if (count == 0) writable.receive()
                else {
                    send(Frame.DATA, id, buffer.copyOfRange(offset, offset + count))
                    offset += count
                }
            }
        }
    }

    private suspend fun download() {
        val output = local.getOutputStream()
        var consumed = 0
        while (!closed.get()) {
            val bytes = synchronized(this) {
                when {
                    pending.size > 0 -> pending.readByteArray(minOf(CHUNK.toLong(), pending.size))
                    remoteEnd -> byteArrayOf()
                    else -> null
                }
            }
            when {
                bytes == null -> readable.receive()
                bytes.isEmpty() -> {
                    local.shutdownOutput()
                    return
                }
                else -> {
                    output.write(bytes)
                    consumed += bytes.size
                    if (consumed >= CREDIT_BATCH) {
                        synchronized(this) { receiveCredit += consumed }
                        send(Frame.CREDIT, id, ByteBuffer.allocate(4).putInt(consumed).array())
                        consumed = 0
                    }
                }
            }
        }
    }

    private fun finish(): Boolean {
        if (!closed.compareAndSet(false, true)) return false
        local.release()
        readable.close()
        writable.close()
        synchronized(this) { pending.clear() }
        return true
    }

    override fun close() {
        finish()
    }
}
