package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * Replies of the agent channel, ported from Dart `agent_backends_api.dart` and
 * `agent_host_ops.dart`. Unknown fields are ignored; session events stay raw JSON.
 */

/** The running turn a client saw; a cancel names it so it cannot stop a later one. */
data class AgentTurnTarget(val instanceId: String, val turnToken: Long)

data class AgentSessionCost(val amount: Double, val currency: String, val source: String) {
    companion object {
        fun fromJson(json: JsonElement?): AgentSessionCost? {
            val map = json.agentObject() ?: return null
            val amount = map.agentNumber("amount") ?: return null
            val currency = map.agentString("currency") ?: return null
            val source = map.agentString("source") ?: return null
            return AgentSessionCost(amount, currency, source)
        }
    }
}

/** One backend (`claude`, `codex`, `acp:<agent>`) as the Host sees it. */
data class AgentBackendInfo(
    val id: String,
    val label: String,
    val acp: Boolean,
    val installed: Boolean,
    val unchecked: Boolean = false,
    /** `ok` / `missing` / `unknown`, when detection could tell. */
    val auth: String? = null,
    val version: String? = null,
    val hint: String? = null,
    val stale: Boolean = false,
    val loginInSession: Boolean = false,
    val installVersion: String? = null,
    val canUninstall: Boolean = false,
    val resumable: Boolean = false,
    val apiKey: JsonElement? = null,
    val activeChannel: JsonObject? = null,
    val oauth: String? = null,
    val cliConfigured: Boolean = false,
    val canVerifyInstall: Boolean = false,
    val canRename: Boolean = false,
    val canArchive: Boolean = false,
    val canDelete: Boolean = false,
    /** Upstream supports only saved sessions and separates archive from delete. */
    val inactiveRemovalOnly: Boolean = false,
    val canGuardSessionMutations: Boolean = false,
    /** Opaque Host-issued history identity. Never derive it from a key or an account label. */
    val catalogScope: String? = null,
    val piTransport: String? = null,
) {
    val localCliReady: Boolean get() = id in LOCAL_CLI && cliConfigured

    /** The native account page supports known providers. In-session login is a separate capability. */
    val supportsAccountManagement: Boolean
        get() = installed && !unchecked && (id in OAUTH || id == "claude" || id == "codex")

    /** Existing credentials still allow management but do not prompt the user to sign in again. */
    val offerSignIn: Boolean
        get() = supportsAccountManagement && apiKey == null && activeChannel == null && !localCliReady &&
            if (id == "acp:agy" || id == "acp:kiro") signInMissing else oauth != "ok" && auth != "ok"

    val signInMissing: Boolean
        get() {
            if (apiKey != null || activeChannel != null || localCliReady) return false
            // AGY and Kiro probes supersede generic ACP detection, even when inconclusive.
            if ((id == "acp:agy" || id == "acp:kiro") && oauth != null) return oauth == "missing"
            return auth == "missing" && !(id in OAUTH && oauth == "ok")
        }

    companion object {
        private val LOCAL_CLI = setOf("acp:qwen", "acp:pi", "acp:opencode", "acp:perch", "acp:devin", "acp:kiro")
        private val OAUTH = LOCAL_CLI + "acp:agy"

        fun fromJson(json: JsonElement?): AgentBackendInfo {
            val map = json.agentObjectOrEmpty()
            val id = map.agentString("id")?.takeIf { it.isNotEmpty() }
                ?: throw DshProtocolException("agent-backends: backend without id")
            return AgentBackendInfo(
                id = id,
                label = map.agentString("label") ?: id,
                piTransport = if (id == "acp:pi") map.piTransport() else null,
                catalogScope = map.agentString("catalogScope")?.takeIf { it.isNotBlank() && it.length <= 128 },
                acp = map.agentString("kind") == "acp",
                installed = map.agentBoolean("installed") ?: false,
                unchecked = map.agentBoolean("unknown") == true,
                auth = map.agentString("auth"),
                version = map.agentString("version"),
                hint = map.agentString("hint"),
                stale = map.agentBoolean("stale") ?: false,
                loginInSession = map.agentBoolean("loginInSession") ?: false,
                installVersion = map["install"].agentObjectOrEmpty().agentString("version"),
                canUninstall = map.agentBoolean("canUninstall") ?: false,
                resumable = map.agentBoolean("resumable") ?: false,
                apiKey = map["apiKey"]?.takeIf { it !is JsonNull },
                activeChannel = map["activeChannel"].agentObject(),
                oauth = map.agentString("oauth"),
                cliConfigured = map.agentBoolean("cliConfigured") ?: false,
                canVerifyInstall = map.agentBoolean("canVerifyInstall") == true,
                canRename = map.agentBoolean("canRename") == true,
                canArchive = id == "codex" && (map.agentBoolean("canArchive") == true ||
                    map.agentBoolean("canArchiveSessions") == true),
                canDelete = id == "claude" && (map.agentBoolean("canDelete") == true ||
                    map.agentBoolean("canDeleteSessions") == true),
                inactiveRemovalOnly = when (id) {
                    "codex" -> map.agentBoolean("canArchiveSessions") == true && map.agentBoolean("canArchive") != true
                    "claude" -> map.agentBoolean("canDeleteSessions") == true && map.agentBoolean("canDelete") != true
                    else -> false
                },
                canGuardSessionMutations = map.agentBoolean("canGuardSessionMutations") == true,
            )
        }
    }
}

/** A session running on the Host; [key] is `<backendId>/<sessionId>`. */
data class AgentLiveSession(
    val key: String,
    val backendId: String,
    val sessionId: String,
    val cwd: String,
    /** `idle` / `running` / `requires-action` / `disposed`. */
    val status: String,
    val model: String? = null,
    val title: String? = null,
    val turn: AgentTurnTarget? = null,
    val cost: AgentSessionCost? = null,
    val startedAt: Instant? = null,
    val lastActive: Instant? = null,
    val clients: Int? = null,
    val viaGateway: Boolean? = null,
    val activeChannel: JsonObject? = null,
    /** Distinguishes successive processes even while idle, with no active turn. */
    val instanceId: String? = null,
    /** Host-issued, opaque subscription identity for this process. Absent on older Hosts. */
    val quotaScope: String? = null,
    /** The history this process was started from, even after switching accounts. */
    val catalogScope: String? = null,
) {
    companion object {
        fun fromJson(json: JsonElement?): AgentLiveSession {
            val map = json.agentObjectOrEmpty()
            val instance = map.agentString("instanceId")
            val token = map["activeTurn"].agentObject()?.agentLong("turnToken")
            return AgentLiveSession(
                key = map.agentString("key").orEmpty(),
                backendId = map.agentString("backendId").orEmpty(),
                sessionId = map.agentString("sessionId").orEmpty(),
                cwd = map.agentString("cwd").orEmpty(),
                status = map.agentString("status") ?: "idle",
                model = map.agentString("model"),
                title = map.agentString("title"),
                turn = if (instance != null && token != null) AgentTurnTarget(instance, token) else null,
                cost = AgentSessionCost.fromJson(map["cost"]),
                startedAt = map.agentInstant("startedAt"),
                lastActive = map.agentInstant("lastActive"),
                clients = map.agentInt("clients"),
                viaGateway = map.agentBoolean("viaGateway"),
                activeChannel = map["activeChannel"].agentObject(),
                instanceId = instance,
                quotaScope = map.agentString("quotaScope")?.takeIf { it.isNotBlank() && it.length <= 128 },
                catalogScope = map.agentString("catalogScope")?.takeIf { it.isNotBlank() && it.length <= 128 },
            )
        }
    }
}

data class AgentBackendsSnapshot(val backends: List<AgentBackendInfo>, val live: List<AgentLiveSession>) {
    companion object {
        fun fromJson(json: JsonElement?): AgentBackendsSnapshot {
            val map = json.agentObjectOrEmpty()
            return AgentBackendsSnapshot(
                backends = map.agentArray("backends").map { AgentBackendInfo.fromJson(it) }
                    .filter { it.id != "acp:gemini" },
                live = map.agentArray("live").map { AgentLiveSession.fromJson(it) },
            )
        }
    }
}

/** A saved session of one backend (the resume list). */
data class AgentSessionSummary(
    val id: String,
    val title: String,
    val cwd: String,
    val updatedAt: Instant? = null,
    val model: String? = null,
) {
    companion object {
        fun fromJson(json: JsonElement?): AgentSessionSummary {
            val map = json.agentObjectOrEmpty()
            return AgentSessionSummary(
                id = map.agentString("id").orEmpty(),
                title = map.agentString("title").orEmpty(),
                cwd = map.agentString("cwd").orEmpty(),
                updatedAt = map.agentInstant("updatedAt"),
                model = map.agentString("model"),
            )
        }
    }
}

/** A selectable model, mode or effort level. */
data class AgentOption(val id: String, val label: String, val description: String? = null, val provider: String? = null) {
    companion object {
        fun fromJson(json: JsonElement?): AgentOption {
            val map = json.agentObjectOrEmpty()
            val id = map.agentString("id").orEmpty()
            return AgentOption(id, map.agentString("label") ?: id, map.agentString("description"),
                map.agentString("provider")?.takeIf(String::isNotBlank))
        }
    }
}

data class AgentCommand(val name: String, val description: String? = null, val argumentHint: String? = null) {
    companion object {
        fun fromJson(json: JsonElement?): AgentCommand {
            val map = json.agentObjectOrEmpty()
            return AgentCommand(
                map.agentString("name").orEmpty().removePrefix("/"),
                map.agentString("description"),
                map.agentString("argumentHint"),
            )
        }
    }
}

/** Only an explicit, valid inventory can withdraw commands. Older Hosts sent the array alone. */
internal fun JsonObject.agentCommands(): List<AgentCommand>? {
    if (agentBoolean("commandsDeclared") == false) return null
    val rows = this["commands"] as? JsonArray ?: return null
    val commands = rows.map { AgentCommand.fromJson(it) }.filter { command ->
        command.name.isNotEmpty() && command.name.none { it.isWhitespace() || it.isISOControl() || it == '/' }
    }.distinctBy { it.name }
    return commands.takeIf { rows.isEmpty() || it.isNotEmpty() }
}

/** The pictures one input may carry, as the Host admits them. */
data class AgentImageLimits(
    val mediaTypes: List<String>,
    val maxImageBytes: Long,
    val maxMessageImageBytes: Long,
    val maxImagesPerMessage: Int,
    val maxImageDimension: Int,
    val maxImagePixels: Long,
) {
    companion object {
        /** Null without limits, or with any of them missing. */
        fun fromJson(json: JsonElement?): AgentImageLimits? {
            val map = json.agentObject() ?: return null
            return AgentImageLimits(
                mediaTypes = map.agentStrings("mediaTypes"),
                maxImageBytes = map.agentLong("maxImageBytes") ?: return null,
                maxMessageImageBytes = map.agentLong("maxMessageImageBytes") ?: return null,
                maxImagesPerMessage = map.agentInt("maxImagesPerMessage") ?: return null,
                maxImageDimension = map.agentInt("maxImageDimension") ?: return null,
                maxImagePixels = map.agentLong("maxImagePixels") ?: return null,
            )
        }
    }
}

/** What one open session supports; anything absent is not offered. */
data class AgentSessionCapabilities(
    val permissions: Boolean = false,
    val questions: Boolean = false,
    /** Null: the session takes no pictures. */
    val imageLimits: AgentImageLimits? = null,
    /** The current model may be unknown until the CLI finishes loading. */
    val model: String? = null,
    val models: List<AgentOption> = emptyList(),
    val mode: String? = null,
    val modes: List<AgentOption> = emptyList(),
    /** Bypass runs as Host-side auto-approval rather than a backend mode. */
    val syntheticBypass: Boolean = false,
    val effort: String? = null,
    val efforts: List<AgentOption> = emptyList(),
    val commands: List<AgentCommand> = emptyList(),
    val compact: Boolean = false,
    val init: Boolean = false,
    val context: Boolean = false,
    val tasks: Boolean = false,
    val account: Boolean = false,
    val login: Boolean = false,
    /** Input sent during a turn waits for it instead of being refused. */
    val queues: Boolean = false,
    val goals: Boolean = false,
    val subagents: Boolean = false,
    val subagentHistory: Boolean = false,
    val mcpReconnect: Boolean = false,
    val mcpToggle: Boolean = false,
    val rename: Boolean = false,
    val fork: Boolean = false,
    val rewind: Boolean = false,
    /** False while the backend has yet to report its command list or a read failed. */
    val commandsDeclared: Boolean = commands.isNotEmpty(),
    /** Only an explicit pending response permits a follow-up read on open. Older Hosts may omit the inventory. */
    val commandsPending: Boolean = false,
    /** Read-only subscription query on this session's CLI process. */
    val accountQuota: Boolean = false,
    /** A declared model control may temporarily have zero options. Null or absent means unsupported. */
    val modelsDeclared: Boolean = models.isNotEmpty() || !model.isNullOrBlank(),
    val withdrawQueued: Boolean = false,
    /** Provider reported with this model by the live process. Never a default for another attachment. */
    val modelProvider: String? = null,
) {
    companion object {
        fun fromJson(json: JsonElement?): AgentSessionCapabilities {
            val map = json.agentObjectOrEmpty()
            val models = map["models"].agentObjectOrEmpty()
            val modes = map["modes"].agentObjectOrEmpty()
            val effort = map["effort"].agentObjectOrEmpty()
            val commands = map.agentCommands()
            fun flag(name: String) = map.agentBoolean(name) ?: false
            return AgentSessionCapabilities(
                permissions = flag("permissions"),
                questions = flag("questions"),
                imageLimits = AgentImageLimits.fromJson(map["images"]),
                model = models.agentString("current")?.takeIf { it.isNotEmpty() },
                models = models.agentArray("options").map { AgentOption.fromJson(it) },
                modelsDeclared = models["options"] is JsonArray || !models.agentString("current").isNullOrBlank(),
                mode = modes.agentString("current") ?: map.agentString("mode"),
                modes = modes.agentArray("options").map { AgentOption.fromJson(it) },
                syntheticBypass = map.agentBoolean("syntheticBypass") ?: modes.agentBoolean("syntheticBypass") ?: false,
                effort = effort.agentString("current"),
                efforts = effort.agentArray("levels").map { AgentOption.fromJson(it) },
                commands = commands.orEmpty(),
                commandsDeclared = commands != null,
                commandsPending = map.agentBoolean("commandsDeclared") == false,
                compact = flag("compact"),
                init = flag("init"),
                context = flag("context"),
                tasks = flag("tasks"),
                account = flag("account"),
                accountQuota = flag("accountQuota"),
                login = map["auth"].agentObjectOrEmpty().agentBoolean("login") ?: false,
                queues = flag("queues"),
                withdrawQueued = flag("withdrawQueued"),
                goals = flag("goals"),
                subagents = flag("subagents"),
                subagentHistory = flag("subagentHistory"),
                mcpReconnect = flag("mcpReconnect"),
                mcpToggle = flag("mcpToggle"),
                rename = flag("rename"),
                fork = flag("fork"),
                rewind = flag("rewind"),
            )
        }
    }
}

/** An attached session: identity, capabilities and the log so far. */
data class AgentAttachment(
    val session: AgentLiveSession,
    val capabilities: AgentSessionCapabilities,
    val events: List<JsonObject>,
) {
    companion object {
        fun fromJson(json: JsonElement?): AgentAttachment {
            val map = json.agentObjectOrEmpty()
            val session = AgentLiveSession.fromJson(map)
            if (session.key.isEmpty()) throw DshProtocolException("agent-backends: attachment without key")
            var capabilities = AgentSessionCapabilities.fromJson(map["capabilities"])
            if (map.agentBoolean("syntheticBypass") == true) capabilities = capabilities.copy(syntheticBypass = true)
            // A compacted replay may no longer contain input.delivery. The Host keeps these
            // receipts separately for the lifetime of this exact CLI instance.
            return AgentAttachment(session, capabilities, map.agentObjects("events") +
                map.agentObjects("submissions").filter { it.agentString("type") == "input.delivery" })
        }
    }
}

/** A saved session's recent history, read without starting its agent. */
data class AgentSessionPreview(val events: List<JsonObject>, val hasEarlier: Boolean)

/** How a submission went. [dropped]: the backend is sure it never ran it. */
data class AgentSubmitReceipt(
    val accepted: Boolean, val reason: String? = null, val dropped: Boolean = false, val queued: Boolean = false,
)

enum class AgentDelivery {
    Queued, Accepted, Refused, Withdrawn, Unknown;

    companion object {
        /** Unknown, malformed and mismatched receipts cannot settle an editor. */
        fun read(json: JsonElement?, id: String): AgentDelivery? {
            val event = json.agentObject() ?: return null
            if (event.agentString("type") != "input.delivery" || event.agentString("clientMessageId") != id) return null
            if (event.agentString("state") == "unknown") return Unknown
            val result = event["result"].agentObject() ?: return null
            val accepted = result.agentBoolean("accepted") ?: return null
            val dropped = result.agentBoolean("dropped")
            return when (event.agentString("state")) {
                "accepted" -> (if (result.agentBoolean("queued") == true) Queued else Accepted)
                    .takeIf { accepted && dropped != true }
                "refused" -> Refused.takeIf { !accepted }
                "withdrawn" -> Withdrawn.takeIf { !accepted && dropped == true }
                else -> null
            }
        }
    }
}

data class AgentHostSettings(
    val idleMinutes: Int,
    val maxLive: Int,
    /** The Host is this phone's own runtime. */
    val phone: Boolean = false,
    /** Null if this host doesn't advertise per-thread Codex launch settings. */
    val codexLaunch: CodexLaunchSettings? = null,
    val piTransport: String = "acp",
    // A compatibility default cannot confirm a write to ACP.
    val piTransportReported: Boolean = false,
) {
    companion object {
        fun fromJson(json: JsonElement?): AgentHostSettings {
            val map = json.agentObjectOrEmpty()
            val transport = map.piTransport()
            return AgentHostSettings(
                piTransport = transport ?: "acp",
                piTransportReported = transport != null,
                idleMinutes = map.agentInt("idleMinutes") ?: 10,
                maxLive = map.agentInt("maxLive") ?: 2,
                phone = map.agentBoolean("phone") ?: false,
                codexLaunch = CodexLaunchSettings.fromJson(map["codexLaunch"]),
            )
        }
    }
}

/** [name] is the path for [AgentContextUsage.files]; [server] names an MCP tool's server. */
data class AgentTokenItem(val name: String, val tokens: Long, val server: String? = null)

data class AgentContextUsage(
    val used: Long,
    val max: Long? = null,
    val categories: List<AgentTokenItem> = emptyList(),
    val sections: List<AgentTokenItem> = emptyList(),
    val files: List<AgentTokenItem> = emptyList(),
    val skills: List<AgentTokenItem> = emptyList(),
    val tools: List<AgentTokenItem> = emptyList(),
) {
    companion object {
        fun fromJson(json: JsonElement?): AgentContextUsage {
            val map = json.agentObjectOrEmpty()
            fun items(key: String, nameKey: String = "name") = map.agentObjects(key).map {
                AgentTokenItem(it.agentString(nameKey).orEmpty(), it.agentLong("tokens") ?: 0, it.agentString("server"))
            }
            return AgentContextUsage(
                used = map.agentLong("used")?.takeIf { it >= 0 }
                    ?: throw DshProtocolException("agent-backends: invalid context usage"),
                max = map.agentLong("max"),
                categories = items("categories"),
                sections = items("sections"),
                files = items("files", "path"),
                skills = items("skills"),
                tools = items("tools"),
            )
        }
    }
}

data class AgentCheck(val title: String, val exitCode: Int?, val failed: Boolean)

/** The facts a new agent needs from a session; reads and searches are dropped. */
data class AgentHandoff(
    val goal: String? = null,
    val userMessages: List<String> = emptyList(),
    val completed: List<String> = emptyList(),
    val todo: List<String> = emptyList(),
    val changedFiles: List<String> = emptyList(),
    val checks: List<AgentCheck> = emptyList(),
) {
    companion object {
        fun fromJson(json: JsonElement?): AgentHandoff {
            val map = json.agentObjectOrEmpty()
            fun texts(key: String) = map.agentObjects(key)
                .mapNotNull { row -> row.agentString("text")?.takeIf { it.isNotBlank() } }
            return AgentHandoff(
                goal = map.agentObjects("goals").firstNotNullOfOrNull { it.agentString("objective") },
                userMessages = texts("userMessages"),
                completed = texts("completed"),
                todo = texts("todo"),
                changedFiles = map.agentObjects("files")
                    .filter { it.agentString("kind") != "read" && it.agentString("kind") != "search" }
                    .mapNotNull { it.agentString("path") }
                    .distinct(),
                checks = map.agentObjects("verifications").mapNotNull { check ->
                    val title = check.agentString("title")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    AgentCheck(title, check.agentInt("exitCode"), check.agentBoolean("isError") ?: false)
                },
            )
        }
    }
}

data class AgentSubagentPage(
    val events: List<JsonObject> = emptyList(),
    val parentAgentId: String? = null,
    val hasOlder: Boolean = false,
    val skippedFromStart: Int = 0,
    val sourceCursor: String? = null,
) {
    companion object {
        fun fromJson(json: JsonElement?): AgentSubagentPage {
            val map = json.agentObjectOrEmpty()
            if (map["events"] !is JsonArray) throw DshProtocolException("agent-backends: history without events")
            return AgentSubagentPage(
                events = map.agentObjects("events"),
                parentAgentId = map.agentString("parentAgentId"),
                hasOlder = map.agentBoolean("hasOlder") ?: false,
                skippedFromStart = map.agentInt("skippedFromStart") ?: 0,
                sourceCursor = map.agentString("sourceCursor"),
            )
        }
    }
}

/** One model family from `agy models`, with its effort suffixes stripped. */
data class AgyModelEntry(val id: String, val label: String, val efforts: List<String> = emptyList()) {
    companion object {
        fun fromJson(json: JsonElement?): AgyModelEntry? {
            val map = json.agentObject() ?: return null
            val id = map.agentString("id")?.takeIf { it.isNotBlank() } ?: return null
            val label = map.agentString("label")?.takeIf { it.isNotBlank() } ?: id
            return AgyModelEntry(id, label, map.agentStrings("efforts"))
        }
    }
}

data class AgyModelCatalog(val models: List<AgyModelEntry> = emptyList()) {
    companion object {
        fun fromJson(json: JsonElement?): AgyModelCatalog = AgyModelCatalog(
            json.agentObjectOrEmpty().agentArray("models").mapNotNull(AgyModelEntry::fromJson),
        )
    }
}

/** User-level AGY CLI settings (`~/.gemini/antigravity-cli/settings.json`). */
data class AgySettings(
    val planner: String = "",
    val executor: String = "",
    val useG1Credits: Boolean = false,
) {
    companion object {
        fun fromJson(json: JsonElement?): AgySettings {
            val map = json.agentObjectOrEmpty()
            val orchestrator = map["orchestrator"].agentObject()
                ?: throw DshProtocolException("Missing AGY role settings")
            fun role(name: String) = orchestrator.agentString(name)
                ?: throw DshProtocolException("Missing AGY $name setting")
            return AgySettings(
                planner = role("planner"),
                executor = role("executor"),
                useG1Credits = map.agentBoolean("useG1Credits") ?: throw DshProtocolException("Missing AGY credits setting"),
            )
        }
    }
}

internal fun JsonElement?.agentObject(): JsonObject? = this as? JsonObject

internal fun JsonElement?.agentObjectOrEmpty(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())

private fun JsonObject.piTransport() = agentString("piTransport")?.takeIf { it == "acp" || it == "rpc" }

internal fun JsonObject.agentString(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.agentBoolean(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

internal fun JsonObject.agentNumber(key: String): Double? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }

internal fun JsonObject.agentLong(key: String): Long? {
    val primitive = (this[key] as? JsonPrimitive)?.takeIf { !it.isString } ?: return null
    primitive.content.toLongOrNull()?.let { return it }
    val number = agentNumber(key) ?: return null
    return if (number % 1.0 == 0.0 && kotlin.math.abs(number) < 9.0e18) number.toLong() else null
}

internal fun JsonObject.agentInt(key: String): Int? =
    agentLong(key)?.takeIf { it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }?.toInt()

/** Epoch milliseconds; 0 means the backend did not say. */
internal fun JsonObject.agentInstant(key: String): Instant? =
    agentLong(key)?.takeIf { it > 0 }?.let(Instant::ofEpochMilli)

internal fun JsonObject.agentArray(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()

internal fun JsonObject.agentObjects(key: String): List<JsonObject> = agentArray(key).map { it.agentObjectOrEmpty() }

internal fun JsonObject.agentStrings(key: String): List<String> =
    agentArray(key).mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content }
