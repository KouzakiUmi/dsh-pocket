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
    private var target: ShellSessionTarget? = null
    // Remember only identifiers across screen unlocks. Never retain an old ticket on resume.
    private val seen = linkedSetOf<String>()
    private var token = 0L

    fun watch(
        scope: CoroutineScope,
        chat: Conversation,
        manual: (List<PendingHostRequest>) -> List<PendingHostRequest>,
    ) {
        stop()
        val target = ShellSessionTarget(chat.hostKey, chat.id)
        if (target != this.target) seen.clear()
        this.target = target
        observer = scope.launch {
            // Retire the old pending collector at every registration change, including reconnects.
            chat.session.state.map { it.actions }.distinctUntilChanged().collectLatest { actions ->
                if (actions == null) {
                    replace(target, emptyList())
                } else {
                    actions.pending.collect { tickets ->
                        if (!chat.owns(actions) || tickets !== actions.pending.value) return@collect
                        val pending = manual(tickets).filter { it.sessionId == chat.id && it !in chat.replying }
                        replace(target, pending)
                    }
                }
            }
        }
    }

    private fun replace(target: ShellSessionTarget, tickets: List<PendingHostRequest>) {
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
        target?.let { replace(it, emptyList()) }
    }
}
