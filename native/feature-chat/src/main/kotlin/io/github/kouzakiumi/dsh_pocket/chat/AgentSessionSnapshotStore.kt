package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import java.time.Instant
import java.util.Collections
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

/**
 * Persistent local snapshots for Agent session lists, compatible with Flutter's
 * `agent_sessions_v1.<kind>.<id>.<backend>` preference format (100 rows per folder,
 * 6 most-recent folders per backend).
 */
class AgentSessionSnapshotStore internal constructor(
    private val hostKey: String,
    private val readPref: (String) -> String?,
    private val writePref: (String, String) -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    constructor(store: PrefsStore, hostKey: String) :
        this(hostKey, store::string, store::putString)

    private fun prefKey(backendId: String) = "$PREFIX.$hostKey.$backendId"
    private fun memKey(backendId: String, cwd: String?) = "$hostKey\n$backendId\n${cwd.orEmpty()}"

    /** Zero-latency synchronous hit from process memory. */
    fun peek(backendId: String, cwd: String?): List<AgentSessionSummary>? {
        if (hostKey.isBlank() || backendId.isBlank()) return null
        return memory[memKey(backendId, cwd)]
    }

    /** Returns memory hit or reads the persisted disk snapshot on [io]. */
    suspend fun load(backendId: String, cwd: String?): List<AgentSessionSummary>? {
        if (hostKey.isBlank() || backendId.isBlank()) return null
        peek(backendId, cwd)?.let { return it }
        return try {
            serial.withLock {
                val loaded = withContext(io) {
                    val raw = readPref(prefKey(backendId)) ?: return@withContext null
                    decodeScope(raw, cwd.orEmpty())
                }
                val key = memKey(backendId, cwd)
                synchronized(memory) { memory[key] ?: loaded?.also { memory[key] = it } }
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
        memory[memKey(backendId, cwd)] = kept
        val stamp = nowMs()
        val scope = cwd.orEmpty()
        try {
            serial.withLock {
                withContext(io) {
                    val existing = runCatching {
                        readPref(prefKey(backendId))?.let { Json.parseToJsonElement(it).jsonObject }
                    }.getOrNull().orEmpty()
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
                    writePref(prefKey(backendId), payload.toString())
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
        if (hostKey.isBlank() || backendId.isBlank() || sessionId.isBlank()) return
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
                    val key = prefKey(backendId)
                    val raw = readPref(key) ?: return@withContext
                    val scopes = Json.parseToJsonElement(raw).jsonObject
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
                    writePref(key, JsonObject(result).toString())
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

        internal fun decodeScope(raw: String, scope: String): List<AgentSessionSummary>? {
            val root = Json.parseToJsonElement(raw).jsonObject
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
