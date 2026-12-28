package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.net.URI
import kotlinx.serialization.json.*

internal val agentKeyBackends = setOf("claude", "codex", "acp:agy", "acp:pi")
internal val endpointProtocols = linkedMapOf(
    ProviderProtocol.Completions.id to "OpenAI",
    ProviderProtocol.Responses.id to "OpenAI Responses",
    ProviderProtocol.Anthropic.id to "Anthropic",
    "google-generative-ai" to "Gemini",
)

internal class AgentKeyPreset(val name: String, val url: String = "", val model: String = "")

internal fun agentKeyPresets(backend: String) = when (backend) {
    "claude" -> listOf(
        AgentKeyPreset("Anthropic", "https://api.anthropic.com"),
        AgentKeyPreset("DeepSeek", "https://api.deepseek.com/anthropic", "deepseek-flash[1m]"),
        AgentKeyPreset("Kimi", "https://api.moonshot.cn/anthropic", "kimi-k3[1m]"),
        AgentKeyPreset("智谱 GLM", "https://open.bigmodel.cn/api/anthropic", "glm-5.4[1m]"),
    )
    "codex" -> listOf(AgentKeyPreset("OpenAI", "https://api.openai.com/v1"))
    "acp:agy" -> listOf(AgentKeyPreset("Gemini"))
    else -> emptyList()
}

/** Only the masked last four characters can be carried forward to a menu or editor. */
internal class AgentKeyRow(val id: String, val name: String, data: JsonObject) {
    val tail = data.text("keyTail")?.takeLast(4)?.takeIf { it.isNotBlank() }
    val url = data.text("baseUrl").orEmpty()
    val api = data.text("api")
    val model = data.text("model").orEmpty()
    val detail = listOfNotNull(tail?.let { "API Key …$it" } ?: "API Key",
        model.substringBeforeLast('[').trim().takeIf { it.isNotEmpty() }).joinToString(" · ")
}

internal class AgentKeys(data: JsonObject) {
    val active = data.text("active")
    val rows = (data["keys"] as? JsonArray).orEmpty().mapNotNull {
        val row = it as? JsonObject ?: return@mapNotNull null
        val id = row.text("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        AgentKeyRow(id, row.text("name")?.takeIf { it.isNotBlank() } ?: id, row)
    }
    fun owns(row: AgentKeyRow) = rows.singleOrNull { it.id == row.id } === row
    fun hasActiveKey() = active != null && rows.singleOrNull { it.id == active } != null
}

/** Backend-scoped API keys are managed only by the authenticated Host. */
internal class AgentKeyStore(
    private val channel: AgentChannel, private val backend: String, private val current: () -> Boolean,
) {
    private var snapshot: AgentKeys? = null
    private var busy = false

    private suspend fun request(op: String, args: JsonObjectBuilder.() -> Unit): AgentKeys {
        check(!busy && current() && backend in agentKeyBackends)
        busy = true
        try {
            val result = channel.request(op, buildJsonObject {
                put("backend", backend)
                args()
            }) as? JsonObject ?: throw DshProtocolException("Invalid Agent keys response")
            check(current() && result.text("backend") == backend && result["keys"] is JsonArray)
            return AgentKeys(result).also { snapshot = it }
        } finally {
            busy = false
        }
    }

    suspend fun load() = request("api-keys") {}

    suspend fun use(keys: AgentKeys, row: AgentKeyRow?): AgentKeys {
        check(snapshot === keys && backend != "acp:pi" && (row == null || keys.owns(row)))
        return request("api-key-use") { put("keyId", row?.id) }
    }

    suspend fun remove(keys: AgentKeys, row: AgentKeyRow): AgentKeys {
        check(snapshot === keys && keys.owns(row))
        return request("api-key-remove") { put("keyId", row.id) }
    }

    suspend fun save(
        keys: AgentKeys, name: String, url: String, secret: String, model: String, api: String,
    ): AgentKeys {
        check(snapshot === keys)
        val key = normalizeProviderKey(secret, required = true)
        val base = url.trim()
        val endpoint = backend == "acp:pi"
        val keyOnly = backend == "acp:agy"
        if (!keyOnly) {
            // The Agent adapter checks the exact URL. Validate but keep its path, including /v1.
            ProviderProtocol.Responses.normalize(base)
        }
        if (endpoint) require(model.isNotBlank() && api in endpointProtocols)
        val label = name.trim().ifEmpty { if (keyOnly) "Gemini" else URI(base).host }
        return request("api-key-save") {
            put("name", label)
            put("key", key)
            if (!keyOnly) {
                put("baseUrl", base)
                if (model.isNotBlank()) put("model", model.trim())
                if (endpoint) put("api", api)
            }
        }
    }
}
