package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Host-pushed agent channel state. */
sealed interface AgentPush {
    /** New events for one attachment. [reset] means [events] is the whole log. */
    data class Events(
        val key: String,
        val events: List<JsonObject>,
        val turn: JsonObject? = null,
        val cost: JsonObject? = null,
        val reset: Boolean = false,
    ) : AgentPush

    /** The attached session ended or was closed on the Host. */
    data class Closed(val key: String, val reason: String) : AgentPush

    /** Every attachment on the physical agent link was lost. */
    data object Down : AgentPush

    /** Backend installation or update progress. */
    data class InstallProgress(val payload: JsonObject) : AgentPush
}

/** A live Host feed link. Frames are delivered in wire order. */
class AgentFeedLink internal constructor(
    val host: String,
    private val sendFrame: suspend (JsonElement) -> Unit,
    private val closeFeed: suspend () -> Unit,
) {
    suspend fun send(frame: JsonElement) = sendFrame(frame)
    suspend fun close() = closeFeed()
}
