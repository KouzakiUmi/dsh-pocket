package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentModeAcceptEdits
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentModeAuto
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentModeBypass
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentModeFullAccess
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentModePlan
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentModeReadOnly
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonDefault
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentCommand
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCapabilities
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgyModelCatalog
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Sentinel distinguishing "leave unchanged" from "clear back to Default (null)". */
val KEEP_DEFAULT_VALUE: String = "\u0000__KEEP__"

/** Full Flutter-compatible `agent_defaults.<kind>.<id>.<backend>` record. */
data class AgentChatDefaults(
    val model: String? = null,
    val mode: String? = null,
    val effort: String? = null,
    val busySend: String? = null,
    val learned: Boolean = false,
    val models: List<AgentOption> = emptyList(),
    val modes: List<AgentOption> = emptyList(),
    val efforts: List<AgentOption> = emptyList(),
    val images: Boolean = false,
    val commands: List<AgentCommand> = emptyList(),
    val unreadable: Boolean = false,
)

/** Per-Agent override wins over Host setting, which wins over built-in defaults (Claude/Codex steer, ACP queue). */
fun resolveAgentBusySteer(backendId: String, perAgent: String?, hostBusyEnter: String?): Boolean =
    when (perAgent) {
        "steer" -> true
        "queue" -> false
        else -> when (hostBusyEnter) {
            "steer" -> true
            "queue" -> false
            else -> !backendId.startsWith("acp:")
        }
    }

/** Modes each backend is known to support before the first live session. */
fun agentKnownModes(backend: String, s: L10n): List<AgentOption> = when (backend) {
    "dsh", "acp:dsh" -> listOf(
        AgentOption("default", s.commonDefault),
        AgentOption("bypassPermissions", s.agentModeBypass),
    )
    "claude" -> listOf(
        AgentOption("default", s.commonDefault),
        AgentOption("acceptEdits", s.agentModeAcceptEdits),
        AgentOption("plan", s.agentModePlan),
        AgentOption("bypassPermissions", s.agentModeBypass),
    )
    "codex" -> listOf(
        AgentOption("read-only", s.agentModeReadOnly),
        AgentOption("auto", s.agentModeAuto),
        AgentOption("full-access", s.agentModeFullAccess),
    )
    "acp:agy" -> listOf(
        AgentOption("default", s.commonDefault),
        AgentOption("accept-edits", s.agentModeAcceptEdits),
        AgentOption("auto", s.agentModeAuto),
        AgentOption("plan", s.agentModePlan),
        AgentOption("bypassPermissions", s.agentModeBypass),
    )
    else -> emptyList()
}

private val AGY_PLANNER_FAMILIES = Regex("""^(?:gemini-(?:4-)?(?:neon|carbon|argon)|claude-opus)(?:-|$)""", RegexOption.IGNORE_CASE)
private val AGY_EXECUTOR_FAMILIES = Regex("""^(?:gemini-(?:4-)?(?:helium|hydrogen|neon)|claude-sonnet)(?:-|$)""", RegexOption.IGNORE_CASE)

/**
 * Expands `agy models` families into concrete variant IDs (`<id>-<effort>`) eligible
 * for Orchestrator `planner` or `executor` in `~/.gemini/antigravity-cli/settings.json`.
 */
fun agyOrchestratorChoices(catalog: AgyModelCatalog?, role: String, currentValue: String = ""): List<AgentOption> {
    val families = when (role) {
        "planner" -> AGY_PLANNER_FAMILIES
        "executor" -> AGY_EXECUTOR_FAMILIES
        else -> return emptyList()
    }
    // A catalog without any eligible models for this role is not permission to
    // use every model. In particular, an executor cannot become the planner.
    val source = catalog?.models.orEmpty().filter {
        !it.id.contains("orchestrator", ignoreCase = true) && families.containsMatchIn(it.id)
    }
    val options = mutableListOf<AgentOption>()
    val seen = mutableSetOf<String>()
    for (entry in source) {
        if (entry.efforts.isEmpty()) {
            if (seen.add(entry.id)) options += AgentOption(entry.id, entry.label)
        } else {
            for (effort in entry.efforts) {
                val variantId = "${entry.id}-$effort"
                val title = effort.replaceFirstChar { it.titlecase(Locale.ROOT) }
                if (seen.add(variantId)) options += AgentOption(variantId, "${entry.label} ($title)")
            }
        }
    }
    val trimmed = currentValue.trim()
    if (trimmed.isNotEmpty() && options.none { it.id.equals(trimmed, true) || it.label.equals(trimmed, true) }) {
        options.add(0, AgentOption(trimmed, trimmed))
    }
    return options
}

/** Shared, serialized store for `agent_defaults.<hostKey>.<backend>`. */
class AgentChatDefaultsStore(
    private val hostKey: String,
    private val readPref: (String) -> String?,
    private val writePref: (String, String) -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val lock: Mutex = sharedLock,
) {
    constructor(store: PrefsStore, hostKey: String) :
        this(hostKey, store::string, store::putString)

    fun supports(backend: String) = hostKey.isNotBlank() && backend.isNotBlank() && '@' !in backend

    private fun key(backend: String) = "agent_defaults.$hostKey.$backend"

    private fun readRecord(backend: String): JsonObject {
        val raw = readPref(key(backend)) ?: return JsonObject(emptyMap())
        return Json.parseToJsonElement(raw).jsonObject
    }

    suspend fun load(backend: String): AgentChatDefaults {
        if (!supports(backend)) return AgentChatDefaults()
        return lock.withLock {
            try {
                withContext(io) { decode(readRecord(backend)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                AgentChatDefaults(unreadable = true)
            }
        }
    }

    /** Updates any non-[KEEP_DEFAULT_VALUE] pick; `null` clears back to the backend's own default. */
    suspend fun savePick(
        backend: String,
        model: String? = KEEP_DEFAULT_VALUE,
        mode: String? = KEEP_DEFAULT_VALUE,
        effort: String? = KEEP_DEFAULT_VALUE,
        busySend: String? = KEEP_DEFAULT_VALUE,
        current: () -> Boolean = { true },
    ): Boolean {
        if (!supports(backend) || !current()) return false
        return lock.withLock {
            try {
                val latest = withContext(io) { readRecord(backend) }
                if (!current()) return@withLock false
                val next = latest.toMutableMap()
                fun apply(field: String, value: String?) {
                    if (value === KEEP_DEFAULT_VALUE) return
                    val clean = value?.trim()?.takeIf { it.isNotEmpty() && it.length <= 512 }
                    if (clean == null) next.remove(field) else next[field] = JsonPrimitive(clean)
                }
                apply("model", model)
                apply("mode", mode)
                apply("effort", effort)
                if (busySend !== KEEP_DEFAULT_VALUE) {
                    when (busySend) {
                        null -> next.remove("busySend")
                        "steer", "queue" -> next["busySend"] = JsonPrimitive(busySend)
                        else -> return@withLock false
                    }
                }
                if (!current()) return@withLock false
                val saved = withContext(io) { writePref(key(backend), JsonObject(next).toString()) }
                if (saved) revision.value++
                saved
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
    }

    /** Saves the capabilities learned from a live session without overwriting user picks. */
    suspend fun learn(backend: String, capabilities: AgentSessionCapabilities): Boolean {
        if (!supports(backend)) return false
        return lock.withLock {
            try {
                val latest = withContext(io) { readRecord(backend) }
                val next = latest.toMutableMap()
                next["learned"] = JsonPrimitive(true)
                if (capabilities.models.isNotEmpty() || latest["models"] == null) {
                    next["models"] = encodeOptions(capabilities.models)
                }
                if (capabilities.modes.isNotEmpty() || latest["modes"] == null) {
                    next["modes"] = encodeOptions(capabilities.modes)
                }
                if (capabilities.efforts.isNotEmpty() || latest["efforts"] == null) {
                    next["efforts"] = encodeOptions(capabilities.efforts)
                }
                next["images"] = JsonPrimitive(capabilities.imageLimits != null)
                val updated = JsonObject(next)
                if (updated == latest) return@withLock true
                withContext(io) { writePref(key(backend), updated.toString()) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
    }

    companion object {
        val sharedLock = Mutex()
        val revision = MutableStateFlow(0L)

        private fun JsonObject.cleanString(name: String): String? =
            (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                ?.takeIf { it.isNotBlank() && it.length <= 512 }

        private fun decodeOptions(value: Any?): List<AgentOption> =
            (value as? JsonArray).orEmpty().mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                val id = obj.cleanString("id") ?: return@mapNotNull null
                val label = (obj["label"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                    ?.takeIf { it.isNotBlank() } ?: id
                val description = (obj["description"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                AgentOption(id, label, description)
            }

        private fun decodeCommands(value: Any?): List<AgentCommand> =
            (value as? JsonArray).orEmpty().mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                val name = obj.cleanString("name")?.removePrefix("/") ?: return@mapNotNull null
                val description = (obj["description"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                val hint = (obj["argumentHint"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                AgentCommand(name, description, hint)
            }

        private fun encodeOptions(options: List<AgentOption>): JsonArray = buildJsonArray {
            for (opt in options) addJsonObject {
                put("id", opt.id)
                put("label", opt.label)
                opt.description?.takeIf { it.isNotBlank() }?.let { put("description", it) }
            }
        }

        internal fun decode(map: JsonObject): AgentChatDefaults = AgentChatDefaults(
            model = map.cleanString("model"),
            mode = map.cleanString("mode"),
            effort = map.cleanString("effort"),
            busySend = map.cleanString("busySend")?.takeIf { it == "steer" || it == "queue" },
            learned = (map["learned"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true,
            models = decodeOptions(map["models"]),
            modes = decodeOptions(map["modes"]),
            efforts = decodeOptions(map["efforts"]),
            images = (map["images"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true,
            commands = decodeCommands(map["commands"]),
        )
    }
}
