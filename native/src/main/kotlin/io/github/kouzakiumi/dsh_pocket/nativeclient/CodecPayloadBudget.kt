package io.github.kouzakiumi.dsh_pocket.nativeclient

/** Conservative estimate of the values accepted by Flutter's StandardMessageCodec.
 * The channel boundary uses this before the codec allocates its encoded buffer and
 * Android allocates the decoded copy. Unsupported or pathological values fail closed. */
object CodecPayloadBudget {
    const val MAX_SESSION_PAYLOAD_BYTES = 1024 * 1024
    private const val MAX_VISITS = 100_000
    private const val MAX_DEPTH = 64

    fun fits(value: Any?, limit: Int = MAX_SESSION_PAYLOAD_BYTES): Boolean {
        if (limit < 0) return false
        val pending = ArrayDeque<Pair<Any?, Int>>()
        pending.addLast(value to 0)
        var bytes = 0L
        var visits = 0
        while (pending.isNotEmpty()) {
            val (item, depth) = pending.removeLast()
            if (++visits > MAX_VISITS || depth > MAX_DEPTH) return false
            when (item) {
                null, is Boolean -> bytes += 1
                is Number -> bytes += 8
                is String -> bytes += 8L + item.length * 2L
                is ByteArray -> bytes += 8L + item.size
                is Map<*, *> -> {
                    bytes += 16L + item.size * 16L
                    if (bytes > limit) return false
                    for (entry in item) {
                        pending.addLast(entry.key to depth + 1)
                        pending.addLast(entry.value to depth + 1)
                        if (pending.size > MAX_VISITS) return false
                    }
                }
                is Collection<*> -> {
                    bytes += 16L + item.size * 8L
                    if (bytes > limit) return false
                    for (element in item) {
                        pending.addLast(element to depth + 1)
                        if (pending.size > MAX_VISITS) return false
                    }
                }
                is Array<*> -> {
                    bytes += 16L + item.size * 8L
                    if (bytes > limit) return false
                    for (element in item) {
                        pending.addLast(element to depth + 1)
                        if (pending.size > MAX_VISITS) return false
                    }
                }
                else -> return false
            }
            if (bytes > limit) return false
        }
        return true
    }
}
