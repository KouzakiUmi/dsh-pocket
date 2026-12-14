package io.github.kouzakiumi.dsh_pocket.phone

import java.util.Locale

/** Read-side facts only. New notifications carry no text or span for the benefit of the driver. */
internal object PhoneNotificationMarker {
    private const val PREFIX = "[DSH]" // l10n:keep legacy notification marker

    private val chromeSlots = setOf("title", "conversation_text_title", "conversation_title",
        "action0", "action_text", "notification_action_text", "short_critical_text")

    private fun slot(viewId: String?): String? = viewId?.takeIf {
        it.startsWith("android:id/") || it.startsWith("com.android.systemui:id/")
    }?.substringAfter('/')

    /** An old notification can outlive an update. Never use event text, reply drafts or message bodies. */
    fun onChrome(viewId: String?, editable: Boolean, text: CharSequence?,
                 description: CharSequence?): Boolean = !editable && slot(viewId) in chromeSlots &&
        (text?.startsWith(PREFIX, ignoreCase = true) == true || description?.startsWith(PREFIX, ignoreCase = true) == true)

    fun isPublisherSlot(viewId: String?) = slot(viewId) == "app_name_text"

    /** Without a row, a real notification slot cannot borrow another notification's publisher. */
    fun isDetachedChrome(viewId: String?) = slot(viewId) in chromeSlots || isPublisherSlot(viewId) ||
        viewId == "com.android.systemui:id/remote_input_text"

    /** Strong enough to identify a shade/heads-up surface. A generic dialog's android:id/title is not. */
    fun isNotificationSurface(viewId: String?) = slot(viewId) in surfaceSlots
    private val surfaceSlots = setOf("expandableNotificationRow", "notification_panel", "notification_container_parent",
        "notification_stack_scroller", "heads_up_status_bar_view", "action0", "notification_action_text",
        "conversation_text_title", "conversation_title", "short_critical_text", "app_name_text", "remote_input_text")

    /** Fallback for *denial*, not attribution, when even the action's slot and row were dropped. */
    fun possibleAction(windowPackage: String?, editable: Boolean, actionable: Boolean, text: String?, description: String?,
                       words: () -> Set<String>): Boolean {
        if (windowPackage != "com.android.systemui" || editable || !actionable || text.isNullOrBlank() && description.isNullOrBlank()) return false
        val known = words()
        return text?.trim()?.lowercase(Locale.ROOT) in known || description?.trim()?.lowercase(Locale.ROOT) in known
    }

    /** A display name alone (even in app_name_text) is not identity. SystemUI/android are renderers. */
    fun verifiedPublisher(windowPackage: String?, viewId: String?, editable: Boolean, nativeText: String?,
                          nodePackage: String?, installedLabel: (String) -> String?): String? {
        if (windowPackage != "com.android.systemui" || editable || !isPublisherSlot(viewId) || nativeText.isNullOrBlank() ||
            nodePackage.isNullOrBlank() || nodePackage == windowPackage || nodePackage == "android") return null
        return nodePackage.takeIf { nativeText == installedLabel(it) }
    }
}
