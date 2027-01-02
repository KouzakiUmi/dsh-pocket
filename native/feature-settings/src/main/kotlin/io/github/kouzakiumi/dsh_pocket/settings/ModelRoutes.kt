package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import java.net.URI
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

internal data class ChannelSummary(
    val id: String,
    val name: String,
    val endpoints: Map<String, String>,
    val models: List<String>,
    val uses: Set<String>,
    val fits: Set<String>,
    val hasKey: Boolean,
    val note: String = "",
    val transport: String = "direct",
    val authHeader: String = "auto",
    val hasPrivateOptions: Boolean = false,
    val linkedToDsh: Boolean = false,
    val mapping: ChannelMapping = ChannelMapping(),
    val headerNames: Set<String> = emptySet(),
    val envNames: Set<String> = emptySet(),
    val dshRoute: String? = null,
    val piModelProvider: String? = null,
)

internal data class ChannelGateway(val running: Boolean, val host: String, val port: Int)

internal data class ChannelProbe(val ok: Boolean, val method: String?, val latencyMs: Long?, val modelCount: Long?)

internal data class ChannelTarget(val label: String, val oauth: String?, val active: String?, val many: Boolean,
    val live: Int = 0, val installed: Boolean = false, val nativeProtocol: String = "multi",
    val cliConfigured: Boolean? = null) {
    // Single-route hosts may report only the active channel. Multi-route agents use each row's membership.
    fun uses(backend: String, row: ChannelSummary): Boolean =
        if (!many && active != null) active == row.id else backend in row.uses
}

internal data class ChannelDirectory(
    val rows: List<ChannelSummary>,
    val targets: Map<String, ChannelTarget>,
    val gateway: ChannelGateway? = null,
    val failedTargets: List<String> = emptyList(),
    val restartRequired: Boolean = false,
) {
    fun forBackend(id: String): List<ChannelSummary> {
        val target = targets[id] ?: return emptyList()
        return rows.filter { id in it.fits || target.uses(id, it) }
    }
}

internal data class ChannelChange(val directory: ChannelDirectory, val hot: Boolean, val restartRequired: Boolean)

private val advancedFields = setOf("headers", "extraEnv")
private val authHeaders = setOf("auto", "bearer", "x-api-key", "x-goog-api-key")

private fun JsonObject.textField(key: String) =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.names(key: String) = (this[key] as? JsonArray).orEmpty().mapNotNull {
    (it as? JsonPrimitive)?.takeIf { field -> field.isString }?.content
}

internal typealias PiModelsChanged = suspend (String, Set<String>, Set<String>) -> Unit

/** Several channels can refer to the same native Pi provider. Preserve every still-offered choice. */
internal suspend fun ChannelDirectory.reconcilePi(old: ChannelSummary, changed: PiModelsChanged) {
    if ("acp:pi" !in old.uses) return
    val provider = old.piModelProvider ?: "dsh-go-${old.id}"
    val retained = mutableSetOf<String>()
    val reasoning = mutableSetOf<String>()
    for (row in rows) {
        if ("acp:pi" !in row.uses || (row.piModelProvider ?: "dsh-go-${row.id}") != provider) continue
        val ids = row.models.ifEmpty { listOfNotNull(row.mapping.slots["default"]) }
        if (ids.isEmpty()) return // An incomplete catalog is not evidence of removal.
        for (id in ids) {
            retained.add("$provider/$id")
            if (id in row.mapping.reasoning) reasoning.add("$provider/$id")
        }
    }
    changed(provider, retained, if (provider.startsWith("dsh-go-")) retained - reasoning else emptySet())
}

/** Never bind a credential or a raw backend payload to the screen state. */
internal class ModelRoutes(
    private val channel: AgentChannel,
    private val credentials: ChannelCredentialIssuer? = null,
    private val providers: ChannelProviderLink? = null,
    private val piModelsChanged: PiModelsChanged? = null,
    private val current: () -> Boolean = { true },
) {
    val canImport get() = credentials != null
    val canLink get() = providers != null
    suspend fun credentialNames(): List<String> {
        check(current())
        val names = checkNotNull(credentials).names()
        check(current())
        return names.filter { it.isNotBlank() }.distinct()
    }

    private fun invalid(): Nothing = throw DshProtocolException("Unexpected channel response")

    private suspend fun snapshot() = channel.request("channels", buildJsonObject {}) as? JsonObject ?: invalid()

    suspend fun restartCandidates(row: ChannelSummary, backend: String, target: ChannelTarget, lang: String): List<AgentLiveSession> {
        if (target.many) return emptyList()
        val live = readWhenReady(current) {
            AgentOperations(channel).list(lang, only = emptyList())
        }.live.filter { it.backendId == backend && it.status != "disposed" }
        if (live.distinctBy { it.key }.size != live.size || live.any { it.sessionId.isBlank() ||
                it.key != "${it.backendId}/${it.sessionId}" }) invalid()
        val hot = !target.uses(backend, row) && backend != "acp:pi" && row.transport == "gateway" && live.all { it.viaGateway == true }
        return if (hot) emptyList() else live
    }

    private fun summary(row: JsonObject): ChannelSummary {
        val id = row.textField("id")?.takeIf { it.isNotBlank() } ?: invalid()
        val endpoints = (row["endpoints"] as? JsonObject).orEmpty().mapValues { (_, value) ->
            (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid()
        }
        return ChannelSummary(
            id, row.textField("name").orEmpty().ifBlank { id }, endpoints, row.names("models"),
            uses = row.names("uses").toSet() - "acp:gemini",
            fits = row.names("fits").toSet() - "acp:gemini",
            piModelProvider = row.textField("piModelProvider")?.takeIf { it.isNotBlank() },
            hasKey = (row["hasKey"] as? JsonPrimitive)?.booleanOrNull ?: !row.textField("keyTail").isNullOrEmpty(),
            note = row.textField("note").orEmpty(),
            transport = row.textField("transport") ?: "direct",
            authHeader = row.textField("authHeader") ?: "auto",
            hasPrivateOptions = advancedFields.any { field ->
                val value = row[field]
                value != null && value !is JsonNull && (value !is JsonObject || value.isNotEmpty())
            },
            linkedToDsh = !row.textField("dsh").isNullOrBlank(),
            dshRoute = row.textField("dsh")?.takeIf { it.isNotBlank() },
            headerNames = (row["headers"] as? JsonObject)?.keys.orEmpty().toSet(),
            envNames = (row["extraEnv"] as? JsonObject)?.keys.orEmpty().toSet(),
            mapping = ChannelMapping(
                slots = (row["modelSlots"] as? JsonObject).orEmpty().mapValues { (_, value) ->
                    (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid()
                },
                reasoning = row.names("piReasoningModels"),
                fallbacks = row.names("fallbackIds"),
                piProvider = row.textField("piProvider")?.takeIf { it.isNotBlank() },
            ),
        )
    }

    suspend fun load(): ChannelDirectory = directory(snapshot())

    /** Initial display and explicit refresh only. A write and its verification are never replayed. */
    suspend fun loadWhenReady(visible: () -> Boolean = { true }): ChannelDirectory =
        readWhenReady({ current() && visible() }) { load() }

    private fun directory(data: JsonObject): ChannelDirectory {
        val rows = (data["channels"] as? JsonArray ?: invalid()).map { summary(it as? JsonObject ?: invalid()) }
        if (rows.distinctBy { it.id }.size != rows.size) invalid()
        val targets = buildMap {
            for (entry in (data["targets"] as? JsonArray).orEmpty()) {
                val target = entry as? JsonObject ?: continue
                val backend = target.textField("backend") ?: target.textField("id") ?: continue
                if (backend.isNotBlank() && backend !in setOf("acp:gemini", "dsh", "acp:dsh")) {
                    if (backend in this) invalid()
                    put(backend, ChannelTarget(
                        label = target.textField("label").orEmpty().ifBlank { backend },
                        oauth = target.textField("oauth") ?: target.textField("account"),
                        cliConfigured = (target["cliConfigured"] as? JsonPrimitive)?.booleanOrNull,
                        active = target.textField("active")?.takeIf { it.isNotBlank() },
                        many = target.textField("mode") == "many",
                        live = (target["liveCount"] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0) ?: 0,
                        installed = (target["installed"] as? JsonPrimitive)?.booleanOrNull == true,
                        nativeProtocol = target.textField("nativeProtocol") ?: when (backend) {
                            "claude" -> "anthropic"
                            "codex" -> "responses"
                            "acp:agy" -> "gemini"
                            "acp:qwen" -> "openai"
                            else -> "multi"
                        },
                    ))
                }
            }
        }
        val gateway = (data["gateway"] as? JsonObject)?.let {
            ChannelGateway(
                running = (it["running"] as? JsonPrimitive)?.booleanOrNull ?: false,
                host = it.textField("host").orEmpty().ifBlank { "127.0.0.1" },
                port = (it["port"] as? JsonPrimitive)?.intOrNull ?: 0,
            )
        }
        return ChannelDirectory(rows, targets, gateway)
    }

    suspend fun assign(
        row: ChannelSummary, backend: String, enabled: Boolean,
        before: ChannelDirectory? = null, current: () -> Boolean = this.current,
    ): ChannelChange {
        require(backend !in setOf("acp:gemini", "dsh", "acp:dsh") && backend.isNotBlank())
        val assigned = before?.targets?.get(backend)?.uses(backend, row) ?: (backend in row.uses)
        require(assigned != enabled && (!enabled || backend in row.fits))
        if (before != null) {
            check(current())
            val latest = load()
            if (latest.targets[backend] == null || before.targets[backend] != latest.targets[backend] ||
                before.forBackend(backend) != latest.forBackend(backend) || row !in latest.forBackend(backend)) invalid()
        }
        check(current())
        val publication = ChannelPublication(channel)
        val outcome = channel.request("channel-use", buildJsonObject {
            put("channelId", row.id)
            put("backend", backend)
            put("on", enabled)
            put("restartLive", false)
        }, 2.minutes) as? JsonObject
        publication.committed()
        check(current())
        val result = load()
        check(current())
        val updated = result.rows.singleOrNull { it.id == row.id } ?: invalid()
        val updatedTarget = result.targets[backend] ?: invalid()
        if (updatedTarget.uses(backend, updated) != enabled) invalid()
        publication.verified(result)
        return ChannelChange(result, outcome?.get("hotSwitched") == JsonPrimitive(true),
            outcome?.get("restartRequired") == JsonPrimitive(true))
    }

    suspend fun remove(row: ChannelSummary): ChannelDirectory {
        // The DSH provider has its own credential store and needs a separate removal.
        require(!row.linkedToDsh)
        currentRow(row)
        check(current())
        val publication = ChannelPublication(channel)
        channel.request("channel-remove", buildJsonObject { put("channelId", row.id) }, 2.minutes)
        publication.committed()
        check(current())
        val result = load()
        if (result.rows.any { it.id == row.id }) invalid()
        if (current()) publication.verified(result)
        if (current() && piModelsChanged != null) result.reconcilePi(row, piModelsChanged)
        return result
    }

    private fun checkSource(old: ChannelSummary?, endpoints: Map<String, String>, key: String, authHeader: String,
        importing: Boolean = false) {
        require(endpoints.isNotEmpty() && authHeader in authHeaders)
        if (importing) require(old == null && key.isEmpty() && canImport)
        else require(key.isNotBlank() || (old?.hasKey == true && old.endpoints == endpoints))
        for ((protocol, url) in endpoints) {
            require(protocol in setOf("openai", "anthropic", "responses", "gemini"))
            if (protocol == "gemini" && url.isEmpty()) continue
            val uri = URI(url)
            require(uri.host != null && uri.userInfo == null && uri.fragment == null && uri.query == null)
            require(uri.scheme == "https" || (!importing && uri.scheme == "http" &&
                uri.host in setOf("127.0.0.1", "localhost", "[::1]")))
        }
    }

    private suspend fun requestHeaders(
        saved: ChannelSummary?, headers: List<ChannelOption>?, key: String,
    ): JsonObject? {
        val edited = headers != null && headers != ChannelOptions(saved).headers
        val row = if (saved != null && (edited || key.isNotBlank())) currentRow(saved) else null
        return if (edited) headers?.resolve(row?.get("headers"), header = true) else null
    }

    suspend fun models(
        old: ChannelSummary?, endpoints: Map<String, String>, key: String, authHeader: String,
        headers: List<ChannelOption>? = null,
    ): List<String> {
        val source = endpoints.ifEmpty { old?.endpoints.orEmpty() }
        checkSource(old, source, key, authHeader)
        val saved = old?.takeIf { it.endpoints == source }
        val supplied = requestHeaders(saved, headers, key)
        check(current())
        val data = channel.request("channel-models", buildJsonObject {
            // A channelId also inherits custom headers. Never combine it with a new destination.
            if (saved != null) put("channelId", saved.id)
            if (saved == null || key.isNotBlank()) {
                putJsonObject("endpoints") { source.forEach { (k, v) -> put(k, v) } }
            }
            if (key.isNotBlank()) put("key", key)
            put("authHeader", authHeader)
            supplied?.let { put("headers", it) }
        }, 40.seconds) as? JsonObject ?: invalid()
        val models = data.names("models").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return models.ifEmpty { invalid() }
    }

    suspend fun probe(
        old: ChannelSummary?, endpoints: Map<String, String>, key: String, authHeader: String, model: String?,
        headers: List<ChannelOption>? = null,
    ): ChannelProbe {
        checkSource(old, endpoints, key, authHeader)
        val saved = old?.takeIf { it.endpoints == endpoints }
        val (protocol, address) = endpoints.entries.first()
        val supplied = requestHeaders(saved, headers, key)
        check(current())
        val reply = channel.request("channel-test", buildJsonObject {
            // A saved channel is resolved on its Host. Never override its URL using a stale draft.
            if (saved == null) put("baseUrl", address) else put("channelId", saved.id)
            put("protocol", protocol)
            if (key.isNotBlank()) put("key", key)
            model?.takeIf { it.isNotBlank() }?.let { put("model", it.trim()) }
            put("authHeader", authHeader)
            supplied?.let { put("headers", it) }
            put("probe", "auto")
        }, 40.seconds) as? JsonObject ?: invalid()
        // A provider may include the URL, credentials or a raw body in its error and hint.
        return ChannelProbe(
            ok = (reply["ok"] as? JsonPrimitive)?.booleanOrNull ?: false,
            method = reply.textField("method")?.takeIf { it == "chat" || it == "models" },
            latencyMs = (reply["latencyMs"] as? JsonPrimitive)?.doubleOrNull
                ?.takeIf { it.isFinite() && it >= 0 }?.roundToLong(),
            modelCount = (reply["modelCount"] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0 }
                ?: (reply["models"] as? JsonArray)?.size?.toLong(),
        )
    }

    private suspend fun currentRow(old: ChannelSummary): JsonObject {
        val rows = snapshot()["channels"] as? JsonArray ?: invalid()
        val current = rows.filterIsInstance<JsonObject>().singleOrNull { it.textField("id") == old.id } ?: invalid()
        if (summary(current) != old) invalid()
        return current
    }

    suspend fun save(
        old: ChannelSummary?, name: String, endpoints: Map<String, String>, models: List<String>, key: String,
        note: String = old?.note.orEmpty(), transport: String = old?.transport ?: "direct",
        authHeader: String = old?.authHeader ?: "auto",
        mapping: ChannelMapping = old?.mapping ?: ChannelMapping(),
        options: ChannelOptions = ChannelOptions(old),
        users: ChannelUsers = ChannelUsers(),
    ): ChannelDirectory {
        check(current())
        val ids = models.map { it.trim() }.distinct()
        require(name.isNotBlank() && (ids.isNotEmpty() || channelPreset(endpoints) != null) && ids.none { it.isBlank() })
        require(note.trim().length <= 500 && transport in setOf("direct", "gateway"))
        checkSource(old, endpoints, key, authHeader, importing = users.credential != null)
        if (users.giveToDsh == true) {
            require(canLink && users.credential == null && key.isNotBlank() && channelFitsDsh(endpoints, ids))
            require(io.github.kouzakiumi.dsh_pocket.core.protocol.normalizeProviderKey(key, true) == key)
        }
        if (users.giveToDsh == false) require(canLink && old?.dshRoute != null)
        require(old == null || !old.hasPrivateOptions || old.endpoints == endpoints)
        val mapped = mapping.forSave(old, endpoints, ids)
        // The Host replaces the whole record. Preserve advanced fields only in this request.
        val prior = old?.let { currentRow(it) }
        if (advancedFields.any { field -> prior?.get(field)?.let { it !is JsonObject && it !is JsonNull } == true }) invalid()
        val retained = mapOf(
            "headers" to options.headers.resolve(prior?.get("headers"), header = true),
            "extraEnv" to options.environment.resolve(prior?.get("extraEnv"), header = false),
        )
        if (users.selected.isNotEmpty()) {
            require(old == null)
            val latest = load()
            check(current())
            users.selected.forEach { (backend, shown) ->
                require(latest.targets[backend] == shown && shown.installed && shown.accepts(endpoints, transport, ids, mapped))
            }
        }
        val ticket = users.credential?.let { ref ->
            require(ref.isNotBlank() && users.selected.isNotEmpty() && users.giveToDsh == null)
            val issued = checkNotNull(credentials).approve(ref, name.trim(), endpoints)
            currentCoroutineContext().ensureActive()
            check(current() && issued.matches(Regex("[a-f0-9]{32}")))
            issued
        }
        check(current())
        val publication = ChannelPublication(channel)
        val data = channel.request("channel-save", buildJsonObject {
            if (old != null) put("channelId", old.id)
            if (ticket != null) put("dshImport", ticket)
            put("name", name.trim())
            putJsonObject("endpoints") { endpoints.forEach { (k, v) -> put(k, v) } }
            putJsonArray("models") { ids.forEach { add(it) } }
            if (key.isNotBlank()) put("key", key)
            if (note.isNotBlank() || old?.note?.isNotEmpty() == true) put("note", note.trim())
            put("transport", transport)
            put("authHeader", authHeader)
            mapped.piProvider?.let { put("piProvider", it) }
            if (mapped.slots.isNotEmpty() || old?.mapping?.slots?.isNotEmpty() == true) {
                putJsonObject("modelSlots") { mapped.slots.forEach { (slot, model) -> put(slot, model) } }
            }
            if (mapped.reasoning.isNotEmpty() || old?.mapping?.reasoning?.isNotEmpty() == true) {
                putJsonArray("piReasoningModels") { mapped.reasoning.forEach { add(it) } }
            }
            if (mapped.fallbacks.isNotEmpty() || old?.mapping?.fallbacks?.isNotEmpty() == true) {
                putJsonArray("fallbackIds") { mapped.fallbacks.forEach { add(it) } }
            }
            retained.forEach { (field, value) ->
                if (value.isNotEmpty() || prior?.containsKey(field) == true) put(field, value)
            }
        }, 2.minutes) as? JsonObject ?: invalid()
        publication.committed()
        check(current())
        val id = (data["channel"] as? JsonObject)?.textField("id") ?: invalid()
        if (old != null && id != old.id) invalid()
        val refreshed = snapshot()
        val result = directory(refreshed)
        val stored = result.rows.singleOrNull { it.id == id } ?: invalid()
        val actual = refreshed.getValue("channels").jsonArray.single { it.jsonObject.textField("id") == id }.jsonObject
        if (retained.any { (field, entries) -> (actual[field] as? JsonObject).orEmpty() != entries }) invalid()
        // The Host removes a trailing slash from each endpoint.
        val normalized = endpoints.mapValues { it.value.removeSuffix("/") }
        if (stored.name != name.trim() || stored.models != ids || stored.mapping != mapped ||
            stored.dshRoute != old?.dshRoute || !stored.hasKey ||
            (stored.endpoints != endpoints && stored.endpoints != normalized) ||
            stored.note != note.trim() || stored.transport != transport || stored.authHeader != authHeader) invalid()
        check(current())
        publication.verified(result)
        val applied = applyUsers(old, stored, key, users, result)
        if (old != null && current() && piModelsChanged != null) applied.reconcilePi(old, piModelsChanged)
        return applied
    }

    private suspend fun applyUsers(
        old: ChannelSummary?, saved: ChannelSummary, key: String, users: ChannelUsers, initial: ChannelDirectory,
    ): ChannelDirectory {
        var directory = initial
        val failures = mutableListOf<String>()
        var restart = false
        suspend fun attempt(label: String, operation: suspend () -> Unit) {
            currentCoroutineContext().ensureActive()
            check(current())
            try {
                operation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The channel was committed. Keep the successful save visible and never resend it.
                failures += label
            }
        }
        for ((backend, reviewed) in users.selected) {
            attempt(reviewed.label) {
                val target = checkNotNull(directory.targets[backend])
                val row = directory.rows.single { it.id == saved.id }
                check(target.installed && target == reviewed && backend in row.fits)
                if (!target.uses(backend, row)) {
                    val result = assign(row, backend, true, directory, current)
                    directory = result.directory
                    restart = restart || result.restartRequired
                }
            }
        }
        val give = users.giveToDsh
        if (give != null) attempt("DSH") {
            val row = directory.rows.single { it.id == saved.id }
            suspend fun verify() {
                val fresh = load()
                check(current() && row in fresh.rows && (row.dshRoute == null ||
                    fresh.rows.count { it.dshRoute == row.dshRoute } == 1))
            }
            verify()
            val route = checkNotNull(providers).change(old, row, key.takeIf { give }, ::verify)
            check(if (give) !route.isNullOrBlank() else route == null)
            verify()
            val publication = ChannelPublication(channel)
            channel.request("channel-dsh", buildJsonObject {
                put("channelId", row.id)
                if (route != null) put("route", route) else put("route", JsonNull)
            })
            publication.committed()
            check(current())
            directory = load()
            check(current() && directory.rows.single { it.id == row.id }.dshRoute == route)
            publication.verified(directory)
        }
        return directory.copy(failedTargets = failures, restartRequired = restart)
    }
}
