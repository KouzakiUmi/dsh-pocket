package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.*

/** The shell passes this capability only for the signed-in, managed engine on this phone. */
interface PermissionLocalHost {
    fun read(): PermissionDevice
    fun canOpenAllFilesSettings(): Boolean
    fun setStorage(enabled: Boolean, current: () -> Boolean)
    fun clearLegacyOverride(current: () -> Boolean)
    fun repair(version: String, current: () -> Boolean)
}

data class PermissionDevice(
    val phoneStorage: Boolean,
    val granted: Boolean,
    val legacyOverride: Boolean,
    val repairVersion: String? = null,
)

internal data class PermissionChoice(val id: String, val name: String?, val hint: String?) {
    val requiresHold get() = id !in setOf("read-only", "workspace-write")
}

internal data class PermissionSnapshot(
    val owner: PermissionSettingsApi,
    val options: List<PermissionChoice>,
    val defaults: List<PermissionChoice>,
    val selected: String?,
    val defaultId: String?,
    val revision: Long?,
    val sessionWritable: Boolean,
    val reset: Boolean,
    val device: PermissionDevice?,
    val partial: Boolean = false,
)

internal sealed interface PermissionAction {
    class Session(val choice: PermissionChoice) : PermissionAction
    class Default(val choice: PermissionChoice) : PermissionAction
    class PhoneFiles(val enabled: Boolean) : PermissionAction
    data object Repair : PermissionAction
    data object Reset : PermissionAction
    data object ClearLegacy : PermissionAction
}

private val permissionToken = Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}")

private fun choices(json: JsonElement?): List<PermissionChoice> {
    val rows = json as? JsonArray ?: presetFail(PresetIssue.Malformed)
    requirePreset(rows.size <= 256)
    val ids = mutableSetOf<String>()
    return rows.map { entry ->
        val map = entry.presetObject()
        val id = map["value"].presetString() ?: presetFail(PresetIssue.Malformed)
        requirePreset(permissionToken.matches(id) && ids.add(id))
        PermissionChoice(id, map["name"].presetString()?.take(256), map["description"].presetString()?.take(1024))
    }
}

internal class PermissionSettingsApi(
    val host: PresetHost,
    private val session: String?,
    private val local: PermissionLocalHost?,
    private val onCommand: (String) -> Unit = {},
) {
    private suspend fun projections(retryStartup: Boolean): String? {
        if (session.isNullOrBlank() || !host.allows("session/projections")) return null
        host.verify()
        val call: suspend () -> SessionProjections? = { SessionDirectory.from(host.carrier).projections(session) }
        val value = (if (retryStartup) readWhenReady(host::live, read = call) else call())?.permissionPreset
        host.verify()
        return value
    }

    suspend fun read(retryStartup: Boolean = true): PermissionSnapshot {
        host.verify()
        val device = local?.let { host.optional { it.read() } }
        val section = host.optional { host.namespace("permission", "defaultPreset", retryStartup = retryStartup) }
        val revision = section?.revision?.takeIf { host.allows("settings/mutate") }
        val catalog = try {
            (if (retryStartup) host.read("permissionPresets/catalog") else host.request("permissionPresets/catalog")).presetObject()
        } catch (error: Exception) {
            val invalid = section?.selected == "auto" && error is DshRemoteException &&
                error.message.contains("permission: unknown default preset")
            if (error.presetIssue() == PresetIssue.Changed || !invalid && device == null) throw error
            host.verify()
            return PermissionSnapshot(this, emptyList(), emptyList(), null, section?.selected, revision, false, invalid, device,
                partial = !invalid && device?.repairVersion == null)
        }
        val all = choices(catalog["options"])
        val offered = if ("defaultOptions" in catalog) choices(catalog["defaultOptions"]) else all
        // Auto is a session-only command, even when an old Host mistakenly lists it as a default.
        val defaults = offered.filter { it.id != "auto" }
        val selected = host.optional { projections(retryStartup) }
        host.verify()
        return PermissionSnapshot(
            this, all, defaults, selected, section?.selected ?: catalog["defaultPreset"].presetString(),
            revision, !session.isNullOrBlank() && selected != null && host.allows("commands/execute", "session/projections"),
            section?.selected == "auto", device,
            partial = (session != null && selected == null) || section == null || (local != null && device == null),
        )
    }

    /** Validate against fresh state after any dialog. An uncertain response leads to a
     * read-only refresh, never a second execution of the requested mutation. */
    suspend fun apply(expected: PermissionSnapshot, action: PermissionAction): PermissionSnapshot {
        host.verify()
        if (expected.owner !== this) presetFail(PresetIssue.Changed)
        val job = currentCoroutineContext()[Job]
        val valid = { job?.isActive != false && host.live() }
        val before = read(retryStartup = false)
        if (local != null && before.device == null) presetFail(PresetIssue.Changed)
        when (action) {
            is PermissionAction.Session -> {
                if (!before.sessionWritable || session.isNullOrBlank()) presetFail(PresetIssue.Unavailable)
                if (expected.selected != before.selected || action.choice !in before.options ||
                    action.choice !in expected.options) presetFail(PresetIssue.Conflict)
                if (action.choice.id == before.selected) return before
                host.carrier.selectPermissionPreset(session, action.choice.id, valid, onCommand)
            }
            is PermissionAction.Default, PermissionAction.Reset -> {
                val target = (action as? PermissionAction.Default)?.choice
                val revision = before.revision ?: presetFail(PresetIssue.Unavailable)
                if (expected.revision != revision || expected.defaultId != before.defaultId) presetFail(PresetIssue.Conflict)
                if (target == null) {
                    if (!expected.reset || !before.reset) presetFail(PresetIssue.Conflict)
                } else if (target.id == "auto" || target !in before.defaults || target !in expected.defaults) {
                    presetFail(PresetIssue.Unavailable)
                }
                host.request("settings/mutate", buildJsonObject {
                    put("ns", "permission")
                    put("expectedRevision", revision)
                    putJsonArray("ops") {
                        add(buildJsonObject {
                            put("op", if (target == null) "unset" else "set")
                            putJsonArray("path") { add("defaultPreset") }
                            if (target != null) put("value", target.id)
                        })
                    }
                })
            }
            is PermissionAction.PhoneFiles -> {
                val device = before.device ?: presetFail(PresetIssue.Unavailable)
                if (expected.device?.phoneStorage != device.phoneStorage) presetFail(PresetIssue.Conflict)
                if (action.enabled && !device.granted) presetFail(PresetIssue.Denied)
                local?.setStorage(action.enabled, valid) ?: presetFail(PresetIssue.Unavailable)
            }
            PermissionAction.ClearLegacy -> {
                if (before.device?.legacyOverride != true || expected.device?.legacyOverride != true) {
                    presetFail(PresetIssue.Conflict)
                }
                local?.clearLegacyOverride(valid) ?: presetFail(PresetIssue.Unavailable)
            }
            PermissionAction.Repair -> {
                val version = expected.device?.repairVersion ?: presetFail(PresetIssue.Unavailable)
                if (version != before.device?.repairVersion) presetFail(PresetIssue.Conflict)
                local?.repair(version, valid) ?: presetFail(PresetIssue.Unavailable)
                host.verify()
                // The profile is durable. The running process still has its previous catalog.
                val repaired = checkNotNull(local).read()
                if (repaired.repairVersion != null) presetFail(PresetIssue.Unconfirmed)
                return before.copy(device = repaired, reset = false, revision = null)
            }
        }
        host.verify()
        return try {
            var after = read(retryStartup = false)
            val confirmed = when (action) {
                is PermissionAction.Session -> after.selected == action.choice.id
                is PermissionAction.Default -> after.revision != null && after.defaultId == action.choice.id
                PermissionAction.Reset -> after.revision != null && !after.reset && after.defaultId != null &&
                    after.defaultId != "auto"
                is PermissionAction.PhoneFiles -> after.device?.phoneStorage == action.enabled &&
                    (!action.enabled || after.device?.granted == true)
                PermissionAction.ClearLegacy -> after.device?.legacyOverride == false
                PermissionAction.Repair -> false
            }
            if (!confirmed) presetFail(PresetIssue.Unconfirmed)
            // A former opt-in must not restore full access after a lower default was confirmed.
            if ((action is PermissionAction.Default || action == PermissionAction.Reset) &&
                expected.device?.legacyOverride == true && after.device?.legacyOverride == true) {
                local?.clearLegacyOverride(valid) ?: presetFail(PresetIssue.Unavailable)
                val refreshed = checkNotNull(local).read()
                if (refreshed.legacyOverride) presetFail(PresetIssue.Unconfirmed)
                after = after.copy(device = refreshed)
            }
            host.verify()
            after
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e.presetIssue() == PresetIssue.Changed) throw e
            presetFail(PresetIssue.Unconfirmed)
        }
    }
}
