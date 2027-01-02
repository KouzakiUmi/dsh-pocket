package io.github.kouzakiumi.dsh_pocket.phoneui

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.net.URI
import java.security.MessageDigest
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The UI never receives a key, custom header or raw settings document. */
class PhoneOperatorChoice internal constructor(
    val provider: String, val model: String, val label: String, val destination: String,
    internal val owner: Any, internal val version: String,
) {
    fun preference() = buildJsonObject { put("provider", provider); put("model", model) }.toString()
}

internal fun JsonObject.opText(field: String) = (this[field] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.section(name: String): JsonObject? = (this["namespaces"] as? JsonArray)
    ?.filterIsInstance<JsonObject>()?.singleOrNull { it.opText("ns") == name }?.get("value") as? JsonObject

private fun digest(text: String) = MessageDigest.getInstance("SHA-256")
    .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

private fun safeKey(key: String) = key.length in 1..8192 && key.all { it.code in 33..126 }
private val modelRoute = Regex("[a-z][a-z0-9]*(?:-[a-z0-9]+)*")

/** A direct operator may use only a destination bound at the time the key
 * was stored. This matches DeviceProviderKeys.save and the old encrypted vault. */
internal class OperatorTarget(
    val endpoint: String,
    val protocol: ProviderProtocol,
    val key: String,
    val headers: Map<String, String>,
    val profile: JsonObject,
) {
    val version = digest(endpoint + "\n" + protocol.id + "\n" + digest(key) + "\n" + profile.toString())

    companion object {
        fun official(settings: JsonObject, absent: Boolean, stored: String?): OperatorTarget? {
            val key = stored?.trim()?.takeIf(::safeKey) ?: return null
            if ("apiKeyEnv" in settings && settings["apiKeyEnv"] != JsonNull &&
                settings.opText("apiKeyEnv") != "DEEPSEEK_API_KEY") return null
            if ("baseURL" !in settings || settings["baseURL"] == JsonNull) {
                if (!absent) return null
            } else if (settings.opText("baseURL") !in setOf(
                    "https://api.deepseek.com/anthropic", "https://api.deepseek.com/anthropic/",
                    "https://api.deepseek.com/anthropic/v1", "https://api.deepseek.com/anthropic/v1/",
                )) return null
            return OperatorTarget("https://api.deepseek.com/anthropic/v1/messages", ProviderProtocol.Anthropic,
                key, emptyMap(), JsonObject(emptyMap()))
        }

        fun custom(profile: JsonObject, key: String?, binding: JsonObject?): OperatorTarget? {
            if (key == null || !safeKey(key) || binding == null) return null
            val protocol = ProviderProtocol.entries.singleOrNull { it.id == profile.opText("api") } ?: return null
            // pi-ai handles Gemini sessions. The phone operator has no generateContent transport.
            if (protocol == ProviderProtocol.Gemini) return null
            val ref = profile.opText("apiKeyEnv")?.takeIf { it.isNotBlank() } ?: return null
            val base = profile.opText("baseURL")?.trimEnd('/') ?: return null
            val uri = runCatching { URI(base) }.getOrNull() ?: return null
            if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.rawQuery != null ||
                uri.rawFragment != null || uri.rawUserInfo != null || uri.normalize() != uri ||
                uri.port !in -1..65535 || uri.port == 0) return null
            val suffix = protocol.suffix
            val endpoint = when {
                uri.rawPath.endsWith(suffix) -> base
                protocol == ProviderProtocol.Anthropic && uri.rawPath.endsWith("/v1") -> "$base/messages"
                else -> base + suffix
            }
            if (endpoint.toHttpUrlOrNull()?.toString() != endpoint) return null
            if (binding.opText("api") != protocol.id || binding.opText("keyRef") != ref ||
                binding.opText("endpoint") != endpoint || binding.opText("digest") != digest(key)) return null
            val headers = sortedMapOf<String, String>()
            val raw = profile["headers"]
            if (raw != null && raw !is JsonObject) return null
            for ((name, value) in (raw as? JsonObject).orEmpty()) {
                val header = name.lowercase()
                val input = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
                if (header in headers || !header.matches(Regex("[a-z0-9-]{1,128}")) || header in setOf(
                        "host", "connection", "transfer-encoding", "content-length", "cookie", "authorization",
                        "x-api-key", "proxy-authorization", "upgrade", "accept", "content-type", "anthropic-version",
                    ) || input.length > 4096 || input.any { it.code !in 32..126 }) return null
                headers[header] = input
            }
            val normalized = JsonObject(headers.mapValues { JsonPrimitive(it.value) }).toString()
            if (binding.opText("headersDigest") != digest(normalized)) return null
            return OperatorTarget(endpoint, protocol, key, headers, profile)
        }
    }
}

/** A catalog instance belongs to the shell's exact managed login and selected main chat. */
class PhoneOperatorCatalog(
    private val carrier: DshCarrier, private val session: String,
    private val vault: SecretStore, private val current: () -> Boolean,
) {
    private val identity = Any()
    private suspend fun verify() {
        currentCoroutineContext().ensureActive()
        check(current() && session.isNotBlank() && carrier.kind == "http")
    }

    private suspend fun rpc(method: String, args: JsonObject = JsonObject(emptyMap())): JsonObject {
        val value = try {
            carrier.settingsRpc(method, args, 10.seconds, readyWhile = current) {
                verify()
                check(carrier.allowsEndpoint(method))
            }
        } catch (_: DshRemoteException) {
            error("Operator catalog unavailable")
        }
        verify()
        return value as? JsonObject ?: error("Operator catalog unavailable")
    }

    private suspend fun resolve(only: String?): List<PhoneOperatorModel> {
        verify()
        val preferred = only?.let { Json.parseToJsonElement(it).jsonObject }
        val directory = SessionDirectory.from(carrier) { verify() }
        check(carrier.allowsEndpoint("session/projections") && readWhenReady(current) { directory.projections(session) } != null)
        verify()
        check(carrier.allowsEndpoint("models/catalog"))
        val listed = readWhenReady(current) { directory.listModels() }.models
        val settings = rpc("settings/describe")
        val providers = settings.section("llm-pi-ai")?.get("providers") as? JsonObject
        val result = mutableListOf<PhoneOperatorModel>()
        for ((provider, rows) in listed.groupBy { it.provider }) {
            if (preferred != null && preferred.opText("provider") != provider) continue
            if (!modelRoute.matches(provider) || rows.distinctBy { it.id }.size != rows.size) continue
            verify()
            val official = provider == "deepseek-official"
            val target = if (official) {
                val config = settings.section("llm-deepseek") ?: continue
                val key = vault.read("deepseek_api_key") ?: continue
                val absent = if ("baseURL" !in config || config["baseURL"] == JsonNull) {
                    if (!carrier.allowsEndpoint("credentials/describe")) continue
                    val values = rpc("credentials/describe", buildJsonObject {
                        putJsonArray("refs") { add("DEEPSEEK_BASE_URL") }
                    })
                    (values["DEEPSEEK_BASE_URL"] as? JsonObject)?.get("configured") == JsonPrimitive(false)
                } else false
                OperatorTarget.official(config, absent, key)
            } else {
                val profile = providers?.get(provider) as? JsonObject ?: continue
                if (profile.opText("apiKeyEnv").isNullOrBlank() || profile["models"] !is JsonArray) continue
                val record = vault.read("phone_operator_binding_$provider") ?: continue
                val binding = runCatching { Json.parseToJsonElement(record) as? JsonObject }.getOrNull() ?: continue
                OperatorTarget.custom(profile, vault.read("provider_key_$provider"), binding)
            } ?: continue
            verify()
            val declared = (target.profile["models"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                .groupBy { it.opText("id") }
            for (model in rows) {
                if (preferred != null && preferred.opText("model") != model.id) continue
                if (model.id.isBlank() || model.id.length > 256 || model.id.any(Char::isISOControl) ||
                    target.key in model.id || target.key in model.name) continue
                val spec = if (official) JsonObject(emptyMap())
                    else declared[model.id]?.singleOrNull() ?: continue
                val options = operatorOptions(target, model, spec) ?: continue
                val version = digest(target.version + "\n" + model.id + "\n" + options.toString())
                val choice = PhoneOperatorChoice(provider, model.id, model.name.take(160),
                    URI(target.endpoint).rawAuthority, identity, version)
                result += PhoneOperatorModel(choice, target, options)
            }
        }
        verify()
        return result
    }

    suspend fun choices() = resolve(null).map { it.choice }

    suspend fun validate(choice: PhoneOperatorChoice): Boolean =
        choice.owner === identity && resolve(choice.preference()).singleOrNull()?.choice?.version == choice.version

    suspend fun selected(preference: String): PhoneOperatorModel = resolve(preference).single()
}
