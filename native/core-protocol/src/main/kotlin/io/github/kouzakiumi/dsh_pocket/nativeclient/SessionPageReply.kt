package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONObject

/**
 * Strict decoder for a `session/events` success envelope, matching the Dart
 * carrier and session history contract. Errors, mismatched rpcIds and
 * malformed envelopes return null; event payloads are never logged.
 */
object SessionPageReply {
    fun decode(envelope: JSONObject, rpcId: String): HistoryPage? {
        if (jStr(envelope, "type") != "server-response") return null
        if (jStr(envelope, "rpcId") != rpcId) return null
        val result = jObj(envelope, "result") ?: return null
        if (jBool(result, "ok") != true) return null
        val value = jObj(result, "value") ?: return null
        val records = jArr(value, "records") ?: return null
        val events = ArrayList<SessionLogEvent>(records.length())
        for (i in 0 until records.length()) {
            val record = jsonObject(records.opt(i)) ?: return null
            val event = jObj(record, "event") ?: return null
            events.add(SessionLogEvent.fromJson(event))
        }
        return HistoryPage(events, jBool(value, "hasMore") == true)
    }
}
