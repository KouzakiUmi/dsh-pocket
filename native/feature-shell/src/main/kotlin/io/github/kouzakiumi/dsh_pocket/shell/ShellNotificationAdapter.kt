package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.ActionStatus
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.ActionTapMode
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.AlertContent
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.AlertDeliveryPlan
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.ChatNotificationPolicy
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.FinishActionMode
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.actionStatusFor
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.alertContent
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.computeAlertDelivery
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.decideActionTap
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.decideFinishAction
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.isActionProcessing
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.keepsOnWithdraw
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.selectReveals
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.selectSummaryInboxLines
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent

/** Alert categories handled by the standalone native shell. */
internal enum class ShellAlertKind(val wireKind: String, val attention: Boolean) {
    DONE("done", attention = false),
    FAILED(ChatNotificationPolicy.KIND_FAILED, attention = false),
    STOPPED("stopped", attention = false),
    APPROVAL("approval", attention = true),
    QUESTION("question", attention = true),
}

/** Per-kind notification toggles for the standalone native shell. */
internal data class ShellNotificationPrefs(
    val enabled: Boolean = true,
    val done: Boolean = true,
    val failed: Boolean = true,
    val approval: Boolean = true,
    val question: Boolean = true,
    val live: Boolean = true,
) {
    val liveEnabled get() = enabled && live

    fun allows(kind: ShellAlertKind): Boolean {
        if (!enabled) return false
        return when (kind) {
            ShellAlertKind.DONE -> done
            ShellAlertKind.FAILED, ShellAlertKind.STOPPED -> failed
            ShellAlertKind.APPROVAL -> approval
            ShellAlertKind.QUESTION -> question
        }
    }
}

/** Identifies one conversation scoped to one authenticated Host instance. */
internal data class ShellSessionTarget(val hostKey: String, val sessionId: String) {
    val group: String get() = "$hostKey|$sessionId"
}

/** One alert candidate evaluated by [ShellNotificationAdapter]. */
internal data class ShellAlert(
    val hostKey: String,
    val sessionId: String,
    val kind: ShellAlertKind,
    val key: String,
    val title: String,
    val text: String,
    val publicText: String,
    val eventId: String? = null,
    val canApprove: Boolean = false,
    val fullText: String? = null,
    /** Wire cancel cause for [ShellAlertKind.STOPPED]; `"user"` is suppressed. */
    val cancelCause: String? = null,
    /** True for fresh alerts; false for reconnect re-announcements of still-pending work. */
    val reAlert: Boolean = true,
    /** Per-delivery provenance token for attention requests. */
    val requestToken: Long? = null,
    /** Optional turn identifier used to suppress duplicate terminal notifications. */
    val turn: String? = null,
    /** Optional turn-end sequence number used to suppress duplicate terminal notifications. */
    val endSeq: Int? = null,
) {
    val target: ShellSessionTarget get() = ShellSessionTarget(hostKey, sessionId)
    val group: String get() = target.group
}

/** Whether an alert is suppressed, shown as an in-app banner, or posted to the system shade. */
internal enum class ShellAlertDelivery { NONE, BANNER, SYSTEM }

/** Pure notification actions returned by [ShellNotificationAdapter] for the Android host to execute. */
internal sealed interface ShellNotificationEffect {
    data class PostSystem(
        val group: String,
        val id: Int,
        val key: String,
        val alert: ShellAlert,
        val plan: AlertDeliveryPlan,
        val content: AlertContent,
        val summaryLines: List<String>,
        val postedAtMs: Long,
        val isReveal: Boolean,
    ) : ShellNotificationEffect

    data class ShowBanner(val alert: ShellAlert, val content: AlertContent) : ShellNotificationEffect

    data class CancelSystem(
        val group: String,
        val id: Int,
        val key: String,
        val summaryLines: List<String>,
        val attention: Boolean = true,
    ) : ShellNotificationEffect

    data class CancelGroup(val group: String) : ShellNotificationEffect

    data object CancelAll : ShellNotificationEffect

    data class UpdateActionStatus(
        val group: String,
        val id: Int,
        val key: String,
        val title: String,
        val text: String,
        val expire: Boolean,
        val status: ActionStatus?,
    ) : ShellNotificationEffect

    data class DispatchApproval(
        val hostKey: String,
        val group: String,
        val sessionId: String,
        val requestId: String,
        val decision: String,
        val key: String,
        val requestToken: Long?,
    ) : ShellNotificationEffect
}

/** Matches `ChatNotifier.idOf`: reserves `0` for the per-conversation group summary notification. */
internal fun notificationIdOf(key: String): Int {
    val h = key.hashCode()
    return if (h == 0) 1 else h
}

/**
 * Pure delivery gate matching `notify_state.dart#deliveryFor`:
 * background alerts go to the system shade, the currently viewed foreground session stays silent,
 * and other foreground sessions surface as in-app banners.
 */
internal fun decideShellAlertDelivery(
    alert: ShellAlert,
    prefs: ShellNotificationPrefs,
    foreground: Boolean,
    viewed: ShellSessionTarget?,
    autoApproved: Boolean = false,
): ShellAlertDelivery {
    if (!prefs.allows(alert.kind)) return ShellAlertDelivery.NONE
    if (alert.kind == ShellAlertKind.STOPPED && alert.cancelCause == "user") return ShellAlertDelivery.NONE
    if (alert.kind == ShellAlertKind.APPROVAL && autoApproved) return ShellAlertDelivery.NONE
    if (!foreground) return ShellAlertDelivery.SYSTEM
    if (viewed != null && viewed.hostKey == alert.hostKey && viewed.sessionId == alert.sessionId) {
        return ShellAlertDelivery.NONE
    }
    return ShellAlertDelivery.BANNER
}

/** Converts a [PendingHostRequest] from `core-protocol` into a [ShellAlert] for notification policy. */
internal fun alertFromPendingRequest(
    hostKey: String,
    request: PendingHostRequest,
    sessionTitle: String,
    approvalPublicText: String,
    questionText: String,
    questionPublicText: String,
    requestToken: Long? = null,
    locale: String = "en",
    reAlert: Boolean = true,
    publicOnly: Boolean = false,
): ShellAlert? = when (val event = request.event) {
    is ApprovalRequestedEvent -> {
        val description = if (publicOnly) approvalPublicText else event.request.describe(locale)
        ShellAlert(
            hostKey = hostKey,
            sessionId = request.sessionId,
            kind = ShellAlertKind.APPROVAL,
            key = request.eventId,
            title = sessionTitle,
            text = description,
            publicText = approvalPublicText,
            eventId = request.eventId,
            canApprove = !publicOnly,
            fullText = description,
            reAlert = reAlert,
            requestToken = requestToken,
        )
    }
    is UserQuestionRequestedEvent -> {
        val summary = if (publicOnly) questionPublicText else {
            event.request.questions.firstOrNull()?.question?.takeIf { it.isNotBlank() } ?: questionText
        }
        ShellAlert(
            hostKey = hostKey,
            sessionId = request.sessionId,
            kind = ShellAlertKind.QUESTION,
            key = request.eventId,
            title = sessionTitle,
            text = summary,
            publicText = questionPublicText,
            eventId = request.eventId,
            canApprove = false,
            fullText = summary,
            reAlert = reAlert,
            requestToken = requestToken,
        )
    }
    else -> null
}

/**
 * Pure notification policy adapter for the standalone native shell.
 *
 * Reuses `core-platform` [ChatNotificationPolicy] for channel selection, lock-screen redaction,
 * summary lines, approval action state transitions, withdrawals and unlock reveals, while adding
 * shell-level delivery suppression (foreground current session, user stop, auto-approve) and
 * deduplication (turn identity, request token, active system posts and banners).
 *
 * [ShellNotificationPublisher] handles the standalone shell's read-only notifications.
 */
internal class ShellNotificationAdapter(
    private val appName: String = "DSH Pocket",
    private val processingText: String = "Processing",
    private val actionFailedText: String = "Action failed",
    private val allowedText: String = "Allowed",
    private val declinedText: String = "Declined",
    private val expiredText: String = "Expired",
    private val accentColor: Int = DEFAULT_ACCENT_COLOR,
    private val skipApproval: (hostKey: String, sessionId: String) -> Boolean = { _, _ -> false },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val inactiveBufferTtlMs: Long = DEFAULT_INACTIVE_BUFFER_TTL_MS,
) {
    // A host event may itself be called "turn". Withdrawing it must leave the result intact.
    private data class Identity(val group: String, val key: String, val attention: Boolean = true) {
        constructor(alert: ShellAlert) : this(alert.group, alert.key, alert.kind.attention)
        val notificationId get() = notificationIdOf(if (attention) key else "terminal:$key")
    }

    private class ActionEntry(val alert: ShellAlert, val postedAtMs: Long) {
        var decision: String? = null
    }

    private data class DeferredReveal(val alert: ShellAlert, val postedAtMs: Long)

    private data class BufferedTerminal(val alert: ShellAlert, val atMs: Long)

    private data class PostedRecord(
        val alert: ShellAlert,
        val channelId: String,
        val locked: Boolean,
        val postedAtMs: Long,
    )

    private var currentHostKey: String? = null
    private var prefs = ShellNotificationPrefs()
    private var foreground = false
    private var inactive = false
    private var locked = false
    private var viewed: ShellSessionTarget? = null

    private val actions = HashMap<Identity, ActionEntry>()
    private val activeSystem = HashMap<Identity, PostedRecord>()
    private val deferredReveals = LinkedHashMap<Identity, DeferredReveal>()
    private val summaryLinesByGroup = HashMap<String, LinkedHashMap<Int, String>>()

    /** Still-pending attention alerts, including ones suppressed while viewing the session. */
    private val pendingAttention = LinkedHashMap<Identity, ShellAlert>()

    /** Terminal alerts already delivered (or buffered for the current turn), keyed by turn identity. */
    private val seenTurns = linkedSetOf<String>()

    // The Activity can replace the observer while this login and its pending requests survive.
    // Retain only scoped IDs, never tickets or request contents.
    private val seenRequests = linkedSetOf<Identity>()
    private var requestToken = 0L

    fun requestDelivery(target: ShellSessionTarget, key: String): Pair<Long, Boolean> {
        val first = seenRequests.add(Identity(target.group, key))
        if (seenRequests.size > MAX_RECENT_IDS) seenRequests.remove(seenRequests.first())
        return ++requestToken to first
    }

    private var activeBanner: ShellAlert? = null
    private val bannerQueue = ArrayDeque<ShellAlert>()
    private val inactiveTerminal = ArrayList<BufferedTerminal>()

    fun onHostChanged(hostKey: String?): List<ShellNotificationEffect> {
        if (hostKey == currentHostKey) return emptyList()
        val previous = currentHostKey
        currentHostKey = hostKey
        if (hostKey == null) {
            val hadState = previous != null || affectedGroups().isNotEmpty()
            clearAllState()
            viewed = null
            return if (hadState) listOf(ShellNotificationEffect.CancelAll) else emptyList()
        }
        val staleGroups = affectedGroups().filter { !it.startsWith("$hostKey|") }.toSet()
        if (viewed?.hostKey != hostKey) viewed = null
        clearStateMatching { it.startsWith("$hostKey|") }
        // Only stale groups from previous hosts are cancelled; if there was none, return empty.
        return staleGroups.map { ShellNotificationEffect.CancelGroup(it) }
    }

    fun onPrefsChanged(next: ShellNotificationPrefs): List<ShellNotificationEffect> {
        if (next == prefs) return emptyList()
        val wasEnabled = prefs.enabled
        prefs = next
        if (wasEnabled && !next.enabled) {
            // Re-enabling notifications is not a request for already delivered turns.
            clearAllState(forgetHistory = false)
            return listOf(ShellNotificationEffect.CancelAll)
        }
        fun muted(alert: ShellAlert) = !next.allows(alert.kind)
        deferredReveals.entries.removeAll { muted(it.value.alert) }
        pendingAttention.entries.removeAll { muted(it.value) }
        bannerQueue.removeAll(::muted)
        inactiveTerminal.removeAll { muted(it.alert) }
        val ids = activeSystem.filterValues { muted(it.alert) }.keys +
            actions.filterValues { muted(it.alert) }.keys
        return buildList {
            ids.forEach { addAll(cancelSystemEntry(it)) }
            if (activeBanner?.let(::muted) == true) addAll(onBannerDismissed())
        }
    }

    fun onForegroundChanged(isForeground: Boolean): List<ShellNotificationEffect> {
        if (foreground == isForeground) return emptyList()
        foreground = isForeground
        if (isForeground) {
            val target = viewed ?: return emptyList()
            return clearViewedGroup(target.group)
        }
        // Moving to background: migrate foreground terminal banners and inactive-window terminals
        // to the system shade, then revisit still-pending attention alerts.
        val effects = ArrayList<ShellNotificationEffect>()
        val terminal = ArrayList<ShellAlert>()
        activeBanner?.let { banner ->
            activeBanner = null
            if (!banner.kind.attention) terminal.add(banner)
        }
        while (bannerQueue.isNotEmpty()) {
            val queued = bannerQueue.removeFirst()
            if (!queued.kind.attention) terminal.add(queued)
        }
        val now = clockMs()
        for (buffered in inactiveTerminal) {
            if (now - buffered.atMs <= inactiveBufferTtlMs) {
                terminal.add(buffered.alert)
            }
        }
        inactiveTerminal.clear()
        val migratedKeys = HashSet<Identity>()
        for (alert in terminal) {
            val id = Identity(alert)
            if (!migratedKeys.add(id)) continue
            if (!prefs.allows(alert.kind)) continue
            if (alert.kind == ShellAlertKind.STOPPED && alert.cancelCause == "user") continue
            rememberTurn(alert)
            effects.addAll(postSystem(alert, postedAtMs = now, isReveal = false))
        }
        for (pending in pendingAttention.values.toList()) {
            val id = Identity(pending)
            if (id in activeSystem) continue
            val delivery = decideShellAlertDelivery(
                alert = pending,
                prefs = prefs,
                foreground = false,
                viewed = viewed,
                autoApproved = skipApproval(pending.hostKey, pending.sessionId),
            )
            if (delivery == ShellAlertDelivery.SYSTEM) {
                effects.addAll(postSystem(pending, postedAtMs = now, isReveal = false))
            }
        }
        return effects
    }

    fun onInactiveChanged(isInactive: Boolean): List<ShellNotificationEffect> {
        inactive = isInactive
        // Returned to active resumed screen: buffered terminal alerts were seen in place.
        if (!isInactive && foreground) inactiveTerminal.clear()
        return emptyList()
    }

    fun onViewedSessionChanged(target: ShellSessionTarget?): List<ShellNotificationEffect> {
        viewed = target
        if (!foreground || target == null) return emptyList()
        return clearViewedGroup(target.group)
    }

    fun onLockedChanged(isLocked: Boolean): List<ShellNotificationEffect> {
        if (locked == isLocked) return emptyList()
        locked = isLocked
        if (isLocked || deferredReveals.isEmpty()) return emptyList()
        val pending = deferredReveals.toMap()
        deferredReveals.clear()
        val reveals = selectReveals(pending, activeSystem.keys)
        return reveals.flatMap { deferred ->
            postSystem(deferred.alert, postedAtMs = deferred.postedAtMs, isReveal = true)
        }
    }

    fun onBannerDismissed(): List<ShellNotificationEffect> {
        val next = bannerQueue.removeFirstOrNull()
        activeBanner = next
        if (next == null) return emptyList()
        val content = alertContent(
            locked = false,
            processing = false,
            canApprove = next.canApprove,
            appName = appName,
            title = next.title,
            text = next.text,
            fullText = next.fullText,
            publicText = next.publicText,
            processingText = processingText,
        )
        return listOf(ShellNotificationEffect.ShowBanner(next, content))
    }

    fun onAlert(alert: ShellAlert): List<ShellNotificationEffect> {
        val current = currentHostKey
        if (current != null && alert.hostKey != current) return emptyList()
        val id = Identity(alert)
        val autoApproved = alert.kind == ShellAlertKind.APPROVAL && skipApproval(alert.hostKey, alert.sessionId)

        if (!alert.kind.attention) {
            val turnKey = terminalDedupKey(alert)
            if (turnKey != null && turnKey in seenTurns) return emptyList()
        } else {
            val existingPending = pendingAttention[id]
            val sameToken = alert.requestToken != null && existingPending?.requestToken == alert.requestToken
            if (!autoApproved && prefs.allows(alert.kind)) {
                pendingAttention[id] = alert
            } else {
                pendingAttention.remove(id)
            }
            // Exact duplicate delivery of an already-tracked request with the same token.
            if (sameToken && (id in activeSystem || isBannered(id) || (foreground && viewed == alert.target))) {
                return emptyList()
            }
            // A redelivered request already decided via notification button stays silent & buttonless.
            val decidedKey = actions[id]?.takeIf { it.decision != null }?.alert?.key
            if (isActionProcessing(alert.canApprove, alert.key, decidedKey)) {
                return if (!foreground) {
                    postSystem(alert, postedAtMs = clockMs(), isReveal = false)
                } else {
                    emptyList()
                }
            }
        }

        val delivery = decideShellAlertDelivery(
            alert = alert,
            prefs = prefs,
            foreground = foreground,
            viewed = viewed,
            autoApproved = autoApproved,
        )
        return when (delivery) {
            ShellAlertDelivery.NONE -> {
                if (!alert.kind.attention && prefs.allows(alert.kind) &&
                    !(alert.kind == ShellAlertKind.STOPPED && alert.cancelCause == "user")
                ) {
                    if (foreground && inactive) {
                        // Do not mark seen yet: if the app backgrounds within TTL, migrate it.
                        inactiveTerminal.add(BufferedTerminal(alert, clockMs()))
                    } else if (foreground && viewed == alert.target) {
                        // Seen directly in the open conversation: suppress future replays of this turn.
                        rememberTurn(alert)
                    }
                }
                emptyList()
            }
            ShellAlertDelivery.BANNER -> {
                if (!alert.kind.attention) {
                    rememberTurn(alert)
                }
                enqueueBanner(alert)
            }
            ShellAlertDelivery.SYSTEM -> {
                if (!alert.kind.attention) {
                    rememberTurn(alert)
                }
                postSystem(alert, postedAtMs = clockMs(), isReveal = false)
            }
        }
    }

    fun onWithdraw(group: String, key: String): List<ShellNotificationEffect> {
        val id = Identity(group, key)
        pendingAttention.remove(id)
        deferredReveals.remove(id)
        removeBanner(id)
        if (keepsOnWithdraw(decided = actions[id]?.decision != null)) return emptyList()
        return cancelSystemEntry(id)
    }

    fun onActionTap(group: String, key: String, decision: String): List<ShellNotificationEffect> {
        val id = Identity(group, key)
        val entry = actions[id]
        return when (decideActionTap(known = entry != null, decided = entry?.decision != null, locked = locked)) {
            ActionTapMode.REPORT_FAILED -> listOf(
                ShellNotificationEffect.UpdateActionStatus(
                    group = group,
                    id = notificationIdOf(key),
                    key = key,
                    title = appName,
                    text = actionFailedText,
                    expire = false,
                    status = null,
                ),
            )
            ActionTapMode.IGNORE -> emptyList()
            ActionTapMode.REPOST_LOCKED -> {
                val active = entry ?: return emptyList()
                postSystem(active.alert, postedAtMs = active.postedAtMs, isReveal = true)
            }
            ActionTapMode.DISPATCH -> {
                val active = entry ?: return emptyList()
                active.decision = decision
                val alert = active.alert
                listOf(
                    ShellNotificationEffect.UpdateActionStatus(
                        group = group,
                        id = notificationIdOf(key),
                        key = key,
                        title = if (locked) appName else alert.title,
                        text = processingText,
                        expire = false,
                        status = null,
                    ),
                    ShellNotificationEffect.DispatchApproval(
                        hostKey = alert.hostKey,
                        group = group,
                        sessionId = alert.sessionId,
                        requestId = alert.eventId ?: alert.key,
                        decision = decision,
                        key = key,
                        requestToken = alert.requestToken,
                    ),
                )
            }
        }
    }

    fun onFinishAction(group: String, key: String, result: String): List<ShellNotificationEffect> {
        val id = Identity(group, key)
        val entry = actions[id]?.takeIf { it.decision != null }
        return when (decideFinishAction(hasOwnDecision = entry != null, result = result)) {
            FinishActionMode.IGNORE -> emptyList()
            FinishActionMode.CANCEL_SHADE -> onWithdraw(group, key)
            FinishActionMode.SHOW_RESULT -> {
                val active = entry ?: return emptyList()
                actions.remove(id)
                pendingAttention.remove(id)
                deferredReveals.remove(id)
                val status = actionStatusFor(result, active.decision)
                val text = when (status) {
                    ActionStatus.ALLOWED -> allowedText
                    ActionStatus.DECLINED -> declinedText
                    ActionStatus.EXPIRED -> expiredText
                    ActionStatus.FAILED -> actionFailedText
                }
                if (status.expires) {
                    activeSystem.remove(id)
                    summaryLinesByGroup[group]?.remove(notificationIdOf(key))
                }
                listOf(
                    ShellNotificationEffect.UpdateActionStatus(
                        group = group,
                        id = notificationIdOf(key),
                        key = key,
                        title = if (locked) appName else active.alert.title,
                        text = text,
                        expire = status.expires,
                        status = status,
                    ),
                )
            }
        }
    }

    private fun postSystem(
        alert: ShellAlert,
        postedAtMs: Long,
        isReveal: Boolean,
    ): List<ShellNotificationEffect> {
        val id = Identity(alert)
        val notifId = id.notificationId
        val processing = isActionProcessing(
            canApprove = alert.canApprove,
            key = alert.key,
            decidedKey = actions[id]?.takeIf { it.decision != null }?.alert?.key,
        )
        val previous = activeSystem[id]
        val plan = computeAlertDelivery(
            kind = alert.kind.wireKind,
            attention = alert.kind.attention,
            reAlert = alert.reAlert,
            isReveal = isReveal,
            processing = processing,
            previousChannelId = previous?.channelId,
            accentColor = accentColor,
        )
        val content = alertContent(
            locked = locked,
            processing = processing,
            canApprove = alert.canApprove,
            appName = appName,
            title = alert.title,
            text = alert.text,
            fullText = alert.fullText,
            publicText = alert.publicText,
            processingText = processingText,
        )
        // Skip byte-identical reconnect re-posts when channel, lock state, and content did not change.
        if (!isReveal && !alert.reAlert && previous != null &&
            previous.channelId == plan.channelId &&
            previous.locked == locked &&
            previous.alert.kind == alert.kind &&
            previous.alert.title == alert.title &&
            previous.alert.text == alert.text &&
            previous.alert.fullText == alert.fullText &&
            previous.alert.canApprove == alert.canApprove &&
            !plan.cancelExistingFirst
        ) {
            return emptyList()
        }
        if (!processing) {
            if (alert.canApprove) {
                actions[id] = ActionEntry(alert, postedAtMs)
            } else {
                actions.remove(id)
            }
        }
        activeSystem[id] = PostedRecord(alert, plan.channelId, locked, postedAtMs)
        if (locked) {
            deferredReveals[id] = DeferredReveal(alert, postedAtMs)
        } else {
            deferredReveals.remove(id)
        }
        val groupLines = summaryLinesByGroup.getOrPut(alert.group) { LinkedHashMap() }
        groupLines.remove(notifId)
        content.summaryLine?.let { groupLines[notifId] = it }
        val activeIds = activeSystem.keys
            .asSequence()
            .filter { it.group == alert.group }
            .map { it.notificationId }
            .toSet()
        val summaryLines = selectSummaryInboxLines(
            linesById = groupLines,
            activeIds = activeIds,
            justPostedId = notifId,
            maxLines = ChatNotificationPolicy.MAX_SUMMARY_LINES,
        )
        return listOf(
            ShellNotificationEffect.PostSystem(
                group = alert.group,
                id = notifId,
                key = alert.key,
                alert = alert,
                plan = plan,
                content = content,
                summaryLines = summaryLines,
                postedAtMs = postedAtMs,
                isReveal = isReveal,
            ),
        )
    }

    private fun enqueueBanner(alert: ShellAlert): List<ShellNotificationEffect> {
        val id = Identity(alert)
        if (isBannered(id)) {
            if (!alert.reAlert) return emptyList()
            if (activeBanner?.let { Identity(it) } == id) activeBanner = alert
            else {
                bannerQueue.removeAll { Identity(it) == id }
                bannerQueue.addLast(alert)
            }
            return emptyList()
        }
        val content = alertContent(
            locked = false,
            processing = false,
            canApprove = alert.canApprove,
            appName = appName,
            title = alert.title,
            text = alert.text,
            fullText = alert.fullText,
            publicText = alert.publicText,
            processingText = processingText,
        )
        if (activeBanner == null) {
            activeBanner = alert
            return listOf(ShellNotificationEffect.ShowBanner(alert, content))
        }
        bannerQueue.addLast(alert)
        return emptyList()
    }

    private fun removeBanner(id: Identity) {
        if (activeBanner?.let { Identity(it) } == id) {
            activeBanner = bannerQueue.removeFirstOrNull()
        } else {
            bannerQueue.removeAll { Identity(it) == id }
        }
    }

    private fun isBannered(id: Identity): Boolean =
        activeBanner?.let { Identity(it) } == id ||
            bannerQueue.any { Identity(it) == id }

    private fun cancelSystemEntry(id: Identity): List<ShellNotificationEffect> {
        val hadSystem = activeSystem.remove(id) != null
        val hadAction = actions.remove(id) != null
        val notifId = id.notificationId
        val groupLines = summaryLinesByGroup[id.group]
        groupLines?.remove(notifId)
        val activeIds = activeSystem.keys
            .asSequence()
            .filter { it.group == id.group }
            .map { it.notificationId }
            .toSet()
        if (activeIds.isEmpty()) summaryLinesByGroup.remove(id.group)
        if (!hadSystem && !hadAction) return emptyList()
        val summaryLines = if (groupLines != null && activeIds.isNotEmpty()) {
            selectSummaryInboxLines(
                linesById = groupLines,
                activeIds = activeIds,
                maxLines = ChatNotificationPolicy.MAX_SUMMARY_LINES,
            )
        } else {
            emptyList()
        }
        return listOf(ShellNotificationEffect.CancelSystem(id.group, notifId, id.key, summaryLines, id.attention))
    }

    private fun clearViewedGroup(group: String): List<ShellNotificationEffect> {
        if (activeBanner?.group == group) activeBanner = null
        bannerQueue.removeAll { it.group == group }
        if (activeBanner == null) activeBanner = bannerQueue.removeFirstOrNull()
        inactiveTerminal.removeAll { it.alert.group == group }
        deferredReveals.keys.removeAll { it.group == group }

        val groupIdentities = (activeSystem.keys + actions.keys).filter { it.group == group }.toSet()
        if (groupIdentities.isEmpty()) return emptyList()

        val hasInFlightDecision = groupIdentities.any { keepsOnWithdraw(decided = actions[it]?.decision != null) }
        if (!hasInFlightDecision) {
            activeSystem.keys.removeAll { it.group == group }
            actions.keys.removeAll { it.group == group }
            summaryLinesByGroup.remove(group)
            return listOf(ShellNotificationEffect.CancelGroup(group))
        }
        return groupIdentities
            .filterNot { keepsOnWithdraw(decided = actions[it]?.decision != null) }
            .flatMap { cancelSystemEntry(it) }
    }

    private fun affectedGroups(): Set<String> = buildSet {
        activeSystem.keys.forEach { add(it.group) }
        actions.keys.forEach { add(it.group) }
        deferredReveals.keys.forEach { add(it.group) }
        pendingAttention.keys.forEach { add(it.group) }
        summaryLinesByGroup.keys.forEach { add(it) }
    }

    private fun clearStateMatching(keep: (String) -> Boolean) {
        actions.keys.removeAll { !keep(it.group) }
        activeSystem.keys.removeAll { !keep(it.group) }
        deferredReveals.keys.removeAll { !keep(it.group) }
        pendingAttention.keys.removeAll { !keep(it.group) }
        summaryLinesByGroup.keys.removeAll { !keep(it) }
        seenTurns.removeAll { entry -> !keep(entry.substringBefore('#')) }
        seenRequests.removeAll { !keep(it.group) }
        if (activeBanner?.let { !keep(it.group) } == true) activeBanner = null
        bannerQueue.removeAll { !keep(it.group) }
        if (activeBanner == null) activeBanner = bannerQueue.removeFirstOrNull()
        inactiveTerminal.removeAll { !keep(it.alert.group) }
    }

    private fun clearAllState(forgetHistory: Boolean = true) {
        actions.clear()
        activeSystem.clear()
        deferredReveals.clear()
        pendingAttention.clear()
        summaryLinesByGroup.clear()
        if (forgetHistory) {
            seenTurns.clear()
            seenRequests.clear()
        }
        activeBanner = null
        bannerQueue.clear()
        inactiveTerminal.clear()
    }

    private fun rememberTurn(alert: ShellAlert) {
        terminalDedupKey(alert)?.let(seenTurns::add)
        if (seenTurns.size > MAX_RECENT_IDS) seenTurns.remove(seenTurns.first())
    }

    private fun terminalDedupKey(alert: ShellAlert): String? = when {
        alert.endSeq != null -> "${alert.group}#seq:${alert.endSeq}"
        !alert.turn.isNullOrBlank() -> "${alert.group}#turn:${alert.turn}"
        else -> null
    }

    companion object {
        private const val MAX_RECENT_IDS = 256
        const val DEFAULT_ACCENT_COLOR = 0xFF3B82F6.toInt()
        const val DEFAULT_INACTIVE_BUFFER_TTL_MS = 10_000L
    }
}
