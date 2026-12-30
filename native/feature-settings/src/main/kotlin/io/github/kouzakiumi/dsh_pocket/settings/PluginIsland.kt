package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import java.net.URLEncoder
import kotlinx.serialization.json.*

private const val RIGHT_TAB = "sidebar.right.pane.tab"
internal const val CORDIS = "tool.view.cordis"
private const val MAIN_PANEL = "main"
private const val CHAT = "dsh-go.chat"
internal const val OVERLAY = "shell.overlay"
internal const val SIDEBAR_FOOTER = "sidebar.footer.action"
internal const val SETTINGS_TAB = "settings.plugins.tab"
internal const val DETAIL_SECTION = "plugins.detail.section"
internal const val SETTINGS_SECTION = "settings.section"
internal const val GENERAL_ITEM = "settings.general.item"
internal val isolatedPluginPages = listOf(SIDEBAR_FOOTER, SETTINGS_TAB, DETAIL_SECTION)

/** No inventory means no authenticated probe target. An empty but current table is final. */
internal fun JsonObject.seatProbeBoot(): String? {
    if (this["v"].presetNumber() != 1L || activePluginSlots() != null) return null
    return field("currentRev") ?: field("bootRev") ?: if ("slots" in this || "occupancy" in this) "" else null
}

internal fun JsonObject.activePluginSlots(): JsonObject? {
    if (this["v"].presetNumber() != 1L || nested("occupancy").flag("stale") ||
        field("currentRev")?.let { it != field("bootRev") } == true) return null
    return this["slots"] as? JsonObject
}

internal fun CordisPlugin.matchesIsland(pkg: String, cell: String): Boolean =
    id.plugin == cell || id.plugin == pkg || packages.any { it.id == cell || it.id == pkg } ||
        pkg == "dyn/" + id.plugin && packages.any { cell == id.plugin + "." + it.id }

internal fun CordisPlugin.island(inventory: JsonObject, seats: PluginSeats = PluginSeats()): PluginIsland? {
    val occupant = inventory.activePluginSlots()?.rows(CORDIS)?.firstOrNull {
        val owner = it.field("package") ?: return@firstOrNull false
        val cell = it.field("cell") ?: return@firstOrNull false
        !it.flag("official") && !it.flag("masked") && seats.embed(CORDIS, owner) && matchesIsland(owner, cell)
    } ?: return null
    return PluginIsland(CORDIS, checkNotNull(occupant.field("package")), checkNotNull(occupant.field("cell")), id.session)
}

/** Navigation recipes have fixed destinations. No URL, JS or file name is accepted from a plugin. */
internal data class PluginIsland(
    val slot: String, val pkg: String, val cell: String, val session: String?, val labels: List<String> = emptyList(),
    val seats: PluginSeats = PluginSeats(), val packages: Set<String> = setOf(pkg),
    val probeBoot: String? = null,
) {
    // The workspace client normally restores a blank session when a fresh WebView connects.
    // A settings island and the invisible seat probe have no conversation to restore.
    fun blocksWorkspaceBootstrap(method: String, path: String?): Boolean {
        if (session != null || method != "POST" ||
            path != "/api/session/create" && path != "/api/workspace/initializeDefault") return false
        return when (slot) {
            "probe" -> probeBoot != null
            SETTINGS_SECTION, SETTINGS_TAB, GENERAL_ITEM, DETAIL_SECTION -> true
            else -> slot in configSlots
        }
    }

    val chat get() = slot == CHAT
    val overlay get() = slot == OVERLAY
    val maskOfficial get() = chat || overlay || slot in isolatedPluginPages
    val timeout get() = when (slot) { VIEW -> 12_000L; CHAT -> 8_000L; else -> 15_000L }
    val fragment get() = when {
        slot == RIGHT_TAB && cell !in setOf("files", "terminal") -> "#dsh-go-tab=" + URLEncoder.encode(cell, "UTF-8").replace("+", "%20")
        chat -> "#dsh-go-island=" + chatSlots.joinToString(",")
        slot == SETTINGS_TAB || slot == DETAIL_SECTION -> "#dsh-go-island=$slot,settings.onboarding"
        slot == SETTINGS_SECTION -> "#dsh-go-island=settings.onboarding"
        maskOfficial -> "#dsh-go-island=$slot"
        else -> ""
    }

    fun valid(inventory: JsonObject): Boolean {
        if (probeBoot != null) return slot == "probe" && pkg.isEmpty() && cell.isEmpty() && session == null &&
            inventory.seatProbeBoot() == probeBoot
        val slots = inventory.activePluginSlots() ?: return false
        if (chat) return seats.wholeChat(slots, packages) &&
            chatSlots.any { key -> slots.rows(key).any { !it.flag("official") && it.field("package") == pkg } }
        return slots.rows(slot).any { row ->
            !row.flag("official") && !row.flag("masked") && !row.flag("inferred") &&
                (slot != MODEL_OPTIONS || row["active"].presetFlag() != false) &&
                row.field("package") == pkg && row.field("cell").orEmpty() == cell
        }
    }

    fun target(): JsonObject {
        if (probeBoot != null) {
            require(slot == "probe" && session == null && pkg.isEmpty() && cell.isEmpty())
            return JsonObject(emptyMap())
        }
        require(pkg.isNotBlank() && pkg.length <= 256 && cell.length <= 512 && cell.none(Char::isISOControl))
        val scoped = slot in setOf(RIGHT_TAB, CORDIS, VIEW, CHAT, MODEL_OPTIONS)
        require(if (scoped) !session.isNullOrBlank() && session.none(Char::isISOControl) else session == null)
        if (overlay || slot == MODEL_OPTIONS || slot in isolatedPluginPages) require(validPluginName(pkg) && cell.isNotBlank())
        val names = JsonArray(labels.map { it.caption(200) }.filter { it.isNotBlank() }.distinct().take(8).map { JsonPrimitive(it) })
        return buildJsonObject {
            if (session != null) put("session", session)
            when (slot) {
                MAIN_PANEL -> if (cell == "plugins" || cell == "schedules") putJsonObject("web") { put("panel", cell) }
                    else putJsonObject("then") { require(names.isNotEmpty()); put("panel", names) }
                RIGHT_TAB -> {
                    require(cell.isNotBlank())
                    if (cell == "files" || cell == "terminal") putJsonObject("web") { put("rightbar", cell) }
                    else putJsonObject("then") { put("rightbar", names) }
                }
                MODEL_OPTIONS -> putJsonObject("then") { put("modelMenu", true) }
                VIEW -> putJsonObject("then") {
                    require(cell.isNotBlank() && names.isNotEmpty())
                    putJsonObject("view") { put("id", cell); put("names", names) }
                }
                SIDEBAR_FOOTER -> {
                    putJsonObject("web") { put("sidebar", true) }
                    putJsonObject("then") { put("sidebar", true) }
                }
                SETTINGS_TAB -> {
                    putJsonObject("web") { put("settings", "plugins") }
                    putJsonObject("then") { put("settingsPlugin", cell) }
                }
                GENERAL_ITEM -> putJsonObject("web") { put("settings", "general") }
                SETTINGS_SECTION -> {
                    require(validPluginName(pkg))
                    when (cell) {
                        "" -> putJsonObject("web") { put("settings", "general") }
                        "general", "models", "plugins", "agent-presets", "account" ->
                            putJsonObject("web") { put("settings", cell) }
                        else -> {
                            putJsonObject("web") { put("settings", true) }
                            putJsonObject("then") { put("settings", names) }
                        }
                    }
                }
                "plugins.bundle.config", DETAIL_SECTION, "plugins.row.config" -> {
                    require(validPluginName(pkg))
                    putJsonObject("web") { put("panel", "plugins") }
                    putJsonObject("then") {
                        put("plugin", pkg)
                        if (slot == "plugins.row.config") {
                            require(cell.startsWith("$pkg#") && cell.substringAfter('#').isNotBlank())
                            put("row", cell.substringAfter('#'))
                        }
                    }
                }
                CORDIS -> require(cell.isNotBlank())
                CHAT, OVERLAY -> Unit
                else -> error("Unsupported island")
            }
        }
    }

    fun accepts(frame: JsonObject, load: Int) = frame["load"].presetNumber() == load.toLong() &&
        frame.field("slot") == slot && (cell.isEmpty() || frame.field("cell") == cell) &&
        (probeBoot == null || frame.flag("probe"))

    /** Explicit web navigation stays in the already authenticated client, without an island mask. */
    fun openTarget(): JsonObject {
        require(session == null && validPluginName(pkg))
        val target = target()
        return when (slot) {
            SETTINGS_SECTION -> buildJsonObject {
                put("settings", cell.ifBlank { "general" })
                put("settingsPackage", pkg)
                put("settingsLabels", target.nested("then")["settings"] ?: JsonArray(emptyList()))
            }
            MAIN_PANEL -> target["web"] as? JsonObject ?: buildJsonObject { put("sidebar", true) }
            GENERAL_ITEM, SIDEBAR_FOOTER, SETTINGS_TAB -> target.getValue("web").jsonObject
            "plugins.bundle.config", "plugins.row.config", DETAIL_SECTION ->
                buildJsonObject { putJsonArray("pluginItem") { add(pkg) } }
            else -> error("Not a root plugin page")
        }
    }
}

internal fun ConversationWebPage.island(session: String) =
    PluginIsland(slot, pkg, cell, if (global) null else session, names.ifEmpty { listOf(title) })

internal class IslandAssets(context: Context, val spec: PluginIsland) {
    private fun read(context: Context, name: String) = context.assets.open("islands/$name").bufferedReader().use { it.readText() }
    private val recipes = Json.parseToJsonElement(read(context, "recipes.json")).jsonObject
    private val recipe = if (spec.probeBoot != null) null else recipes.nested("slots").getValue(spec.slot).jsonObject
    private val css = read(context, "island.css")
    private val runtime = read(context, "island.js")
    private val target = spec.target()

    fun script(load: Int, theme: JsonObject): String {
        val config = buildJsonObject {
            put("slot", spec.slot)
            recipe?.get("slots")?.let { put("slots", it) }
            put("cell", spec.cell)
            put("package", spec.pkg)
            put("mode", when { spec.probeBoot != null -> "probe"; spec.chat -> "panel"; spec.overlay -> "overlay"; else -> "page" })
            put("mask", spec.maskOfficial)
            if (recipe != null) {
                put("stretch", recipe.getValue("stretch"))
                put("pad", recipe.getValue("pad"))
            }
            put("labels", recipes.getValue("labels"))
            put("target", target)
            put("css", css)
            put("theme", theme)
            putJsonObject("insets") { put("top", 0); put("bottom", 0) }
            put("load", load)
            put("bootMs", 9000)
            put("slotMs", 4000)
        }
        return runtime + "\nwindow.__dshGoIsland && window.__dshGoIsland.init(" + config + ");"
    }
}

internal fun islandTheme(scheme: ColorScheme, dark: Boolean): JsonObject = buildJsonObject {
    put("dark", dark)
    putJsonObject("tokens") {
        fun token(name: String, color: Color) {
            val argb = color.toArgb().toUInt().toString(16).padStart(8, '0')
            put("--dsw-alias-$name", "#" + argb.drop(2) + argb.take(2))
        }
        val ink = scheme.onSurface
        val borders = if (dark) listOf(.06f, .12f, .16f, .20f) else listOf(.04f, .10f, .12f, .16f)
        put("--dsw-alias-bg-base", "transparent")
        token("bg-layer-1", scheme.surfaceContainerLow)
        token("bg-layer-2", scheme.surfaceContainer)
        token("bg-layer-3", scheme.surfaceContainerHigh)
        token("settings-card-fill", scheme.surfaceContainer)
        token("settings-card-stroke", ink.copy(alpha = borders.last()))
        token("label-primary", ink)
        for (name in listOf("label-secondary", "label-tertiary", "label-caption", "menu-icon")) token(name, scheme.onSurfaceVariant)
        token("label-primary-inverted", scheme.onPrimary)
        borders.forEachIndexed { index, alpha -> token("border-l" + (index + 1), ink.copy(alpha = alpha)) }
        for (name in listOf("brand-primary", "brand-primary-invert", "button-primary-fill", "link")) token(name, scheme.primary)
        token("button-primary-hover", lerp(scheme.primary, ink, .12f))
        token("switch-thumb", if (dark) ink else Color.White)
        token("interactive-bg-hover", ink.copy(alpha = if (dark) .08f else .06f))
        token("interactive-bg-active", ink.copy(alpha = if (dark) .14f else .10f))
        token("state-success-primary", scheme.tertiary)
        token("state-warn-primary", scheme.tertiary)
        token("state-error-primary", scheme.error)
    }
}
