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
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.ChatNotificationPolicy
import java.util.Base64

/** Immutable spec passed from pure publisher policy to the Android notification sink. */
internal data class ShellNotificationSpec(
    val tag: String,
    val id: Int,
    val group: String,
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
    val showActions: Boolean = false,
    val resumeIntentFlags: Int = ShellNotificationPublisherPolicy.RESUME_INTENT_FLAGS,
)

/** One active notification reported by [NotificationManager.getActiveNotifications]. */
internal data class ActiveShellNotification(
    val tag: String?,
    val id: Int,
)

/** Minimal platform boundary so [ShellNotificationDispatcher] is testable on plain JVM. */
internal interface ShellNotificationSink {
    fun notify(spec: ShellNotificationSpec): Boolean
    fun cancel(tag: String, id: Int)
    fun activeNotifications(): List<ActiveShellNotification>
}

/**
 * Pure naming, filtering and privacy rules for standalone shell manual-request notifications.
 *
 * First round intentionally shows only [APP_NAME] and `alert.publicText` both while locked and
 * unlocked, with no session title, command/question body, action buttons, terminal alerts or
 * group summary notifications.
 */
internal object ShellNotificationPublisherPolicy {
    const val APP_NAME = "DSH Pocket"
    const val DEFAULT_PUBLIC_TEXT = "Action required"
    const val TAG_PREFIX = "shell.request."
    const val REQUEST_NOTIFICATION_ID = 1
    const val CHANNEL_GROUP_ID = "dsh-chat"
    const val CHANNEL_GROUP_NAME = "Chats"
    const val RESUME_INTENT_FLAGS: Int =
        Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP

    fun groupTagPrefix(group: String): String = "$TAG_PREFIX${encodeTagPart(group)}."

    fun requestTag(group: String, key: String): String =
        "${groupTagPrefix(group)}${encodeTagPart(key)}"

    fun isOwnedTag(tag: String?): Boolean = tag != null && tag.startsWith(TAG_PREFIX)

    fun isGroupTag(tag: String?, group: String): Boolean =
        tag != null && tag.startsWith(groupTagPrefix(group))

    fun toSpecOrNull(effect: ShellNotificationEffect.PostSystem): ShellNotificationSpec? {
        if (!effect.alert.kind.attention) return null
        val publicText = effect.alert.publicText.ifBlank { DEFAULT_PUBLIC_TEXT }
        return ShellNotificationSpec(
            tag = requestTag(effect.group, effect.key),
            id = REQUEST_NOTIFICATION_ID,
            group = effect.group,
            channelId = effect.plan.channelId,
            title = APP_NAME,
            text = publicText,
            onlyAlertOnce = effect.plan.onlyAlertOnce,
            cancelExistingFirst = effect.plan.cancelExistingFirst,
            colorArgb = effect.plan.colorArgb,
            category = effect.plan.category,
            postedAtMs = effect.postedAtMs,
            visibility = Notification.VISIBILITY_PRIVATE,
            autoCancel = true,
            showActions = false,
            resumeIntentFlags = RESUME_INTENT_FLAGS,
        )
    }

    private fun encodeTagPart(value: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))
}

/** Executes [ShellNotificationEffect] batches against a [ShellNotificationSink]. */
internal class ShellNotificationDispatcher(
    private val sink: ShellNotificationSink,
) {
    private val lock = Any()
    private val trackedTagsByGroup = HashMap<String, LinkedHashSet<String>>()

    fun publish(effects: List<ShellNotificationEffect>) {
        if (effects.isEmpty()) return
        for (effect in effects) {
            when (effect) {
                is ShellNotificationEffect.PostSystem -> {
                    val spec = ShellNotificationPublisherPolicy.toSpecOrNull(effect) ?: continue
                    val posted = runCatching { sink.notify(spec) }.getOrDefault(false)
                    if (posted) {
                        synchronized(lock) {
                            trackedTagsByGroup.getOrPut(effect.group) { LinkedHashSet() }.add(spec.tag)
                        }
                    }
                }
                is ShellNotificationEffect.CancelSystem -> {
                    val tag = ShellNotificationPublisherPolicy.requestTag(effect.group, effect.key)
                    synchronized(lock) {
                        trackedTagsByGroup[effect.group]?.let { tags ->
                            tags.remove(tag)
                            if (tags.isEmpty()) trackedTagsByGroup.remove(effect.group)
                        }
                    }
                    safeCancel(tag, ShellNotificationPublisherPolicy.REQUEST_NOTIFICATION_ID)
                }
                is ShellNotificationEffect.CancelGroup -> cancelGroup(effect.group)
                ShellNotificationEffect.CancelAll -> clear()
                is ShellNotificationEffect.ShowBanner,
                is ShellNotificationEffect.UpdateActionStatus,
                is ShellNotificationEffect.DispatchApproval,
                -> Unit
            }
        }
    }

    fun clear() {
        val targets = LinkedHashSet<Pair<String, Int>>()
        synchronized(lock) {
            for (tags in trackedTagsByGroup.values) {
                for (tag in tags) targets.add(tag to ShellNotificationPublisherPolicy.REQUEST_NOTIFICATION_ID)
            }
            trackedTagsByGroup.clear()
        }
        val active = runCatching { sink.activeNotifications() }.getOrDefault(emptyList())
        for (entry in active) {
            val tag = entry.tag ?: continue
            if (ShellNotificationPublisherPolicy.isOwnedTag(tag)) {
                targets.add(tag to entry.id)
            }
        }
        for ((tag, id) in targets) {
            safeCancel(tag, id)
        }
    }

    private fun cancelGroup(group: String) {
        val targets = LinkedHashSet<Pair<String, Int>>()
        synchronized(lock) {
            trackedTagsByGroup.remove(group)?.let { tags ->
                for (tag in tags) targets.add(tag to ShellNotificationPublisherPolicy.REQUEST_NOTIFICATION_ID)
            }
        }
        val active = runCatching { sink.activeNotifications() }.getOrDefault(emptyList())
        for (entry in active) {
            val tag = entry.tag ?: continue
            if (ShellNotificationPublisherPolicy.isGroupTag(tag, group)) {
                targets.add(tag to entry.id)
            }
        }
        for ((tag, id) in targets) {
            safeCancel(tag, id)
        }
    }

    private fun safeCancel(tag: String, id: Int) {
        runCatching { sink.cancel(tag, id) }
    }
}

/**
 * Posts and withdraws manual-request system notifications for the standalone native shell.
 *
 * Reuses the delivery plan's channel and mute flags, redacts content unconditionally to
 * `DSH Pocket` + `alert.publicText`, scopes every notification under the `shell.request.` tag
 * prefix with a collision-free encoding of `(group, key)`, and degrades safely when notification
 * permission is denied or the system rejects a call.
 */
internal class ShellNotificationPublisher(context: Context) {
    private val dispatcher = ShellNotificationDispatcher(AndroidShellNotificationSink(context.applicationContext))

    fun publish(effects: List<ShellNotificationEffect>) = dispatcher.publish(effects)

    fun clear() = dispatcher.clear()
}

private class AndroidShellNotificationSink(
    private val context: Context,
) : ShellNotificationSink {
    override fun notify(spec: ShellNotificationSpec): Boolean {
        val manager = notificationManager() ?: return false
        if (!canPost(manager, spec.channelId)) return false
        val notification = runCatching { buildNotification(spec) }.getOrElse { failure ->
            Log.w(TAG, "Could not build shell request notification", failure)
            return false
        }
        if (spec.cancelExistingFirst) {
            runCatching { manager.cancel(spec.tag, spec.id) }
                .onFailure { failure ->
                    Log.w(TAG, "Could not cancel existing shell request notification", failure)
                }
        }
        return runCatching {
            manager.notify(spec.tag, spec.id, notification)
            true
        }.getOrElse { failure ->
            Log.w(TAG, "Could not post shell request notification", failure)
            false
        }
    }

    override fun cancel(tag: String, id: Int) {
        val manager = notificationManager() ?: return
        runCatching { manager.cancel(tag, id) }
            .onFailure { failure ->
                Log.w(TAG, "Could not cancel shell request notification", failure)
            }
    }

    override fun activeNotifications(): List<ActiveShellNotification> {
        val manager = notificationManager() ?: return emptyList()
        return runCatching {
            manager.activeNotifications.map { ActiveShellNotification(it.tag, it.id) }
        }.getOrElse { failure ->
            Log.w(TAG, "Could not read active shell notifications", failure)
            emptyList()
        }
    }

    private fun notificationManager(): NotificationManager? = runCatching {
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    }.getOrElse { failure ->
        Log.w(TAG, "NotificationManager unavailable", failure)
        null
    }

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return runCatching {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    private fun canPost(manager: NotificationManager, channelId: String): Boolean {
        if (!hasNotificationPermission()) return false
        val enabled = runCatching { manager.areNotificationsEnabled() }.getOrDefault(false)
        if (!enabled) return false
        return ensureChannel(manager, channelId)
    }

    private fun ensureChannel(manager: NotificationManager, channelId: String): Boolean {
        val existing = runCatching { manager.getNotificationChannel(channelId) }.getOrNull()
        if (existing != null) {
            return !isChannelOrGroupBlocked(manager, existing)
        }
        val groupBlocked = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            runCatching {
                manager.getNotificationChannelGroup(ShellNotificationPublisherPolicy.CHANNEL_GROUP_ID)
                    ?.isBlocked == true
            }.getOrDefault(false)
        if (groupBlocked) return false
        val groupReady = runCatching {
            val hasGroup = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                manager.getNotificationChannelGroup(ShellNotificationPublisherPolicy.CHANNEL_GROUP_ID) != null
            } else {
                manager.notificationChannelGroups.any {
                    it.id == ShellNotificationPublisherPolicy.CHANNEL_GROUP_ID
                }
            }
            if (!hasGroup) {
                manager.createNotificationChannelGroup(
                    NotificationChannelGroup(
                        ShellNotificationPublisherPolicy.CHANNEL_GROUP_ID,
                        ShellNotificationPublisherPolicy.CHANNEL_GROUP_NAME,
                    ),
                )
            }
            true
        }.getOrDefault(false)
        val channel = NotificationChannel(
            channelId,
            channelNameFor(channelId),
            channelImportanceFor(channelId),
        ).apply {
            description = channelDescriptionFor(channelId)
            if (groupReady) group = ShellNotificationPublisherPolicy.CHANNEL_GROUP_ID
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        return runCatching {
            manager.createNotificationChannel(channel)
            val resolved = manager.getNotificationChannel(channelId) ?: channel
            !isChannelOrGroupBlocked(manager, resolved)
        }.getOrElse { failure ->
            Log.w(TAG, "Could not create shell notification channel", failure)
            false
        }
    }

    private fun isChannelOrGroupBlocked(
        manager: NotificationManager,
        channel: NotificationChannel,
    ): Boolean {
        if (channel.importance == NotificationManager.IMPORTANCE_NONE) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val groupId = channel.group
            if (!groupId.isNullOrEmpty()) {
                val blocked = runCatching {
                    manager.getNotificationChannelGroup(groupId)?.isBlocked == true
                }.getOrDefault(false)
                if (blocked) return true
            }
        }
        return false
    }

    private fun buildNotification(spec: ShellNotificationSpec): Notification {
        val publicVersion = Notification.Builder(context, spec.channelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setColor(spec.colorArgb)
            .setContentTitle(spec.title)
            .setContentText(spec.text)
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
        spec.category?.let(builder::setCategory)
        resumePendingIntent(spec.resumeIntentFlags)?.let(builder::setContentIntent)
        return builder.build()
    }

    private fun resumePendingIntent(flags: Int): PendingIntent? = runCatching {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(context, NativeMainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
        launch.addFlags(flags)
        PendingIntent.getActivity(
            context,
            ShellNotificationPublisherPolicy.REQUEST_NOTIFICATION_ID,
            launch,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }.getOrElse { failure ->
        Log.w(TAG, "Could not create resume PendingIntent", failure)
        null
    }

    private fun channelNameFor(channelId: String): String = when (channelId) {
        ChatNotificationPolicy.CHANNEL_ATTENTION -> "Needs approval"
        ChatNotificationPolicy.CHANNEL_FAILED -> "Turn failed"
        ChatNotificationPolicy.CHANNEL_DONE -> "Turn finished"
        else -> ShellNotificationPublisherPolicy.APP_NAME
    }

    private fun channelDescriptionFor(channelId: String): String = when (channelId) {
        ChatNotificationPolicy.CHANNEL_ATTENTION -> "The agent needs approval or an answer"
        ChatNotificationPolicy.CHANNEL_FAILED -> "An agent turn failed"
        ChatNotificationPolicy.CHANNEL_DONE -> "An agent turn finished"
        else -> ShellNotificationPublisherPolicy.DEFAULT_PUBLIC_TEXT
    }

    private fun channelImportanceFor(channelId: String): Int = when (channelId) {
        ChatNotificationPolicy.CHANNEL_ATTENTION,
        ChatNotificationPolicy.CHANNEL_FAILED,
        ChatNotificationPolicy.CHANNEL_DONE,
        -> NotificationManager.IMPORTANCE_HIGH
        else -> NotificationManager.IMPORTANCE_DEFAULT
    }

    companion object {
        private const val TAG = "DshNativeShellNotify"
    }
}
