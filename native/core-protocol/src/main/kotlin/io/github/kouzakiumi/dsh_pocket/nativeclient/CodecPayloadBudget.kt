package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONArray
import org.json.JSONObject

/** Conservative estimate of the values accepted by Flutter's StandardMessageCodec.
 * The channel boundary uses this before the codec allocates its encoded buffer and
 * Android allocates the decoded copy. Unsupported or pathological values fail closed. */
object CodecPayloadBudget {
    const val MAX_SESSION_PAYLOAD_BYTES = 1024 * 1024
    private const val MAX_VISITS = 100_000
    private const val MAX_DEPTH = 64

    fun fits(value: Any?, limit: Int = MAX_SESSION_PAYLOAD_BYTES): Boolean = Meter(limit).take(value)

    // The transport can budget the original JSON before making a second object graph.
    // Reserve a quarter for the envelope, 500 display/layout rows and 8192 part tags.
    internal fun historyMeter() = Meter(MAX_SESSION_PAYLOAD_BYTES * 3 / 4, history = true)

    /** Stop at the first rejection. Depth, not the width of the page, bounds the stack.
     * In particular the final platform-thread check allocates no work item per field. */
    internal class Meter(limit: Int, private val history: Boolean = false) {
        private var bytes = limit.toLong()
        private var visits = if (history) MAX_VISITS * 3 / 4 else MAX_VISITS

        private fun spend(amount: Long): Boolean {
            bytes -= amount
            return bytes >= 0
        }

        // One list slot, with the event nested in the response's events list.
        fun takeEvent(event: JSONObject?): Boolean = event != null && spend(8) && take(event, depth = 2)

        fun take(item: Any?, depth: Int = 0): Boolean {
            visits--
            if (visits < 0 || depth > MAX_DEPTH) return false
            return when (item) {
                null, is Boolean -> spend(1)
                is Number -> spend(8)
                // Three UTF-8 bytes per UTF-16 unit covers CJK without encoding the string.
                is String -> spend(8L + item.length * (if (history) 3L else 2L))
                is ByteArray -> spend(8L + item.size)
                is Map<*, *> -> spend(16L + item.size * 16L) &&
                    item.all { take(it.key, depth + 1) && take(it.value, depth + 1) }
                is Collection<*> -> spend(16L + item.size * 8L) && item.all { take(it, depth + 1) }
                is Array<*> -> spend(16L + item.size * 8L) && item.all { take(it, depth + 1) }
                is JSONObject -> {
                    if (!history || !spend(16L + item.length() * 16L)) return false
                    for (key in item.keys()) {
                        if (!take(key, depth + 1) || !take(item.opt(key), depth + 1)) return false
                    }
                    true
                }
                is JSONArray -> history && spend(16L + item.length() * 8L) &&
                    (0 until item.length()).all { take(item.opt(it), depth + 1) }
                else -> history && item === JSONObject.NULL && spend(1)
            }
        }
    }
}
