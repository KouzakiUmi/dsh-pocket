package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import java.net.URI
import kotlin.time.Duration.Companion.minutes
import kotlinx.serialization.json.*

internal data class ChannelSummary(
    val id: String,
    val name: String,
    val endpoints: Map<String, String>,
    val models: List<String>,
    val uses: Set<String>,
    val fits: Set<String>,
    val hasKey: Boolean,
)

internal data class ChannelDirectory(val rows: List<ChannelSummary>, val targets: Map<String, String>)

private fun JsonObject.textField(key: String) =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.names(key: String) = (this[key] as? JsonArray).orEmpty().mapNotNull {
    (it as? JsonPrimitive)?.takeIf { field -> field.isString }?.content
}

/** Never bind a credential or a raw backend payload to the screen state. */
internal class ModelRoutes(private val channel: AgentChannel) {
    private fun invalid(): Nothing = throw DshProtocolException("Unexpected channel response")

    suspend fun load(): ChannelDirectory {
        val data = channel.request("channels", buildJsonObject {}) as? JsonObject ?: invalid()
        val rows = (data["channels"] as? JsonArray ?: invalid()).map { item ->
            val row = item as? JsonObject ?: invalid()
            val id = row.textField("id")?.takeIf { it.isNotBlank() } ?: invalid()
            val endpoints = (row["endpoints"] as? JsonObject).orEmpty().mapValues { (_, value) ->
                (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid()
            }
            ChannelSummary(id, row.textField("name").orEmpty().ifBlank { id }, endpoints,
                row.names("models"), row.names("uses").toSet(), row.names("fits").toSet(),
                (row["hasKey"] as? JsonPrimitive)?.booleanOrNull ?: !row.textField("keyTail").isNullOrEmpty())
        }
        if (rows.distinctBy { it.id }.size != rows.size) invalid()
        val targets = buildMap {
            for (entry in (data["targets"] as? JsonArray).orEmpty()) {
                val target = entry as? JsonObject ?: continue
                val backend = target.textField("backend") ?: target.textField("id") ?: continue
                if (backend.isNotBlank() && backend != "acp:gemini") {
                    put(backend, target.textField("label").orEmpty().ifBlank { backend })
                }
            }
        }
        return ChannelDirectory(rows, targets)
    }

    suspend fun assign(row: ChannelSummary, backend: String, enabled: Boolean): ChannelDirectory {
        require(backend != "acp:gemini" && backend.isNotBlank())
        require(if (enabled) backend in row.fits && backend !in row.uses else backend in row.uses)
        channel.request("channel-use", buildJsonObject {
            put("channelId", row.id)
            put("backend", backend)
            put("on", enabled)
            put("restartLive", false)
        }, 2.minutes)
        val result = load()
        val updated = result.rows.singleOrNull { it.id == row.id } ?: invalid()
        if ((backend in updated.uses) != enabled) invalid()
        return result
    }

    suspend fun save(old: ChannelSummary?, name: String, endpoints: Map<String, String>, models: List<String>,
                     key: String): ChannelDirectory {
        require(name.isNotBlank() && endpoints.isNotEmpty() && models.isNotEmpty() && models.none { it.isBlank() })
        require(old?.hasKey == true || key.isNotBlank())
        for ((protocol, url) in endpoints) {
            require(protocol in setOf("openai", "anthropic", "responses", "gemini"))
            if (protocol == "gemini" && url.isBlank()) continue
            val uri = URI(url)
            require(uri.host != null && uri.userInfo == null && uri.fragment == null && uri.query == null)
            require(uri.scheme == "https" || (uri.scheme == "http" && uri.host in setOf("127.0.0.1", "localhost", "[::1]")))
        }
        // Replacing a route's address must not forward a saved credential to another origin.
        if (old != null && old.endpoints != endpoints) require(key.isNotBlank())
        val data = channel.request("channel-save", buildJsonObject {
            if (old != null) put("channelId", old.id)
            put("name", name.trim())
            putJsonObject("endpoints") { endpoints.forEach { (k, v) -> put(k, v) } }
            putJsonArray("models") { models.distinct().forEach { add(it) } }
            if (key.isNotBlank()) put("key", key)
        }, 2.minutes) as? JsonObject ?: invalid()
        val id = (data["channel"] as? JsonObject)?.textField("id") ?: invalid()
        if (old != null && id != old.id) invalid()
        val result = load()
        val stored = result.rows.singleOrNull { it.id == id } ?: invalid()
        if (stored.name != name.trim() || stored.models != models.distinct() || stored.endpoints != endpoints) invalid()
        return result
    }
}
