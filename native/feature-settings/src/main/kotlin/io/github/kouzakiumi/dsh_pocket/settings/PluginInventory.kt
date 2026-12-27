package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal enum class ComponentState { Running, Off, Failed, Loading, Waiting, Idle, Conditional }

internal fun ComponentState.label(s: L10n) = when (this) {
    ComponentState.Running -> s.stateInventoryEnabled
    ComponentState.Off -> s.stateInventoryDisabled
    ComponentState.Failed -> s.stateAgentError
    ComponentState.Loading -> s.stateLoading
    ComponentState.Waiting -> s.stateInventoryWaiting
    ComponentState.Idle -> s.stateNotRunning
    ComponentState.Conditional -> s.stateInventoryConditional
}

internal data class InventoryComponent(
    val entryId: String, val module: String, val title: String, val description: String?, val system: Boolean,
    val state: ComponentState, val source: String?, val version: String?, val condition: String?,
    val metadataError: String?, val enabledIn: List<String>,
) {
    val rowId get() = entryId.removePrefix("include:")

    fun matches(query: String): Boolean {
        if (query.isBlank()) return true
        val hay = listOfNotNull(title, description, module, entryId, source).joinToString("\n").lowercase()
        return query.trim().lowercase().split(Regex("\\s+")).all { it in hay }
    }
}

internal data class InventoryPreset(val id: String, val label: String, val isDefault: Boolean, val broken: String?, val rows: List<InventoryComponent>)
internal data class PluginInventory(
    val global: List<InventoryComponent>, val presets: List<InventoryPreset>,
    val configuration: List<PluginConfigEntrySummary>,
)

internal fun PluginInventory.groups(s: L10n, query: String): Pair<List<Pair<String, List<InventoryComponent>>>, List<InventoryComponent>> {
    val (failed, rest) = global.filter { it.matches(query) }.partition { it.state == ComponentState.Failed }
    val (system, named) = rest.partition { it.system }
    val byBundle = named.groupBy { it.source to it.version }.toMutableMap()
    val other = byBundle.remove(null to null)
    val groups = buildList {
        if (failed.isNotEmpty()) add(s.pluginsError to failed)
        for ((key, rows) in byBundle) {
            add(listOfNotNull(key.first ?: s.commonOther, key.second).joinToString(" · ") to rows)
        }
        if (other != null) add(s.commonOther to other)
    }
    return groups to system
}

private val chinese = Regex("[\\u3400-\\u9fff]")
private fun LocalizedPluginText?.inventoryName(): String? {
    val texts = this?.values ?: return null
    return texts.entries.firstOrNull { (tag, value) ->
        (tag == "zh" || tag.startsWith("zh-")) && value.isNotBlank()
    }?.value?.trim() ?: texts[""]?.trim()?.takeIf(chinese::containsMatchIn)
}

private val prefixes = listOf("cordis:", "cordis-plugin-", "dsh-host-", "dsh-client-", "dsh-")
private fun shortModule(raw: String): String {
    val name = if (raw.startsWith('@')) raw.substringAfterLast('/') else raw
    return prefixes.firstOrNull { name.startsWith(it) && name.length > it.length }?.let(name::removePrefix) ?: name
}

private fun PluginBundle.sourceLabel(s: L10n) = when (name) {
    "@deepseek-ai/dsh-base" -> s.stateBundleBuiltIn
    "@deepseek-ai/dsh-web-app" -> s.commonWeb
    "@deepseek-ai/dsh-sdk-minimal", "@deepseek-ai/dsh-sdk-app" -> "SDK"
    "@deepseek-ai/dsh-headless" -> s.stateBundleHeadless
    "@deepseek-ai/dsh-acp-app" -> "ACP"
    else -> meta?.title?.resolve("zh")?.takeUnless { it == name || it.isBlank() } ?: shortModule(name)
}

private val configEntryId = Regex("[0-9a-f]{6,}")

/** Join the Loader roster, the preset compositions and bundle owners in their original order. */
internal fun inventoryOf(
    snapshot: JsonObject, bundles: List<PluginBundle>, configuration: List<PluginConfigEntrySummary>, s: L10n,
): PluginInventory {
    val presets = snapshot.rows("agentPresets").filter { !it.field("id").isNullOrBlank() }
    val provided = mutableMapOf<String, MutableList<String>>()
    for (preset in presets) {
        for (row in preset.rows("rows")) {
            if (row["enabled"] == JsonPrimitive(true) || row.field("enabled") == "conditional") {
                provided.getOrPut(row.field("moduleName").orEmpty()) { mutableListOf() }
                    .add(preset.field("name") ?: preset.field("id").orEmpty())
            }
        }
    }
    val owners = bundles.sortedByDescending { it.enabled }
    fun component(row: JsonObject, preset: Boolean): InventoryComponent {
        val entry = PluginEntry.fromJson(row)
        val module = entry.moduleName
        val entryId = row.field("entryId")
        val ownerId = if (preset) entryId?.let { "include:$it" } else entryId
        val owner = owners.firstOrNull { bundle ->
            bundle.rows.any { ownerId != null && it.entryId == ownerId || it.moduleName == module }
        }
        val title = entry.meta?.title.inventoryName()
        val status = when {
            entry.fiberPhase == "failed" -> ComponentState.Failed
            preset && row.field("enabled") == "conditional" -> ComponentState.Conditional
            !entry.enabled -> ComponentState.Off
            entry.fiberPhase == "active" -> ComponentState.Running
            entry.fiberPhase == "loading" || entry.fiberPhase == "unloading" -> ComponentState.Loading
            entry.fiberPhase == "pending" -> ComponentState.Waiting
            else -> ComponentState.Idle
        }
        return InventoryComponent(
            entryId ?: module, module, title ?: shortModule(module), entry.meta?.description.inventoryName(),
            title == null, status, owner?.sourceLabel(s) ?: s.stateConfigFile.takeIf { configEntryId.matches(ownerId.orEmpty()) },
            owner?.version, row.field("condition"), entry.meta?.error,
            if (!preset && !entry.enabled) provided[module].orEmpty() else emptyList(),
        )
    }
    return PluginInventory(
        snapshot.rows("entries").filter { !it.field("entryId").isNullOrBlank() }.map { component(it, false) },
        presets.map { preset ->
            val id = preset.field("id").orEmpty()
            val name = preset.field("name")?.trim()?.takeIf(String::isNotEmpty) ?: when (id) {
                "standard" -> s.pluginsStandard
                "minimal" -> s.pluginsMinimal
                else -> id
            }
            InventoryPreset(id, if (preset["isDefault"] == JsonPrimitive(true)) s.pluginsDefaultPresetName(name) else name,
                preset["isDefault"] == JsonPrimitive(true), preset.field("broken"), preset.rows("rows").map { component(it, true) })
        }, configuration,
    )
}

internal suspend fun readInventory(carrier: DshCarrier, s: L10n, current: () -> Boolean): PluginInventory {
    val gateway = CarrierPluginSettingsGateway(carrier, current)
    suspend fun listEntries(): JsonObject = buildJsonObject {
        put("entries", gateway.call(CarrierPluginSettingsGateway.EP_LIST_PLUGINS, JsonObject(emptyMap())) as JsonArray)
    }
    val raw = if (!carrier.allowsEndpoint("pluginInventory/list")) listEntries() else try {
        gateway.call("pluginInventory/list", JsonObject(emptyMap())) as JsonObject
    } catch (old: DshRemoteException) {
        if (!gateway.capabilities().canListPlugins) throw old
        listEntries()
    }
    require(raw["entries"] is JsonArray)
    val bundles = try {
        if (gateway.capabilities().canListBundles) gateway.listBundles() else emptyList()
    } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { emptyList() }
    val configuration = try {
        gateway.listPluginConfig().orEmpty()
    } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { emptyList() }
    check(current())
    return inventoryOf(raw, bundles, configuration, s)
}
