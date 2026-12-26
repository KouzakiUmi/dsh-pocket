// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.nio.ByteBuffer
import kotlinx.serialization.json.*

internal const val SECURE_BYTES = 4 * 1024 * 1024
internal const val LARGE_SECURE_BYTES = 16 * 1024 * 1024
private const val DSHF = 0x44534846
private const val RTCH = 0x52544348
private const val RESERVATION_LIMIT = 32 * 1024 * 1024

/** DSHF fragments the plaintext above Noise, RTCH fragments the ciphertext below Noise.
 * Each codec belongs to one direction of one connection. */
internal class RelayFragments(
    private val rtc: Boolean = false,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val magic = if (rtc) RTCH else DSHF
    private val step = if (rtc) 8192 else 49152
    private val header = if (rtc) 12 else 17
    private var next = 1
    @Volatile var limit = SECURE_BYTES
        private set
    private class Parts(val count: Int, val data: ByteArray, var last: Long, var index: Int = 0)
    private val pending = mutableMapOf<Int, Parts>()

    fun enableLargeMessages() {
        check(!rtc)
        limit = LARGE_SECURE_BYTES
    }

    fun encode(message: ByteArray): Sequence<ByteArray> {
        if (message.size > limit) throw DshRemoteException("FRAME_TOO_LARGE", "FRAME_TOO_LARGE")
        if (message.size <= step) return sequenceOf(message)
        val id = next++
        if (next == 0) next = 1
        val count = (message.size + step - 1) / step
        return (0 until count).asSequence().map { index ->
            val start = index * step
            val size = minOf(message.size - start, step)
            val frame = ByteBuffer.allocate(header + size).putInt(magic)
            if (!rtc) frame.put(1.toByte())
            frame.putInt(id).putShort(index.toShort()).putShort(count.toShort())
            if (!rtc) frame.putInt(message.size)
            frame.put(message, start, size).array()
        }
    }

    fun decode(frame: ByteArray): ByteArray? {
        val buf = ByteBuffer.wrap(frame)
        if (frame.size < 4 || buf.int != magic) {
            enforce(frame.size <= limit)
            return frame
        }
        enforce(frame.size > header)
        if (!rtc) enforce(buf.get() == 1.toByte())
        val id = buf.int
        val index = buf.short.toInt() and 0xffff
        val count = buf.short.toInt() and 0xffff
        val bytes = if (rtc) count * step else buf.int
        enforce(id != 0 && count >= 2 && index < count && bytes in (step + 1)..limit &&
            (bytes + step - 1) / step == count)
        val size = frame.size - header
        if (rtc && index == count - 1) enforce(size in 1..step)
        else enforce(size == minOf(step, bytes - index * step))
        val instant = now()
        if (rtc) pending.values.removeAll { instant - it.last > 30_000 }
        val parts = pending.getOrPut(id) {
            enforce(index == 0 && pending.size < 8 && pending.values.sumOf { it.data.size } + bytes <= RESERVATION_LIMIT)
            Parts(count, ByteArray(bytes), instant)
        }
        if (parts.index != index || parts.count != count || parts.data.size != bytes) {
            pending.remove(id)
            invalid()
        }
        buf.get(parts.data, index * step, size)
        parts.index++
        parts.last = instant
        if (parts.index < count) return null
        pending.remove(id)
        val actual = index * step + size
        return if (actual == bytes) parts.data else parts.data.copyOf(actual)
    }
}

private val BINARY_PREFIX = byteArrayOf(0x44, 0x53, 0x48, 0x52, 0x44, 1, 0, 0)

internal class RemoteMessage(val frame: RelayFrame, val binary: ByteArray? = null) {
    companion object {
        fun decode(bytes: ByteArray): RemoteMessage {
            val prefixed = bytes.firstOrNull() == BINARY_PREFIX.first()
            val start: Int
            val end: Int
            if (prefixed) {
                enforce(bytes.size >= 12 && BINARY_PREFIX.indices.all { bytes[it] == BINARY_PREFIX[it] })
                val size = ByteBuffer.wrap(bytes).getInt(8)
                enforce(size in 1..4096)
                start = 12
                end = start + size
                enforce(bytes.size - end in 1..1024 * 1024)
            } else {
                start = 0
                end = bytes.size
            }
            val json = wireObject(bytes.decodeToString(start, end, throwOnInvalidSequence = true))
            val frame = RelayFrame.parse(json)
            enforce(frame.type in setOf("rpc.request", "rpc.response", "rpc.error", "event"))
            if (!prefixed) return RemoteMessage(frame)
            val result = frame.payload["result"].obj()
            enforce(frame.type == "rpc.response" && result.str("kind") == "workspace.binary.chunk" && "data" !in result)
            return RemoteMessage(frame, bytes.copyOfRange(end, bytes.size))
        }
    }
}
