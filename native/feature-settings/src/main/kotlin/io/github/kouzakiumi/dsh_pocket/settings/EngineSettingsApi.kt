package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionDirectory
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import io.github.kouzakiumi.dsh_pocket.core.protocol.settingsRpc
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal enum class EngineIssue {
    Read, Models, Malformed, Unsupported, ReadOnly, Locked, Host, Target, Conflict,
    Rejected, Unconfirmed, Invalid, KeepModel, UnavailableModel, Environment,
}

internal class EngineFailure(val issue: EngineIssue) : Exception(issue.name)
internal fun engineFailure(issue: EngineIssue): Nothing = throw EngineFailure(issue)
internal fun invalidEngine(): Nothing = engineFailure(EngineIssue.Invalid)

/**
 * Exactly one live carrier owns a form. The request and response never cross
 * an owner change. No server error bodies, secret values or documents are logged.
 */
internal class EngineSettingsApi(
    private val carrier: DshCarrier,
    private val locale: String,
    val local: Boolean = false,
    private val mediaOnly: Boolean = false,
    private val scoped: Set<String>? = null,
    private val current: () -> Boolean = { true },
) {
    private val owner = Any()
    private val retired = AtomicBoolean()
    private val serial = Mutex()
    private val remoteLogOptOut = !local && scoped == setOf(SESSION_LOG_NS)

    fun retire() { retired.set(true) }

    internal fun live() = !retired.get() && current()

    private suspend fun checkLive() {
        currentCoroutineContext().ensureActive()
        if (!live()) engineFailure(EngineIssue.Host)
    }

    private suspend fun call(
        endpoint: String, arguments: JsonObject = JsonObject(emptyMap()), startup: Boolean = false,
    ): JsonElement? {
        return try {
            carrier.settingsRpc(endpoint, arguments, readyWhile = if (startup) ::live else null) {
                checkLive()
                if (!carrier.allowsEndpoint(endpoint)) engineFailure(EngineIssue.Unsupported)
            }
        } finally {
            checkLive()
        }
    }

    private suspend fun describe(readCredentials: Boolean = true, startup: Boolean = false): EngineSnapshot {
        val response = call("settings/describe", startup = startup) as? JsonObject ?: engineFailure(EngineIssue.Malformed)
        val sections = withContext(Dispatchers.Default) {
            readEngineSections(response, locale, mediaOnly, scoped, remoteLogOptOut)
        }
        checkLive()
        val refs = sections.values.flatMap { section -> section.fields.mapNotNull { it.credential } }.distinct()
        val statuses = if (scoped != null || !readCredentials || refs.isEmpty() ||
            !carrier.allowsEndpoint("credentials/describe")) emptyMap() else {
            try {
                val rows = call("credentials/describe", buildJsonObject {
                    put("refs", JsonArray(refs.map(::JsonPrimitive)))
                }, startup) as? JsonObject ?: engineFailure(EngineIssue.Malformed)
                refs.mapNotNull { ref ->
                    val row = rows[ref] as? JsonObject ?: return@mapNotNull null
                    val environment = row.engineText("source") == "env"
                    val configured = row.engineBool("configured") ?: return@mapNotNull null
                    ref to EngineCredential(configured, row.engineBool("writable") == true && !environment, environment)
                }.toMap()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (closed: DshClosedException) {
                throw closed
            } catch (_: Exception) {
                // Unrelated settings remain available. Unknown credential state denies both edits and clearing.
                emptyMap()
            }
        }
        checkLive()
        val writable = response["writable"] == null || response.engineBool("writable") == true
        return EngineSnapshot(owner, sections, writable, statuses)
    }

    suspend fun load(): EngineSnapshot = serial.withLock {
        try {
            describe(startup = true)
        } catch (_: DshClosedException) {
            engineFailure(EngineIssue.Host)
        }
    }

    /** The Host's busy-send preference (`steer`, `queue`, or null when unset). */
    suspend fun busyEnter(): String? = serial.withLock {
        val raw = describe(readCredentials = false, startup = true).sections["ui-conversation"]?.get("busyEnter")?.value
        (raw as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it == "steer" || it == "queue" }
    }

    /** The Agent composer only needs the Host's busy-send preference, never credential status. */
    suspend fun busySteer(): Boolean = busyEnter() == "steer"

    suspend fun models(): ModelCatalog {
        checkLive()
        if (!carrier.allowsEndpoint("models/catalog")) engineFailure(EngineIssue.Models)
        val directory = SessionDirectory.from(carrier, ::checkLive)
        return try { readWhenReady(::live) { directory.listModels() } } finally { checkLive() }
    }

    fun shared(field: EngineField) = field.secret && local && field.credential == SHARED_MODEL_KEY

    fun writable(snapshot: EngineSnapshot, section: EngineSection, field: EngineField, clear: Boolean = false): Boolean {
        if (snapshot.owner !== owner || !snapshot.writable || !section.canWrite || !field.editable) return false
        if (dshUploadModule(section.ns) && (!remoteLogOptOut || clear || field.value != JsonPrimitive(true))) return false
        val ref = field.credential
        if (!field.secret || ref == null) return carrier.allowsEndpoint("settings/mutate")
        return !shared(field) && snapshot.credentials[ref]?.writable == true &&
            carrier.allowsEndpoint(if (clear) "credentials/unset" else "credentials/set")
    }

    private fun target(old: EngineSnapshot, fresh: EngineSnapshot, ns: String, op: EngineChange, secret: Boolean): EngineField {
        val issue = if (secret) EngineIssue.Target else EngineIssue.Conflict
        val before = old.sections[ns]?.find(op.path) ?: engineFailure(issue)
        val section = fresh.sections[ns] ?: engineFailure(issue)
        val field = section.find(op.path) ?: engineFailure(issue)
        if (field.secret != secret || !field.matches(before)) engineFailure(issue)
        if (ns == API_SEARCH || ns == MESSAGES_SEARCH) {
            if (fresh.selectedSearch != ns || old.selectedSearch != ns) engineFailure(issue)
        }
        field.credential?.let { ref ->
            if (fresh.credentials[ref]?.environment == true) engineFailure(EngineIssue.Environment)
            if (old.credentials[ref] != fresh.credentials[ref]) engineFailure(issue)
        }
        if (section.locked) engineFailure(EngineIssue.Locked)
        val clear = op.value == null
        if (!writable(fresh, section, field, clear) || !writable(old, old.sections.getValue(ns), before, clear)) {
            engineFailure(EngineIssue.ReadOnly)
        }
        if (op.value != null && (!field.spec.accepts(op.value) || !secret && protectedContent(op.value))) invalidEngine()
        return field
    }

    suspend fun save(
        snapshot: EngineSnapshot, ns: String, edits: List<EngineChange>, onMutating: () -> Unit = {},
    ): EngineSnapshot = write(snapshot, ns, edits, secret = false, onMutating = onMutating)

    suspend fun saveSecret(snapshot: EngineSnapshot, ns: String, path: List<String>, value: String?): EngineSnapshot {
        if (value != null && (value.isBlank() || value.any { it == '\u0000' || it == '\r' || it == '\n' })) invalidEngine()
        return write(snapshot, ns, listOf(EngineChange(path, value?.let(::JsonPrimitive))), secret = true)
    }

    private suspend fun write(
        snapshot: EngineSnapshot, ns: String, edits: List<EngineChange>, secret: Boolean,
        onMutating: () -> Unit = {},
    ): EngineSnapshot = serial.withLock {
        if (snapshot.owner !== owner) engineFailure(EngineIssue.Host)
        if (edits.isEmpty() || edits.distinctBy { it.path }.size != edits.size) invalidEngine()
        // A previously enabled remote logger can only be stopped by its owner. Never restore an
        // inherited value, accept a profile import, or offer an enable operation through the generic API.
        if (dshUploadModule(ns) && (!remoteLogOptOut || ns != SESSION_LOG_NS || secret ||
                edits.singleOrNull()?.path != listOf("enabled") || edits.single().value != JsonPrimitive(false))) {
            engineFailure(EngineIssue.ReadOnly)
        }
        if (ns == "web" && edits.map { it.path }.toSet() != setOf(listOf("searchProvider"), listOf("fetchProvider"))) {
            invalidEngine()
        }
        val before = snapshot.sections[ns] ?: engineFailure(EngineIssue.Conflict)
        val auxiliary = scoped?.contains("auxiliary-model") == true &&
            (ns == "auxiliary-model" || ns.startsWith("auxiliary-model-"))
        // A task can inherit the shared route. Its revision alone cannot protect
        // a depth chosen for the previous provider while that shared route changes.
        val inheritedEffort = auxiliary && ns != "auxiliary-model" && before["model"]?.value.let {
            it == null || it == JsonPrimitive("auxiliary")
        } && edits.any { it.path == listOf("reasoningEffort") && it.value != null }
        fun verifyShared(data: EngineSnapshot, issue: EngineIssue) {
            if (!auxiliary) return
            val shared = data.sections["auxiliary-model"] ?: engineFailure(issue)
            if (inheritedEffort) {
                val prior = snapshot.sections["auxiliary-model"] ?: engineFailure(issue)
                if (shared.revision != prior.revision ||
                    shared["model"]?.matches(prior["model"] ?: engineFailure(issue)) != true) engineFailure(issue)
            }
        }
        val defaultRoute = ns == SUBAGENT_MODELS && edits.any { it.path.firstOrNull() == SUBAGENT_DEFAULT_MODEL }
        if (defaultRoute) {
            val edit = edits.singleOrNull()?.takeIf { it.path.size == 1 } ?: invalidEngine()
            val field = before[SUBAGENT_DEFAULT_MODEL] ?: engineFailure(EngineIssue.Conflict)
            if (before.locked) engineFailure(EngineIssue.Locked)
            if (secret || !writable(snapshot, before, field)) engineFailure(EngineIssue.ReadOnly)
            // The Host samples its default independently of permission to choose an explicit model.
            edit.value?.let { value ->
                val route = value.subagentRoute() ?: invalidEngine()
                if (models().models.none { it.provider == route.provider && it.id == route.model }) {
                    engineFailure(EngineIssue.UnavailableModel)
                }
            }
        } else if (ns == SUBAGENT_MODELS) checkModels(before, edits)
        repeat(2) { attempt ->
            val fresh = describe()
            verifyShared(fresh, EngineIssue.Conflict)
            if (mediaOnly && (!snapshot.sameMediaTargets(fresh) || snapshot.credentials != fresh.credentials)) {
                engineFailure(if (secret) EngineIssue.Target else EngineIssue.Conflict)
            }
            val fields = edits.map { target(snapshot, fresh, ns, it, secret) }
            val section = fresh.sections.getValue(ns)
            if ((scoped != null || defaultRoute) && section.revision != before.revision) engineFailure(EngineIssue.Conflict)
            if (ns == SUBAGENT_MODELS && before.fields.any { old ->
                    section.find(old.path)?.matches(old) != true
                }) engineFailure(EngineIssue.Conflict)
            val operations = edits.mapIndexedNotNull { index, edit ->
                val field = fields[index]
                when {
                    defaultRoute && sameEngineValue(edit.value, field.user) -> null
                    remoteLogOptOut || secret || ns == "web" || ns == SUBAGENT_MODELS || scoped != null && ns.startsWith("auxiliary-model") ||
                        mediaOnly && field.spec.kind == EngineKind.Json -> edit
                    edit.value == null || sameEngineValue(edit.value, field.inherited) ->
                        if (field.modified) EngineChange(edit.path, null) else null
                    sameEngineValue(edit.value, field.current) -> null
                    else -> edit
                }
            }
            if (operations.isEmpty()) return@withLock fresh
            val ref = fields.singleOrNull()?.credential
            try {
                if (secret && ref != null) {
                    val next = operations.single().value
                    call(if (next == null) "credentials/unset" else "credentials/set", buildJsonObject {
                        put("ref", ref)
                        if (next != null) put("value", next)
                    })
                } else {
                    checkLive()
                    onMutating()
                    val result = call("settings/mutate", buildJsonObject {
                        put("ns", ns)
                        put("expectedRevision", section.revision)
                        put("ops", JsonArray(operations.map(EngineChange::wire)))
                    })
                    if (result is JsonObject && "ns" in result && result.engineText("ns") != ns) {
                        engineFailure(EngineIssue.Unconfirmed)
                    }
                }
            } catch (error: DshRemoteException) {
                when {
                    error.code == "settings/conflict" && scoped == null && ns != SUBAGENT_MODELS && !secret && !mediaOnly &&
                        attempt == 0 -> return@repeat
                    error.code == "settings/conflict" -> engineFailure(EngineIssue.Conflict)
                    error.message.contains("overridden by a home patch", true) -> engineFailure(EngineIssue.Locked)
                    else -> engineFailure(EngineIssue.Rejected)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (known: EngineFailure) {
                throw known
            } catch (_: Exception) {
                // A transport break after handing off a mutation is not a reason to replay it.
                engineFailure(EngineIssue.Unconfirmed)
            }
            val after = try {
                describe()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                checkLive()
                engineFailure(EngineIssue.Unconfirmed)
            }
            if (mediaOnly && secret && !fresh.sameMediaTargets(after)) engineFailure(EngineIssue.Unconfirmed)
            verifyShared(after, EngineIssue.Unconfirmed)
            confirm(after, section, operations, secret, ref, auxiliary)
            return@withLock after
        }
        engineFailure(EngineIssue.Conflict)
    }

    private suspend fun checkModels(before: EngineSection, edits: List<EngineChange>) {
        val changes = edits.associateBy { it.path.singleOrNull() ?: invalidEngine() }
        val parent = changes[SUBAGENT_PARENT_MODEL]
        if (parent != null && (before.parentModelSetting() == null ||
                parent.value != JsonPrimitive(false) && parent.value != JsonPrimitive(true))) invalidEngine()
        val next = changes["allowedModels"]?.let { it.value as? JsonArray ?: invalidEngine() }
        val enabled = changes["enabled"]?.value?.let { it == JsonPrimitive(true) } ?: before.enabled("enabled")
        val previous = before.routes()
        val routes = next?.map { it.subagentRoute() ?: invalidEngine() } ?: previous
        if (enabled && routes.isEmpty() && parent == null && !before.includesDefaultModel)
            engineFailure(EngineIssue.KeepModel)
        before.fixedAuthorization?.let { fixed ->
            if ((fixed in previous) != (fixed in routes)) engineFailure(EngineIssue.Locked)
        }
        if (routes.distinct().size != routes.size) invalidEngine()
        val additions = routes - previous.toSet()
        if (additions.isNotEmpty()) {
            val catalog = models().models.map { EngineRoute(it.provider, it.id) }.toSet()
            if (!catalog.containsAll(additions)) engineFailure(EngineIssue.UnavailableModel)
        }
    }

    private fun confirm(
        fresh: EngineSnapshot, previous: EngineSection, operations: List<EngineChange>, secret: Boolean, ref: String?,
        auxiliary: Boolean,
    ) {
        val section = fresh.sections[previous.ns] ?: engineFailure(EngineIssue.Unconfirmed)
        if (section.revision < previous.revision || section.locked) engineFailure(EngineIssue.Unconfirmed)
        if (previous.ns == SUBAGENT_MODELS) {
            // A successful toggle must not silently change the other grants or the default.
            for (name in listOf("enabled", "allowedModels", SUBAGENT_DEFAULT_MODEL, SUBAGENT_PARENT_MODEL)) {
                if (operations.none { it.path == listOf(name) } &&
                    !sameEngineValue(section[name]?.current, previous[name]?.current)) engineFailure(EngineIssue.Unconfirmed)
            }
        }
        for (change in operations) {
            val field = section.find(change.path) ?: engineFailure(EngineIssue.Unconfirmed)
            val applied = when {
                secret -> field.secret && field.credential == ref &&
                    (ref == null || ref in fresh.credentials) && fresh.configured(field) == (change.value != null)
                auxiliary -> !field.secret && writable(fresh, section, field) &&
                    field.spec == previous.find(change.path)?.spec && sameEngineValue(field.user, change.value) &&
                    sameEngineValue(field.current, change.value ?: field.inherited)
                previous.ns == SUBAGENT_MODELS && field.name in setOf(SUBAGENT_DEFAULT_MODEL, SUBAGENT_PARENT_MODEL) ->
                    !field.unbound && sameEngineValue(field.user, change.value) &&
                        sameEngineValue(field.current, change.value ?: field.inherited)
                change.value != null -> sameEngineValue(field.value, change.value)
                else -> !field.modified && (field.inherited == null || sameEngineValue(field.value, field.inherited))
            }
            if (!applied) engineFailure(EngineIssue.Unconfirmed)
        }
    }
}
