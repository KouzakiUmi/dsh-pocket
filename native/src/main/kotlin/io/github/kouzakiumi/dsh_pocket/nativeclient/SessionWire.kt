package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONObject

/** Pure wire encoders matching Dart's carrier, mux, and session API envelopes. */
object SessionWire {
    private const val EVENTS_ENDPOINT = "\$events"
    private const val FOLLOW_ENDPOINT = "session/follow"
    private const val PAGE_ENDPOINT = "session/page"
    private const val DEFAULT_MAX_MESSAGES = 500
    private const val DEFAULT_MIN_MESSAGES = 50
    private const val DEFAULT_MIN_TURNS = 2

    fun events(streamId: String): JSONObject = JSONObject()
        .put("type", "open")
        .put("streamId", streamId)
        .put("endpoint", EVENTS_ENDPOINT)
        .put("payload", JSONObject().put("args", JSONObject()))

    fun follow(streamId: String, address: JSONObject, assistantStream: Boolean = true): JSONObject = JSONObject()
        .put("type", "open")
        .put("streamId", streamId)
        .put("endpoint", FOLLOW_ENDPOINT)
        .put(
            "payload",
            JSONObject().put(
                "args",
                JSONObject().put(
                    "request",
                    JSONObject()
                        .put("address", JSONObject(address.toString()))
                        // This is a true-only Host option. Explicit false is rejected.
                        .apply { if (assistantStream) put("assistantStream", true) }
                        .put("maxMessages", DEFAULT_MAX_MESSAGES)
                        .put(
                            "turnWindow",
                            JSONObject()
                                .put("minMessages", DEFAULT_MIN_MESSAGES)
                                .put("minTurns", DEFAULT_MIN_TURNS),
                        ),
                ),
            ),
        )

    fun cancel(streamId: String): JSONObject = JSONObject()
        .put("type", "cancel")
        .put("streamId", streamId)

    /** Page back from the loaded window, or inspect only the prefix needed
     * for edit/regenerate. Repair requests never use a turn window. */
    fun older(rpcId: String, address: JSONObject, before: Int, through: Int, lookupOnly: Boolean = false): JSONObject {
        val request = if (lookupOnly) {
            require(before > 0 && through == before)
            pageRequest(address, before - 1)
        } else {
            pageRequest(address, through, before.toLong())
        }
        request.put("turnWindow", JSONObject()
            .put("minMessages", if (lookupOnly) 4 else DEFAULT_MIN_MESSAGES)
            .put("minTurns", DEFAULT_MIN_TURNS))
        return pageEnvelope(rpcId, request)
    }

    fun page(
        rpcId: String,
        address: JSONObject,
        request: SessionFollow.HistoryRequest,
    ): JSONObject = pageEnvelope(rpcId, pageRequest(address, request.through, request.before))

    private fun pageRequest(address: JSONObject, through: Int, before: Long? = null): JSONObject = JSONObject()
        .put("address", JSONObject(address.toString()))
        .put("throughSeq", through)
        .apply {
            if (before != null) put("beforeSeq", before).put("maxMessages", DEFAULT_MAX_MESSAGES)
        }

    private fun pageEnvelope(rpcId: String, request: JSONObject): JSONObject = JSONObject()
        .put("type", "client-request")
        .put("rpcId", rpcId)
        .put("method", PAGE_ENDPOINT)
        .put("payload", JSONObject().put("args", JSONObject().put("request", request)))
}
