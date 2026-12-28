package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONObject

/** Each purpose has its own pending request on a live watch. */
enum class HistoryMode { SCROLLBACK, FORK, RECEIPTS }

/** Pure wire encoders matching Dart's carrier, mux, and session API envelopes. */
object SessionWire {
    private const val EVENTS_ENDPOINT = "\$events"
    private const val FOLLOW_ENDPOINT = "session/follow"
    private const val PAGE_ENDPOINT = io.github.kouzakiumi.dsh_pocket.core.protocol.SESSION_EVENTS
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

    /** Generic business Remote stream open; [args] is sent verbatim under `payload.args`. */
    fun open(streamId: String, endpoint: String, args: JSONObject): JSONObject = JSONObject()
        .put("type", "open")
        .put("streamId", streamId)
        .put("endpoint", endpoint)
        .put("payload", JSONObject().put("args", JSONObject(args.toString())))

    fun cancel(streamId: String): JSONObject = JSONObject()
        .put("type", "cancel")
        .put("streamId", streamId)

    /** Only interactive scrollback and prompt forks need a turn window.
     * Receipt scans page through a fixed snapshot in batches of 500. */
    fun older(
        rpcId: String, address: JSONObject, before: Int, through: Int,
        mode: HistoryMode = HistoryMode.SCROLLBACK,
    ): JSONObject {
        val request = if (mode == HistoryMode.FORK) {
            require(before > 0 && through == before)
            pageRequest(address, before - 1)
        } else {
            pageRequest(address, through, before.toLong())
        }
        if (mode != HistoryMode.RECEIPTS) {
            request.put("turnWindow", JSONObject()
                .put("minMessages", if (mode == HistoryMode.FORK) 4 else DEFAULT_MIN_MESSAGES)
                .put("minTurns", DEFAULT_MIN_TURNS))
        }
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
