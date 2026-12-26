package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier

/** New-chat picks are session-scoped. Never change the host's defaults from the empty state. */
class NewChatChoice internal constructor(
    val id: String, val title: String, val detail: String?, val isDefault: Boolean,
    val enabled: Boolean = true, val hold: Boolean = false,
    internal val permission: PermissionChoice? = null,
)

private val hidden = setOf("dsh-go-companion", "dsh-go-companion-full", "dsh-go-diagnostics")

suspend fun newChatPresets(carrier: DshCarrier, s: L10n, current: () -> Boolean): List<NewChatChoice> {
    val entries = PresetSettingsApi(PresetHost(carrier, current), null).read().entries.filterNot { it.id in hidden }
    return entries.map {
        NewChatChoice(it.id, it.title(s), if (it.broken == null) it.summary(s) else s.viewNewChatUnavailable,
            it.isDefault, enabled = it.broken == null)
    }
}

suspend fun newChatPermissions(carrier: DshCarrier, s: L10n, current: () -> Boolean): List<NewChatChoice> {
    val snapshot = PermissionSettingsApi(PresetHost(carrier, current), null, null).read()
    return snapshot.options.map {
        NewChatChoice(it.id, it.label(s), it.description(s), it.id == snapshot.defaultId,
            hold = it.requiresHold, permission = it)
    }
}

/** The confirmation was for the exact option shown. Re-read after creation, including custom descriptions. */
suspend fun applyNewChatPermission(
    carrier: DshCarrier, sessionId: String, choice: NewChatChoice, current: () -> Boolean,
) {
    val host = PresetHost(carrier, current)
    val api = PermissionSettingsApi(host, sessionId, null)
    val snapshot = api.read()
    val wanted = checkNotNull(choice.permission)
    check(wanted in snapshot.options)
    if (snapshot.selected != wanted.id) {
        val after = api.apply(snapshot, PermissionAction.Session(wanted))
        check(after.selected == wanted.id)
    }
    host.verify()
}
