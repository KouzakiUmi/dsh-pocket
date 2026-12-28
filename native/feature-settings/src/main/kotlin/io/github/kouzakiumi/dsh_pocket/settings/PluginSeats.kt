package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.chat.HostUiConfig
import kotlinx.serialization.json.JsonObject

/** The host may change the presentation of an existing occupant, never register or enable one. */
internal data class PluginSeats(val overrides: Map<String, Map<String, String>> = emptyMap()) {
    operator fun get(slot: String, pkg: String) = overrides[slot]?.get(pkg)

    fun native(slot: String, pkg: String) = when (this[slot, pkg]) {
        null, "native" -> true
        else -> false
    }

    fun embed(slot: String, pkg: String) = when (this[slot, pkg]) {
        "web", "hidden" -> false
        // Cordis has a partial native adapter. Pinning it means no interactive island.
        "native" -> slot != CORDIS
        else -> true
    }

    // dsh-go.chat masks official entries but cannot selectively mask third-party entries.
    // Check both at planning time and when opening against the latest bridge inventory.
    fun wholeChat(slots: JsonObject, packages: Set<String>) = chatSlots.all { slot ->
        slots.rows(slot).all { row ->
            row.flag("official") || !row.flag("masked") &&
                row.field("package")?.let { it in packages && embed(slot, it) } == true
        }
    }
}

internal fun JsonObject.seatOccupants(slot: String, enabled: Set<String>) = rows(slot).filter {
    !it.flag("official") && !it.flag("masked") && it.field("package")?.let(enabled::contains) == true &&
        (slot != MODEL_OPTIONS || !it.flag("inferred") && it["active"].presetFlag() != false)
}.distinctBy { it.field("package") to it.field("cell").orEmpty() }
    .sortedBy { it["order"].presetNumber() ?: 0L }

internal fun HostUiConfig.pluginSeats(owner: String?): PluginSeats =
    if (!fatal && !owner.isNullOrBlank() && host == owner) PluginSeats(seats) else PluginSeats()

/** See seat_planner.dart, session_plugins_tab.dart and chat_plugins_sheet.dart. This projection runs
 * after the device's per-surface switches. The independent native side panes, settings-only panels
 * and plugin capabilities are not seats and retain their own enablement and scope. */
internal fun ConversationPlugins.arrangeSeats(seats: PluginSeats, webAvailable: Boolean): ConversationPlugins {
    val native = panels.map { panel ->
        panel.copy(
            sessionTab = panel.sessionTab && seats.native(TAB, panel.pkg),
            features = panel.features && seats.native(MAIN, panel.pkg),
        )
    }
    val tabs = native.filter { it.sessionTab }.map { it.pkg }.toSet()
    val features = native.filter { it.features }.map { it.pkg }.toSet()
    fun plan(page: ConversationWebPage): ConversationWebPage? {
        if (!webAvailable || page.slot == TAB && page.pkg in tabs || page.global && page.pkg in features) return null
        val mode = seats[page.slot, page.pkg]
        if (mode == "hidden") return null
        return page.copy(webOnly = mode == "web" || page.cell.isBlank())
    }
    val session = pages.filterNot { it.global }.mapNotNull(::plan)
    val visible = if (tabs.isNotEmpty() || session.any { it.slot == TAB }) session
        else session + globalPages.ifEmpty { pages.filter { it.global } }.mapNotNull(::plan)
    val bundles = sources.associateBy { it.name }
    val chat = if (!webAvailable || webSlots == null) emptyList() else chatSlots.flatMap { slot ->
        webSlots.seatOccupants(slot, bundles.keys).mapNotNull { row ->
            val pkg = row.field("package") ?: return@mapNotNull null
            bundles[pkg]?.takeUnless { seats[slot, pkg] == "hidden" }
        }
    }.distinctBy { it.name }
    return copy(panels = native, sources = chat, pages = visible, globalPages = emptyList(),
        embedChat = chat.isNotEmpty() && webSlots != null && seats.wholeChat(webSlots, bundles.keys))
}
