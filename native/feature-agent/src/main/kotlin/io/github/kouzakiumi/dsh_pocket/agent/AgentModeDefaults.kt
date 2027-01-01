package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.chat.AgentChatDefaults
import io.github.kouzakiumi.dsh_pocket.chat.AgentChatDefaultsStore
import io.github.kouzakiumi.dsh_pocket.chat.AgentModelRoute
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentCommand
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCapabilities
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.jsonObject

/** Owned by one authenticated Host, shared by its standalone and embedded Agent routes.
 * A new login has an empty inventory, even for an identical host profile. */
class AgentCommandInventory {
    private val slots = mutableMapOf<Pair<String, String>, MutableStateFlow<List<AgentCommand>>>()

    @Synchronized
    internal fun slot(host: String, backend: String) =
        slots.getOrPut(host to backend) { MutableStateFlow(emptyList()) }
}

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
    private val commandInventory: AgentCommandInventory? = null,
) {
    constructor(store: PrefsStore, hostKey: String, commandInventory: AgentCommandInventory? = null) :
        this(hostKey, store::string, store::putString, commandInventory = commandInventory)

    internal fun supports(backend: String) = hostKey.isNotBlank() && backend.isNotBlank() && '@' !in backend

    internal fun commands(backend: String) = if (supports(backend)) commandInventory?.slot(hostKey, backend) else null

    private fun defaultBackendKey() = "agent_default_backend.$hostKey"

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

    internal suspend fun loadDefaultBackend(): String? = serial.withLock {
        if (hostKey.isBlank()) return@withLock null
        try {
            withContext(io) {
                read(defaultBackendKey())?.trim()?.takeIf { it.isNotBlank() && it.length <= 128 && '@' !in it }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    internal suspend fun saveDefaultBackend(backend: String, current: () -> Boolean): Boolean = serial.withLock {
        val clean = backend.trim()
        if (!supports(clean) || clean.length > 128 || !current()) return@withLock false
        try {
            val latest = withContext(io) {
                read(defaultBackendKey())?.trim()?.takeIf { it.isNotBlank() && it.length <= 128 && '@' !in it }
            }
            if (latest == clean) return@withLock true
            if (!current()) return@withLock false
            val saved = withContext(io) { write(defaultBackendKey(), clean) }
            if (saved) AgentChatDefaultsStore.revision.value++
            saved
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    private fun store() = AgentChatDefaultsStore(hostKey, read, write, io, serial)

    internal suspend fun loadChatDefaults(backend: String): AgentChatDefaults = store().load(backend)

    internal suspend fun newChatDefaults(backend: String) = store().newChat(backend)

    internal suspend fun learn(
        backend: String, capabilities: AgentSessionCapabilities, route: AgentModelRoute, current: () -> Boolean,
    ): Boolean = store().learn(backend, capabilities, route, current)

    internal suspend fun saveBusySend(backend: String, busySend: String?, current: () -> Boolean): Boolean =
        store().savePick(backend, busySend = busySend, current = current)

    internal suspend fun save(backend: String, mode: String, previous: String?, current: () -> Boolean): Boolean =
        serial.withLock {
            if (!supports(backend) || mode.isBlank() || mode.length > 512 || mode == previous || !current()) {
                return@withLock false
            }
            try {
                val latest = withContext(io) { record(backend) }
                // A second sheet may have saved a different choice while confirmation was open.
                if (latest.mode != previous || !current()) return@withLock false
                val saved = withContext(io) {
                    val next = JsonObject(latest + ("mode" to JsonPrimitive(mode)))
                    write("agent_defaults.$hostKey.$backend", next.toString())
                }
                if (saved) AgentChatDefaultsStore.revision.value++
                saved
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }

    /** Hive also consumes the model and reasoning fields of this exact host's Pi record. */
    suspend fun reconcilePi(
        provider: String, retained: Set<String>, offOnly: Set<String>, current: () -> Boolean,
    ): Boolean = serial.withLock {
        val backend = "acp:pi"
        if (!supports(backend) || !current() || provider.isBlank() || '/' in provider) return@withLock false
        try {
            val latest = withContext(io) { record(backend) }
            fun JsonObject.id(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
            fun unavailable(id: String?) = id != null && id.startsWith("$provider/") && id !in retained
            val choice = latest.id("model")
            val next = latest.toMutableMap()
            if (unavailable(choice)) next.remove("model")
            if (unavailable(choice) || (choice != null && choice.startsWith("$provider/") &&
                    choice in offOnly && latest.id("effort") != "off")) {
                next.remove("effort")
                next.remove("efforts")
            }
            (latest["models"] as? JsonArray)?.let { rows ->
                next["models"] = JsonArray(rows.filterNot { unavailable((it as? JsonObject)?.id("id")) })
            }
            if (next == latest) return@withLock true
            if (!current()) return@withLock false
            withContext(io) {
                record(backend) == latest && write("agent_defaults.$hostKey.$backend", JsonObject(next).toString())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Never overwrite unreadable preferences or turn a local failure into another Host write.
            false
        }
    }

    private companion object {
        // A new route can open another conversation before the previous preference commit returns.
        val serial = AgentChatDefaultsStore.sharedLock
    }
}
