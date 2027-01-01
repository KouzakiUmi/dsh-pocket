package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import java.net.URI
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

private const val namespace = "llm-pi-ai"
private const val deepSeekRef = "DEEPSEEK_API_KEY"
internal val subscriptionRoutes = setOf("openai-codex", "anthropic", "openai-siwc")

/** The caller supplies this write-only sink exclusively for a verified device-managed engine. */
interface ProviderLocalKeys {
    suspend fun save(binding: ProviderKeyBinding)
    suspend fun remove(route: String)
    suspend fun deepSeek(key: String?)
}

private fun providerIssue(error: Exception, headers: Boolean): ProviderIssue = when (error) {
    is ProviderFailure -> error.issue
    is DshHttpException -> if (headers && error.statusCode == 404) ProviderIssue.HeaderUnsupported else ProviderIssue.Offline
    is DshRemoteException -> when (error.code) {
        "settings/conflict" -> ProviderIssue.Conflict
        "settings/rejected" -> ProviderIssue.Rejected
        "credential/rejected" -> ProviderIssue.KeyLocked
        "gateway/method-not-found", "gateway/not-found", "remote/method-not-found",
        "gateway/service-unavailable", "gateway/method-unavailable", "gateway/definition-unavailable",
        "gateway/invocation-unavailable", "remote/unknown-method", "METHOD_NOT_ALLOWED" ->
            if (headers) ProviderIssue.HeaderUnsupported else ProviderIssue.Unsupported
        else -> when {
            "answered 401" in error.message || "answered 403" in error.message -> ProviderIssue.KeyRejected
            "answered 404" in error.message -> ProviderIssue.DiscoveryMissing
            "answered 429" in error.message -> ProviderIssue.RateLimited
            "did not answer with JSON" in error.message || "neither a \"data\" array" in error.message ->
                ProviderIssue.DiscoveryUnreadable
            "could not reach" in error.message -> ProviderIssue.Unreachable
            "llm-pi-ai:" in error.message -> ProviderIssue.Rejected
            else -> ProviderIssue.Failed
        }
    }
    is DshTransportException, is DshClosedException, is DshCarrierLostException -> ProviderIssue.Offline
    else -> ProviderIssue.Failed
}

/** Resolve just llm-pi-ai.providers.*.api. Hosts can use inline or referenced Schemastery nodes. */
private fun JsonObject.advertisesGemini(): Boolean {
    val refs = this["refs"] as? JsonObject
    var remaining = 1024
    fun resolve(address: JsonElement?): JsonObject? {
        var next = address
        repeat(9) {
            if (--remaining < 0) return null
            val node = next as? JsonObject ?: (next as? JsonPrimitive)?.let { refs?.get(it.content) as? JsonObject }
                ?: return null
            if (node.text("type") !in setOf("transform", "lazy")) return node
            next = node["inner"]
        }
        return null
    }
    fun fields(address: JsonElement?, depth: Int = 0): Map<String, JsonElement>? {
        if (depth > 8) return null
        val node = resolve(address) ?: return null
        if (node.text("type") == "object") return node["dict"] as? JsonObject
        if (node.text("type") != "intersect") return null
        val merged = mutableMapOf<String, JsonElement>()
        for (item in node["list"] as? JsonArray ?: return null) {
            merged.putAll(fields(item, depth + 1) ?: return null)
        }
        return merged
    }
    val root = if (refs == null) this else this["uid"]
    val providers = resolve(fields(root)?.get("providers")) ?: return false
    if (providers.text("type") != "dict") return false
    val api = resolve(fields(providers["inner"])?.get("api")) ?: return false
    if (api.text("type") == "const") return api.text("value") == ProviderProtocol.Gemini.id
    if (api.text("type") != "union") return false
    var found = false
    for (member in api["list"] as? JsonArray ?: return false) {
        val choice = resolve(member) ?: return false
        if (choice.text("type") != "const") return false
        if (choice.text("value") == ProviderProtocol.Gemini.id) found = true
    }
    return found
}

private class Settings(val sections: Map<String, JsonObject>, val writable: Boolean) {
    val section = sections[namespace]
    val supportsGemini = (section?.get("schema") as? JsonObject)?.advertisesGemini() == true
    val revision = section?.revision()
    val providers = section?.obj("value")?.obj("providers") ?: JsonObject(emptyMap())
    private val user = section?.obj("user")?.obj("providers").orEmpty()
    private val base = section?.obj("base")?.obj("providers").orEmpty()

    fun removable(id: String) = id in user && id !in base
    fun raw(id: String): JsonObject = providers[id] as? JsonObject ?: failProvider(ProviderIssue.Conflict)
    fun ref(id: String) = raw(id).text("apiKeyEnv")?.takeIf { it.isNotEmpty() }
    val references = providers.keys.associateWith { ref(it) }
    private val counts = references.values.filterNotNull().groupingBy { it }.eachCount()
    fun refs() = counts.keys
    fun managedRef(id: String, ref: String): Boolean {
        if (!providerRoute.matches(id) || ref == deepSeekRef || counts[ref] != 1 || references[id] != ref) return false
        val base = providerKeyRef(id)
        return ref == base || ref.matches(Regex("${base}_[0-9]+"))
    }

    fun profile(
        id: String,
        credentials: Map<String, ProviderCredential>,
        registered: Set<String>?,
        invalid: Set<String>,
    ): ProviderProfile? {
        val raw = raw(id)
        val ref = ref(id)
        if (id in subscriptionRoutes && ref == null) return null
        val credential = ref?.let { credentials[it] }
        val api = ProviderProtocol.entries.singleOrNull { it.id == raw.text("api") }
        val url = raw.text("baseURL")?.takeIf { value ->
            api != null && runCatching { api.normalize(value) }.isSuccess
        }.orEmpty()
        val models = (raw["models"] as? JsonArray).orEmpty()
        val entries = models.mapNotNull { value ->
            (value as? JsonObject)?.let { runCatching { ProviderModel.read(it) }.getOrNull() }
        }.distinctBy { it.id }
        val routeValid = providerRoute.matches(id)
        val healthyModels = entries.size == models.size
        val health = when {
            !healthyModels || id in invalid -> ProviderHealth.Invalid
            ref != null && credential == null -> ProviderHealth.Unknown
            ref != null && credential?.configured != true -> ProviderHealth.MissingKey
            registered != null && id !in registered -> ProviderHealth.Inactive
            else -> ProviderHealth.Ready
        }
        val headerNames = raw.obj("headers").keys.toList()
        return ProviderProfile(
            id, raw.text("displayName")?.takeIf { it.isNotBlank() } ?: id, api, url, headerNames, entries,
            keyRequired = ref != null, credential = credential, health = health,
            editable = routeValid && healthyModels && api != null && url.isNotEmpty() && entries.isNotEmpty() &&
                (api != ProviderProtocol.Gemini || supportsGemini),
            removable = routeValid && removable(id),
            contextWindow = raw.positive("defaultContextWindow") ?: 1_000_000,
            maxTokens = raw.positive("defaultMaxTokens") ?: 128_000,
            acceptsImages = "image" in raw.names("defaultInput").orEmpty(),
            removesKey = ref != null && managedRef(id, ref) && credential?.writable == true && credential.configured,
        )
    }
}

enum class ProviderEntry { List, EnterKey, Add }

data class ProviderSetup(val enterKey: Boolean, val add: Boolean)

/** One carrier per screen lifetime. No credential reads, raw error text, durable drafts or write retries. */
class ProviderApi(
    private val carrier: DshCarrier,
    private val localKeys: ProviderLocalKeys? = null,
    workOnly: Boolean = false,
) {
    internal val owner = Any()
    val subscriptions = ProviderSubscriptions(this, localKeys != null, workOnly)

    private fun requireOwner(snapshot: ProviderSnapshot) {
        if (snapshot.owner !== owner) failProvider(ProviderIssue.Conflict)
    }

    // The concurrent lookups (including subscriptions) inherit this guard only during load.
    // Preflight checks and confirmations outside a page load keep their original policy.
    private class PageRead(val current: () -> Boolean) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<PageRead>
    }

    internal suspend fun rpc(endpoint: String, args: JsonObject = JsonObject(emptyMap())): JsonElement? {
        currentCoroutineContext().ensureActive()
        val readyWhile = currentCoroutineContext()[PageRead]?.current
        val headers = endpoint == "llm/discoverModelsWithHeaders"
        try {
            val result = carrier.settingsRpc(endpoint, args, 30.seconds, readyWhile) {
                if (!carrier.allowsEndpoint(endpoint)) {
                    failProvider(if (headers) ProviderIssue.HeaderUnsupported else ProviderIssue.Unsupported)
                }
            }
            // Some bridges finish even after their coroutine has been retired.
            currentCoroutineContext().ensureActive()
            return result
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            failProvider(ProviderIssue.Offline)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (readyWhile != null && e is DshClosedException) throw e
            failProvider(providerIssue(e, headers))
        }
    }

    private suspend fun settings(): Settings {
        val value = rpc("settings/describe") as? JsonObject ?: failProvider(ProviderIssue.Malformed)
        val sections = value["namespaces"] as? JsonArray ?: failProvider(ProviderIssue.Malformed)
        val data = sections.filterIsInstance<JsonObject>().filter {
            it.text("ns") in setOf(namespace, defaultProviderNamespace, "auxiliary-model")
        }
        val map = data.associateBy { it.text("ns")!! }
        val section = map[namespace]
        if (map.size != data.size || (section != null && (section["value"] !is JsonObject ||
                section.obj("value")["providers"]?.let { it !is JsonObject } == true))) {
            failProvider(ProviderIssue.Malformed)
        }
        val writable = value["writable"]?.let { it == JsonPrimitive(true) } ?: true
        return Settings(map, writable && carrier.allowsEndpoint("settings/mutate"))
    }

    private suspend fun credentials(refs: Set<String>): Map<String, ProviderCredential> {
        val data = rpc("credentials/describe", buildJsonObject {
            put("refs", providerStrings(refs.filter(providerRef::matches)))
        }) as? JsonObject ?: failProvider(ProviderIssue.Malformed)
        return data.filterKeys { it in refs }.mapValues { (_, field) ->
            val row = field as? JsonObject ?: failProvider(ProviderIssue.Malformed)
            ProviderCredential(row["configured"] == JsonPrimitive(true),
                (row["configured"] == JsonPrimitive(true) || row["configured"] == JsonPrimitive(false)) &&
                    row["writable"] == JsonPrimitive(true) && row.text("source") != "env")
        }
    }

    /**
     * Login-time repair for a verified managed engine. The caller owns the local vault.
     * A null route denotes the DeepSeek key. Never pull a secret for a configured, shared,
     * unrecognised or locked reference. Each write has its own identity and status recheck.
     */
    suspend fun restoreLocalKeys(
        current: () -> Boolean,
        read: suspend (route: String?) -> String?,
        matches: suspend (ProviderKeyBinding) -> Boolean,
    ): Int {
        if (!current() || !carrier.allowsEndpoint("credentials/set")) return 0
        val before = settings()
        val wanted = linkedMapOf<String, String?>()
        if (deepSeekRef !in before.refs()) wanted[deepSeekRef] = null
        for ((id, ref) in before.references) {
            if (ref != null && id !in subscriptionRoutes && before.managedRef(id, ref)) wanted[ref] = id
        }
        if (!current() || wanted.isEmpty()) return 0
        val missing = ProviderCredential(configured = false, writable = true)
        val available = credentials(wanted.keys)
        var count = 0
        for ((ref, route) in wanted) {
            currentCoroutineContext().ensureActive()
            if (!current()) break
            if (available[ref] != missing) continue
            try {
                val key = read(route)?.trim()?.takeIf { it.isNotEmpty() && it.all { c -> c in '!'..'~' } } ?: continue
                if (!current()) break
                if (route != null) {
                    val raw = before.raw(route)
                    val api = ProviderProtocol.entries.singleOrNull { it.id == raw.text("api") } ?: continue
                    val base = raw.text("baseURL") ?: continue
                    api.normalize(base)
                    if ("headers" in raw && raw["headers"] !is JsonObject) continue
                    val headers = raw.obj("headers")
                    if (headers.keys.map { it.lowercase() }.distinct().size != headers.size) continue
                    val binding = ProviderKeyBinding(route, api, base, ref, key,
                        headers.keys.associateWith { headers.text(it) ?: failProvider(ProviderIssue.Malformed) })
                    if (!matches(binding)) continue
                }
                if (!current()) break
                val after = settings()
                if (route == null) {
                    if (ref in after.refs()) continue
                } else if (!after.managedRef(route, ref) || after.raw(route) != before.raw(route)) continue
                if (!current() || credentials(setOf(ref))[ref] != missing || !current()) continue
                store(ref, key)
                if (current()) count++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // An unavailable or damaged record must not invalidate the remaining login.
                // A failed write or its readback is never retried on this login.
            }
        }
        return count
    }

    internal suspend fun catalog(): List<ModelInfo> {
        val data = rpc("models/catalog") as? JsonObject ?: failProvider(ProviderIssue.Malformed)
        if (data["groups"] !is JsonArray) failProvider(ProviderIssue.Malformed)
        return ModelCatalog.fromJson(data).models.filter { it.id.isNotBlank() && it.provider.isNotBlank() }
    }

    private suspend fun <T> optional(read: suspend () -> T): T? = try {
        read()
    } catch (_: ProviderFailure) {
        null
    }

    /** Empty model picker only. Read presence and access flags, never the key or a second catalog. */
    suspend fun setup(current: () -> Boolean = { true }): ProviderSetup? {
        // Missing support is normal on a restricted host. A failed read must not look like a bad API key.
        if (!current() || !carrier.allowsEndpoint("settings/describe") || !carrier.allowsEndpoint("credentials/describe")) return null
        val settings = settings()
        if (settings.providers.isNotEmpty()) return null
        if (!current()) return null
        val key = credentials(setOf(deepSeekRef))[deepSeekRef] ?: return null
        if (!current()) return null
        if (key.configured || !key.writable) return null
        return ProviderSetup(carrier.allowsEndpoint("credentials/set"), settings.writable && settings.section != null)
            .takeIf { it.enterKey || it.add }
    }

    suspend fun load(current: () -> Boolean = { true }): ProviderSnapshot = try {
        withContext(PageRead(current)) { loadSnapshot() }
    } catch (_: DshClosedException) {
        // A retired login invalidates the entire snapshot, even for an optional lookup.
        failProvider(ProviderIssue.Offline)
    }

    private suspend fun CoroutineScope.loadSnapshot(): ProviderSnapshot {
        val settings = settings()
        val credentials = async { optional { credentials(settings.refs() + deepSeekRef) }.orEmpty() }
        val registered = async {
            optional { (rpc("llm/listProviders") as? JsonArray)?.mapNotNull { (it as? JsonObject)?.text("id") }?.toSet() }
        }
        val invalid = async {
            optional {
                (rpc("llm/listConfigurableProviders") as? JsonArray)?.filterIsInstance<JsonObject>()
                    ?.filter { it.text("settingsNs") == namespace && it.text("error") != null }
                    ?.mapNotNull { it.text("provider") }?.toSet()
            }.orEmpty()
        }
        val defaults = optional { readProviderDefaults(settings.sections[defaultProviderNamespace], settings.writable) }
        val accounts = optional { subscriptions.list() }.orEmpty().map { account ->
            if (account.official || account.id !in settings.providers || settings.ref(account.id) != null) account
            else {
                val overrides = settings.raw(account.id).obj("modelOverrides")
                val contexts = overrides.keys.mapNotNull { id ->
                    overrides.obj(id).positive("contextWindow")?.let { id to it }
                }.toMap()
                account.copy(contexts = contexts)
            }
        }
        val models = async { if (defaults != null || accounts.any { it.signedIn }) optional { catalog() } else null }
        val keys = credentials.await()
        val routes = registered.await()
        val bad = invalid.await()
        return ProviderSnapshot(
            owner, settings.references,
            settings.revision, settings.writable && settings.section != null,
            settings.providers.keys.mapNotNull { id ->
                val row = settings.profile(id, keys, routes, bad)
                if (row?.removesKey == true && !carrier.allowsEndpoint("credentials/unset")) row.copy(removesKey = false)
                else row
            },
            keys[deepSeekRef], defaults, models.await(), accounts, settings.supportsGemini,
            "auxiliary-model" in settings.sections && carrier.allowsEndpoint("models/catalog"),
        )
    }

    private suspend fun current(before: ProviderSnapshot, target: String?, write: Boolean = true): Settings {
        requireOwner(before)
        val data = settings()
        if (data.revision == null || data.revision != before.revision) failProvider(ProviderIssue.Conflict)
        if (write && (!before.writable || !data.writable)) failProvider(ProviderIssue.ReadOnly)
        if (data.references != before.keyReferences) failProvider(ProviderIssue.Conflict)
        // Environment overlays may change a target without moving the user document revision.
        before.profile(target)?.let { row ->
            val visible = data.profile(row.id, emptyMap(), null, emptySet()) ?: failProvider(ProviderIssue.Conflict)
            if (row.baseUrl != visible.baseUrl || row.protocol != visible.protocol || row.models != visible.models ||
                row.headerNames != visible.headerNames || row.name != visible.name) failProvider(ProviderIssue.Conflict)
        }
        return data
    }

    private suspend fun mutate(ns: String, revision: Long, ops: JsonArray) {
        rpc("settings/mutate", buildJsonObject {
            put("ns", ns)
            put("expectedRevision", revision)
            put("ops", ops)
        })
    }

    private suspend fun local(route: String?, action: suspend ProviderLocalKeys.() -> Unit) {
        val sink = localKeys ?: return
        currentCoroutineContext().ensureActive()
        try {
            sink.action()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw ProviderFailure(ProviderIssue.LocalWrite, route)
        }
    }

    private suspend fun store(ref: String, key: String?) {
        if (!providerRef.matches(ref)) failProvider(ProviderIssue.KeyInvalid)
        val op = if (key == null) "credentials/unset" else "credentials/set"
        rpc(op, buildJsonObject {
            put("ref", ref)
            if (key != null) put("value", key)
        })
        if (credentials(setOf(ref))[ref]?.configured != (key != null)) failProvider(ProviderIssue.ConfirmFailed)
    }

    suspend fun deepSeek(before: ProviderSnapshot, key: String?) {
        requireOwner(before)
        val clean = key?.let { normalizeProviderKey(it, required = true) }
        val status = credentials(setOf(deepSeekRef))[deepSeekRef] ?: failProvider(ProviderIssue.ReadOnly)
        if (!status.writable) failProvider(ProviderIssue.KeyLocked)
        if (status != before.deepSeek || (key == null && !status.configured)) failProvider(ProviderIssue.Conflict)
        store(deepSeekRef, clean)
        local(null) { deepSeek(clean) }
    }

    private fun sameTarget(old: ProviderProfile?, draft: ProviderDraft, url: String): Boolean =
        old != null && old.protocol == draft.protocol && old.baseUrl.trimEnd('/') == url.trimEnd('/')

    private fun normalizedUrl(previous: ProviderProfile?, draft: ProviderDraft): String {
        // Preserve an existing verbatim base path during a model-only edit.
        if (previous != null && previous.protocol == draft.protocol && previous.baseUrl == draft.baseUrl) {
            if (previous.baseUrl.isEmpty()) failProvider(ProviderIssue.UrlInvalid)
            return previous.baseUrl
        }
        return draft.protocol.normalize(draft.baseUrl)
    }

    suspend fun discover(before: ProviderSnapshot, id: String?, draft: ProviderDraft): ProviderDiscovery {
        requireOwner(before)
        if (draft.protocol == ProviderProtocol.Gemini && !before.supportsGemini) failProvider(ProviderIssue.Unsupported)
        val previous = id?.let { before.profile(it) ?: failProvider(ProviderIssue.Conflict) }
        val url = normalizedUrl(previous, draft)
        val same = sameTarget(previous, draft, url)
        val key = normalizeProviderKey(draft.key, required = !same || previous?.health == ProviderHealth.MissingKey)
        val data = if (id != null || draft.protocol == ProviderProtocol.Gemini) current(before, id, write = false) else null
        if (draft.protocol == ProviderProtocol.Gemini && data?.supportsGemini != true) failProvider(ProviderIssue.Unsupported)
        val source = if (id == null) JsonObject(emptyMap()) else checkNotNull(data).raw(id)
        val headers = resolveProviderHeaders(draft.headers, source.obj("headers"), same)
        suspend fun ask(base: String): ProviderDiscovery {
            val method = if (headers == null) "llm/discoverModels" else "llm/discoverModelsWithHeaders"
            val data = rpc(method, buildJsonObject {
                put("settingsNs", namespace)
                putJsonObject("request") {
                    // A route id implicitly forwards both its credential and its custom headers.
                    if (id != null && same) put("provider", id)
                    put("baseURL", base)
                    put("api", draft.protocol.id)
                    if (key.isNotEmpty()) put("apiKey", key)
                    if (headers != null) putJsonArray("headers") {
                        headers.forEach { (name, value) ->
                            add(buildJsonObject { put("name", name); put("value", value) })
                        }
                    }
                }
            }) as? JsonArray ?: failProvider(ProviderIssue.DiscoveryUnreadable)
            val models = data.filterIsInstance<JsonObject>().mapNotNull { row ->
                runCatching { ProviderModel.read(row, discovered = true) }.getOrNull()
            }.filterNot { key.isNotEmpty() && (key in it.id || key in it.label) }.distinctBy { it.id }
            if (models.isEmpty()) failProvider(ProviderIssue.DiscoveryEmpty)
            return ProviderDiscovery(base, models)
        }
        return try {
            ask(url)
        } catch (error: ProviderFailure) {
            if (error.issue != ProviderIssue.DiscoveryMissing ||
                draft.protocol in setOf(ProviderProtocol.Anthropic, ProviderProtocol.Gemini) ||
                URI(url).rawPath.orEmpty().isNotEmpty()) throw error
            // Only a bare OpenAI endpoint's /models 404 may be retried. Keep all headers.
            ask("$url/v1")
        }
    }

    /** Never reuse another route's reference, a key left by a removed route or the former target's key. */
    private suspend fun writableRef(settings: Settings, id: String, previous: String?, same: Boolean): String {
        if (!carrier.allowsEndpoint("credentials/set")) failProvider(ProviderIssue.ReadOnly)
        if (previous != null && same && settings.managedRef(id, previous)) {
            val current = credentials(setOf(previous))[previous] ?: failProvider(ProviderIssue.ReadOnly)
            if (!current.writable) failProvider(ProviderIssue.KeyLocked)
            return previous
        }
        val base = providerKeyRef(id)
        val candidates = (1..16).map { if (it == 1) base else "${base}_$it" }.toSet() - settings.refs() - deepSeekRef
        if (candidates.isEmpty()) failProvider(ProviderIssue.Conflict)
        val status = credentials(candidates)
        return candidates.firstOrNull { status[it]?.let { row -> row.writable && !row.configured } == true }
            ?: failProvider(ProviderIssue.KeyLocked)
    }

    suspend fun save(before: ProviderSnapshot, id: String?, draft: ProviderDraft): String {
        requireOwner(before)
        val previous = id?.let { before.profile(it) ?: failProvider(ProviderIssue.Conflict) }
        if (previous != null && !previous.editable) failProvider(ProviderIssue.ReadOnly)
        val url = normalizedUrl(previous, draft)
        val same = sameTarget(previous, draft, url)
        val key = normalizeProviderKey(draft.key, required = previous == null || (!same && previous.keyRequired))
        if (draft.models.isEmpty()) failProvider(ProviderIssue.NoModels)
        if (draft.models.distinctBy { it.id }.size != draft.models.size) failProvider(ProviderIssue.DuplicateModel)
        val data = current(before, id)
        if (draft.protocol == ProviderProtocol.Gemini && (!before.supportsGemini || !data.supportsGemini)) {
            failProvider(ProviderIssue.Unsupported)
        }
        val models = draft.models.map { it.forProtocol(draft.protocol) }
        val route = id ?: newProviderId(draft.name, url, data.providers.keys)
        val old = id?.let { data.raw(it) } ?: JsonObject(emptyMap())
        val headers = resolveProviderHeaders(draft.headers, old.obj("headers"), same)
        val oldRef = id?.let { data.ref(it) }
        if (key.isNotEmpty() && previous?.credential?.writable == false) failProvider(ProviderIssue.KeyLocked)
        val ref = if (key.isNotEmpty()) writableRef(data, route, oldRef, same) else oldRef
        val name = draft.name.trim().ifBlank { URI(url).host }
        val rawModels = (old["models"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .associateBy { it.text("id")?.trim() }
        val changed = buildJsonObject {
            if (previous?.name != name) put("displayName", name)
            if (previous?.protocol != draft.protocol) put("api", draft.protocol.id)
            if (previous?.baseUrl != url) put("baseURL", url)
            if (ref != oldRef && ref != null) put("apiKeyEnv", ref)
            if (previous?.models != models ||
                draft.protocol == ProviderProtocol.Gemini && previous?.protocol != draft.protocol) putJsonArray("models") {
                models.forEach { add(it.encode(rawModels[it.id], draft.protocol)) }
            }
            if (headers != null) put("headers", headers)
        }
        val path = listOf("providers", route)
        if (changed.isNotEmpty()) {
            try {
                mutate(namespace, data.revision!!, buildJsonArray {
                    if (id == null) add(providerOp(path, changed))
                    else changed.forEach { (field, value) -> add(providerOp(path + field, value)) }
                })
            } catch (error: ProviderFailure) {
                if (error.issue in setOf(ProviderIssue.Rejected, ProviderIssue.Conflict, ProviderIssue.Unsupported)) throw error
                // Failure after dispatch may mean the profile was committed. Never create another on retry.
                throw ProviderFailure(ProviderIssue.ConfirmFailed, route)
            }
        }
        val confirmed = try {
            val after = settings()
            val record = after.raw(route)
            val visible = after.profile(route, emptyMap(), null, emptySet())
            if (visible == null || visible.name != name || visible.protocol != draft.protocol ||
                visible.baseUrl != url || visible.models != models || after.ref(route) != ref ||
                record.obj("headers") != (headers ?: old.obj("headers")) ||
                (key.isNotEmpty() && (ref == null || !after.managedRef(route, ref)))) {
                failProvider(ProviderIssue.ConfirmFailed)
            }
            record
        } catch (_: ProviderFailure) {
            throw ProviderFailure(ProviderIssue.ConfirmFailed, route)
        }
        if (key.isNotEmpty() && ref != null) {
            // The legacy device vault is indexed by route. Do not leave the previous target’s key
            // there if saving its replacement fails halfway through a move.
            if (oldRef != null && oldRef != ref) local(route) { remove(route) }
            try {
                store(ref, key)
            } catch (_: ProviderFailure) {
                throw ProviderFailure(ProviderIssue.KeyWrite, route)
            }
            local(route) {
                val values = confirmed.obj("headers")
                save(ProviderKeyBinding(route, draft.protocol, url, ref, key,
                    values.keys.associateWith { values.text(it) ?: failProvider(ProviderIssue.Malformed) }))
            }
        }
        return route
    }

    suspend fun remove(before: ProviderSnapshot, id: String) {
        val original = before.profile(id) ?: failProvider(ProviderIssue.Conflict)
        val data = current(before, id)
        if (!original.removable || !data.removable(id)) failProvider(ProviderIssue.ReadOnly)
        val ref = data.ref(id)
        mutate(namespace, data.revision!!, JsonArray(listOf(providerOp(listOf("providers", id)))))
        val after = settings()
        if (after.revision == null || id in after.providers) failProvider(ProviderIssue.ConfirmFailed)
        local(id) { remove(id) }
        if (ref != null && original.removesKey && data.managedRef(id, ref) && ref !in after.refs() &&
            carrier.allowsEndpoint("credentials/unset")) {
            val status = credentials(setOf(ref))[ref]
            if (status?.writable == true && status.configured) store(ref, null)
        }
    }

    /** Catalog routes use field overrides. Replacing their models array would hide shipped models. */
    suspend fun saveContext(before: ProviderSnapshot, account: ProviderSubscription, modelId: String, tokens: Int?) {
        requireOwner(before)
        if (account.official || !account.signedIn || account.signOutPending || account.contexts == null ||
            account !in before.subscriptions || modelId.isBlank() || (tokens != null && tokens <= 0)) {
            failProvider(ProviderIssue.ReadOnly)
        }
        subscriptions.requireCurrent(account)
        if (catalog().none { it.id == modelId && it.provider == account.id }) {
            failProvider(ProviderIssue.SelectionUnavailable)
        }
        val data = current(before, account.id)
        if (data.ref(account.id) != null) failProvider(ProviderIssue.Conflict)
        val overrides = data.raw(account.id).obj("modelOverrides")
        val old = overrides.obj(modelId)
        val next = if (tokens == null) old - "contextWindow" else old + ("contextWindow" to JsonPrimitive(tokens))
        if (next == old) return
        val path = listOf("providers", account.id, "modelOverrides")
        val change = when {
            next.isNotEmpty() -> providerOp(path + modelId, JsonObject(next))
            overrides.size == 1 -> providerOp(path)
            else -> providerOp(path + modelId)
        }
        mutate(namespace, data.revision!!, JsonArray(listOf(change)))
        val after = settings().raw(account.id).obj("modelOverrides").obj(modelId)
        if (after != next) failProvider(ProviderIssue.ConfirmFailed)
    }

    suspend fun saveDefault(before: ProviderSnapshot, selected: ModelSelection, remember: Boolean?) {
        requireOwner(before)
        val expected = before.defaults ?: failProvider(ProviderIssue.ReadOnly)
        val data = settings()
        val actual = readProviderDefaults(data.sections[defaultProviderNamespace], data.writable)
        if (actual != expected) failProvider(ProviderIssue.Conflict)
        val ops = defaultProviderOps(expected, catalog(), selected, remember)
        mutate(defaultProviderNamespace, expected.revision, ops)
        val confirmed = optional {
            val after = settings()
            readProviderDefaults(after.sections[defaultProviderNamespace], after.writable)
        }
        if (confirmed == null || confirmed.selection != selected || confirmed.remember != remember) {
            failProvider(ProviderIssue.DefaultsUnconfirmed)
        }
    }
}
