package io.github.kouzakiumi.dsh_pocket.phone.trace

import io.github.kouzakiumi.dsh_pocket.phone.ConfirmRequest
import io.github.kouzakiumi.dsh_pocket.phone.Decision
import io.github.kouzakiumi.dsh_pocket.phone.HandoffCause
import io.github.kouzakiumi.dsh_pocket.phone.HandoffResult
import io.github.kouzakiumi.dsh_pocket.phone.HandoffTakeover
import io.github.kouzakiumi.dsh_pocket.phone.PhoneTasks
import io.github.kouzakiumi.dsh_pocket.phone.UserGate

/** Observes blocking native gates without changing any approval or handoff behavior. */
class PhoneTraceGate(private val trace: PhoneTrace, private val tasks: PhoneTasks, private val gate: UserGate) : UserGate by gate {
    override fun confirm(request: ConfirmRequest): Decision =
        trace.wait(tasks, "confirm", { it == Decision.DENY || it == Decision.TIMEOUT }) { gate.confirm(request) }

    override fun handoff(reason: String, timeoutMs: Long): HandoffResult =
        trace.wait(tasks, "handoff") { gate.handoff(reason, timeoutMs) }

    override fun handoff(reason: String, timeoutMs: Long, cause: HandoffCause?): HandoffResult =
        trace.wait(tasks, "handoff") { gate.handoff(reason, timeoutMs, cause) }

    override fun handoff(reason: String, timeoutMs: Long, cause: HandoffCause?, owner: PhoneTasks.Owner): HandoffResult =
        trace.wait(tasks, "handoff") { gate.handoff(reason, timeoutMs, cause, owner) }

    override fun handoff(reason: String, timeoutMs: Long, cause: HandoffCause?, owner: PhoneTasks.Owner, takeover: HandoffTakeover?): HandoffResult =
        trace.wait(tasks, "handoff") { gate.handoff(reason, timeoutMs, cause, owner, takeover) }
}
