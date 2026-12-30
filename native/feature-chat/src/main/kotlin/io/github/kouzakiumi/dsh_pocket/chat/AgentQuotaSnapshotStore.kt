package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentAccountQuota
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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

/** Only the Host can associate its current CLI instance with an opaque account generation. */
@ConsistentCopyVisibility
data class AgentQuotaScope private constructor(val backend: String, val instance: String, val token: String) {
    internal val key get() = "$instance.$token"

    companion object {
        private val opaqueId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        fun from(backend: String, instance: String?, token: String?): AgentQuotaScope? {
            if (!AgentAccountQuota.supports(backend) || instance == null || token == null ||
                !opaqueId.matches(instance) || !opaqueId.matches(token)) return null
            return AgentQuotaScope(backend, instance, token)
        }
    }
}

/** A missing scope on an older Host is never interpreted as the default account. */
class AgentQuotaSnapshotStore internal constructor(
    private val hostKey: String,
    private val readPref: (String) -> String?,
    private val writePref: (String, String) -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val removePref: (String) -> Boolean = { writePref(it, "{}") },
) {
    constructor(store: PrefsStore, hostKey: String) :
        this(hostKey, store::string, store::putString, removePref = store::remove)

    private fun prefKey(scope: AgentQuotaScope) = "agent_quota_v2.$hostKey.${scope.backend}"
    private fun readScopes(scope: AgentQuotaScope): String? {
        // A v1 channel label can't prove who owned the cached reading.
        val legacy = "agent_quota_v1.$hostKey.${scope.backend}"
        if (readPref(legacy) != null) removePref(legacy)
        return readPref(prefKey(scope))
    }

    fun peek(scope: AgentQuotaScope): CachedAgentQuota? =
        synchronized(memory) { memory[hostKey to scope]?.reading }

    suspend fun load(scope: AgentQuotaScope): CachedAgentQuota? {
        if (hostKey.isBlank()) return null
        val key = hostKey to scope
        synchronized(memory) { memory[key]?.let { return it.reading } }
        return try {
            withContext(io) {
                serial.withLock {
                    synchronized(memory) { memory[key] }?.let { return@withLock it.reading }
                    val disk = readScopes(scope)?.let { decodeScope(it, scope.key, scope.backend) }
                    synchronized(memory) {
                        // The record may now be an explicit refusal. Never restore an earlier disk read.
                        val latest = memory[key]
                        if (latest != null) latest.reading else disk.also {
                            memory[key] = Record(it)
                            trimMemory()
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    suspend fun save(
        scope: AgentQuotaScope,
        value: AgentAccountQuota,
        updatedAt: Instant = Instant.ofEpochMilli(nowMs()),
    ) = replace(scope, if (value.status == AgentAccountQuota.Status.Reported) CachedAgentQuota(value, updatedAt) else null)

    suspend fun clear(scope: AgentQuotaScope) = replace(scope, null)

    private suspend fun replace(scope: AgentQuotaScope, reading: CachedAgentQuota?) {
        if (hostKey.isBlank()) return
        val key = hostKey to scope
        val change = Record(reading, writing = true)
        // Publish before dispatching I/O so even an immediate reopen sees a withdrawal.
        synchronized(memory) { memory[key] = change }
        try {
            withContext(NonCancellable + io) {
                serial.withLock {
                    if (synchronized(memory) { memory[key] !== change }) return@withLock
                    val existing = runCatching {
                        readScopes(scope)?.let { Json.parseToJsonElement(it) as? JsonObject }
                    }.getOrNull().orEmpty()
                    val merged = existing.toMutableMap()
                    if (reading == null) merged.remove(scope.key) else {
                        merged.keys.removeAll { it.startsWith("${scope.instance}.") }
                        merged[scope.key] = encodeScope(reading)
                    }
                    val newest = merged.entries.sortedByDescending { (_, value) ->
                        ((value as? JsonObject)?.get("at") as? JsonPrimitive)?.longOrNull ?: 0L
                    }.take(MAX_SCOPES)
                    if (newest.isEmpty()) removePref(prefKey(scope))
                    else writePref(prefKey(scope), JsonObject(newest.associate { it.toPair() }).toString())
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Memory remains authoritative if preferences cannot be written.
        } finally {
            synchronized(memory) {
                change.writing = false
                trimMemory()
            }
        }
    }

    private class Record(val reading: CachedAgentQuota?, var writing: Boolean = false)

    companion object {
        private const val MAX_SCOPES = 6
        const val TTL_SECONDS = 300L
        private val serial = Mutex()
        private val memory = LinkedHashMap<Pair<String, AgentQuotaScope>, Record>(32, 0.75f, true)

        private fun trimMemory() {
            if (memory.size <= 32) return
            val oldest = memory.entries.iterator()
            while (memory.size > 32 && oldest.hasNext()) if (!oldest.next().value.writing) oldest.remove()
        }

        fun clearMemory() = synchronized(memory) { memory.clear() }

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
