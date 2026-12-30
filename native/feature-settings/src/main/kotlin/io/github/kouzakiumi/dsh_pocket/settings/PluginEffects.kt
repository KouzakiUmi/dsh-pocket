package io.github.kouzakiumi.dsh_pocket.settings

import java.net.URI
import kotlinx.serialization.json.*

internal data class PluginActionSpec(
    val pkg: String, val source: String, val surface: String, val id: String, val label: String, val icon: String?,
    val wants: Set<String>, val effects: List<JsonObject>, val panel: String?, val live: Boolean, val tappable: Boolean,
    val stripAvatar: String? = null,
) {
    val key = "$surface|$pkg|$id"
}

/** Older bridges marked a strip tappable as soon as it named a panel. Bind the
 * link only to an available declaration in this package and backend. With a
 * missing target, "tappable" alone does not prove a separate handler exists. */
internal fun ConversationPlugins.bindStripPanels(): ConversationPlugins {
    if (actions.none { it.panel != null }) return this
    return copy(actions = actions.map { action ->
        if (action.panel == null || openedPanel(action.pkg, action.panel, hasSession = true) != null) action
        else action.copy(panel = null, tappable = false)
    })
}

internal fun JsonElement?.pluginEffects(): List<JsonObject> = when (this) {
    is JsonObject -> listOf(this)
    is JsonArray -> filterIsInstance<JsonObject>()
    else -> emptyList()
}

internal fun JsonObject.supportsPluginRequirements(features: Set<String>): Boolean = when (val requires = get("requires")) {
    null -> true
    is JsonArray -> requires.all { it.presetString() in features }
    else -> false
}

internal fun pluginActions(
    pkg: String, source: String, plugin: JsonObject, features: Set<String>, bundleIcon: String?, backend: String? = null,
): List<PluginActionSpec> = buildList {
    val wants = (plugin["wants"] as? JsonArray).orEmpty().mapNotNull { it.presetString() }.toSet()
    val pluginIcon = plugin.field("icon")?.takeIf { pluginGlyph(it) != null }
    for (surface in extensionSurfaces) {
        val strip = surface == "composer.strip"
        val allowed = when (surface) {
            "composer.actions", "composer.tools" -> wants.intersect(setOf("draft", "clipboard"))
            "message.actions" -> wants.intersect(setOf("message"))
            else -> emptySet()
        }
        val max = when (surface) {
            "composer.actions" -> 10
            "composer.tools" -> 8
            "composer.strip" -> 24
            else -> 12
        }
        val items = plugin.nested("contributes").rows(surface).filter {
            it["ready"].presetFlag() != false && it.supportsPluginBackend(backend) && it.supportsPluginRequirements(features)
        }.distinctBy { it.field("id") }.take(if (strip) 1 else 2)
        for (item in items) {
            val id = item.field("id")?.takeIf(pluginActionName::matches) ?: continue
            val label = item.field(if (strip) "text" else "label").orEmpty().caption(max)
            if (!strip && label.isBlank()) continue
            val panel = if (strip) item.field("panel") else null
            val effects = if (strip) emptyList() else item["effect"].pluginEffects()
            if ("effect" in item && !strip && effects.isEmpty() && item["effect"] != JsonArray(emptyList())) continue
            val glyph = item.field("icon")?.takeIf { pluginGlyph(it) != null } ?: pluginIcon
            add(PluginActionSpec(pkg, source, surface, id, label, glyph,
                if (effects.isEmpty()) allowed else emptySet(), effects, panel, strip && item.flag("live"),
                !strip || panel != null || item.flag("tappable"), stripAvatar = if (strip) bundleIcon else null))
        }
    }
}

private val pluginPages = setOf(
    "session-detail", "artifacts", "files", "terminal", "export", "jobs", "plan-goal", "skills", "subagents",
    "reference", "schedules", "permission", "agent-presets", "models", "subagent-settings", "agent-loop",
    "shell-settings", "web-search", "plugins", "plugin-inventory", "cordis", "agent-team", "cot-translation",
    "voice-input", "forum", "community", "ds-bot", "share-profile", "search", "notifications", "workspaces",
    "general", "account", "remote", "phone", "system-actions", "engine", "diagnostics", "web", "new-chat", "settings",
)

internal data class PluginEffect(
    val type: String, val text: String = "", val panel: String? = null, val data: JsonObject? = null,
)

/** Freeze the gesture at the HTTP acknowledgement, not after a picker, consent or deferred work. */
internal class PluginAcknowledgement(sentGesture: Boolean, tapped: Long?, arrived: Long) {
    val authorised = sentGesture && tapped != null && arrived - tapped in 0L..3_000_000_000L

    suspend fun dispatch(
        reply: JsonObject, ordinary: suspend (PluginEffect) -> Unit,
        files: suspend (List<PluginPick>) -> Unit, media: suspend (List<PluginMediaEffect>) -> Unit,
    ) {
        val effects = reply["effects"].pluginEffects()
        val done = reply.field("t") == "done"
        for (raw in effects) raw.asPluginEffect(authorised, deferred = done)?.let { ordinary(it) }
        if (done) return
        val picks = effects.mapNotNull { it.pluginPick() }.distinctBy { it.request }
        if (picks.isNotEmpty()) files(picks)
        if (authorised) {
            val requested = effects.mapNotNull { it.pluginMediaEffect() }
            if (requested.isNotEmpty()) media(requested)
        }
    }
}

/** The callback cannot inherit a tap that opened a chooser minutes ago. */
internal fun JsonObject.fileCallbackEffect() = asPluginEffect(gesture = true)?.takeIf {
    it.type == "patch" || it.type == "refresh" || it.type == "toast"
}

internal fun String.pluginCut(max: Int): String =
    if (codePointCount(0, length) <= max) this else substring(0, offsetByCodePoints(0, max))

/** Static actions cannot issue data updates. Deferred answers cannot navigate or execute commands.
 * A change timer is never a tap, even when the POST happened immediately. */
internal fun JsonObject.asPluginEffect(gesture: Boolean, static: Boolean = false, deferred: Boolean = false): PluginEffect? {
    val explicit = field("type")
    val type = explicit ?: keys.singleOrNull() ?: return null
    val short = if (explicit == null) this[type] else null
    val body = if (short != null) short as? JsonObject ?: JsonObject(emptyMap()) else this
    if (!gesture && type != "refresh" && type != "patch") return null
    if (static && (type == "refresh" || type == "patch")) return null
    if (deferred && type !in setOf("insert", "toast", "copy", "patch")) return null
    return when (type) {
        "insert", "toast", "copy" -> {
            val text = (short ?: body["text"]).presetString()?.takeIf { it.isNotEmpty() } ?: return null
            PluginEffect(type, when (type) {
                "toast" -> text.replace(Regex("\\s+"), " ").caption(40)
                "copy" -> text.pluginCut(8000)
                else -> text.pluginCut(2000)
            })
        }
        "command" -> {
            val name = (short.presetString() ?: body.field("name"))?.trim()?.removePrefix("/") ?: return null
            if (name.equals("permission", ignoreCase = true) || !pluginActionName.matches(name)) return null
            val args = body.field("args")?.pluginCut(500)
            PluginEffect(type, "/$name" + if (args == null) "" else " $args")
        }
        "open" -> {
            val page = short.presetString() ?: body.field("page")
            val panel = body.field("panel") ?: page?.takeIf { it.startsWith("panel:") }?.drop(6)
            when {
                panel != null && pluginActionName.matches(panel) -> PluginEffect(type, panel = panel)
                page != null && page in pluginPages -> PluginEffect(type, text = page)
                else -> null
            }
        }
        "link" -> {
            val value = (short.presetString() ?: body.field("url"))?.trim() ?: return null
            if (value.length > 2048) return null
            val url = runCatching { URI(value) }.getOrNull() ?: return null
            if (url.scheme != "https" || url.host.isNullOrEmpty() || url.userInfo != null) return null
            PluginEffect(type, value)
        }
        "refresh", "patch" -> {
            // An invalid explicit destination must not fall back to the invoking panel.
            val panel = when {
                short == null && "id" in body -> body.field("id") ?: return null
                type == "refresh" && short != null && short.presetFlag() != true -> short.presetString() ?: return null
                else -> null
            }
            if (panel != null && !pluginActionName.matches(panel)) return null
            if (type == "refresh") PluginEffect(type, panel = panel)
            else PluginEffect(type, panel = panel, data = (short ?: body["data"]) as? JsonObject ?: return null)
        }
        else -> null
    }
}
