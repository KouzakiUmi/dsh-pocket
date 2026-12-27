package io.github.kouzakiumi.dsh_pocket.shell

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatChats
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonWaitingApproval
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsTestNotificationTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsTestNotificationBody
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsTestNotificationPublic
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicApproval
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicDone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicQuestion
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicStopped
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.ChatNotificationPolicy
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.computeAlertDelivery
import java.io.Closeable
import java.security.MessageDigest
import java.util.Base64

internal fun NotificationManager.appAlertsEnabled(context: Context): Boolean =
    (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        areNotificationsEnabled()

internal fun NotificationManager.alertChannelEnabled(channel: NotificationChannel): Boolean {
    if (channel.importance == NotificationManager.IMPORTANCE_NONE) return false
    val group = channel.group ?: return true
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.P || getNotificationChannelGroup(group)?.isBlocked != true
}

/** Immutable spec passed from pure publisher policy to the Android notification sink. */
internal data class ShellNotificationSpec(
    val tag: String,
    val id: Int,
    val channelId: String,
    val title: String,
    val text: String,
    val onlyAlertOnce: Boolean,
    val cancelExistingFirst: Boolean,
    val colorArgb: Int,
    val category: String?,
    val postedAtMs: Long,
    val visibility: Int = Notification.VISIBILITY_PRIVATE,
    val autoCancel: Boolean = true,
    val publicText: String = text,
)

/** One active notification reported by [NotificationManager.getActiveNotifications]. */
internal data class ActiveShellNotification(
    val tag: String?,
    val id: Int,
)

/** Minimal platform boundary so [ShellNotificationDispatcher] is testable on plain JVM. */
internal interface ShellNotificationSink {
    fun canPost(channelId: String): Boolean
    fun notify(spec: ShellNotificationSpec): Boolean
    fun cancel(tag: String, id: Int)
    fun activeNotifications(): List<ActiveShellNotification>
}

/**
 * Pure naming, filtering and privacy rules for standalone shell notifications.
 *
 * Shows only [APP_NAME] and `alert.publicText` both while locked and unlocked, with no session
 * title, command/question/reply body, action buttons or group summary notifications.
 * Manual requests use `shell.request.` on [ChatNotificationPolicy.CHANNEL_ATTENTION], and
 * terminal turn outcomes use `shell.turn.` on [ChatNotificationPolicy.CHANNEL_DONE] or
 * [ChatNotificationPolicy.CHANNEL_FAILED].
 */
internal object ShellNotificationPublisherPolicy {
    const val APP_NAME = "DSH Pocket"
    const val DEFAULT_PUBLIC_TEXT = "Action required"
    const val DEFAULT_DONE_PUBLIC_TEXT = "A turn finished"
    const val DEFAULT_FAILED_PUBLIC_TEXT = "A turn failed"
    const val DEFAULT_STOPPED_PUBLIC_TEXT = "A turn stopped"
    const val TAG_PREFIX = "shell.request."
    const val TURN_TAG_PREFIX = "shell.turn."
    const val REQUEST_SILENT_GROUP = "shell.request.silent"
    const val TURN_SILENT_GROUP = "shell.turn.silent"
    const val REQUEST_NOTIFICATION_ID = 1
    const val CHANNEL_GROUP_ID = "dsh-chat"
    const val RESUME_ACTION = "io.github.kouzakiumi.dsh_pocket.shell.RESUME_CHAT"
    const val RESUME_PENDING_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT
    const val RESUME_INTENT_FLAGS: Int =
        Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
    val CHANNEL_IDS: List<String> = listOf(
        ChatNotificationPolicy.CHANNEL_ATTENTION,
        ChatNotificationPolicy.CHANNEL_DONE,
        ChatNotificationPolicy.CHANNEL_FAILED,
    )

    fun groupTagPrefix(group: String): String = "$TAG_PREFIX${encodeTagPart(group)}."

    fun turnGroupTagPrefix(group: String): String = "$TURN_TAG_PREFIX${encodeTagPart(group)}."

    fun requestTag(group: String, key: String): String =
        "${groupTagPrefix(group)}${encodeTagPart(key)}"

    fun turnTag(group: String, key: String): String =
        "${turnGroupTagPrefix(group)}${encodeTagPart(key)}"

    fun tagFor(attention: Boolean, group: String, key: String): String =
        if (attention) requestTag(group, key) else turnTag(group, key)

    fun tagPrefixes(group: String? = null): List<String> = if (group == null) {
        listOf(TAG_PREFIX, TURN_TAG_PREFIX)
    } else {
        listOf(groupTagPrefix(group), turnGroupTagPrefix(group))
    }

    fun channelAllowedForTag(tag: String, channelId: String): Boolean = when {
        tag.startsWith(TAG_PREFIX) -> channelId == ChatNotificationPolicy.CHANNEL_ATTENTION
        tag.startsWith(TURN_TAG_PREFIX) ->
            channelId == ChatNotificationPolicy.CHANNEL_DONE ||
                channelId == ChatNotificationPolicy.CHANNEL_FAILED
        else -> false
    }

    fun silentGroupForTag(tag: String): String =
        if (tag.startsWith(TURN_TAG_PREFIX)) TURN_SILENT_GROUP else REQUEST_SILENT_GROUP

    fun defaultPublicText(kind: ShellAlertKind, strings: L10n? = null): String = when (kind) {
        ShellAlertKind.APPROVAL -> strings?.stateAlertPublicApproval ?: DEFAULT_PUBLIC_TEXT
        ShellAlertKind.QUESTION -> strings?.stateAlertPublicQuestion ?: DEFAULT_PUBLIC_TEXT
        ShellAlertKind.DONE -> strings?.stateAlertPublicDone ?: DEFAULT_DONE_PUBLIC_TEXT
        ShellAlertKind.FAILED -> strings?.stateAlertPublicFailed ?: DEFAULT_FAILED_PUBLIC_TEXT
        ShellAlertKind.STOPPED -> strings?.stateAlertPublicStopped ?: DEFAULT_STOPPED_PUBLIC_TEXT
    }

    fun toSpec(
        effect: ShellNotificationEffect.PostSystem,
        strings: L10n? = null,
    ): ShellNotificationSpec {
        val kind = effect.alert.kind
        val publicText = effect.alert.publicText.ifBlank { defaultPublicText(kind, strings) }
        return ShellNotificationSpec(
            tag = tagFor(kind.attention, effect.group, effect.key),
            id = REQUEST_NOTIFICATION_ID,
            channelId = effect.plan.channelId,
            title = APP_NAME,
            text = publicText,
            onlyAlertOnce = effect.plan.onlyAlertOnce,
            cancelExistingFirst = effect.plan.cancelExistingFirst,
            colorArgb = effect.plan.colorArgb,
            category = effect.plan.category,
            postedAtMs = effect.postedAtMs,
        )
    }

    // Keep host-supplied identifiers out of Android notification records and bound the tag size.
    private fun encodeTagPart(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }
}

/** Executes [ShellNotificationEffect] batches against a [ShellNotificationSink]. */
internal class ShellNotificationDispatcher(
    private val sink: ShellNotificationSink,
    var strings: L10n? = null,
) {
    // Main thread only. Android can remove a blocked notification before sending the broadcast.
    // Keep only public specs, never the original host request, reply or approval payload.
    private val posted = mutableMapOf<String, ShellNotificationSpec>()
    private val waiting = mutableMapOf<String, ShellNotificationSpec>()
    private val failedCancels = mutableSetOf<Pair<String, Int>>()
    val hasAlerts: Boolean get() = posted.isNotEmpty() || waiting.isNotEmpty()
    fun currentlyPosted(tag: String): Boolean = tag in posted

    fun publish(effects: List<ShellNotificationEffect>) {
        for (effect in effects) {
            when (effect) {
                is ShellNotificationEffect.PostSystem -> post(ShellNotificationPublisherPolicy.toSpec(effect, strings))
                is ShellNotificationEffect.CancelSystem -> {
                    val tag = ShellNotificationPublisherPolicy.tagFor(effect.attention, effect.group, effect.key)
                    cancel(tag, ShellNotificationPublisherPolicy.REQUEST_NOTIFICATION_ID)
                }
                is ShellNotificationEffect.CancelGroup -> clear(effect.group)
                ShellNotificationEffect.CancelAll -> clear()
                is ShellNotificationEffect.ShowBanner,
                is ShellNotificationEffect.UpdateActionStatus,
                is ShellNotificationEffect.DispatchApproval -> Unit
            }
        }
    }

    private fun post(spec: ShellNotificationSpec) {
        if (runCatching { sink.notify(spec) }.getOrDefault(false)) {
            waiting.remove(spec.tag)
            failedCancels.remove(spec.tag to spec.id)
            posted[spec.tag] = spec
        } else {
            suppress(spec)
        }
    }

    private fun suppress(spec: ShellNotificationSpec) {
        // A blocked replacement (including done -> failed) retires the previous tap too.
        if (spec.tag in posted) cancel(spec.tag, spec.id)
        if (spec.tag.startsWith(ShellNotificationPublisherPolicy.TAG_PREFIX)) {
            waiting[spec.tag] = spec.copy(onlyAlertOnce = true, cancelExistingFirst = false)
        }
    }

    /** Called after the session has withdrawn tickets that are no longer actionable. */
    fun refreshAccess() {
        val access = mutableMapOf<String, Boolean>()
        fun allowed(spec: ShellNotificationSpec) = access.getOrPut(spec.channelId) {
            runCatching { sink.canPost(spec.channelId) }.getOrDefault(false)
        }
        posted.values.filterNot(::allowed).forEach(::suppress)
        waiting.values.filter(::allowed).forEach(::post)
    }

    fun clear(group: String? = null) {
        val prefixes = ShellNotificationPublisherPolicy.tagPrefixes(group)
        fun matches(tag: String) = prefixes.any(tag::startsWith)
        waiting.keys.removeAll(::matches)
        val targets = failedCancels.filterTo(linkedSetOf()) { matches(it.first) }
        posted.values.filter { matches(it.tag) }.mapTo(targets) { it.tag to it.id }
        for (entry in runCatching { sink.activeNotifications() }.getOrDefault(emptyList())) {
            val tag = entry.tag ?: continue
            if (matches(tag)) targets.add(tag to entry.id)
        }
        for ((tag, id) in targets) cancel(tag, id)
    }

    private fun cancel(tag: String, id: Int) {
        posted.remove(tag)
        waiting.remove(tag)
        // A failed platform cleanup can be retried by clear(), but must never restore a ticket.
        if (runCatching { sink.cancel(tag, id) }.isSuccess) {
            failedCancels.remove(tag to id)
        } else {
            failedCancels.add(tag to id)
        }
    }
}

/** The opaque category is the only tap input. Each pending request has its own tag. */
internal class NotificationTaps {
    private class Tap(val group: String, val open: () -> Unit)
    private val actions = mutableMapOf<String, Tap>()
    fun register(effect: ShellNotificationEffect.PostSystem, open: () -> Unit) {
        val tag = ShellNotificationPublisherPolicy.tagFor(effect.alert.kind.attention, effect.group, effect.key)
        actions[tag] = Tap(effect.group, open)
    }
    fun cancel(effect: ShellNotificationEffect.CancelSystem) {
        actions.remove(ShellNotificationPublisherPolicy.tagFor(effect.attention, effect.group, effect.key))
    }
    fun clear(group: String? = null) {
        actions.entries.removeAll { group == null || it.value.group == group }
    }
    fun take(tag: String, active: (String) -> Boolean): (() -> Unit)? =
        actions.remove(tag)?.takeIf { active(tag) }?.open
}

internal class ShellNotificationPublisher(context: Context) {
    private val app = context.applicationContext
    private val sink = AndroidShellNotificationSink(app)
    private val dispatcher = ShellNotificationDispatcher(sink)
    private val taps = NotificationTaps()
    private var observer: ShellNotificationAccessObserver? = null

    fun prepare(strings: L10n) {
        dispatcher.strings = strings
        sink.prepare(strings)
    }

    /** Explicit settings probe. Never register a session target or use any conversation text. */
    fun postTest(strings: L10n, prefs: ShellNotificationPrefs, accent: Int): Boolean {
        if (!prefs.enabled) return false
        val plan = computeAlertDelivery("test", attention = false, reAlert = true, isReveal = false,
            processing = false, previousChannelId = null, accentColor = accent)
        return runCatching {
            sink.prepare(strings)
            sink.notify(ShellNotificationSpec(
                tag = ShellNotificationPublisherPolicy.turnTag("local:test", "test"),
                id = ShellNotificationPublisherPolicy.REQUEST_NOTIFICATION_ID,
                channelId = plan.channelId, colorArgb = plan.colorArgb, category = plan.category,
                title = strings.pluginsTestNotificationTitle, text = strings.pluginsTestNotificationBody,
                publicText = strings.pluginsTestNotificationPublic, postedAtMs = System.currentTimeMillis(),
                onlyAlertOnce = plan.onlyAlertOnce, cancelExistingFirst = plan.cancelExistingFirst,
            ))
        }.getOrDefault(false)
    }

    fun publish(effects: List<ShellNotificationEffect>, open: ((ShellSessionTarget) -> Unit)? = null) {
        for (effect in effects) when (effect) {
            is ShellNotificationEffect.PostSystem -> if (open != null) {
                val target = effect.alert.target
                taps.register(effect) { open(target) }
            }
            is ShellNotificationEffect.CancelSystem -> taps.cancel(effect)
            is ShellNotificationEffect.CancelGroup -> taps.clear(effect.group)
            ShellNotificationEffect.CancelAll -> taps.clear()
            else -> Unit
        }
        dispatcher.publish(effects)
        observer?.update()
    }

    fun postBot(effect: ShellNotificationEffect.PostSystem, open: () -> Unit) {
        publish(listOf(ShellNotificationEffect.CancelGroup(effect.group), effect))
        taps.register(effect, open)
    }

    /** The activity keeps its sanitized resume path. A random, still-posted one-shot category
     * can additionally restore a conversation in this login. Never read route data from intent extras. */
    fun consumeTap(source: Intent) {
        if (source.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (source.action != ShellNotificationPublisherPolicy.RESUME_ACTION) return
        val tag = source.categories?.singleOrNull() ?: return
        taps.take(tag, dispatcher::currentlyPosted)?.invoke()
    }

    fun refreshAccess() {
        dispatcher.refreshAccess()
        observer?.update()
    }

    fun clear() {
        taps.clear()
        dispatcher.clear()
        observer?.update()
    }

    fun observeAccessChanges(onChange: () -> Unit): Closeable {
        observer?.close()
        val next = ShellNotificationAccessObserver(app, { dispatcher.hasAlerts }, onChange)
        observer = next
        next.update()
        return Closeable {
            if (observer === next) observer = null
            next.close()
        }
    }
}

private class AndroidShellNotificationSink(private val context: Context) : ShellNotificationSink {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var channelStrings: L10n? = null

    fun prepare(strings: L10n) {
        channelStrings = strings
        // The standalone shell targets SDK 28. On Android 13+ the system prompts when the first
        // channel is created with an Activity in front. Creating them on the first STOP is too late.
        val service = manager ?: return
        for (channelId in ShellNotificationPublisherPolicy.CHANNEL_IDS) {
            runCatching { ensureChannel(service, channelId) }
                .onFailure { Log.w(TAG, "Could not prepare notification channel $channelId", it) }
        }
    }

    private fun ensureChannel(manager: NotificationManager, channelId: String): NotificationChannel? {
        manager.getNotificationChannel(channelId)?.let { return it }
        val strings = channelStrings ?: return null
        val name = when (channelId) {
            ChatNotificationPolicy.CHANNEL_ATTENTION -> strings.commonWaitingApproval
            ChatNotificationPolicy.CHANNEL_DONE -> strings.stateAlertPublicDone
            ChatNotificationPolicy.CHANNEL_FAILED -> strings.stateAlertPublicFailed
            else -> return null
        }
        val groupId = ShellNotificationPublisherPolicy.CHANNEL_GROUP_ID
        manager.createNotificationChannelGroup(NotificationChannelGroup(groupId, strings.chatChats))
        manager.createNotificationChannel(
            NotificationChannel(channelId, name, NotificationManager.IMPORTANCE_HIGH).apply {
                group = groupId
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        return manager.getNotificationChannel(channelId)
    }

    override fun canPost(channelId: String): Boolean = canPost(channelId, createIfMissing = false)

    private fun canPost(channelId: String, createIfMissing: Boolean): Boolean {
        val service = manager ?: return false
        if (!service.appAlertsEnabled(context)) return false
        val channel = if (createIfMissing) ensureChannel(service, channelId) else service.getNotificationChannel(channelId)
        if (channel == null) return false
        return service.alertChannelEnabled(channel)
    }

    override fun notify(spec: ShellNotificationSpec): Boolean {
        val service = manager ?: return false
        if (!ShellNotificationPublisherPolicy.channelAllowedForTag(spec.tag, spec.channelId)) return false
        if (!canPost(spec.channelId, createIfMissing = true)) return false
        val notification = buildNotification(spec)
        try {
            if (spec.cancelExistingFirst) service.cancel(spec.tag, spec.id)
            service.notify(spec.tag, spec.id, notification)
        } catch (failure: RuntimeException) {
            notification.contentIntent?.cancel()
            throw failure
        }
        return true
    }

    override fun cancel(tag: String, id: Int) {
        // Removing a notification alone leaves previously obtained PendingIntents usable.
        // Look it up by the same identity even during cleanup after a process restart.
        try {
            resumePendingIntent(tag, id, PendingIntent.FLAG_NO_CREATE)?.cancel()
        } finally {
            manager?.cancel(tag, id)
        }
    }

    override fun activeNotifications(): List<ActiveShellNotification> =
        manager?.activeNotifications?.map { ActiveShellNotification(it.tag, it.id) }.orEmpty()

    private fun buildNotification(spec: ShellNotificationSpec): Notification {
        val publicVersion = Notification.Builder(context, spec.channelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setColor(spec.colorArgb)
            .setContentTitle(spec.title)
            .setContentText(spec.publicText)
            .build()
        val builder = Notification.Builder(context, spec.channelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setColor(spec.colorArgb)
            .setContentTitle(spec.title)
            .setContentText(spec.text)
            .setWhen(spec.postedAtMs)
            .setShowWhen(true)
            .setAutoCancel(spec.autoCancel)
            .setOnlyAlertOnce(spec.onlyAlertOnce)
            .setVisibility(spec.visibility)
            .setPublicVersion(publicVersion)
        if (spec.onlyAlertOnce) {
            // A reconnect can withdraw and then re-post. FLAG_ONLY_ALERT_ONCE alone cannot
            // silence a new post, so mute this child without switching the user's channel.
            builder.setGroup(ShellNotificationPublisherPolicy.silentGroupForTag(spec.tag))
                .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
        }
        spec.category?.let(builder::setCategory)
        resumePendingIntent(spec.tag, spec.id, PendingIntent.FLAG_CANCEL_CURRENT)?.let(builder::setContentIntent)
        return builder.build()
    }

    private fun resumePendingIntent(tag: String, id: Int, operation: Int): PendingIntent? = runCatching {
        // Categories participate in Intent.filterEquals, extras do not. Use the already opaque
        // notification tag so replacing one result never invalidates a pending request.
        val launch = Intent(context, context.nativeLauncher())
            .setAction(ShellNotificationPublisherPolicy.RESUME_ACTION)
            .addCategory(tag)
            .addFlags(ShellNotificationPublisherPolicy.RESUME_INTENT_FLAGS)
        PendingIntent.getActivity(
            context,
            id,
            launch,
            ShellNotificationPublisherPolicy.RESUME_PENDING_FLAGS or operation,
        )
    }.getOrElse { failure ->
        Log.w(TAG, "Could not resolve resume PendingIntent", failure)
        null
    }

    companion object {
        private const val TAG = "DshNativeShellNotify"
    }
}
