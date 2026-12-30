package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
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
    val metadataError: String?, val enabledIn: List<String>, val icon: String? = null,
) {
    val rowId get() = entryId.removePrefix("include:")

    fun matches(query: String, status: String? = null): Boolean {
        if (query.isBlank()) return true
        val hay = listOfNotNull(title, description, module, entryId, source, version, status, condition)
            .joinToString("\n").lowercase()
        return query.trim().lowercase().split(Regex("\\s+")).all { it in hay }
    }
}

internal data class InventoryPreset(val id: String, val label: String, val isDefault: Boolean, val broken: String?, val rows: List<InventoryComponent>)
internal data class PluginInventory(
    val global: List<InventoryComponent>, val presets: List<InventoryPreset>,
    val configuration: List<PluginConfigEntrySummary>,
    val sourcesFailed: Boolean = false, val configurationFailed: Boolean = false,
) {
    fun hasSettings(row: InventoryComponent): Boolean = !configurationFailed && configuration.any {
        it.entryId == row.rowId && !dshUploadModule(row.module) && !dshUploadModule(row.rowId) &&
            !dshUploadModule(it.packageName) && (it.configurable || enginePage(it.entryId) in enginePages)
    }
}

internal fun PluginInventory.groups(s: L10n, query: String): Pair<List<Pair<String, List<InventoryComponent>>>, List<InventoryComponent>> {
    val (failed, rest) = global.filter { it.matches(query, it.state.label(s)) }.partition { it.state == ComponentState.Failed }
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
    else -> meta?.title?.resolve(s.locale.tag)?.takeUnless { it == name || it.isBlank() } ?: shortModule(name)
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
    val byEntry = mutableMapOf<String, PluginBundle>()
    val byModule = mutableMapOf<String, PluginBundle>()
    for (bundle in bundles.sortedByDescending { it.enabled }) for (row in bundle.rows) {
        row.entryId?.let { byEntry.putIfAbsent(it, bundle) }
        if (row.moduleName.isNotBlank()) byModule.putIfAbsent(row.moduleName, bundle)
    }
    fun component(row: JsonObject, preset: Boolean): InventoryComponent {
        val entry = PluginEntry.fromJson(row)
        val module = entry.moduleName
        val entryId = row.field("entryId")
        val ownerId = if (preset) entryId?.let { "include:$it" } else entryId
        val owner = ownerId?.let(byEntry::get) ?: byModule[module]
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
            icon = entry.meta?.icon ?: owner?.meta?.icon,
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

private const val INVENTORY = "pluginInventory/list"

private fun DshRemoteException.missingInventory(): Boolean {
    val endpoint = details?.field("endpoint")
    if (endpoint != null && endpoint != INVENTORY) return false
    return when (code) {
        "gateway/not-found", "gateway/method-not-found", "remote/method-not-found", "remote/unknown-method" -> true
        "gateway/invocation-unavailable" -> endpoint == INVENTORY
        else -> false
    }
}

internal suspend fun readInventory(
    carrier: DshCarrier, s: L10n, onRoster: ((PluginInventory) -> Unit)? = null, current: () -> Boolean,
): PluginInventory = coroutineScope {
    val gateway = CarrierPluginSettingsGateway(carrier, current)
    val capabilities = gateway.capabilities()
    suspend fun listEntries(): JsonObject = readWhenReady(current) {
        val entries = gateway.call(CarrierPluginSettingsGateway.EP_LIST_PLUGINS, JsonObject(emptyMap()))
            as? JsonArray ?: throw DshProtocolException("Invalid plugin list")
        buildJsonObject { put("entries", entries) }
    }
    val raw = if (!carrier.allowsEndpoint(INVENTORY)) listEntries() else try {
        readWhenReady(current) {
            gateway.call(INVENTORY, JsonObject(emptyMap())) as? JsonObject
                ?: throw DshProtocolException("Invalid plugin inventory")
        }
    } catch (old: DshRemoteException) {
        if (!capabilities.canListPlugins || !old.missingInventory()) throw old
        listEntries()
    } catch (old: DshHttpException) {
        if (!capabilities.canListPlugins || old.statusCode != 404) throw old
        listEntries()
    }
    if (raw["entries"] !is JsonArray) throw DshProtocolException("Missing plugin inventory entries")

    // A missing optional API is normal. A failed supported lookup needs its own retry indication
    // and must never hide the roster or make a stale configuration action available.
    suspend fun <T> supplement(supported: Boolean, read: suspend () -> List<T>): List<T>? {
        if (!supported) return emptyList()
        return try {
            readWhenReady(current, read)
        } catch (cancel: CancellationException) { throw cancel }
        catch (failure: Exception) {
            if (failure.revokesPluginAccess()) throw failure
            null
        }
    }
    val sources = async { supplement(capabilities.canListBundles) { gateway.listBundles() } }
    val settings = async { supplement(capabilities.canConfigure) { gateway.listPluginConfig().orEmpty() } }
    if (onRoster != null && (capabilities.canListBundles || capabilities.canConfigure)) {
        val basic = withContext(Dispatchers.Default) { inventoryOf(raw, emptyList(), emptyList(), s) }
        if (!current()) throw DshClosedException()
        if (!sources.isCompleted || !settings.isCompleted) onRoster(basic)
    }
    val bundles = sources.await()
    val configuration = settings.await()
    val result = withContext(Dispatchers.Default) {
        inventoryOf(raw, bundles.orEmpty(), configuration.orEmpty(), s).copy(
            sourcesFailed = bundles == null, configurationFailed = configuration == null,
        )
    }
    if (!current()) throw DshClosedException()
    result
}
