package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicApproval
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicDone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicQuestion
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicStopped
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeTurnEnd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/** Main-thread projection of the selected session while the Activity is stopped. */
internal class ShellSessionAlerts(
    private val adapter: ShellNotificationAdapter,
    private val strings: L10n,
    private val publish: (List<ShellNotificationEffect>) -> Unit,
) {
    private companion object {
        const val MAX_RECENT_IDS = 256
    }

    private var observer: Job? = null
    private var syncPending: (() -> Unit)? = null
    private var posted = emptyMap<String, PendingHostRequest>()
    private var target: ShellSessionTarget? = null
    // Remember only identifiers across screen unlocks. Never retain an old ticket on resume.
    private val seen = linkedSetOf<String>()
    private var token = 0L

    fun watch(
        scope: CoroutineScope,
        chat: Conversation,
        directoryPreset: String? = null,
        manual: (List<PendingHostRequest>) -> List<PendingHostRequest>,
    ) {
        stop()
        val target = ShellSessionTarget(chat.hostKey, chat.id)
        if (target != this.target) seen.clear()
        this.target = target
        // Capture before launching. Foreground results must stay silent, but a new end may land
        // before the first collection (including during a reconnect).
        val state = chat.session.state
        var through = state.value.turnEnd?.seq ?: -1
        fun updateRequests() {
            val actions = state.value.actions
            val pending = if (actions != null && chat.owns(actions)) {
                manual(actions.pending.value).filter { it.sessionId == chat.id && it !in chat.replying }
            } else emptyList()
            replace(target, pending)
        }
        syncPending = ::updateRequests
        observer = scope.launch {
            state.onEach { frame ->
                val end = frame.turnEnd ?: return@onEach
                val actions = frame.actions ?: return@onEach
                if (end.seq <= through || frame.phase != NativeChatFrame.Phase.READY ||
                    !chat.owns(actions) || state.value.turnEnd != end
                ) return@onEach
                through = end.seq
                // Match chat_alerts.dart's legacy room exclusion. The pending request collector
                // below still handles actual approvals and questions for these sessions.
                val preset = directoryPreset ?: end.agentPreset
                if (preset == "dsh-go-companion" || preset == "dsh-go-companion-full") return@onEach
                val effects = adapter.onAlert(turnAlert(target, end))
                if (effects.isNotEmpty()) publish(effects)
            }.map { it.actions }.distinctUntilChanged().collectLatest { actions ->
                // Only a registration change should restart the pending request collector.
                if (actions == null) {
                    updateRequests()
                } else {
                    actions.pending.collect { updateRequests() }
                }
            }
        }
    }

    // A settings broadcast can overtake a pending-flow emission. Reconcile by ticket identity
    // before restoring any blocked posts, without restarting the turn-end observer.
    fun refreshPending() {
        syncPending?.invoke()
    }

    private fun turnAlert(target: ShellSessionTarget, end: NativeTurnEnd): ShellAlert {
        // Match TurnOutcome.kind in chat_alerts.dart. Never include the last reply or raw error.
        val (kind, text) = when (end.kind) {
            "completed", "max-tokens" -> ShellAlertKind.DONE to strings.stateAlertPublicDone
            "aborted" -> ShellAlertKind.STOPPED to strings.stateAlertPublicStopped
            else -> ShellAlertKind.FAILED to strings.stateAlertPublicFailed
        }
        return ShellAlert(
            hostKey = target.hostKey,
            sessionId = target.sessionId,
            kind = kind,
            key = "turn",
            title = ShellNotificationPublisherPolicy.APP_NAME,
            text = text,
            publicText = text,
            cancelCause = end.cancelCause,
            turn = end.turn.toString(),
            endSeq = end.seq,
        )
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
        syncPending = null
        observer?.cancel()
        observer = null
        target?.let { replace(it, emptyList()) }
    }
}
