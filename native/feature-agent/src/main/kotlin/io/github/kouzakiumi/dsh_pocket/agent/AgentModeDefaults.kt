package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** A missing preference means the backend decides. Never display a failed read as that choice. */
data class AgentModeDefault(
    val mode: String? = null,
    val unreadable: Boolean = false,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
)

/** The same host/backend JSON used by Flutter and by the direct Hive preference watch. */
class AgentModeDefaults internal constructor(
    private val hostKey: String,
    private val read: (String) -> String?,
    private val write: (String, String) -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(store: PrefsStore, hostKey: String) : this(hostKey, store::string, store::putString)

    internal fun supports(backend: String) = hostKey.isNotBlank() && backend.isNotBlank() && '@' !in backend

    private fun record(backend: String): JsonObject {
        val raw = read("agent_defaults.$hostKey.$backend") ?: return JsonObject(emptyMap())
        return Json.parseToJsonElement(raw).jsonObject
    }

    private val JsonObject.mode: String? get() = (get("mode") as? JsonPrimitive)
        ?.takeIf { it.isString && it.content.isNotBlank() && it.content.length <= 512 }?.content

    internal suspend fun load(backend: String): AgentModeDefault = serial.withLock {
        try {
            withContext(io) { AgentModeDefault(record(backend).mode) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AgentModeDefault(unreadable = true)
        }
    }

    internal suspend fun save(backend: String, mode: String, previous: String?, current: () -> Boolean): Boolean =
        serial.withLock {
            if (!supports(backend) || mode.isBlank() || mode.length > 512 || mode == previous || !current()) {
                return@withLock false
            }
            try {
                val latest = withContext(io) { record(backend) }
                // A second sheet may have saved a different choice while confirmation was open.
                if (latest.mode != previous || !current()) return@withLock false
                withContext(io) {
                    val next = JsonObject(latest + ("mode" to JsonPrimitive(mode)))
                    write("agent_defaults.$hostKey.$backend", next.toString())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }

    private companion object {
        // A new route can open another conversation before the previous preference commit returns.
        val serial = Mutex()
    }
}
