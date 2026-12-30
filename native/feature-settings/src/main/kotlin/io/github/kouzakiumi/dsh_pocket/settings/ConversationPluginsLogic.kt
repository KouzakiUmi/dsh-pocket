package io.github.kouzakiumi.dsh_pocket.settings

import kotlinx.serialization.json.*

internal const val TAB = "sidebar.right.pane.tab"
internal const val VIEW = "conversation.view"
internal const val MODEL_OPTIONS = "conversation.input.model.options"
internal const val MAIN = "main"
internal val chatSlots = listOf(
    "conversation.session.header.actions", "conversation.session.header.utilities",
    "conversation.input.dock", "conversation.input.left", "conversation.input.right",
    "conversation.input.overlay", "conversation.composer.dock",
)
private val panelId = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,39}")

internal data class ConversationPanelEntry(
    val pkg: String,
    val id: String,
    val title: String,
    val source: String,
    val sessionScoped: Boolean,
    val sessionTab: Boolean,
    val features: Boolean,
    val sheet: Boolean = false,
    val live: Boolean = false,
    val micro: String? = null,
    val offered: Set<String> = emptySet(),
    val icon: String? = null,
    val chatPanel: Boolean = false,
) {
    val key = "native|$pkg|$id"

    fun bridgePath(): String {
        require(validPluginName(pkg) && panelId.matches(id))
        return "dsh-go/v1/views/$pkg/$id"
    }
}

internal data class ConversationWebPage(
    val slot: String, val pkg: String, val cell: String, val title: String, val names: List<String> = emptyList(),
    val webOnly: Boolean = false,
    val icon: String? = null,
) {
    val key = "$slot|$pkg|$cell"
    val global get() = slot == MAIN
}

internal data class ConversationPlugins(
    val panels: List<ConversationPanelEntry> = emptyList(),
    val sources: List<PluginBundle> = emptyList(),
    val pages: List<ConversationWebPage> = emptyList(),
    val actions: List<PluginActionSpec> = emptyList(),
    val pluginPanels: List<ConversationPanelEntry> = emptyList(),
    val webSlots: JsonObject? = null,
    val filePlugins: Set<String> = emptySet(),
    val media: Map<String, PluginCapabilities> = emptyMap(),
    val offered: Set<String> = emptySet(),
    val revision: Long = pluginSurfaceRevision.longValue,
    val turnNotes: Map<String, String> = emptyMap(),
    val globalPages: List<ConversationWebPage> = emptyList(),
    val embedChat: Boolean = true,
    val overlays: List<PluginIsland> = emptyList(),
    val issues: Map<String, List<String>> = emptyMap(),
    val probeBoot: String? = null,
    val modelOptions: List<ConversationWebPage> = emptyList(),
    // Registration can trail the first catalogue read. These rows never grant a view or an action.
    val pendingPanels: List<ConversationPanelEntry> = emptyList(),
    val awaitingCatalog: Boolean = false,
) {
    val web get() = sources.isNotEmpty() || pages.isNotEmpty()
    val choices get() = panels.size + if (web) 1 else 0
    fun selected(picked: String?): ConversationPanelEntry? =
        if (picked == "plugins" && web) null else panels.firstOrNull { it.key == picked } ?: panels.firstOrNull()

    fun detail(): ConversationPlugins {
        val tabs = panels.any { it.sessionTab } || pages.any { it.slot == TAB }
        val detail = if (tabs) panels.filter { it.sessionTab }
            else panels.filter { it.features }.map { it.copy(sessionScoped = false) }
        return ConversationPlugins(detail, pages = pages.filter { !tabs || !it.global }, filePlugins = filePlugins,
            media = media, offered = offered, revision = revision)
    }

    /** External sidebars have no web or global fallback. A chat.panel is an independent placement,
     * even if a host has reassigned the same plugin's session.tab seat. */
    fun agentPanels(seats: PluginSeats): ConversationPlugins {
        fun visible(entry: ConversationPanelEntry) = entry.sessionScoped &&
            (entry.chatPanel || entry.sessionTab && seats.native(TAB, entry.pkg))
        val allowed = panels.filter(::visible)
        val packages = allowed.mapTo(mutableSetOf()) { it.pkg }
        return ConversationPlugins(panels = allowed, filePlugins = filePlugins.intersect(packages),
            media = media.filterKeys { it in packages }, offered = offered, revision = revision,
            pendingPanels = pendingPanels.filter(::visible), awaitingCatalog = awaitingCatalog)
    }
}

internal fun hiddenConversationPanels(raw: String?, host: String?, surface: String = "panels"): Set<String> {
    if (host == null || raw.isNullOrBlank()) return emptySet()
    val entries = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptySet()
    return entries.mapNotNull { (key, value) ->
        if (key.startsWith("$host|") && value is JsonArray && JsonPrimitive(surface) in value) {
            key.removePrefix("$host|")
        } else null
    }.toSet()
}

internal fun panelQuery(
    locale: String, scope: JsonObject = pluginScope(null), version: String? = null, features: Set<String> = emptySet(),
): Map<String, String> = buildMap {
    put("v", "1")
    version?.substringBefore('+')?.substringBefore('-')?.takeIf { Regex("[0-9]+\\.[0-9]+\\.[0-9]+").matches(it) }
        ?.let { put("app", it) }
    put("locale", locale)
    // Without "plugin" the bridge moves settings-only panels to session.tab for legacy clients.
    put("surfaces", "panels,plugin")
    put("components", pluginComponents)
    if (features.isNotEmpty()) put("features", features.sorted().joinToString(","))
    scope.checkPluginScope()
    scope.forEach { (key, value) -> put(key, value.jsonPrimitive.content) }
}

internal fun PluginBundle.canOpenInPane() = enabled && (installed || optional) && error == null &&
    !official && !dshUploadModule(name) && name != "dsh-go-bridge" && !name.startsWith("@deepseek-ai/") && validPluginName(name)

internal fun String.caption(max: Int): String {
    val text = replace(Regex("[\\p{Cc}]+"), " ").trim()
    return if (text.codePointCount(0, text.length) <= max) text else text.substring(0, text.offsetByCodePoints(0, max))
}

/** Match the conversation panel's order. Never turn arbitrary installed bundles or a
 * plugin's settings-only declaration into a conversation panel. */
internal fun conversationPluginsFrom(
    bundles: List<PluginBundle>,
    inventory: JsonObject?,
    native: JsonObject?,
    locale: String,
    supportsFiles: Boolean = PluginWebHost.views?.pluginFileBudget != null,
    mediaFeatures: Set<String> = emptySet(),
    backend: String? = null,
): ConversationPlugins {
    if (!validPluginSession(null, backend)) return ConversationPlugins()
    val enabled = bundles.filter { it.canOpenInPane() }.associateBy { it.name }
    val panels = linkedMapOf<String, ConversationPanelEntry>()
    val pluginPanels = linkedMapOf<String, ConversationPanelEntry>()
    val pendingPanels = mutableListOf<ConversationPanelEntry>()
    val agent = !backend.isNullOrEmpty() && backend != "dsh"
    val actions = mutableListOf<PluginActionSpec>()
    val files = mutableSetOf<String>()
    val media = mutableMapOf<String, PluginCapabilities>()
    val notes = linkedMapOf<String, String>()
    val issues = mutableMapOf<String, List<String>>()
    val available = if (supportsFiles) mediaFeatures + "files" else mediaFeatures - "files"
    if (native != null) {
        check(native["v"].presetNumber() == 1L && native["plugins"] is JsonArray)
        for (plugin in native.rows("plugins").distinctBy { it.field("pkg") }) {
            val pkg = plugin.field("pkg") ?: continue
            val bundle = enabled[pkg] ?: continue
            plugin.pluginIssues().takeIf { it.isNotEmpty() }?.let { issues[pkg] = it }
            if ((plugin.field("state") ?: "ok") != "ok" || plugin["native"].presetFlag() == false) continue
            if (!plugin.hasPluginTarget(backend)) continue
            val source = (plugin.field("title") ?: bundle.title(locale)).caption(24)
            val icon = plugin.field("icon")?.takeIf { pluginGlyph(it) != null } ?: bundle.meta?.icon
            val caps = plugin.pluginCapabilities(source, available)
            if (!plugin.supportsPluginRequirements(caps.features)) continue
            if ("files" in caps.features) files.add(pkg)
            if (caps.features.any { it != "files" }) media[pkg] = caps
            plugin.nested("contributes").rows(TURN_NOTE).firstNotNullOfOrNull { note ->
                note.field("id")?.takeIf { note.flag("ready") && note.supportsPluginBackend(backend) && panelId.matches(it) }
            }?.let { id -> notes[pkg] = id }
            actions.addAll(pluginActions(pkg, source, plugin, caps.features, bundle.meta?.icon, backend))
            var readyCount = 0
            var pendingCount = 0
            for (panel in plugin.nested("contributes").rows("panels")) {
                if (!panel.supportsPluginBackend(backend) || !panel.supportsPluginRequirements(caps.features)) continue
                val ready = "ready" !in panel || panel.flag("ready")
                if (ready) {
                    if (++readyCount > 4) break
                } else if (++pendingCount > 4) continue
                val id = panel.field("id")?.takeIf { panelId.matches(it) } ?: continue
                val placements = when (val raw = panel["placement"]) {
                    null -> listOf("session.tab")
                    is JsonArray -> raw.mapNotNull { it.presetString() }
                    else -> listOfNotNull(raw.presetString())
                }
                val scoped = "session.tab" in placements || "chat.panel" in placements
                if (!scoped && "features" !in placements && "plugin" !in placements) continue
                val entry = ConversationPanelEntry(pkg, id, (panel.field("title") ?: id).caption(16), source, scoped,
                    "session.tab" in placements, "features" in placements, panel.field("presentation") == "sheet",
                    panel.flag("live"), panel.field("micro")?.takeIf { it in caps.channels }, available,
                    icon = panel.field("icon")?.takeIf { pluginGlyph(it) != null } ?: icon,
                    chatPanel = "chat.panel" in placements)
                if (!ready) {
                    if (scoped || !agent && entry.features) pendingPanels.add(entry)
                    continue
                }
                if (scoped || entry.features) panels.putIfAbsent(entry.key, entry)
                if ("plugin" in placements) pluginPanels.putIfAbsent(entry.key, entry.copy(sessionScoped = false))
            }
        }
    }
    val declared = ConversationPlugins(panels.values.toList(), actions = actions,
        pluginPanels = pluginPanels.values.toList(), filePlugins = files, media = media, offered = available,
        turnNotes = notes, issues = issues, probeBoot = inventory?.seatProbeBoot(), pendingPanels = pendingPanels,
        awaitingCatalog = agent && enabled.isNotEmpty() && native?.rows("plugins").isNullOrEmpty()).bindStripPanels()
    // The legacy web inventory has no per-item backend opt-in.
    if (agent || inventory == null || inventory.nested("occupancy").flag("stale") ||
        inventory.field("currentRev")?.let { it != inventory.field("bootRev") } == true
    ) return declared
    check(inventory["v"].presetNumber() == 1L)
    val slots = inventory.nested("slots")
    fun occupants(slot: String) = slots.seatOccupants(slot, enabled.keys)
    fun label(row: JsonObject) = LocalizedPluginText.fromJson(row["label"])?.resolve(locale)
    val sources = chatSlots.flatMap(::occupants).mapNotNull { it.field("package")?.let(enabled::get) }.distinctBy { it.name }
    val titles = occupants("$TAB.title").associateBy { it.field("package") to it.field("cell") }
    val mainTitles = occupants("sidebar.panellist").associateBy { it.field("package") to it.field("cell") }
    fun pages(slot: String) = occupants(slot).mapNotNull { row ->
        val bundle = row.field("package")?.let(enabled::get) ?: return@mapNotNull null
        val cell = row.field("cell").orEmpty()
        val heading = when (slot) { TAB -> titles[bundle.name to cell]; MAIN -> mainTitles[bundle.name to cell]; else -> null }
        val title = (label(row) ?: heading?.let(::label) ?: bundle.title(locale)).caption(80)
        val names = listOfNotNull(row, heading).flatMap { entry ->
            val label = entry["label"]
            if (label is JsonObject) label.values.mapNotNull { it.presetString() } else listOfNotNull(label.presetString())
        }
        val icon = listOfNotNull(row.field("icon"), heading?.field("icon")).firstOrNull { pluginGlyph(it) != null }
        ConversationWebPage(slot, bundle.name, cell, title, (names + title).distinct(), icon = icon ?: bundle.meta?.icon)
    }.distinctBy { it.key }
    // When there are no conversation tabs, views precede global panels. A global
    // panel never receives the containing chat's id.
    val tabs = pages(TAB)
    val views = pages(VIEW)
    val global = pages(MAIN)
    val visible = if (tabs.isEmpty()) views + global else tabs + views
    val overlays = occupants(OVERLAY).mapNotNull { row ->
        val pkg = row.field("package") ?: return@mapNotNull null
        val cell = row.field("cell")?.takeIf { !row.flag("inferred") && it.isNotBlank() } ?: return@mapNotNull null
        PluginIsland(OVERLAY, pkg, cell, null)
    }
    return declared.copy(sources = sources, pages = visible, globalPages = global, webSlots = slots, overlays = overlays,
        modelOptions = pages(MODEL_OPTIONS).filter { it.cell.isNotBlank() && validPluginName(it.pkg) })
}

internal data class PanelLine(val label: String, val value: String? = null, val unsupported: Boolean = false)

/** Render the declarative v1 display components only. Do not execute an effect, follow a
 * URL, or expose a JSON object as text. The bridge caps a view at depth 8 and 120 nodes. */
internal fun ConversationPanelEntry.lines(response: JsonObject): List<PanelLine> {
    val (view, data) = document(response)
    fun value(raw: JsonElement?): String? {
        var field = raw
        if (raw is JsonObject) {
            val path = raw.field("$")?.takeIf { it.startsWith("data.") } ?: return null
            field = data
            for (part in path.drop(5).split('.')) {
                field = (field as? JsonObject)?.get(part) ?: return null
            }
        }
        return (field as? JsonPrimitive)?.contentOrNull?.caption(2_048)?.takeIf { it.isNotEmpty() }
    }
    val lines = mutableListOf<PanelLine>()
    var remaining = 120
    fun visit(node: JsonObject, depth: Int) {
        check(depth <= 8 && --remaining >= 0)
        when (node.field("type")) {
            "stack", "row" -> node.rows("children").forEach { visit(it, depth + 1) }
            "divider" -> Unit
            "text", "badge" -> value(node["text"] ?: node["label"])?.let { lines.add(PanelLine(it)) }
            "metric", "progress" -> {
                val label = value(node["label"])
                val detail = value(node["value"])
                if (label != null) lines.add(PanelLine(label, detail)) else if (detail != null) lines.add(PanelLine(detail))
            }
            "keyValue" -> for (item in node.rows("items")) {
                check(--remaining >= 0)
                val label = value(item["label"]) ?: continue
                lines.add(PanelLine(label, value(item["value"])))
            }
            else -> lines.add(PanelLine("", unsupported = true))
        }
    }
    visit(view, 1)
    check(lines.isNotEmpty())
    return lines
}
