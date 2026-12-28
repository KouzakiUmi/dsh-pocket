package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The Host confirmed open, but its read-only watch did not deliver a complete snapshot. */
class AgentWatchException(val opened: AgentLiveSession, cause: Exception) :
    DshException(cause.message ?: "Agent attachment unavailable", cause)

/**
 * The Host's agent channel (`/dsh-go/v1/agent-backends/channel`, or `agentBackends/call`),
 * implemented by the transport.
 *
 * [request] returns the `result` of a successful reply. A refused operation throws
 * [DshRemoteException] with code `agent-backends/<code>`, a timeout or dropped link
 * [DshTransportException], and a closed channel [DshClosedException]. An implementation must
 * never resend a request: the answer to a write that was lost stays unknown.
 * A confirmed open followed by a failed watch throws [AgentWatchException] so a
 * manual retry can attach to the confirmed session without creating another.
 */
interface AgentChannel {
    suspend fun request(op: String, args: JsonObject, timeout: Duration = 90.seconds): JsonElement?
}
