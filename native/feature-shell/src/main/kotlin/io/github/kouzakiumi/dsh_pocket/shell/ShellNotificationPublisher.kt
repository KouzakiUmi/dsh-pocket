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
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.ChatNotificationPolicy
import java.security.MessageDigest
import java.util.Base64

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
    const val RESUME_INTENT_FLAGS: Int =
        Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP

    fun groupTagPrefix(group: String): String = "$TAG_PREFIX${encodeTagPart(group)}."

    fun requestTag(group: String, key: String): String =
        "${groupTagPrefix(group)}${encodeTagPart(key)}"

    fun toSpecOrNull(effect: ShellNotificationEffect.PostSystem): ShellNotificationSpec? {
        if (!effect.alert.kind.attention) return null
        val publicText = effect.alert.publicText.ifBlank { DEFAULT_PUBLIC_TEXT }
        return ShellNotificationSpec(
            tag = requestTag(effect.group, effect.key),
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
) {
    // Main thread only. Track posts immediately because Android can lag behind a rapid withdrawal.
    private val tracked = mutableSetOf<String>()

    fun publish(effects: List<ShellNotificationEffect>) {
        for (effect in effects) {
            when (effect) {
                is ShellNotificationEffect.PostSystem -> {
                    val spec = ShellNotificationPublisherPolicy.toSpecOrNull(effect) ?: continue
                    if (runCatching { sink.notify(spec) }.getOrDefault(false)) tracked.add(spec.tag)
                }
                is ShellNotificationEffect.CancelSystem -> {
                    val tag = ShellNotificationPublisherPolicy.requestTag(effect.group, effect.key)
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

    fun clear(group: String? = null) {
        val prefix = group?.let(ShellNotificationPublisherPolicy::groupTagPrefix)
            ?: ShellNotificationPublisherPolicy.TAG_PREFIX
        val targets = tracked.filter { it.startsWith(prefix) }
            .mapTo(linkedSetOf()) { it to ShellNotificationPublisherPolicy.REQUEST_NOTIFICATION_ID }
        for (entry in runCatching { sink.activeNotifications() }.getOrDefault(emptyList())) {
            val tag = entry.tag ?: continue
            if (tag.startsWith(prefix)) targets.add(tag to entry.id)
        }
        for ((tag, id) in targets) cancel(tag, id)
    }

    private fun cancel(tag: String, id: Int) {
        if (runCatching { sink.cancel(tag, id) }.isSuccess) tracked.remove(tag)
    }
}

internal class ShellNotificationPublisher(context: Context) {
    private val sink = AndroidShellNotificationSink(context.applicationContext)
    private val dispatcher = ShellNotificationDispatcher(sink)

    fun prepare(strings: L10n) = sink.prepare(strings)

    fun publish(effects: List<ShellNotificationEffect>) = dispatcher.publish(effects)

    fun clear() = dispatcher.clear()
}

private class AndroidShellNotificationSink(private val context: Context) : ShellNotificationSink {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var channelStrings: L10n? = null

    fun prepare(strings: L10n) {
        channelStrings = strings
        // The standalone shell targets SDK 28. On Android 13+ the system prompts when the first
        // channel is created with an Activity in front. Creating it on the first STOP is too late.
        runCatching { manager?.let { ensureChannel(it) } }
            .onFailure { Log.w(TAG, "Could not prepare request notifications", it) }
    }

    private fun ensureChannel(manager: NotificationManager): NotificationChannel? {
        val channelId = ChatNotificationPolicy.CHANNEL_ATTENTION
        manager.getNotificationChannel(channelId)?.let { return it }
        val strings = channelStrings ?: return null
        val groupId = ShellNotificationPublisherPolicy.CHANNEL_GROUP_ID
        manager.createNotificationChannelGroup(NotificationChannelGroup(groupId, strings.chatChats))
        manager.createNotificationChannel(
            NotificationChannel(channelId, strings.commonWaitingApproval, NotificationManager.IMPORTANCE_HIGH).apply {
                group = groupId
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        return manager.getNotificationChannel(channelId)
    }

    override fun notify(spec: ShellNotificationSpec): Boolean {
        val service = manager ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        if (!service.areNotificationsEnabled()) return false
        if (spec.channelId != ChatNotificationPolicy.CHANNEL_ATTENTION) return false
        val channel = ensureChannel(service) ?: return false
        if (channel.importance == NotificationManager.IMPORTANCE_NONE) return false
        val group = channel.group
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && group != null &&
            service.getNotificationChannelGroup(group)?.isBlocked == true
        ) return false
        val notification = buildNotification(spec)
        if (spec.cancelExistingFirst) service.cancel(spec.tag, spec.id)
        service.notify(spec.tag, spec.id, notification)
        return true
    }

    override fun cancel(tag: String, id: Int) {
        manager?.cancel(tag, id)
    }

    override fun activeNotifications(): List<ActiveShellNotification> =
        manager?.activeNotifications?.map { ActiveShellNotification(it.tag, it.id) }.orEmpty()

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
        if (spec.onlyAlertOnce) {
            // A reconnect can withdraw and then re-post. FLAG_ONLY_ALERT_ONCE alone cannot
            // silence a new post, so mute this child without switching the user's channel.
            builder.setGroup("shell.request.silent").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
        }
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

    companion object {
        private const val TAG = "DshNativeShellNotify"
    }
}
