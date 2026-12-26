package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicApproval
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicQuestion
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Main-thread projection of the selected session's existing requests while the Activity is stopped. */
internal class ShellRequestAlerts(
    private val adapter: ShellNotificationAdapter,
    private val strings: L10n,
    private val publish: (List<ShellNotificationEffect>) -> Unit,
) {
    private companion object {
        const val MAX_RECENT_IDS = 256
    }

    private var observer: Job? = null
    private var posted = emptyMap<String, PendingHostRequest>()
    private var group: String? = null
    private var token = 0L

    fun watch(
        scope: CoroutineScope,
        chat: Conversation,
        manual: (List<PendingHostRequest>) -> List<PendingHostRequest>,
    ) {
        stop()
        val target = ShellSessionTarget(chat.hostKey, chat.id)
        group = target.group
        val seen = linkedSetOf<String>()
        observer = scope.launch {
            // Retire the old pending collector at every registration change, including reconnects.
            chat.session.state.map { it.actions }.distinctUntilChanged().collectLatest { actions ->
                if (actions == null) {
                    replace(target, emptyList(), seen)
                } else {
                    actions.pending.collect { tickets ->
                        if (!chat.owns(actions) || tickets !== actions.pending.value) return@collect
                        val pending = manual(tickets).filter { it.sessionId == chat.id && it !in chat.replying }
                        replace(target, pending, seen)
                    }
                }
            }
        }
    }

    private fun replace(target: ShellSessionTarget, tickets: List<PendingHostRequest>, seen: MutableSet<String>) {
        val current = tickets.associateBy { it.eventId }
        val effects = buildList {
            for ((id, ticket) in posted) {
                if (current[id] !== ticket) addAll(adapter.onWithdraw(target.group, id))
            }
            for ((id, ticket) in current) {
                if (posted[id] === ticket) continue
                val alert = alertFromPendingRequest(
                    hostKey = target.hostKey,
                    request = ticket,
                    sessionTitle = ShellNotificationPublisherPolicy.APP_NAME,
                    approvalPublicText = strings.stateAlertPublicApproval,
                    questionText = strings.stateAlertPublicQuestion,
                    questionPublicText = strings.stateAlertPublicQuestion,
                    requestToken = ++token,
                    reAlert = seen.add(id),
                    publicOnly = true,
                ) ?: continue
                if (seen.size > MAX_RECENT_IDS) seen.remove(seen.first())
                addAll(adapter.onAlert(alert))
            }
        }
        posted = current
        if (effects.isNotEmpty()) publish(effects)
    }

    fun stop() {
        observer?.cancel()
        observer = null
        val previous = group ?: return
        group = null
        val effects = posted.keys.flatMap { adapter.onWithdraw(previous, it) }
        posted = emptyMap()
        if (effects.isNotEmpty()) publish(effects)
    }
}
