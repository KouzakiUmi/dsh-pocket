package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.net.URI
import kotlinx.serialization.json.*

/** A fatal result never supplies new controls. The caller can keep its last good config for this host. */
fun parseHostUiConfig(
    text: String, host: String, ignores: String? = null, strings: L10n = L10n.forTag("zh"),
): HostUiConfig {
    fun fatal(path: String, reason: String) =
        HostUiConfig(host, issues = listOf(HostUiIssue(path, "fatal", reason)))
    if (text.length > 65_536 || text.toByteArray().size > 65_536) return fatal("", strings.shellConfigFileTooLarge)
    val reader = HostUiReader(text, strings)
    val root = try {
        reader.read() as? JsonObject ?: return fatal("", strings.shellConfigRootNotObject)
    } catch (error: HostUiSyntax) {
        return fatal("", checkNotNull(error.message))
    }
    if ("version" !in root) return fatal("/version", strings.shellConfigVersionMissing)
    val version = (root["version"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        ?: return fatal("/version", strings.shellConfigVersionNotInt)
    if (version < 1L) return fatal("/version", strings.shellConfigVersionTooLow)
    if (version > 1L) return fatal("/version", strings.shellConfigVersionTooHigh(version))
    return Validator(strings).parse(host, root, reader.duplicates).withIgnores(ignores)
}

private val controls = Regex("[\\u0000-\\u001F\\u007F-\\u009F\\u2028\\u2029]")
private val lines = Regex("\\r\\n|[\\r\\n\\t]")
private val draftControls = Regex("[\\u0000-\\u0008\\u000B-\\u001F\\u007F-\\u009F]")
private val headerId = Regex("[a-z][a-zA-Z0-9-]{0,31}")
private val commandId = Regex("[A-Za-z0-9][A-Za-z0-9:._-]{0,63}")
private val link = Regex("""https://(?:[A-Za-z0-9-]++\.)*+[A-Za-z0-9-]+(:[0-9]{1,5})?([/?#][^\s]*)?""")
private val hexColor = Regex("#[0-9A-Fa-f]{6}")
private val slotName = Regex("""[a-z][A-Za-z0-9-]*+(?:\.[A-Za-z0-9-]++)*+""")
private val pkgName = Regex("(@[a-z0-9][a-z0-9._~-]*/)?[a-z0-9][a-z0-9._~-]*")
private val builtins = listOf("newChat", "detail", "schedule", "agents", "model")
private val hideItems = listOf("turnFooter", "tokenCount", "reasoningDetails", "activityStrip",
    "whaleTail", "todoPill", "goalBar", "pluginCapsule")
private val groups = listOf("pinned", "folders", "today", "yesterday", "thisWeek", "earlier")
private val modifiers = listOf("ctrl", "alt", "shift")
private val systemModifiers = setOf("meta", "cmd", "command", "win", "super", "os")
private val reserved = setOf("ctrl+a", "ctrl+c", "ctrl+v", "ctrl+x", "ctrl+y", "ctrl+z",
    "ctrl+shift+v", "ctrl+shift+z", "alt+f4")
private val functionKey = Regex("f([1-9]|1[0-2])")
private val namedKeys = setOf("/", ",", ".", "[", "]", "enter", "up", "down", "left", "right")

private class Validator(private val s: L10n) {
    private val errors = mutableListOf<HostUiIssue>()
    private val entries = linkedMapOf<String, HostUiEntry>()

    private fun issue(path: String, message: String, kind: String = "invalid") {
        errors.add(HostUiIssue(path, kind, message))
    }

    private fun entry(key: String, path: String, value: JsonElement, items: List<HostUiItem>? = null) {
        entries[key] = HostUiEntry(key, path, value, items)
    }

    private fun unknown(map: JsonObject, path: String, vararg keys: String) {
        for (key in map.keys) if (key !in keys) issue(uiPointer(path, key), s.shellConfigUnknownKey, "ignored")
    }

    private fun required(map: JsonObject, path: String, key: String): JsonElement? {
        if (key !in map) issue(uiPointer(path, key), s.shellConfigMissing(key))
        return map[key]
    }

    private fun obj(value: JsonElement, path: String): JsonObject? {
        if (value !is JsonObject) issue(path, s.shellConfigNotObject)
        return value as? JsonObject
    }

    private fun array(value: JsonElement, path: String): JsonArray? {
        if (value !is JsonArray) issue(path, s.shellConfigNotArray)
        return value as? JsonArray
    }

    private fun string(value: JsonElement?, path: String): String? {
        if (value != null && value.uiString == null) issue(path, s.shellConfigNotString)
        return value.uiString
    }

    private fun choice(
        value: JsonElement?, path: String, options: Collection<String>, noun: String = s.shellConfigValueNoun,
    ): String? {
        val name = string(value, path) ?: return null
        if (name in options) return name
        val shown = name.uiCut(32).let { if (it == name) it else "$it…" }
        issue(path, if (options.size > 8) s.shellConfigUnsupportedValue(noun, shown)
            else s.shellConfigValueOptions(noun, shown, options.joinToString(s.shellListSeparator)))
        return null
    }

    private fun option(key: String, value: JsonElement, path: String, options: List<String>) {
        choice(value, path, options)?.let { entry(key, path, JsonPrimitive(it)) }
    }

    private fun label(map: JsonObject, path: String, key: String, limit: Int): String? {
        val pointer = "$path/$key"
        val text = string(required(map, path, key), pointer)?.replace(lines, " ")?.replace(controls, "")?.trim()
            ?: return null
        if (text.isEmpty()) {
            issue(pointer, s.shellConfigEmpty)
            return null
        }
        val clipped = text.uiCut(limit)
        if (clipped != text) issue(pointer, s.shellConfigTruncated(limit.toLong()), "adjusted")
        return clipped.trim()
    }

    fun parse(host: String, root: JsonObject, duplicates: List<String>): HostUiConfig {
        for (path in duplicates) issue(path, s.shellConfigDuplicateKey, "ignored")
        for ((key, value) in root) {
            val path = uiPointer("", key)
            when (key) {
                "version", "\$schema" -> Unit
                "density" -> option(key, value, path, listOf("compact", "comfortable"))
                "hide" -> list(value, path, hideItems)
                "header", "composer", "emptyState", "plugins" -> {
                    val map = obj(value, path) ?: continue
                    val field = when (key) {
                        "header" -> "actions"
                        "composer" -> "quickActions"
                        "emptyState" -> "suggestions"
                        else -> "seats"
                    }
                    unknown(map, path, field)
                    val content = map[field] ?: continue
                    if (field == "seats") seats(content, "$path/$field")
                    else items("$key.$field", content, "$path/$field")
                }
                "shortcuts" -> items(key, value, path)
                "drawer" -> for ((name, field) in obj(value, path) ?: continue) {
                    val p = uiPointer(path, name)
                    when (name) {
                        "groups" -> list(field, p, groups)
                        "filter" -> option("drawer.filter", field, p, listOf("all", "running", "pending", "unread"))
                        "sort" -> option("drawer.sort", field, p, listOf("activity", "created"))
                        else -> issue(p, s.shellConfigUnknownKey, "ignored")
                    }
                }
                "theme" -> theme(obj(value, path) ?: continue)
                else -> issue(path, s.shellConfigUnknownKey, "ignored")
            }
        }
        return HostUiConfig(host, entries.toMap(), errors.toList())
    }

    private fun theme(map: JsonObject) {
        for ((key, value) in map) {
            val path = uiPointer("/theme", key)
            val existing = entries["theme.accent"]
            when (key) {
                "mode" -> option("theme.mode", value, path, listOf("system", "light", "dark"))
                "accentPreset" -> {
                    val preset = choice(value, path, listOf("mist", "daiqing", "dusk", "turquoise", "amber", "graphite"))
                        ?: continue
                    if (existing != null) issue(existing.pointer, s.shellConfigAccentBoth, "ignored")
                    entry("theme.accent", path, JsonPrimitive(preset))
                }
                "accent" -> {
                    val rgb = string(value, path) ?: continue
                    when {
                        !hexColor.matches(rgb) -> issue(path, s.shellConfigAccentFormat)
                        existing != null -> issue(path, s.shellConfigAccentBoth, "ignored")
                        else -> entry("theme.accent", path, JsonPrimitive(rgb.uppercase()))
                    }
                }
                else -> issue(path, s.shellConfigUnknownKey, "ignored")
            }
        }
    }

    private fun list(value: JsonElement, path: String, options: List<String>) {
        val raw = array(value, path) ?: return
        val names = linkedSetOf<String>()
        for ((i, item) in raw.withIndex()) {
            val name = choice(item, "$path/$i", options) ?: continue
            if (!names.add(name)) issue("$path/$i", s.shellConfigDuplicateItem, "ignored")
            else if (path == "/hide") entry("hide.$name", "$path/$i", JsonPrimitive(true))
        }
        if (path == "/drawer/groups" && (names.isNotEmpty() || raw.isEmpty())) {
            entry("drawer.groups", path, JsonArray(names.map { JsonPrimitive(it) }))
        }
    }

    private fun seats(value: JsonElement, path: String) {
        for ((slot, occupants) in obj(value, path) ?: return) {
            val sp = uiPointer(path, slot)
            when {
                !slotName.matches(slot) -> { issue(sp, s.shellConfigSlotName); continue }
                slot in protectedHostSlots -> { issue(sp, s.shellConfigUnseatableSlot, "ignored"); continue }
                slot !in knownHostSlots -> issue(sp, s.shellConfigUnknownSlot, "adjusted")
            }
            for ((pkg, mode) in obj(occupants, sp) ?: continue) {
                val pp = uiPointer(sp, pkg)
                if (pkg.length > 214 || !pkgName.matches(pkg)) {
                    issue(pp, s.shellConfigPackageName)
                    continue
                }
                val name = choice(mode, pp, listOf("native", "island", "web", "hidden")) ?: continue
                entry("plugins.seats|$slot|$pkg", pp, JsonPrimitive(name))
            }
        }
    }

    private fun items(key: String, value: JsonElement, path: String) {
        val raw = array(value, path) ?: return
        val out = mutableListOf<HostUiItem>()
        val used = mutableMapOf<String, String>()
        val header = key == "header.actions"
        var custom = 0
        for ((i, item) in raw.withIndex()) {
            val p = "$path/$i"
            if (header && item.uiString != null) {
                val name = choice(item, p, builtins, s.shellConfigButtonNoun) ?: continue
                if (name in used) issue(p, s.shellConfigDuplicateItem, "ignored")
                else {
                    used[name] = p
                    out.add(HostUiItem(builtin = name))
                }
                continue
            }
            if (item !is JsonObject) {
                issue(p, if (header) s.shellConfigHeaderItem else s.shellConfigNotObject)
                continue
            }
            fun parseAction() = required(item, p, "action")?.let { action(it, "$p/action") }
            when (key) {
                "header.actions" -> {
                    unknown(item, p, "id", "icon", "label", "action")
                    val id = string(required(item, p, "id"), "$p/id")?.takeIf {
                        when {
                            !headerId.matches(it) -> issue("$p/id", s.shellConfigHeaderId)
                            it in used || it in builtins -> issue("$p/id", s.shellConfigIdTaken)
                            else -> return@takeIf true
                        }
                        false
                    }
                    val icon = choice(required(item, p, "icon"), "$p/icon", hostUiGlyphs.keys, s.shellConfigIconNoun)
                    val title = label(item, p, "label", 8)
                    val act = parseAction()
                    if (id == null || icon == null || title == null || act == null) continue
                    if (custom >= 3) issue(p, s.shellConfigTooMany(3L), "ignored") else {
                        custom++
                        used[id] = p
                        out.add(HostUiItem(id = id, icon = icon, label = title, action = act))
                    }
                }
                "composer.quickActions" -> {
                    unknown(item, p, "label", "action")
                    val title = label(item, p, "label", 10)
                    val act = parseAction() ?: continue
                    if (title == null) continue
                    if (out.size >= 8) issue(p, s.shellConfigTooMany(8L), "ignored")
                    else out.add(HostUiItem(label = title, action = act))
                }
                "emptyState.suggestions" -> {
                    unknown(item, p, "title", "subtitle", "action")
                    val title = label(item, p, "title", 20)
                    val subtitle = if ("subtitle" in item) label(item, p, "subtitle", 40) else null
                    val act = parseAction() ?: continue
                    if (title == null || "subtitle" in item && subtitle == null) continue
                    if (out.size >= 6) issue(p, s.shellConfigTooMany(6L), "ignored")
                    else out.add(HostUiItem(label = title, subtitle = subtitle, action = act))
                }
                "shortcuts" -> {
                    unknown(item, p, "keys", "action")
                    val keys = string(required(item, p, "keys"), "$p/keys")?.let { shortcut(it, "$p/keys") }
                    val duplicate = keys?.let { used[it] }
                    if (duplicate != null) issue("$p/keys", s.shellConfigDuplicateShortcut(duplicate))
                    val act = parseAction() ?: continue
                    if (keys == null || duplicate != null) continue
                    if (out.size >= 20) issue(p, s.shellConfigTooMany(20L), "ignored") else {
                        used[keys] = p
                        out.add(HostUiItem(keys = keys, action = act))
                    }
                }
            }
        }
        if (out.isNotEmpty() || header && raw.isEmpty()) {
            entry(key, path, JsonArray(out.map { it.json(key == "emptyState.suggestions") }), out.toList())
        }
    }

    private fun shortcut(raw: String, path: String): String? {
        val parts = raw.lowercase().split('+').map { it.trim() }
        val key = parts.last()
        val mods = parts.dropLast(1)
        val function = functionKey.matches(key)
        val allowed = function || key in namedKeys || key.length == 1 && key[0] in "abcdefghijklmnopqrstuvwxyz0123456789"
        val canonical = (modifiers.filter { it in mods } + key).joinToString("+")
        when {
            parts.any { it.isEmpty() } -> issue(path, s.shellConfigKeysFormat)
            parts.any { it in systemModifiers } -> issue(path, s.shellConfigSystemKey)
            !allowed || mods.distinct().size != mods.size || mods.any { it !in modifiers } -> issue(path, s.shellConfigKeysFormat)
            !function && "ctrl" !in mods && "alt" !in mods -> issue(path, s.shellConfigNeedModifier)
            canonical in reserved -> issue(path, s.shellConfigReservedKey)
            else -> return canonical
        }
        return null
    }

    private fun action(value: JsonElement, path: String): HostUiAction? {
        val item = obj(value, path) ?: return null
        val type = choice(required(item, path, "type"), "$path/type", listOf("send", "open", "command", "link"),
            s.shellConfigActionNoun) ?: return null
        fun raw(key: String) = string(required(item, path, key), "$path/$key")
        when (type) {
            "send" -> {
                unknown(item, path, "type", "text")
                val text = raw("text")?.replace("\r\n", "\n")?.replace('\r', '\n')?.replace(draftControls, "")?.trim()
                    ?: return null
                when {
                    text.isEmpty() -> issue("$path/text", s.shellConfigEmpty)
                    text.codePointCount(0, text.length) > 2000 -> issue("$path/text", s.shellConfigTooLong(2000L))
                    else -> return HostUiAction(type, text = text)
                }
            }
            "open" -> {
                unknown(item, path, "type", "page")
                val page = choice(required(item, path, "page"), "$path/page", hostUiPages, s.shellConfigPageNoun)
                    ?: return null
                return HostUiAction(type, page = page)
            }
            "command" -> {
                unknown(item, path, "type", "name", "args")
                val original = raw("name")?.trim() ?: return null
                if (original.startsWith('/')) issue("$path/name", s.shellConfigCommandSlash, "adjusted")
                val name = original.removePrefix("/")
                if (!commandId.matches(name)) {
                    issue("$path/name", s.shellConfigCommandName)
                    return null
                }
                var args: String? = null
                if ("args" in item) {
                    val argument = raw("args") ?: return null
                    if ('\n' in argument || '\r' in argument) {
                        issue("$path/args", s.shellConfigNoNewline)
                        return null
                    }
                    args = argument.replace(controls, "").trim().ifEmpty { null }
                    if (args != null && args.codePointCount(0, args.length) > 500) {
                        issue("$path/args", s.shellConfigTooLong(500L))
                        return null
                    }
                }
                return HostUiAction(type, name = name, args = args)
            }
            "link" -> {
                unknown(item, path, "type", "url")
                val url = raw("url")?.trim() ?: return null
                if (!url.startsWith("https://", ignoreCase = true)) {
                    issue("$path/url", s.shellConfigHttpsOnly)
                    return null
                }
                val normalized = "https://" + url.drop(8)
                val parsed = if (url.length <= 2000 && link.matches(normalized)) {
                    runCatching { URI(normalized) }.getOrNull()
                } else null
                if (parsed == null || parsed.host == null || parsed.rawUserInfo != null) issue("$path/url", s.shellConfigBadUrl)
                else {
                    val authority = parsed.host.lowercase() + if (parsed.port == -1 || parsed.port == 443) "" else ":" + parsed.port
                    return HostUiAction(type, url = "https://" + authority + parsed.toASCIIString().drop(8 + parsed.rawAuthority.length))
                }
            }
        }
        return null
    }
}
