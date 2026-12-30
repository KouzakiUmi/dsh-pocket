package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrierRefusedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.time.Instant
import java.util.Collections
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

fun Throwable.invalidatesAgentHistory(): Boolean = this is DshCarrierRefusedException ||
    this is DshHttpException && requiresSignIn || this is DshRemoteException && code.substringAfterLast('/') in setOf(
        "catalog-stale", "forbidden", "owner-required", "unauthorized", "unauthenticated", "access-denied", "permission-denied",
    )

/** Shared by the pages of a single authenticated directory. Access changes on the main thread. */
class AgentSessionCatalog internal constructor(
    private val hostKey: String, private val readPref: (String) -> String?,
    private val writePref: (String, String) -> Boolean, private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(store: PrefsStore, hostKey: String) : this(hostKey, store::string, store::putString)

    private val entries = mutableStateMapOf<String, AgentSessionSnapshotStore>()
    private val rejected = mutableSetOf<String>()
    private var retired = false
    var revision: Long = 0
        private set

    operator fun get(backend: String) = entries[backend]

    /** A late probe cannot reinstate a directory superseded by a newer list or a refusal. */
    fun confirm(rows: List<AgentBackendInfo>, started: Long, live: List<AgentLiveSession> = emptyList()) {
        if (retired || started != revision) return
        val unique = rows.groupBy { it.id }.mapNotNull { (id, matches) -> matches.singleOrNull()?.let { id to it } }.toMap()
        for (id in entries.keys.toList()) if (id !in unique) reject(id, entries[id])
        for ((id, row) in unique) {
            val old = entries[id]
            val route = if (row.catalogScope == null) row.copy(unchecked = false, stale = false).modelRoute() else null
            val store = if (old != null && old.catalogScope == row.catalogScope && old.legacyRoute == route) old else {
                old?.retire()
                revision++
                AgentSessionSnapshotStore(hostKey, readPref, writePref, io,
                    lifetime = UUID.randomUUID().toString(), catalogScope = row.catalogScope,
                    legacyRoute = route, allowDiskRead = id !in rejected).also { entries[id] = it }
            }
            store.update(row, live)
        }
    }

    fun reject(id: String, shown: AgentSessionSnapshotStore?) {
        if (entries[id] !== shown) return
        entries.remove(id)?.retire()
        rejected.add(id)
        revision++
    }

    fun rejectAll(started: Long) {
        if (started != revision) return
        revision++
        for (id in entries.keys.toList()) reject(id, entries[id])
    }

    fun retire() {
        retired = true
        rejectAll(revision)
    }
}

/**
 * Authorized routes use v2 with a Host scope, or memory alone when no scope is advertised.
 * Standalone legacy readers retain the Flutter v1 format. Both formats limit disk snapshots
 * to 100 rows per folder and the 6 most recent folders per backend.
 */
class AgentSessionSnapshotStore internal constructor(
    private val hostKey: String,
    private val readPref: (String) -> String?,
    private val writePref: (String, String) -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val lifetime: String? = null,
    val catalogScope: String? = null,
    internal val legacyRoute: AgentModelRoute? = null,
    @Volatile private var allowDiskRead: Boolean = true,
) {
    constructor(store: PrefsStore, hostKey: String) :
        this(hostKey, store::string, store::putString)

    @Volatile var active: Boolean = true
        private set
    var backend by mutableStateOf<AgentBackendInfo?>(null)
        private set
    var live by mutableStateOf<List<AgentLiveSession>>(emptyList())
        private set

    /** Do not mix saved history with a retained process from another login. The complete
     * process roster remains available independently to the running-session manager. */
    fun accepts(session: AgentLiveSession): Boolean {
        val info = backend ?: return false
        if (!active || session.backendId != info.id || session.catalogScope != catalogScope) return false
        if (catalogScope != null) return true
        val route = session.modelRoute(info.copy(unchecked = false, stale = false))
        return route == legacyRoute || (route == AgentModelRoute.Unknown && legacyRoute is AgentModelRoute.Channel)
    }

    internal fun update(row: AgentBackendInfo, sessions: List<AgentLiveSession>) {
        // A live-only read does not probe the binary. Preserve a verified result in this scope.
        if (!row.unchecked || backend?.unchecked != false) backend = row
        live = sessions.filter { it.status != "disposed" && accepts(it) }
    }

    private val persistent get() = lifetime == null || catalogScope != null
    private fun prefKey(backendId: String) = if (lifetime == null) "$PREFIX.$hostKey.$backendId"
        else "agent_sessions_v2.$hostKey.$backendId"
    private fun memKey(backendId: String, cwd: String?) = "${lifetime ?: hostKey}\n$backendId\n${cwd.orEmpty()}"

    internal fun retire() {
        active = false
        backend = null
        live = emptyList()
        synchronized(memory) { memory.keys.removeAll { it.startsWith("$lifetime\n") } }
    }

    private fun readScopes(backend: String): JsonObject? {
        if (!active || !persistent || !allowDiskRead) return null
        val root = readPref(prefKey(backend))?.let { Json.parseToJsonElement(it).jsonObject } ?: return null
        if (lifetime == null) return root
        if ((root["catalogScope"] as? JsonPrimitive)?.contentOrNull != catalogScope) return null
        return root["folders"] as? JsonObject
    }

    private fun writeScopes(backend: String, scopes: JsonObject) {
        if (!active || !persistent) return
        val value = if (lifetime == null) scopes else buildJsonObject {
            put("catalogScope", catalogScope)
            put("folders", scopes)
        }
        if (active && writePref(prefKey(backend), value.toString())) allowDiskRead = true
    }

    /** Zero-latency synchronous hit from process memory. */
    fun peek(backendId: String, cwd: String?): List<AgentSessionSummary>? {
        if (!active || hostKey.isBlank() || backendId.isBlank()) return null
        return memory[memKey(backendId, cwd)]
    }

    /** Returns memory hit or reads the persisted disk snapshot on [io]. */
    suspend fun load(backendId: String, cwd: String?): List<AgentSessionSummary>? {
        if (hostKey.isBlank() || backendId.isBlank()) return null
        peek(backendId, cwd)?.let { return it }
        if (!active || !persistent) return null
        return try {
            serial.withLock {
                val loaded = withContext(io) {
                    readScopes(backendId)?.let { decodeScope(it, cwd.orEmpty()) }
                }
                val key = memKey(backendId, cwd)
                synchronized(memory) { if (!active) null else memory[key] ?: loaded?.also { memory[key] = it } }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** Publishes to memory immediately and persists the pruned map on [io]. */
    suspend fun save(backendId: String, cwd: String?, rows: List<AgentSessionSummary>) {
        if (hostKey.isBlank() || backendId.isBlank()) return
        val kept = rows
            .filter { it.id.isNotBlank() }
            .sortedByDescending { it.updatedAt ?: Instant.EPOCH }
        synchronized(memory) {
            if (!active) return
            memory[memKey(backendId, cwd)] = kept
        }
        if (!persistent) return
        val stamp = nowMs()
        val scope = cwd.orEmpty()
        try {
            serial.withLock {
                withContext(io) {
                    val existing = runCatching { readScopes(backendId) }.getOrNull().orEmpty()
                    val merged = existing.toMutableMap()
                    merged[scope] = encodeScope(kept.take(MAX_ROWS), stamp)
                    val trimmedKeys = merged.entries
                        .sortedByDescending { (_, v) ->
                            ((v as? JsonObject)?.get("at") as? JsonPrimitive)?.longOrNull ?: 0L
                        }
                        .take(MAX_SCOPES)
                        .map { it.key }
                        .toSet()
                    val payload = buildJsonObject {
                        for ((k, v) in merged) if (k in trimmedKeys) put(k, v)
                    }
                    writeScopes(backendId, payload)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Snapshot persistence is best-effort; memory already holds the fresh list.
        }
    }

    /** Update both the folder and all-projects views without making an old snapshot fresh. */
    suspend fun change(backendId: String, sessionId: String, title: String?) {
        if (!active || hostKey.isBlank() || backendId.isBlank() || sessionId.isBlank()) return
        val prefix = memKey(backendId, null)
        try {
            serial.withLock {
                synchronized(memory) {
                    for (entry in memory.entries) if (entry.key.startsWith(prefix)) {
                        entry.setValue(entry.value.mapNotNull { row ->
                            if (row.id != sessionId) row else title?.let { row.copy(title = it) }
                        })
                    }
                }
                withContext(io) {
                    val scopes = readScopes(backendId) ?: return@withContext
                    val result = scopes.mapValues { (_, value) ->
                        val folder = value as? JsonObject ?: return@mapValues value
                        val rows = folder["rows"] as? JsonArray ?: return@mapValues value
                        val updated = rows.mapNotNull { item ->
                            val row = item as? JsonObject ?: return@mapNotNull item
                            if ((row["id"] as? JsonPrimitive)?.content != sessionId) row
                            else title?.let { JsonObject(row + ("title" to JsonPrimitive(it))) }
                        }
                        JsonObject(folder + ("rows" to JsonArray(updated)))
                    }
                    writeScopes(backendId, JsonObject(result))
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A successful host change still stands if local persistence is unavailable.
        }
    }

    companion object {
        private const val PREFIX = "agent_sessions_v1"
        private const val MAX_ROWS = 100
        private const val MAX_SCOPES = 6
        private val serial = Mutex()
        private val memory = Collections.synchronizedMap(
            object : LinkedHashMap<String, List<AgentSessionSummary>>(32, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<AgentSessionSummary>>?) =
                    size > 32
            },
        )

        fun clearMemory() = memory.clear()

        internal fun decodeScope(raw: String, scope: String): List<AgentSessionSummary>? =
            decodeScope(Json.parseToJsonElement(raw).jsonObject, scope)

        private fun decodeScope(root: JsonObject, scope: String): List<AgentSessionSummary>? {
            val entry = root[scope] as? JsonObject ?: return null
            val rows = entry["rows"] as? JsonArray ?: return null
            return rows.mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                val id = (obj["id"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                    ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val title = (obj["title"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()
                val cwd = (obj["cwd"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()
                val updatedAt = (obj["updatedAt"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
                    ?.takeIf { it > 0L }?.let(Instant::ofEpochMilli)
                val model = (obj["model"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                AgentSessionSummary(id = id, title = title, cwd = cwd, updatedAt = updatedAt, model = model)
            }
        }

        internal fun encodeScope(rows: List<AgentSessionSummary>, atMs: Long): JsonObject = buildJsonObject {
            put("at", atMs)
            put("rows", buildJsonArray {
                for (row in rows) addJsonObject {
                    put("id", row.id)
                    put("title", row.title)
                    put("cwd", row.cwd)
                    row.updatedAt?.takeIf { it > Instant.EPOCH }?.let { put("updatedAt", it.toEpochMilli()) }
                    row.model?.takeIf { it.isNotBlank() }?.let { put("model", it) }
                }
            })
        }
    }
}
