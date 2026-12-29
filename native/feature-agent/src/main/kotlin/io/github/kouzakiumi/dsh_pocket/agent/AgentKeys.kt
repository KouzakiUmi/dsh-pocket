package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.net.URI
import java.security.MessageDigest
import java.text.Normalizer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

// An equivalent carrier may represent a new login. Never attach a previous editor to it.
internal class AgentCredentialOwner(private val identity: Any) {
    override fun equals(other: Any?) = other is AgentCredentialOwner && identity === other.identity
    override fun hashCode() = System.identityHashCode(identity)
}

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

// The Host uses the name to derive the storage id. Editing a custom entry on an
// official URL must not silently create or overwrite the official preset.
internal fun List<AgentKeyPreset>.initialPreset(existing: AgentKeyRow?) =
    if (existing == null) firstOrNull() else firstOrNull {
        it.name == existing.name && it.url.trimEnd('/') == existing.url.trimEnd('/')
    }

internal fun agentKeyName(name: String, url: String, keyOnly: Boolean): String =
    name.trim().ifEmpty { if (keyOnly) "Gemini" else runCatching { URI(url.trim()).host }.getOrNull().orEmpty() }

// Mirrors channelProfileSlug in the Host backend. Two different display names can overwrite
// one another, including names with different punctuation or non-ASCII suffixes.
private val keySeparators = Regex("[^a-z0-9]+")
internal fun agentKeyId(name: String): String {
    val value = name.trim()
    val slug = value.lowercase().replace(keySeparators, "-").trim('-')
    if (slug.isNotEmpty()) return slug
    val bytes = Normalizer.normalize(value, Normalizer.Form.NFC).toByteArray()
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return "channel-" + digest.take(4).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

internal fun agentEndpointHost(url: String): String? = runCatching { URI(url.trim()) }.getOrNull()
    ?.takeIf { it.scheme?.lowercase() in setOf("http", "https") && it.host != null }
    ?.let { if (it.port >= 0) "${it.host}:${it.port}" else it.host }

internal fun agentCredentialLabel(raw: String?): String? = raw?.trim()
    ?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
    ?.let { if ("://" in it) agentEndpointHost(it) else it }

/** Only the masked last four characters can be carried forward to a menu or editor. */
internal class AgentKeyRow(val id: String, val name: String, data: JsonObject) {
    val tail = data.text("keyTail")?.takeLast(4)?.takeIf { it.length == 4 && it.all { c -> c in '!'..'~' } }
    val url = data.text("baseUrl").orEmpty()
    val api = data.text("api")
    val model = data.text("model").orEmpty()
    val displayName = agentCredentialLabel(name) ?: "API Key"
    val displayModel = model.takeUnless { "://" in it }.orEmpty()
    val keyLabel = tail?.let { "API Key …$it" } ?: "API Key"
    // Paths, query parameters and user info can carry credentials. Only identify the destination.
    val endpointHost = agentEndpointHost(url)
    val detail = listOfNotNull(keyLabel, displayModel.split(',').map { it.trim().removeSuffix("[1m]").trim() }
        .filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }).joinToString(" · ")
    fun sameEntry(other: AgentKeyRow?) = other != null && id == other.id && name == other.name &&
        url == other.url && tail == other.tail && api == other.api && model == other.model
}

internal class AgentKeys(data: JsonObject) {
    val active = data.text("active")
    val rows = (data["keys"] as? JsonArray).orEmpty().mapNotNull {
        val row = it as? JsonObject ?: return@mapNotNull null
        val id = row.text("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        AgentKeyRow(id, row.text("name")?.takeIf { it.isNotBlank() } ?: id, row)
    }
    private val byId = rows.associateBy { it.id }
    val complete = (data["keys"] as? JsonArray)?.size == rows.size && byId.size == rows.size &&
        (data["active"] == null || data["active"] == JsonNull || (active != null && active in byId))
    fun owns(row: AgentKeyRow) = complete && byId[row.id] === row
    val activeRow get() = if (complete && active != null) byId[active] else null
    fun hasActiveKey() = activeRow != null
    fun sameRoster(other: AgentKeys) = complete && other.complete && active == other.active &&
        rows.size == other.rows.size && rows.all { it.sameEntry(other.byId[it.id]) }

    fun canSave(name: String, replacing: AgentKeyRow?): Boolean {
        if (!complete || name.length > 128 || agentCredentialLabel(name) != name) return false
        val id = agentKeyId(name)
        if (replacing != null && (!owns(replacing) || replacing.id != id || replacing.name != name)) return false
        return byId[id] === replacing && rows.none { it !== replacing && it.name == name }
    }

    fun newName(preset: AgentKeyPreset?): String {
        val base = preset?.name ?: return ""
        if (!complete || base.isBlank() || base.length > 128) return ""
        return (1..(rows.size * 2 + 1)).asSequence()
            .map { if (it == 1) base else "$base $it" }
            .firstOrNull { canSave(it, null) }.orEmpty()
    }
}

/** Backend-scoped API keys are managed only by the authenticated Host. */
internal class AgentKeyStore(
    private val channel: AgentChannel, private val backend: String,
    private val defaults: AgentModeDefaults? = null, private val current: () -> Boolean,
) {
    private var snapshot: AgentKeys? = null
    private var busy = false

    private suspend fun request(op: String, args: JsonObjectBuilder.() -> Unit): AgentKeys {
        currentCoroutineContext().ensureActive()
        check(!busy && current() && backend in agentKeyBackends)
        snapshot = null
        busy = true
        try {
            val result = channel.request(op, buildJsonObject {
                put("backend", backend)
                args()
            }) as? JsonObject ?: throw DshProtocolException("Invalid Agent keys response")
            currentCoroutineContext().ensureActive()
            check(current() && result.text("backend") == backend && result["keys"] is JsonArray)
            if (op == "api-key-use") check("active" in result)
            return AgentKeys(result).also {
                check(it.complete)
                snapshot = it
            }
        } finally {
            busy = false
        }
    }

    suspend fun load() = readWhenReady(current) { request("api-keys") {} }

    // The API has no conditional writes. Re-read only metadata immediately before a write.
    // A changed roster or uncertain acknowledgement requires a fresh user choice, never a replay.
    private suspend fun verify(keys: AgentKeys) {
        check(snapshot === keys && keys.complete)
        check(keys.sameRoster(request("api-keys") {}))
    }

    suspend fun use(keys: AgentKeys, row: AgentKeyRow?): AgentKeys {
        check(backend != "acp:pi" && (row == null || keys.owns(row)))
        verify(keys)
        val result = request("api-key-use") { put("keyId", row?.id) }
        check(result.active == row?.id && (row == null || row.sameEntry(result.activeRow)))
        return result
    }

    suspend fun remove(keys: AgentKeys, row: AgentKeyRow): AgentKeys {
        check(keys.owns(row))
        verify(keys)
        val result = request("api-key-remove") { put("keyId", row.id) }
        check(result.rows.none { it.id == row.id })
        if (backend == "acp:pi") {
            defaults?.reconcilePi("dsh-go-${row.id}", emptySet(), emptySet()) { snapshot === result && current() }
        }
        return result
    }

    suspend fun save(
        keys: AgentKeys, name: String, url: String, secret: String, model: String, api: String,
        replacing: AgentKeyRow? = null,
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
        if (endpoint) require(model.split(',').any { it.isNotBlank() } && api in endpointProtocols)
        val label = agentKeyName(name, base, keyOnly)
        require(keys.canSave(label, replacing))
        if (label == key || model.trim() == key || "://" in model) throw ProviderFailure(ProviderIssue.KeyInvalid)
        verify(keys)
        val result = request("api-key-save") {
            put("name", label)
            put("key", key)
            if (!keyOnly) {
                put("baseUrl", base)
                if (model.isNotBlank()) put("model", model.trim())
                if (endpoint) put("api", api)
            }
        }
        val saved = checkNotNull(result.rows.singleOrNull { it.name == label })
        check(saved.id == agentKeyId(label))
        if (saved.tail != null) check(saved.tail == key.takeLast(4))
        if (!keyOnly && saved.url.isNotBlank()) {
            fun URI.effectivePort() = if (port >= 0) port else if (scheme.equals("https", true)) 443 else 80
            val expected = checkNotNull(runCatching { URI(base) }.getOrNull())
            val actual = checkNotNull(runCatching { URI(saved.url) }.getOrNull())
            check(expected.host.equals(actual.host, ignoreCase = true) && expected.scheme.equals(actual.scheme, ignoreCase = true))
            check(expected.effectivePort() == actual.effectivePort())
        }
        if (endpoint) {
            check(saved.api == null || saved.api == api)
            fun ids(raw: String) = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            check(ids(saved.model) == ids(model))
            if (replacing != null) {
                val provider = "dsh-go-${saved.id}"
                val keep = ids(saved.model).mapTo(mutableSetOf()) { "$provider/$it" }
                defaults?.reconcilePi(provider, keep, keep) { snapshot === result && current() }
            }
        } else check(result.activeRow === saved)
        return result
    }
}
