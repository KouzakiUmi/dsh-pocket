package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentCommand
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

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
    private val commandLogin: String? = null,
) {
    constructor(store: PrefsStore, hostKey: String, commandLogin: String? = null) :
        this(hostKey, store::string, store::putString, commandLogin = commandLogin)

    internal fun supports(backend: String) = hostKey.isNotBlank() && backend.isNotBlank() && '@' !in backend

    // The login key is a random in-process visit ID. Never key the cache by a password
    // or load an old Flutter inventory that cannot prove which login it came from.
    private fun commandKey(backend: String) = "agent_commands.$hostKey.$backend"
    private fun canCache(backend: String) = supports(backend) && !commandLogin.isNullOrBlank()
    private val inventories = mutableMapOf<String, List<AgentCommand>>()

    internal suspend fun loadCommands(backend: String): List<AgentCommand> = serial.withLock {
        if (!canCache(backend)) return@withLock emptyList()
        inventories[backend]?.let { return@withLock it }
        try {
            val raw = withContext(io) { read(commandKey(backend)) } ?: return@withLock emptyList()
            if (raw.length > 32768) return@withLock emptyList()
            val saved = Json.parseToJsonElement(raw).jsonObject
            if (saved["login"] != JsonPrimitive(commandLogin) || saved["host"] != JsonPrimitive(hostKey) ||
                saved["backend"] != JsonPrimitive(backend)) return@withLock emptyList()
            (saved["rows"] as? JsonArray).orEmpty().take(200).mapNotNull { item ->
                val row = item as? JsonObject ?: return@mapNotNull null
                val name = (row["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
                if (!commandName.matches(name)) return@mapNotNull null
                AgentCommand(name, argumentHint = if (row["args"] == JsonPrimitive(true)) "…" else null)
            }.distinctBy { it.name }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal suspend fun saveCommands(backend: String, commands: List<AgentCommand>, current: () -> Boolean) =
        serial.withLock {
            if (!canCache(backend) || !current()) return@withLock
            // Only identifiers and the existence of an argument survive. Descriptions,
            // hints, typed values and workspace paths are all deliberately omitted.
            val rows = commands.asSequence().filter { commandName.matches(it.name) }.distinctBy { it.name }
                .take(200).map { AgentCommand(it.name, argumentHint = if (it.argumentHint.isNullOrBlank()) null else "…") }
                .toList()
            if (inventories[backend] == rows) return@withLock
            inventories[backend] = rows
            val record = buildJsonObject {
                put("host", hostKey)
                put("backend", backend)
                put("login", commandLogin)
                put("rows", JsonArray(rows.map { row -> buildJsonObject {
                    put("name", row.name)
                    if (row.argumentHint != null) put("args", true)
                } }))
            }
            try {
                withContext(io) { write(commandKey(backend), record.toString()) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A preference failure must not retry a host operation or restore withdrawn rows.
            }
            Unit
        }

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
        val commandName = Regex("[A-Za-z0-9][A-Za-z0-9_.:-]{0,95}")
        // A new route can open another conversation before the previous preference commit returns.
        val serial = Mutex()
    }
}
