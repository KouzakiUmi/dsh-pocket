package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.net.URI
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

private const val MCP_NS = "mcp-manager"
private val serverName = Regex("^[A-Za-z0-9_-]{1,32}$")

internal class McpHostServer(val name: String, val entry: JsonObject, val own: Boolean) {
    val enabled get() = entry["enabled"].boolValue() != false
    val supported get() = entry["transport"].textValue() in setOf("streamable-http", "stdio")
}

internal class McpHostSnapshot(val owner: PresetHost, val revision: Long?, val rows: List<McpHostServer>)

/** Dynamic server paths are not editable scalar fields in the generic Engine editor. */
internal class McpHostSettings(private val host: PresetHost) {
    private val serial = Mutex()
    suspend fun read(retryStartup: Boolean = true): McpHostSnapshot? {
        if (!host.allows("settings/describe")) return null
        val root = (if (retryStartup) host.read("settings/describe") else host.request("settings/describe")).presetObject()
        val namespaces = root["namespaces"] as? JsonArray ?: invalidMcp()
        val matches = namespaces.filterIsInstance<JsonObject>().filter { it["ns"].textValue() == MCP_NS }
        if (matches.isEmpty()) return null
        val section = matches.singleOrNull() ?: invalidMcp()
        fun entries(layer: String): JsonObject {
            val value = section[layer]?.takeUnless { it is JsonNull }?.presetObject()
            if (value == null && layer == "value") invalidMcp()
            return value?.get("servers")?.presetObject() ?: JsonObject(emptyMap())
        }
        val user = entries("user")
        val base = entries("base")
        val rows = entries("value").map { (name, config) ->
            McpHostServer(name, config.presetObject(), name in user && name !in base)
        }
        val writable = host.allows("settings/mutate") && listOf(root, section).all {
            "writable" !in it || it["writable"].boolValue() == true
        } && (section["secrets"] as? JsonArray).isNullOrEmpty()
        return McpHostSnapshot(host, section["revision"].presetNumber()?.takeIf { writable && it >= 0 }, rows)
    }

    /** Only the selected row may change. Recheck its ownership and exact value after any confirmation. */
    suspend fun write(before: McpHostSnapshot, name: String, value: JsonElement?): McpHostSnapshot = serial.withLock {
        host.verify()
        if (before.owner !== host || before.revision == null) presetFail(PresetIssue.Unavailable)
        if (!serverName.matches(name) || !validEngineKey(name)) presetFail(PresetIssue.Malformed)
        val original = before.rows.singleOrNull { it.name == name }
        val fresh = read(retryStartup = false) ?: presetFail(PresetIssue.Changed)
        val revision = fresh.revision ?: presetFail(PresetIssue.Unavailable)
        val now = fresh.rows.singleOrNull { it.name == name }
        if (original?.entry != now?.entry || original?.own != now?.own ||
            original == null && fresh.rows.any { normalizeMcpKey(name) == normalizeMcpKey(it.name) }
        ) presetFail(PresetIssue.Conflict)
        val path = listOf("servers", name)
        val change = when {
            value == null && now?.own == true -> EngineChange(path, null)
            value is JsonObject && (now == null || now.supported) -> EngineChange(path, value)
            value is JsonPrimitive && value.boolValue() != null && now != null -> EngineChange(path + "enabled", value)
            else -> presetFail(PresetIssue.Denied)
        }
        try {
            val reply = host.request("settings/mutate", buildJsonObject {
                put("ns", MCP_NS)
                put("expectedRevision", revision)
                putJsonArray("ops") { add(change.wire()) }
            })
            if (reply is JsonObject && "ns" in reply && reply["ns"].textValue() != MCP_NS) presetFail(PresetIssue.Unconfirmed)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val issue = error.presetIssue()
            presetFail(if (issue == PresetIssue.Failed) PresetIssue.Unconfirmed else issue)
        }
        val after = host.optional { read(retryStartup = false) } ?: presetFail(PresetIssue.Unconfirmed)
        val seen = after.rows.singleOrNull { it.name == name }
        val confirmed = when (value) {
            null -> seen == null
            is JsonObject -> includes(seen?.entry, value)
            else -> seen != null && seen.enabled == value.boolValue()
        }
        if (!confirmed) presetFail(PresetIssue.Unconfirmed)
        after
    }

    // The Host fills defaults in the resolved view after writing.
    private fun includes(seen: JsonElement?, expected: JsonElement): Boolean =
        if (expected is JsonObject) seen is JsonObject && expected.all { (key, item) -> includes(seen[key], item) }
        else sameEngineValue(seen, expected)
}

internal class McpHostProblem(val text: String) : Exception()

private fun JsonObject.sub(name: String) = (this[name] as? JsonObject) ?: JsonObject(emptyMap())
private fun JsonObject.lines(name: String, separator: String) =
    sub(name).entries.joinToString("\n") { it.key + separator + it.value.textValue().orEmpty() }
private fun JsonObject.args() = (this["args"] as? JsonArray).orEmpty().joinToString("\n") { it.textValue().orEmpty() }

internal data class McpHostDraft(
    val name: String = "", val http: Boolean = true, val enabled: Boolean = true, val oauth: Boolean = false,
    val onDemand: Boolean = false, val reconnect: Boolean = true, val fields: Map<String, String> = emptyMap(),
) {
    override fun toString() = "McpHostDraft(http=$http, enabled=$enabled)"
    operator fun get(field: String) = fields[field].orEmpty()
    fun text(field: String, value: String) = copy(fields = fields + (field to value))

    private fun number(field: String, s: L10n): JsonPrimitive? {
        val text = this[field].trim()
        if (text.isEmpty()) return null
        if (field == "maxAttempts") return JsonPrimitive(text.toLongOrNull()?.takeIf { it in 1L..9_007_199_254_740_991L }
            ?: throw McpHostProblem(s.mcpWholeNumber))
        val ms = (text.toDoubleOrNull() ?: throw McpHostProblem(s.mcpPositiveSeconds)) * 1000
        if (!ms.isFinite() || ms > Int.MAX_VALUE) throw McpHostProblem(s.mcpSecondsTooLong)
        if (ms.roundToLong() < 1) throw McpHostProblem(s.mcpPositiveSeconds)
        return JsonPrimitive(ms.roundToLong())
    }

    /** The bridge accepts just these leaf paths on running custom rows. An unset inherits the lower layer. */
    fun advancedOps(detail: PluginConfigEntryDetail, s: L10n): List<PluginConfigOp> {
        val original = from(McpHostServer(detail.entryId, detail.value, false))
        val ops = mutableListOf<PluginConfigOp>()
        val retry = detail.value.sub("reconnect").toMutableMap()
        fun edit(path: List<String>, value: JsonPrimitive?) {
            if (!detail.writable || detail.secretPaths.any { path.take(it.size) == it }) throw McpHostProblem(s.mcpAdvancedReadOnly)
            ops.add(if (value == null) PluginConfigOp.Unset(path) else PluginConfigOp.SetValue(path, value))
        }
        if (onDemand != original.onDemand) edit(listOf("toolLoading"), JsonPrimitive(if (onDemand) "on-demand" else "eager"))
        if (reconnect != original.reconnect) edit(listOf("reconnect", "enabled"), JsonPrimitive(reconnect))
        for (field in timeouts + oauthTimeouts + reconnectTimes + "maxAttempts") {
            if (this[field] == original[field] || field in oauthTimeouts && !original.oauth) continue
            val value = number(field, s)
            val path = when (field) {
                in timeouts -> listOf(field)
                in oauthTimeouts -> listOf("oauth", field)
                else -> {
                    val effective = value ?: detail.base?.sub("reconnect")?.get(field)
                    if (effective == null) retry.remove(field) else retry[field] = effective
                    listOf("reconnect", field)
                }
            }
            edit(path, value)
        }
        if (ops.any { it.path.first() == "reconnect" } &&
            (retry["initialDelayMs"].presetNumber() ?: 500) > (retry["maxDelayMs"].presetNumber() ?: 30000)) {
            throw McpHostProblem(s.mcpReconnectOrder)
        }
        return ops
    }

    fun build(existing: McpHostServer?, names: Collection<String>, s: L10n): JsonObject {
        fun problem(text: String): Nothing = throw McpHostProblem(text)
        val key = name.trim()
        if (key.isEmpty()) problem(s.mcpNameRequired)
        if (existing != null && key != existing.name || !serverName.matches(key) || !validEngineKey(key)) problem(s.mcpProblemNameInvalid)
        if (existing == null && names.any { normalizeMcpKey(it) == normalizeMcpKey(key) }) problem(s.mcpProblemNameTaken)
        val entry = existing?.entry ?: JsonObject(emptyMap())
        val map = entry.toMutableMap()
        fun MutableMap<String, JsonElement>.optional(field: String) {
            val value = this@McpHostDraft[field].trim()
            if (value.isEmpty()) remove(field) else put(field, JsonPrimitive(value))
        }
        fun MutableMap<String, JsonElement>.duration(field: String) {
            val value = number(field, s)
            if (value != null) put(field, value) else remove(field)
        }
        fun pairs(field: String, separator: String): JsonObject {
            val text = this[field]
            if (text == entry.lines(field, separator)) return entry.sub(field)
            return buildJsonObject {
                for (line in text.lines().filter { it.isNotBlank() }) {
                    val at = line.indexOf(separator.first())
                    val k = if (at > 0) line.substring(0, at).trim() else ""
                    if (k.isEmpty()) problem(s.mcpProblemRowKeyMissing)
                    if (!validEngineKey(k) || k == "__jsExpr") problem(s.mcpProblemRowKeyReserved)
                    val v = line.substring(at + 1)
                    put(k, if (field == "headers") v.trim() else v)
                }
            }
        }
        map["enabled"] = JsonPrimitive(enabled)
        if (http) {
            map.keys.removeAll(setOf("args", "env", "command", "cwd"))
            map["transport"] = JsonPrimitive("streamable-http")
            val url = this["url"].trim()
            if (url.isEmpty()) problem(s.mcpUrlRequired)
            if (url != entry["url"].textValue() && !url.contains("\${")) {
                val uri = runCatching { URI(url) }.getOrNull()
                if (uri?.scheme?.lowercase() !in setOf("http", "https") || uri?.host.isNullOrEmpty()) problem(s.mcpProblemUrlInvalid)
            }
            map["url"] = JsonPrimitive(url)
            val headers = pairs("headers", ": ")
            map["headers"] = headers
            if (oauth) {
                if (headers.keys.any { it.equals("authorization", true) }) problem(s.mcpProblemAuthorizationHeader)
                val options = entry.sub("oauth").toMutableMap()
                if ("credentialKey" !in options) options["credentialKey"] = JsonPrimitive("mcp-client/$key")
                options.optional("clientId")
                options.optional("scope")
                oauthTimeouts.forEach { options.duration(it) }
                map["oauth"] = JsonObject(options)
            } else map.remove("oauth")
        } else {
            map.keys.removeAll(setOf("url", "oauth", "headers"))
            map["transport"] = JsonPrimitive("stdio")
            val command = this["command"].trim()
            if (command.isEmpty()) problem(s.mcpCommandRequired)
            map["command"] = JsonPrimitive(command)
            map["args"] = if (this["args"] == entry.args()) entry["args"] as? JsonArray ?: JsonArray(emptyList())
                else JsonArray(this["args"].lines().filter { it.isNotEmpty() }.map(::JsonPrimitive))
            map["env"] = pairs("env", "=")
            map.optional("cwd")
        }
        map["toolLoading"] = JsonPrimitive(if (onDemand) "on-demand" else "eager")
        timeouts.forEach { map.duration(it) }
        val retry = entry.sub("reconnect").toMutableMap()
        retry["enabled"] = JsonPrimitive(reconnect)
        reconnectTimes.forEach { retry.duration(it) }
        retry.duration("maxAttempts")
        if ((retry["initialDelayMs"].presetNumber() ?: 500) > (retry["maxDelayMs"].presetNumber() ?: 30000))
            problem(s.mcpReconnectOrder)
        map["reconnect"] = JsonObject(retry)
        return JsonObject(map)
    }

    companion object {
        val timeouts = listOf("toolCallTimeoutMs", "startupTimeoutMs", "closeTimeoutMs")
        val oauthTimeouts = listOf("requestTimeoutMs", "authorizationTimeoutMs")
        val reconnectTimes = listOf("initialDelayMs", "maxDelayMs")
        fun from(row: McpHostServer?): McpHostDraft {
            val entry = row?.entry ?: return McpHostDraft()
            val retry = entry.sub("reconnect")
            val oauth = entry.sub("oauth")
            val values = mutableMapOf(
                "url" to entry["url"].textValue().orEmpty(), "headers" to entry.lines("headers", ": "),
                "command" to entry["command"].textValue().orEmpty(), "env" to entry.lines("env", "="),
                "args" to entry.args(), "cwd" to entry["cwd"].textValue().orEmpty(),
                "clientId" to oauth["clientId"].textValue().orEmpty(), "scope" to oauth["scope"].textValue().orEmpty(),
                "maxAttempts" to retry["maxAttempts"].presetNumber()?.toString().orEmpty(),
            )
            fun readTimes(map: JsonObject, keys: List<String>) {
                for (key in keys) map[key].presetNumber()?.let {
                    values[key] = if (it % 1000 == 0L) (it / 1000).toString() else (it / 1000.0).toString()
                }
            }
            readTimes(entry, timeouts)
            readTimes(retry, reconnectTimes)
            readTimes(oauth, oauthTimeouts)
            return McpHostDraft(row.name, entry["transport"].textValue() == "streamable-http", row.enabled,
                entry["oauth"] is JsonObject, entry["toolLoading"].textValue() == "on-demand",
                retry["enabled"].boolValue() != false, values)
        }
    }
}
