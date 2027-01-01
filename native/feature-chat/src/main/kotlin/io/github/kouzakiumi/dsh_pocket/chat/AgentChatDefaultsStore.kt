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
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentCommand
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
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
import kotlinx.serialization.json.JsonElement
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

/** Only a Host channel id can select saved models. Display names and credentials never form keys. */
sealed interface AgentModelRoute {
    data object Official : AgentModelRoute
    data object Unknown : AgentModelRoute
    data class Channel(val id: String) : AgentModelRoute

    companion object {
        fun channel(id: String?): AgentModelRoute =
            if (id.isNullOrBlank() || id.length > 512 || id.any(Char::isISOControl)) Unknown else Channel(id)
    }
}

private fun JsonObject?.modelRoute(): AgentModelRoute =
    AgentModelRoute.channel((this?.get("id") as? JsonPrimitive)?.takeIf { it.isString }?.content)

/** Pi has concurrent providers whose names are already part of the model id. */
fun AgentBackendInfo.modelRoute(): AgentModelRoute = when {
    id == "acp:pi" -> AgentModelRoute.Official
    stale || unchecked -> AgentModelRoute.Unknown
    activeChannel != null -> activeChannel.modelRoute()
    apiKey != null -> (apiKey as? JsonObject).modelRoute()
    else -> AgentModelRoute.Official
}

fun AgentLiveSession.modelRoute(backend: AgentBackendInfo?): AgentModelRoute = when {
    backendId == "acp:pi" -> AgentModelRoute.Official
    activeChannel != null -> activeChannel.modelRoute()
    viaGateway == true -> AgentModelRoute.Unknown
    viaGateway == false -> AgentModelRoute.Official
    // Previous Hosts only described channels on the backend list.
    else -> backend?.takeIf { it.id == backendId }?.modelRoute() ?: AgentModelRoute.Official
}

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

private val AGY_ORCHESTRATOR = Regex("""(?:^|[^a-z0-9])orchestrator(?:$|[^a-z0-9])""", RegexOption.IGNORE_CASE)
private val AGY_PLANNER_FAMILIES = Regex("""^(?:gemini-(?:4-)?(?:neon|carbon|argon)|claude-opus)(?:-|$)""", RegexOption.IGNORE_CASE)
private val AGY_EXECUTOR_FAMILIES = Regex("""^(?:gemini-(?:4-)?(?:helium|hydrogen|neon)|claude-sonnet)(?:-|$)""", RegexOption.IGNORE_CASE)

fun isAgyOrchestrator(id: String, label: String) =
    AGY_ORCHESTRATOR.containsMatchIn(id) || AGY_ORCHESTRATOR.containsMatchIn(label)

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
        families.containsMatchIn(it.id) && !isAgyOrchestrator(it.id, it.label)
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

    private suspend fun <T> read(backend: String, failed: T, select: (JsonObject) -> T): T {
        if (!supports(backend)) return select(JsonObject(emptyMap()))
        return lock.withLock {
            try {
                withContext(io) { select(readRecord(backend)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed
            }
        }
    }

    suspend fun load(backend: String, route: AgentModelRoute = AgentModelRoute.Official): AgentChatDefaults =
        read(backend, AgentChatDefaults(unreadable = true)) { decode(it, route) }

    /** Capture once before opening. Only the returned attachment knows which route was actually used. */
    class NewChat internal constructor(private val record: JsonObject) {
        val mode = record.cleanString("mode")

        fun picks(route: AgentModelRoute): AgentChatDefaults {
            val data = runCatching { record.modelsOn(route) }.getOrNull()
            return AgentChatDefaults(
                mode = mode, model = data?.cleanString("model"), effort = data?.cleanString("effort"),
                models = decodeOptions(data?.get("models")),
            )
        }
    }

    suspend fun newChat(backend: String): NewChat = read(backend, NewChat(JsonObject(emptyMap())), ::NewChat)

    /** Updates any non-[KEEP_DEFAULT_VALUE] pick; `null` clears back to the backend's own default. */
    suspend fun savePick(
        backend: String,
        model: String? = KEEP_DEFAULT_VALUE,
        mode: String? = KEEP_DEFAULT_VALUE,
        effort: String? = KEEP_DEFAULT_VALUE,
        busySend: String? = KEEP_DEFAULT_VALUE,
        route: AgentModelRoute = AgentModelRoute.Official,
        current: () -> Boolean = { true },
    ): Boolean {
        if (!supports(backend) || !current()) return false
        val modelChange = model !== KEEP_DEFAULT_VALUE || effort !== KEEP_DEFAULT_VALUE
        if (modelChange && route == AgentModelRoute.Unknown) return false
        return lock.withLock {
            try {
                val latest = withContext(io) { readRecord(backend) }
                if (!current()) return@withLock false
                val next = latest.toMutableMap()
                fun MutableMap<String, JsonElement>.applyPick(field: String, value: String?) {
                    if (value === KEEP_DEFAULT_VALUE) return
                    val clean = value?.trim()?.takeIf { it.isNotEmpty() && it.length <= 512 }
                    if (clean == null) remove(field) else this[field] = JsonPrimitive(clean)
                }
                next.applyPick("mode", mode)
                if (busySend !== KEEP_DEFAULT_VALUE) {
                    when (busySend) {
                        null -> next.remove("busySend")
                        "steer", "queue" -> next["busySend"] = JsonPrimitive(busySend)
                        else -> return@withLock false
                    }
                }
                val updated = if (modelChange) JsonObject(next).updateModels(route) {
                    applyPick("model", model)
                    applyPick("effort", effort)
                } else JsonObject(next)
                if (!current()) return@withLock false
                val saved = withContext(io) { writePref(key(backend), updated.toString()) }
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
    suspend fun learn(
        backend: String, capabilities: AgentSessionCapabilities, route: AgentModelRoute = AgentModelRoute.Official,
        current: () -> Boolean = { true },
    ): Boolean {
        if (!supports(backend) || route == AgentModelRoute.Unknown || !current()) return false
        return lock.withLock {
            try {
                val latest = withContext(io) { readRecord(backend) }
                if (!current()) return@withLock false
                val updated = latest.updateModels(route) {
                    this["learned"] = JsonPrimitive(true)
                    if (capabilities.models.isNotEmpty() || this["models"] == null) {
                        this["models"] = encodeOptions(capabilities.models)
                    }
                    if (capabilities.modes.isNotEmpty() || this["modes"] == null) {
                        this["modes"] = encodeOptions(capabilities.modes)
                    }
                    if (capabilities.efforts.isNotEmpty() || this["efforts"] == null) {
                        this["efforts"] = encodeOptions(capabilities.efforts)
                    }
                    this["images"] = JsonPrimitive(capabilities.imageLimits != null)
                }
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

        // Keep the historical root record for the official login. A channel gets its
        // own directory and picks, without copying or deleting any other channel's choices.
        private const val CHANNELS = "modelChannelDefaults"

        private fun JsonObject.modelsOn(route: AgentModelRoute): JsonObject = when (route) {
            AgentModelRoute.Official -> this
            AgentModelRoute.Unknown -> JsonObject(emptyMap())
            is AgentModelRoute.Channel -> this[CHANNELS]?.jsonObject?.get(route.id)?.jsonObject ?: JsonObject(emptyMap())
        }

        private fun JsonObject.updateModels(
            route: AgentModelRoute, edit: MutableMap<String, JsonElement>.() -> Unit,
        ): JsonObject {
            val next = JsonObject(modelsOn(route).toMutableMap().apply(edit))
            return when (route) {
                AgentModelRoute.Official -> next
                AgentModelRoute.Unknown -> error("Unverified model channel")
                is AgentModelRoute.Channel -> JsonObject(this + (CHANNELS to
                    JsonObject(this[CHANNELS]?.jsonObject.orEmpty() + (route.id to next))))
            }
        }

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

        internal fun decode(root: JsonObject, route: AgentModelRoute = AgentModelRoute.Official): AgentChatDefaults {
            val map = root.modelsOn(route)
            return AgentChatDefaults(
                model = map.cleanString("model"),
                mode = root.cleanString("mode"),
                effort = map.cleanString("effort"),
                busySend = root.cleanString("busySend")?.takeIf { it == "steer" || it == "queue" },
                learned = (map["learned"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true,
                models = decodeOptions(map["models"]),
                modes = decodeOptions(map["modes"]),
                efforts = decodeOptions(map["efforts"]),
                images = (map["images"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true,
                commands = decodeCommands(map["commands"]),
            )
        }
    }
}
