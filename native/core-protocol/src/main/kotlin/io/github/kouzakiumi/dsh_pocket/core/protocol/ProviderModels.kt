package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import java.net.URI
import kotlinx.serialization.json.*

/** Stable identifiers used by llm-pi-ai, independent of the Agent channel backend. */
enum class ProviderProtocol(val id: String, val suffix: String) {
    Completions("openai-completions", "/chat/completions"),
    Responses("openai-responses", "/responses"),
    Anthropic("anthropic-messages", "/v1/messages"),
    Gemini("google-generative-ai", "/models");

    val levels: List<String>
        get() = if (this == Gemini) listOf("minimal", "low", "medium", "high", "xhigh") else providerEfforts

    fun normalize(raw: String): String {
        val url = raw.trim().trimEnd('/')
        if (url.isEmpty()) failProvider(ProviderIssue.UrlRequired)
        val uri = runCatching { URI(url) }.getOrNull() ?: failProvider(ProviderIssue.UrlInvalid)
        if (uri.scheme?.lowercase() !in setOf("https", "http") || uri.host.isNullOrEmpty() ||
            uri.rawUserInfo != null || uri.port !in -1..65535 || uri.port == 0 || uri.rawAuthority.endsWith(':')
        ) failProvider(ProviderIssue.UrlInvalid)
        if (uri.rawQuery != null || uri.rawFragment != null) failProvider(ProviderIssue.UrlSuffix)
        val path = uri.rawPath.orEmpty()
        val end = when {
            path.endsWith(suffix, ignoreCase = true) -> suffix
            this == Anthropic && path.endsWith("/messages", ignoreCase = true) -> "/messages"
            this == Anthropic && path.endsWith("/v1") -> "/v1"
            else -> ""
        }
        return url.dropLast(end.length)
    }
}

enum class ProviderIssue {
    Unsupported, Offline, Malformed, Conflict, ReadOnly, Rejected, ConfirmFailed, KeyWrite, LocalWrite,
    UrlRequired, UrlInvalid, UrlSuffix, KeyRequired, KeyOnly, KeyQuotes, KeyInvalid, KeyLocked, KeyRejected,
    HeaderInvalid, HeaderValue, HeaderDuplicate, HeaderLocked, HeaderTarget, HeaderUnsupported,
    NoModels, InvalidModel, DuplicateModel, LevelRequired, InvalidTokens, DiscoveryEmpty, DiscoveryMissing,
    DiscoveryUnreadable, RateLimited, Unreachable, SelectionUnavailable, InheritedEffort, DefaultsUnconfirmed,
    Failed,
}

/** Neither backend messages nor source exceptions may carry keys into UI, logs or crash reports. */
class ProviderFailure(val issue: ProviderIssue, val savedRoute: String? = null) : Exception(issue.name)
internal fun failProvider(issue: ProviderIssue): Nothing = throw ProviderFailure(issue)

fun normalizeProviderKey(raw: String, required: Boolean): String {
    val key = raw.filterNot { it.isWhitespace() }
    if (required && key.isEmpty()) failProvider(ProviderIssue.KeyRequired)
    if (Regex("^[A-Z][A-Z0-9_]*=[^=]").containsMatchIn(key)) failProvider(ProviderIssue.KeyOnly)
    if (key.length > 1 && key.first() in "\"'`" && key.last() == key.first()) failProvider(ProviderIssue.KeyQuotes)
    if (key.any { it !in '!'..'~' }) failProvider(ProviderIssue.KeyInvalid)
    return key
}

internal val providerRoute = Regex("[a-z][a-z0-9]*(?:-[a-z0-9]+)*")
internal val providerRef = Regex("[A-Za-z_][A-Za-z0-9_]*")
internal fun providerKeyRef(id: String): String = id.uppercase().replace('-', '_') + "_API_KEY"
internal fun newProviderId(name: String, url: String, taken: Set<String>): String {
    fun slug(value: String) = Regex("[a-z0-9]+").findAll(value.lowercase()).joinToString("-") { it.value }
        .take(24).trimEnd('-')
    val stem = slug(name).ifBlank {
        val parts = URI(url).host.lowercase().split('.').filter { it.isNotBlank() }.toMutableList()
        if (parts.size > 1 && parts.last().any { !it.isDigit() }) parts.removeAt(parts.lastIndex)
        if (parts.size > 1 && parts.first() in setOf("api", "www")) parts.removeAt(0)
        slug(parts.joinToString("-")).ifBlank { "model" }
    }
    var id = "custom-$stem"
    var suffix = 2
    while (id in taken) id = "custom-$stem-${suffix++}"
    return id
}

/** null replacement keeps a field by name, without handing its value to Compose. */
data class ProviderHeader(val name: String, val replacement: String? = null) {
    val locked get() = name.trim().equals("user-agent", ignoreCase = true)
    override fun toString() = "ProviderHeader(redacted)"
}

internal fun resolveProviderHeaders(
    rows: List<ProviderHeader>,
    previous: JsonObject,
    sameTarget: Boolean,
): JsonObject? {
    // Unchanged headers stay server-side, including any engine-managed values.
    if (sameTarget && rows.all { it.replacement == null } && rows.map { it.name } == previous.keys.toList()) return null
    val seen = mutableSetOf<String>()
    val next = buildJsonObject {
        for (row in rows) {
            val name = row.name.trim()
            if (name.isEmpty() && row.replacement == "") continue
            if (!Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+").matches(name)) failProvider(ProviderIssue.HeaderInvalid)
            if (row.locked && row.replacement != null) failProvider(ProviderIssue.HeaderLocked)
            if (!seen.add(name.lowercase())) failProvider(ProviderIssue.HeaderDuplicate)
            val value = row.replacement ?: if (sameTarget) previous.text(name) ?: failProvider(ProviderIssue.Conflict)
                else failProvider(ProviderIssue.HeaderTarget)
            if (value.any { it != '\t' && (it.code < 32 || it.code == 127 || it.code > 255) }) {
                failProvider(ProviderIssue.HeaderValue)
            }
            put(name, value)
        }
    }
    if (previous.keys.any { it.equals("user-agent", true) && it !in next }) failProvider(ProviderIssue.HeaderLocked)
    return next.takeUnless { it == previous }
}

val providerEfforts = listOf("off", "minimal", "low", "medium", "high", "xhigh", "max")

data class ProviderModel(
    val id: String,
    val name: String? = null,
    val contextWindow: Int? = null,
    val maxTokens: Int? = null,
    val input: List<String>? = null,
    val efforts: Set<String> = emptySet(),
) {
    val label get() = name?.takeIf { it.isNotBlank() } ?: id

    init {
        if (id.isBlank() || id.any { it.isWhitespace() }) failProvider(ProviderIssue.InvalidModel)
        if ((contextWindow ?: 1) <= 0 || (maxTokens ?: 1) <= 0) failProvider(ProviderIssue.InvalidTokens)
        if (efforts.any { it !in providerEfforts } || efforts == setOf("off")) failProvider(ProviderIssue.LevelRequired)
    }

    fun forProtocol(protocol: ProviderProtocol) = if (protocol == ProviderProtocol.Gemini) {
        copy(efforts = efforts.intersect(protocol.levels))
    } else this

    /** Gemini has fixed effort names. Other adapters can preserve custom wire spellings. */
    internal fun encode(previous: JsonObject?, protocol: ProviderProtocol? = null): JsonObject = buildJsonObject {
        previous?.forEach { (key, value) ->
            if (key !in setOf("id", "name", "contextWindow", "maxTokens", "input", "reasoningEfforts")) put(key, value)
        }
        put("id", id)
        name?.takeIf { it.isNotBlank() }?.let { put("name", it) }
        contextWindow?.let { put("contextWindow", it) }
        maxTokens?.let { put("maxTokens", it) }
        input?.let { put("input", providerStrings(it)) }
        val old = previous?.get("reasoningEfforts")
        if (efforts.isNotEmpty()) {
            putJsonObject("reasoningEfforts") {
                for (level in providerEfforts) if (level in efforts) {
                    val custom = if (protocol == ProviderProtocol.Gemini) null else (old as? JsonObject)?.text(level)
                    put(level, custom?.let(::JsonPrimitive) ?: if (level == "off") JsonNull else JsonPrimitive(level))
                }
            }
        } else if (old != null) {
            // Drop malformed/unknown effort levels so one route cannot disable the entire adapter.
            put("reasoningEfforts", false)
        }
    }

    internal companion object {
        fun read(obj: JsonObject, discovered: Boolean = false): ProviderModel {
            val id = obj.text("id")?.trim() ?: failProvider(ProviderIssue.InvalidModel)
            val levels = if (discovered) emptySet() else obj.obj("reasoningEfforts").keys.intersect(providerEfforts)
            return ProviderModel(
                id, obj.text("name")?.takeUnless { discovered && it == id },
                obj.positive("contextWindow"), obj.positive("maxTokens"),
                obj.names(if (discovered) "inputModalities" else "input"),
                levels.takeIf { it.any { level -> level != "off" } }.orEmpty(),
            )
        }
    }
}

data class ProviderDraft(
    val name: String = "",
    val protocol: ProviderProtocol = ProviderProtocol.Completions,
    val baseUrl: String = "",
    val key: String = "",
    val models: List<ProviderModel> = emptyList(),
    val headers: List<ProviderHeader> = emptyList(),
) {
    override fun toString() = "ProviderDraft(protocol=$protocol, models=${models.size})"
}

data class ProviderCredential(val configured: Boolean, val writable: Boolean)
enum class ProviderHealth { Ready, MissingKey, Invalid, Inactive, Unknown }

data class ProviderProfile(
    val id: String,
    val name: String,
    val protocol: ProviderProtocol?,
    val baseUrl: String,
    val headerNames: List<String>,
    val models: List<ProviderModel>,
    val keyRequired: Boolean,
    val credential: ProviderCredential?,
    val health: ProviderHealth,
    val editable: Boolean,
    val removable: Boolean,
    val contextWindow: Int,
    val maxTokens: Int,
    val acceptsImages: Boolean,
    val removesKey: Boolean,
) {
    fun draft() = ProviderDraft(name, protocol ?: failProvider(ProviderIssue.ReadOnly), baseUrl,
        models = models, headers = headerNames.map { ProviderHeader(it) })
}

data class ProviderDefaults(
    val revision: Long,
    val selection: ModelSelection?,
    val remember: Boolean?,
    val inheritedEffort: Boolean,
    val writable: Boolean,
)

class ProviderSnapshot internal constructor(
    internal val owner: Any,
    internal val keyReferences: Map<String, String?>,
    val revision: Long?,
    val writable: Boolean,
    val profiles: List<ProviderProfile>,
    val deepSeek: ProviderCredential?,
    val defaults: ProviderDefaults?,
    val catalog: List<ModelInfo>?,
    val subscriptions: List<ProviderSubscription> = emptyList(),
    val supportsGemini: Boolean = false,
    val hasAuxiliarySettings: Boolean = false,
) {
    fun profile(id: String?) = profiles.singleOrNull { it.id == id }
}

data class ProviderDiscovery(val baseUrl: String, val models: List<ProviderModel>)

/** Only delivered to the optional device-local SecretStore sink, never retained by the screen. */
class ProviderKeyBinding(
    val route: String,
    val protocol: ProviderProtocol,
    val baseUrl: String,
    val ref: String,
    val key: String,
    val headers: Map<String, String>,
) {
    override fun toString() = "ProviderKeyBinding(redacted)"
}

internal fun JsonObject.text(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonObject.obj(key: String) = get(key) as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.positive(key: String) =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it > 0 }
internal fun JsonObject.names(key: String) = (get(key) as? JsonArray)?.mapNotNull {
    (it as? JsonPrimitive)?.takeIf { name -> name.isString }?.content
}
internal fun JsonObject.revision(): Long = (get("revision") as? JsonPrimitive)?.takeUnless { it.isString }
    ?.longOrNull?.takeIf { it >= 0 } ?: failProvider(ProviderIssue.Malformed)
internal fun providerStrings(items: Collection<String>) = JsonArray(items.map { JsonPrimitive(it) })
