package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionDirectory
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** New-chat picks are session-scoped. Never change the host's defaults from the empty state. */
class NewChatChoice internal constructor(
    val id: String, val title: String, val detail: String?, val isDefault: Boolean,
    val enabled: Boolean = true, val hold: Boolean = false,
    internal val permission: PermissionChoice? = null,
)

private val hidden = setOf("dsh-go-companion", "dsh-go-companion-full", "dsh-go-diagnostics")

internal suspend fun PresetHost.selectSessionPreset(id: String, preset: String) {
    val selected = request("agentPresets/select", buildJsonObject {
        put("agentId", id)
        put("agentPreset", preset)
    })
    if (selected?.presetString() != preset) {
        if (selected != null && selected != JsonNull || !allows("session/projections")) presetFail(PresetIssue.Unconfirmed)
        verify()
        if (SessionDirectory.from(carrier).projections(id)?.agentPreset != preset) presetFail(PresetIssue.Unconfirmed)
    }
    verify()
}

/** Only a still-available choice on the same blank session may precede the kept prompt. */
suspend fun restoreNewChatPreset(carrier: DshCarrier, sessionId: String, preset: String, current: () -> Boolean) {
    val host = PresetHost(carrier, current)
    host.verify()
    check(preset !in hidden && host.allows("session/projections"))
    val catalog = PresetSettingsApi(host, null).read(retryStartup = false)
    check(catalog.entries.any { it.id == preset && it.broken == null })
    val state = checkNotNull(SessionDirectory.from(carrier).projections(sessionId))
    host.verify()
    if (state.agentPreset != preset) {
        check(state.blank != false)
        host.selectSessionPreset(sessionId, preset)
    }
}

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
    onCommand: (String) -> Unit = {},
    reconfirm: suspend () -> Boolean = { true },
) {
    val host = PresetHost(carrier, current)
    val api = PermissionSettingsApi(host, sessionId, null, onCommand)
    val snapshot = api.read(retryStartup = false)
    val wanted = checkNotNull(choice.permission)
    check(wanted in snapshot.options)
    if (snapshot.selected != wanted.id) {
        if (wanted.requiresHold) check(reconfirm())
        val after = api.apply(snapshot, PermissionAction.Session(wanted))
        check(after.selected == wanted.id)
    }
    host.verify()
}
