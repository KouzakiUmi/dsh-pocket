package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.chat.TeamDefault
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** Session team state and the new-chat setting are independent host records. */
suspend fun teamModeDefault(
    carrier: DshCarrier, shown: TeamDefault? = null, enabled: Boolean? = null, current: () -> Boolean,
): TeamDefault? {
    val ns = "agent-team"
    val name = "defaultEnabled"
    if (!carrier.allowsEndpoint("settings/describe")) return null
    val api = EngineSettingsApi(carrier, "en", scoped = setOf(ns), current = current)
    fun preference(snapshot: EngineSnapshot): TeamDefault? {
        val section = snapshot.sections[ns] ?: return null
        val field = section[name]?.takeIf { it.spec.kind == EngineKind.Switch } ?: return null
        val value = (field.value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
        return TeamDefault(value, section.revision, api.writable(snapshot, section, field))
    }
    val snapshot = api.load()
    val actual = preference(snapshot)
    if (enabled == null) return actual
    check(shown != null && actual == shown && shown.writable && shown.enabled != enabled && current())
    val result = api.save(snapshot, ns, listOf(EngineChange(name, JsonPrimitive(enabled))))
    return checkNotNull(preference(result)).also { check(it.enabled == enabled && current()) }
}
