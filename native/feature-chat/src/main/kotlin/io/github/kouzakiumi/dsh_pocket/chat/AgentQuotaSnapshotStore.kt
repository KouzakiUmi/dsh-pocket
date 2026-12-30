package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentAccountQuota
import java.time.Instant
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

data class CachedAgentQuota(val value: AgentAccountQuota, val updatedAt: Instant) {
    fun isFresh(now: Instant = Instant.now(), ttlSeconds: Long = AgentQuotaSnapshotStore.TTL_SECONDS): Boolean =
        value.status == AgentAccountQuota.Status.Reported &&
            updatedAt <= now &&
            now < updatedAt.plusSeconds(ttlSeconds) &&
            value.buckets.none { bucket ->
                bucket.windows.any { window -> window.resetsAt?.let { it <= now } == true }
            }
}

/**
 * Persistent SWR snapshots for Agent subscription account quotas.
 * Only `Reported` readings are stored, keyed per host + backend + channel scope.
 */
class AgentQuotaSnapshotStore internal constructor(
    private val hostKey: String,
    private val readPref: (String) -> String?,
    private val writePref: (String, String) -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    constructor(store: PrefsStore, hostKey: String) :
        this(hostKey, store::string, store::putString)

    private fun prefKey(backendId: String) = "$PREFIX.$hostKey.$backendId"
    private fun memKey(backendId: String, channel: String?) = "$hostKey\n$backendId\n${channel.orEmpty()}"

    /** Zero-latency synchronous hit from process memory. */
    fun peek(backendId: String, channel: String?): CachedAgentQuota? {
        if (hostKey.isBlank() || backendId.isBlank()) return null
        return memory[memKey(backendId, channel)]
    }

    /** Returns memory hit or reads the persisted disk snapshot on [io]. */
    suspend fun load(backendId: String, channel: String?): CachedAgentQuota? {
        if (hostKey.isBlank() || backendId.isBlank()) return null
        peek(backendId, channel)?.let { return it }
        return try {
            val loaded = withContext(io) {
                val raw = readPref(prefKey(backendId)) ?: return@withContext null
                decodeScope(raw, channel.orEmpty(), backendId)
            }
            val key = memKey(backendId, channel)
            synchronized(memory) { memory[key] ?: loaded?.also { memory[key] = it } }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** Publishes to memory immediately and persists the pruned scope map on [io]. */
    suspend fun save(
        backendId: String,
        channel: String?,
        value: AgentAccountQuota,
        updatedAt: Instant = Instant.ofEpochMilli(nowMs()),
    ) {
        if (hostKey.isBlank() || backendId.isBlank()) return
        if (value.status != AgentAccountQuota.Status.Reported) {
            clear(backendId, channel)
            return
        }
        val entry = CachedAgentQuota(value, updatedAt)
        memory[memKey(backendId, channel)] = entry
        val scope = channel.orEmpty()
        try {
            serial.withLock {
                withContext(io) {
                    val existing = runCatching {
                        readPref(prefKey(backendId))?.let { Json.parseToJsonElement(it).let { el -> el as? JsonObject } }
                    }.getOrNull().orEmpty()
                    val merged = existing.toMutableMap()
                    merged[scope] = encodeScope(entry)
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
            // Persistence is best-effort; process memory already holds the fresh reading.
        }
    }

    /** Removes the cached quota for this backend + channel from memory and disk. */
    suspend fun clear(backendId: String, channel: String?) {
        if (hostKey.isBlank() || backendId.isBlank()) return
        memory.remove(memKey(backendId, channel))
        val scope = channel.orEmpty()
        try {
            serial.withLock {
                withContext(io) {
                    val existing = runCatching {
                        readPref(prefKey(backendId))?.let { Json.parseToJsonElement(it) as? JsonObject }
                    }.getOrNull() ?: return@withContext
                    if (scope !in existing) return@withContext
                    val payload = buildJsonObject {
                        for ((k, v) in existing) if (k != scope) put(k, v)
                    }
                    writePref(prefKey(backendId), payload.toString())
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Best-effort cleanup.
        }
    }

    companion object {
        private const val PREFIX = "agent_quota_v1"
        private const val MAX_SCOPES = 6
        const val TTL_SECONDS = 300L
        private val serial = Mutex()
        private val memory = Collections.synchronizedMap(
            object : LinkedHashMap<String, CachedAgentQuota>(32, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedAgentQuota>?) =
                    size > 32
            },
        )

        fun clearMemory() = memory.clear()

        internal fun decodeScope(raw: String, scope: String, backendId: String): CachedAgentQuota? {
            val root = Json.parseToJsonElement(raw) as? JsonObject ?: return null
            val entry = root[scope] as? JsonObject ?: return null
            val at = (entry["at"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
                ?.takeIf { it > 0L } ?: return null
            val quota = AgentAccountQuota.fromJson(entry["quota"], backendId)
            if (quota.status != AgentAccountQuota.Status.Reported) return null
            return CachedAgentQuota(quota, Instant.ofEpochMilli(at))
        }

        internal fun encodeScope(entry: CachedAgentQuota): JsonObject = buildJsonObject {
            put("at", entry.updatedAt.toEpochMilli())
            put("quota", buildJsonObject {
                put("kind", "ok")
                put("buckets", buildJsonArray {
                    for (bucket in entry.value.buckets) addJsonObject {
                        put("label", bucket.label)
                        bucket.balance?.let { put("balance", it) }
                        if (bucket.unlimited) put("unlimited", true)
                        put("windows", buildJsonArray {
                            for (window in bucket.windows) addJsonObject {
                                put("name", window.name)
                                window.resetsAt?.let { put("resetsAt", it.toEpochMilli()) }
                                if (window.remainingAmount != null) put("remainingAmount", window.remainingAmount)
                                else window.utilization?.let { put("utilization", it) }
                            }
                        })
                    }
                })
            })
        }
    }
}
