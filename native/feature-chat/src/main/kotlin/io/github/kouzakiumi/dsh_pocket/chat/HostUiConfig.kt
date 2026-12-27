package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.compositionLocalOf
import java.security.MessageDigest
import kotlinx.serialization.json.*

val LocalHostUiConfig = compositionLocalOf { HostUiConfig() }

/** Keep a locally enabled web overlay off until this host's cached restrictions are restored. */
val LocalHostUiReady = compositionLocalOf { false }

/** Pure data. A send action fills a draft, and opening an https URL still requires user confirmation. */
data class HostUiAction(
    val type: String, val text: String? = null, val page: String? = null, val name: String? = null,
    val args: String? = null, val url: String? = null,
) {
    val line: String get() = if (type == "command") "/$name" + (args?.let { " $it" } ?: "") else ""

    internal fun json() = buildJsonObject {
        put("type", type)
        if (text != null) put("text", text)
        if (page != null) put("page", page)
        if (name != null) put("name", name)
        if (args != null) put("args", args)
        if (url != null) put("url", url)
    }
}

data class HostUiItem(
    val builtin: String? = null, val id: String? = null, val icon: String? = null, val label: String = "",
    val subtitle: String? = null, val keys: String? = null, val action: HostUiAction? = null,
) {
    val title get() = label
    val ctrl get() = keys?.split('+')?.contains("ctrl") == true
    val alt get() = keys?.split('+')?.contains("alt") == true
    val shift get() = keys?.split('+')?.contains("shift") == true
    val key get() = keys?.substringAfterLast('+')

    internal fun json(suggestion: Boolean): JsonElement {
        if (builtin != null) return JsonPrimitive(builtin)
        return buildJsonObject {
            if (id != null) put("id", id)
            if (icon != null) put("icon", icon)
            if (keys != null) put("keys", keys) else put(if (suggestion) "title" else "label", label)
            if (subtitle != null) put("subtitle", subtitle)
            put("action", checkNotNull(action).json())
        }
    }
}

data class HostUiIssue(val pointer: String, val kind: String, val message: String) {
    val fatal get() = kind == "fatal"
    val line get() = if (pointer.isEmpty()) message else "$pointer：$message"
}

private fun JsonElement.canonical(): String = when (this) {
    is JsonObject -> keys.sorted().joinToString(",", "{", "}") { JsonPrimitive(it).toString() + ":" + getValue(it).canonical() }
    is JsonArray -> joinToString(",", "[", "]") { it.canonical() }
    else -> toString()
}

internal fun String.uiCut(max: Int): String =
    if (length <= max || codePointCount(0, length) <= max) this else substring(0, offsetByCodePoints(0, max))

data class HostUiEntry internal constructor(
    val key: String, val pointer: String, internal val value: JsonElement, internal val items: List<HostUiItem>? = null,
) {
    val hash: String by lazy {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.canonical().toByteArray())
        buildString(16) {
            for (i in 0..7) {
                val byte = bytes[i].toInt() and 255
                append("0123456789abcdef"[byte shr 4])
                append("0123456789abcdef"[byte and 15])
            }
        }
    }
    val display: String by lazy {
        val raw = value.uiString ?: value.toString()
        if (raw.codePointCount(0, raw.length) <= 200) raw else raw.uiCut(199) + "…"
    }
}

internal val JsonElement?.uiString: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private data class Ignore(val host: String, val key: String, val hash: String)
private fun ignores(raw: String?): List<Ignore> {
    if (raw.isNullOrEmpty()) return emptyList()
    val list = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
    return list.mapNotNull {
        val row = it as? JsonObject ?: return@mapNotNull null
        Ignore(row["h"].uiString ?: return@mapNotNull null, row["k"].uiString ?: return@mapNotNull null,
            row["v"].uiString ?: return@mapNotNull null)
    }
}

/** Entries retain provenance even when set aside. The public controls only expose effective values. */
data class HostUiConfig(
    val host: String = "",
    val entries: Map<String, HostUiEntry> = emptyMap(),
    val issues: List<HostUiIssue> = emptyList(),
    val ignored: Set<String> = emptySet(),
) {
    val fatal = issues.any { it.fatal }
    val appliedCount = if (fatal) 0 else entries.keys.count { it !in ignored }
    val notAppliedCount = issues.count { it.kind != "adjusted" }
    private fun active(key: String) = entries[key]?.takeUnless { key in ignored }
    val headerActions = active("header.actions")?.items
    val quickActions = active("composer.quickActions")?.items
    val suggestions = active("emptyState.suggestions")?.items
    val shortcuts = active("shortcuts")?.items
    val drawerGroups = (active("drawer.groups")?.value as? JsonArray)?.mapNotNull { it.uiString }
    val drawerSort = active("drawer.sort")?.value.uiString
    val drawerFilter = active("drawer.filter")?.value.uiString
    val density = active("density")?.value.uiString
    val themeMode = active("theme.mode")?.value.uiString
    val accent = active("theme.accent")?.value.uiString
    val hide = entries.keys.filter { it.startsWith("hide.") && it !in ignored }.map { it.substringAfter('.') }.toSet()
    val seats: Map<String, Map<String, String>> = entries.values.filter {
        it.key.startsWith("plugins.seats|") && it.key !in ignored
    }.groupBy { it.key.substringAfter('|').substringBefore('|') }.mapValues { (_, rows) ->
        rows.associate { it.key.substringAfterLast('|') to it.value.jsonPrimitive.content }
    }

    fun hides(item: String) = item in hide
    fun seat(slot: String, pkg: String) = seats[slot]?.get(pkg)

    fun withIgnores(raw: String?): HostUiConfig {
        val hidden = ignores(raw).filter { it.host == host && entries[it.key]?.hash == it.hash }.map { it.key }.toSet()
        return if (hidden == ignored) this else copy(ignored = hidden)
    }

    /** Called after a successful read or an explicit restore/apply action. Never edit the host file. */
    fun updatedIgnores(raw: String?, key: String? = null, ignore: Boolean = true): String {
        if (fatal) return raw ?: "[]"
        val kept = ignores(raw).filter { it.host != host || (it.key != key && entries[it.key]?.hash == it.hash) }
        val add = key?.let { entries[it] }?.takeIf { ignore }?.let { Ignore(host, it.key, it.hash) }
        return buildJsonArray {
            for (row in kept + listOfNotNull(add)) addJsonObject {
                put("h", row.host)
                put("k", row.key)
                put("v", row.hash)
            }
        }.toString()
    }
}
