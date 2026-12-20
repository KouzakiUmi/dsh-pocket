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

    /** Explicit scrollback uses the chat turn window. Gap repair must
     * continue to ask for every event in its missing range instead. */
    fun older(rpcId: String, address: JSONObject, before: Int, through: Int): JSONObject =
        page(rpcId, address, SessionFollow.HistoryRequest(0, before.toLong(), through)).apply {
            getJSONObject("payload").getJSONObject("args").getJSONObject("request")
                .put("turnWindow", JSONObject().put("minMessages", DEFAULT_MIN_MESSAGES).put("minTurns", DEFAULT_MIN_TURNS))
        }

    fun page(
        rpcId: String,
        address: JSONObject,
        request: SessionFollow.HistoryRequest,
    ): JSONObject = JSONObject()
        .put("type", "client-request")
        .put("rpcId", rpcId)
        .put("method", PAGE_ENDPOINT)
        .put(
            "payload",
            JSONObject().put(
                "args",
                JSONObject().put(
                    "request",
                    JSONObject()
                        .put("address", JSONObject(address.toString()))
                        .put("throughSeq", request.through)
                        .put("beforeSeq", request.before)
                        .put("maxMessages", DEFAULT_MAX_MESSAGES),
                ),
            ),
        )
}
