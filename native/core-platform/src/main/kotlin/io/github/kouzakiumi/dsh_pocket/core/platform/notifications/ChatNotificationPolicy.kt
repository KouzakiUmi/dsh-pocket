package io.github.kouzakiumi.dsh_pocket.core.platform.notifications

import android.app.Notification

/*
 * Pure decisions behind chat notifications. The host that posts them owns Android state, strings
 * and subscriptions; whether an alert is delivered at all (settings, foreground, the open
 * conversation) is decided before it gets here.
 */

/** Published channel ids and limits. Changing an id resets the person's channel settings. */
object ChatNotificationPolicy {
    const val CHANNEL_DONE = "dsh-chat-done-2"
    const val CHANNEL_FAILED = "dsh-chat-failed"
    const val CHANNEL_ATTENTION = "dsh-chat-attention"
    const val KIND_FAILED = "failed"
    const val FAILED_COLOR_ARGB = 0xFFD94848.toInt()
    const val MAX_SUMMARY_LINES = 5
}

/** Delivery plan for one chat notification post. */
data class AlertDeliveryPlan(
    val channelId: String,
    val onlyAlertOnce: Boolean,
    val cancelExistingFirst: Boolean,
    val colorArgb: Int,
    val category: String?,
)

/**
 * No category here is one that do-not-disturb lets through by default (alarm, call), so the
 * person's do-not-disturb settings decide whether an alert interrupts.
 */
fun computeAlertDelivery(
    kind: String,
    attention: Boolean,
    reAlert: Boolean,
    isReveal: Boolean,
    processing: Boolean,
    previousChannelId: String?,
    accentColor: Int,
): AlertDeliveryPlan {
    val failed = !attention && kind == ChatNotificationPolicy.KIND_FAILED
    val channelId = when {
        attention -> ChatNotificationPolicy.CHANNEL_ATTENTION
        failed -> ChatNotificationPolicy.CHANNEL_FAILED
        else -> ChatNotificationPolicy.CHANNEL_DONE
    }
    val onlyAlertOnce = isReveal || processing || !reAlert
    // Cancel existing (tag, id) before posting when re-alerting across a channel change
    // (e.g. done -> failed on key="turn") so Android routes the alert to the new channel
    // with fresh sound, vibration, and heads-up.
    val cancelExistingFirst = !onlyAlertOnce && previousChannelId != null && previousChannelId != channelId
    val colorArgb = if (failed) ChatNotificationPolicy.FAILED_COLOR_ARGB else accentColor
    val category = when {
        attention -> Notification.CATEGORY_REMINDER
        failed -> Notification.CATEGORY_ERROR
        else -> null
    }
    return AlertDeliveryPlan(
        channelId = channelId,
        onlyAlertOnce = onlyAlertOnce,
        cancelExistingFirst = cancelExistingFirst,
        colorArgb = colorArgb,
        category = category,
    )
}

/** What one post shows. */
data class AlertContent(
    val title: String,
    val text: String,
    val expandedText: String,
    /** This post's line in its conversation's summary; null removes the line. */
    val summaryLine: String?,
    /** Approval buttons. */
    val showActions: Boolean,
)

/**
 * While the device is locked only [appName] and [publicText] show, without buttons or a summary
 * line. While a tapped decision is [processing], the request's own text and buttons give way to
 * [processingText].
 */
fun alertContent(
    locked: Boolean,
    processing: Boolean,
    canApprove: Boolean,
    appName: String,
    title: String,
    text: String,
    fullText: String?,
    publicText: String,
    processingText: String,
): AlertContent {
    if (locked) return AlertContent(appName, publicText, publicText, summaryLine = null, showActions = false)
    if (processing) return AlertContent(title, processingText, processingText, processingText, showActions = false)
    return AlertContent(title, text, fullText ?: text, text.ifBlank { title }, showActions = canApprove)
}

/** Selects up to [maxLines] recent visible summary lines, keeping active children in order. */
fun selectSummaryInboxLines(
    linesById: Map<Int, String>,
    activeIds: Set<Int>,
    justPostedId: Int? = null,
    maxLines: Int = ChatNotificationPolicy.MAX_SUMMARY_LINES,
): List<String> {
    if (linesById.isEmpty() || maxLines <= 0) return emptyList()
    val filtered = if (activeIds.isEmpty()) {
        linesById.values.toList()
    } else {
        linesById.entries
            .filter { (id, _) -> id in activeIds || id == justPostedId }
            .map { it.value }
            .ifEmpty { linesById.values.toList() }
    }
    return filtered.takeLast(maxLines)
}

/**
 * A redelivery of the request whose button was already tapped keeps that decision (and the owner
 * of its timeout) instead of offering the buttons again.
 */
fun isActionProcessing(canApprove: Boolean, key: String, decidedKey: String?): Boolean =
    canApprove && decidedKey == key

/** What a tap on an approval button does. */
enum class ActionTapMode {
    /** No request is known for it (an earlier process posted it): say the action failed. */
    REPORT_FAILED,
    /** A decision is already on its way. */
    IGNORE,
    /** Locked: post the request again without buttons until unlocked. */
    REPOST_LOCKED,
    /** Hand the decision to whoever answers the Host. */
    DISPATCH,
}

fun decideActionTap(known: Boolean, decided: Boolean, locked: Boolean): ActionTapMode = when {
    !known -> ActionTapMode.REPORT_FAILED
    decided -> ActionTapMode.IGNORE
    locked -> ActionTapMode.REPOST_LOCKED
    else -> ActionTapMode.DISPATCH
}

/** Whether a withdrawal leaves the notification up: its own button's result is still to replace it. */
fun keepsOnWithdraw(decided: Boolean): Boolean = decided

/** How an answer to an approval (`handled`, `gone` or `failed`) resolves its notification. */
enum class FinishActionMode {
    /** This shade notification's own button was tapped: replace with allowed/declined/expired/failed status. */
    SHOW_RESULT,
    /** Answered from another surface (e.g. LiveActivity) and resolved/expired: cancel matching shade notification. */
    CANCEL_SHADE,
    /** No in-flight shade decision and action failed/unknown: leave shade notification intact for retry. */
    IGNORE,
}

fun decideFinishAction(hasOwnDecision: Boolean, result: String): FinishActionMode = when {
    hasOwnDecision -> FinishActionMode.SHOW_RESULT
    result == "handled" || result == "gone" -> FinishActionMode.CANCEL_SHADE
    else -> FinishActionMode.IGNORE
}

/** The status that replaces a notification whose own button was tapped. */
enum class ActionStatus {
    ALLOWED,
    DECLINED,
    EXPIRED,
    FAILED;

    /** A delivered decision needs no follow-up: the status removes itself. */
    val expires: Boolean get() = this == ALLOWED || this == DECLINED
}

fun actionStatusFor(result: String, decision: String?): ActionStatus = when (result) {
    "handled" -> if (decision == "allowed-once") ActionStatus.ALLOWED else ActionStatus.DECLINED
    "gone" -> ActionStatus.EXPIRED
    else -> ActionStatus.FAILED
}

/** The posts redacted while locked that are revealed on unlock: a withdrawn one stays gone. */
fun <K, V> selectReveals(deferred: Map<K, V>, active: Set<K>): List<V> =
    deferred.filterKeys { it in active }.values.toList()
