package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** How an input joins: [TURN] when idle, else at the next step or after the running turn. */
enum class AgentPlacement(val wire: String) { TURN("turn"), STEER("steer"), FOLLOW_UP("followup") }

enum class AgentPermissionDecision(val wire: String) {
    ALLOW_ONCE("allow-once"),
    /** With the backend's option id when it offers several. */
    ALLOW_ALWAYS("allow-always"),
    REJECT("reject"),
}

/** One answer per question, in order. */
data class AgentQuestionAnswer(val selected: List<String>, val custom: String? = null)

/** The effective mode; [synthetic] means the Host auto-approves on the backend's behalf. */
data class AgentModeChange(val mode: String, val synthetic: Boolean)

/** A single-use grant for this exact source and Host. Never serialize it into chat or draft storage. */
class CodexForkOffer internal constructor(
    internal val owner: AgentOperations,
    internal val target: JsonObject,
    internal val token: String,
    val providerLabel: String,
    internal val catalogScope: String? = null,
) {
    internal val consumed = AtomicBoolean()
}

data class CodexForkResult(val sessionId: String, val cwd: String)

private val codexGrantId = Regex("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")
private val codexSessionId = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,511}")
private val codexProviderLabel = Regex("""[\p{L}\p{N}][\p{L}\p{N} _()-]{0,79}""")
private val sensitiveLabel = Regex("sk-|bearer|token|password|api[ _-]?key|secret|[a-z0-9_-]{24}", RegexOption.IGNORE_CASE)

/**
 * Session operations of external agents, mirroring Dart `AgentChannel`. Each call sends its
 * operation once and never retries.
 */
class AgentOperations(private val channel: AgentChannel) {
    suspend fun list(
        lang: String = "zh",
        refresh: Boolean = false,
        only: List<String>? = null,
    ): AgentBackendsSnapshot =
        AgentBackendsSnapshot.fromJson(
            send("list") {
                put("lang", lang)
                put("refresh", refresh)
                if (only != null) putJsonArray("only") { only.forEach { add(it) } }
            },
        )

    /** A backend's saved sessions. */
    suspend fun sessions(
        backend: String, cwd: String? = null, lang: String = "zh", catalogScope: String? = null,
    ): List<AgentSessionSummary> {
        requireText(backend, "backend")
        val reply = send("sessions", 45.seconds) {
            put("backend", backend)
            if (catalogScope != null) put("catalogScope", catalogScope)
            if (cwd != null) put("cwd", cwd)
            put("lang", lang)
        }
        return reply.agentObjectOrEmpty().agentArray("sessions").map { AgentSessionSummary.fromJson(it) }
    }

    /** Recent history without starting the agent; null when the Host cannot read it. */
    suspend fun preview(
        backend: String, sessionId: String, cwd: String? = null, limit: Int? = null, catalogScope: String? = null,
    ): AgentSessionPreview? {
        requireText(backend, "backend")
        requireText(sessionId, "sessionId")
        val reply = send("preview", 20.seconds) {
            put("backend", backend)
            put("sessionId", sessionId)
            if (cwd != null) put("cwd", cwd)
            if (limit != null) put("limit", limit)
            if (catalogScope != null) put("catalogScope", catalogScope)
        } ?: return null
        if (reply is JsonNull) return null
        val map = reply.agentObjectOrEmpty()
        return AgentSessionPreview(map.agentObjects("events"), map.agentBoolean("hasEarlier") == true)
    }

    /** A null [cwd] starts in the Host's home folder. */
    suspend fun create(
        backend: String, cwd: String? = null, lang: String = "zh", mode: String? = null, catalogScope: String? = null,
    ): AgentAttachment = open(backend, null, cwd, lang, mode, catalogScope = catalogScope)

    suspend fun resume(
        backend: String,
        sessionId: String,
        cwd: String? = null,
        lang: String = "zh",
        mode: String? = null,
        catalogScope: String? = null,
    ): AgentAttachment {
        requireText(sessionId, "sessionId")
        return open(backend, sessionId, cwd, lang, mode, catalogScope = catalogScope)
    }

    /** Manual recovery only. Old Hosts must reject this instead of treating it as an ordinary open. */
    suspend fun resumeRetired(
        backend: String, sessionId: String, cwd: String, instanceId: String, lang: String = "zh",
        catalogScope: String? = null,
    ): AgentAttachment {
        requireText(sessionId, "sessionId")
        requireText(cwd, "cwd")
        requireText(instanceId, "instanceId")
        return open(backend, sessionId, cwd, lang, mode = null, retiredInstance = instanceId, catalogScope = catalogScope)
    }

    /** Ask which provider will receive a copy. This operation cannot create a thread. */
    suspend fun codexForkOffer(sessionId: String, cwd: String?, catalogScope: String? = null): CodexForkOffer {
        require(codexSessionId.matches(sessionId))
        require(cwd == null || cwd.length <= 4096 && cwd.none { it.isISOControl() })
        val target = buildJsonObject {
            put("kind", "resume")
            put("sessionId", sessionId)
            if (!cwd.isNullOrBlank()) put("cwd", cwd)
        }
        val reply = send("codex-fork-offer", 20.seconds) {
            put("backend", "codex")
            put("target", target)
            if (catalogScope != null) put("catalogScope", catalogScope)
        }.agentObjectOrEmpty()
        val token = reply.agentString("token")
        val label = reply.agentString("providerLabel")
        if (token == null || !codexGrantId.matches(token) || label == null || label.length > 80 ||
            !codexProviderLabel.matches(label) || sensitiveLabel.containsMatchIn(label)) {
            throw DshProtocolException("Invalid Codex copy offer")
        }
        return CodexForkOffer(this, target, token, label, catalogScope)
    }

    /** Only after explicit consent. A lost response must never cause a second fork. */
    suspend fun codexFork(offer: CodexForkOffer): CodexForkResult {
        require(offer.owner === this && offer.consumed.compareAndSet(false, true))
        val reply = send("codex-fork") {
            put("backend", "codex")
            put("target", offer.target)
            put("token", offer.token)
            if (offer.catalogScope != null) put("catalogScope", offer.catalogScope)
        }.agentObjectOrEmpty()
        val id = reply.agentString("sessionId")
        val cwd = reply.agentString("cwd")
        val sourceCwd = offer.target.agentString("cwd")
        if (id == null || !codexSessionId.matches(id) || id == offer.target.agentString("sessionId") ||
            cwd.isNullOrBlank() || cwd.length > 4096 || cwd.any { it.isISOControl() } || sourceCwd != null && sourceCwd != cwd) {
            throw DshProtocolException("Invalid Codex copy result")
        }
        return CodexForkResult(id, cwd)
    }

    suspend fun attach(key: String, timeout: Duration = 90.seconds): AgentAttachment =
        AgentAttachment.fromJson(session("attach", key, timeout))

    /** Stops observing; the session keeps running on the Host. */
    suspend fun detach(key: String) {
        session("detach", key)
    }

    /** Ends the session on the Host. */
    suspend fun close(key: String, instanceId: String? = null) {
        session("close", key) { if (instanceId != null) put("instanceId", instanceId) }
    }

    /** Ends every live session of [backend] (all when null), working ones too; returns the count. */
    suspend fun closeAll(backend: String? = null): Int {
        require(backend == null || backend.isNotBlank()) { "backend must not be blank" }
        return send("close-all") { if (backend != null) put("backend", backend) }
            .agentObjectOrEmpty().agentInt("closed") ?: 0
    }

    /** The Host's session limits; a non-null value is set first. */
    suspend fun settings(
        idleMinutes: Int? = null,
        maxLive: Int? = null,
        codexLaunch: CodexLaunchPatch? = null,
        piTransport: String? = null,
    ): AgentHostSettings = AgentHostSettings.fromJson(
        send("settings") {
            if (piTransport != null) {
                require(piTransport == "acp" || piTransport == "rpc") { "Invalid Pi transport" }
                put("piTransport", piTransport)
            }
            if (idleMinutes != null) put("idleMinutes", idleMinutes)
            if (maxLive != null) put("maxLive", maxLive)
            if (codexLaunch != null) putJsonObject("codexLaunch") {
                val value = codexLaunch.value
                if (value == null) put(codexLaunch.field.key, JsonNull) else put(codexLaunch.field.key, value)
            }
        },
    )

    /** Available Antigravity model families and efforts from `agy models`. */
    suspend fun agyModels(refresh: Boolean = false): AgyModelCatalog =
        AgyModelCatalog.fromJson(send("agy-models", 15.seconds) { if (refresh) put("refresh", true) })

    /** User-level AGY CLI settings; non-null fields are updated before reading back. */
    suspend fun agySettings(
        planner: String? = null,
        executor: String? = null,
        useG1Credits: Boolean? = null,
    ): AgySettings = AgySettings.fromJson(
        send("agy-settings", 15.seconds) {
            if (planner != null) put("planner", planner)
            if (executor != null) put("executor", executor)
            if (useG1Credits != null) put("useG1Credits", useG1Credits)
        },
    )

    /**
     * Sends an input. [images] must already be within the session's [AgentImageLimits]. A reply
     * without a verdict throws [DshProtocolException]: whether the Host took it is unknown, so
     * do not resend it as a new message.
     */
    suspend fun submit(
        key: String,
        text: String,
        clientMessageId: String,
        placement: AgentPlacement = AgentPlacement.TURN,
        images: List<PromptImage> = emptyList(),
        instanceId: String? = null,
    ): AgentSubmitReceipt {
        requireText(clientMessageId, "clientMessageId")
        require(text.isNotBlank() || images.isNotEmpty()) { "Input needs text or an image" }
        // A text submit waits only for the receipt. The turn itself is observed on the feed.
        // Keep the upload budget for image payloads on slow relays.
        val reply = session("submit", key, if (images.isEmpty()) 15.seconds else 90.seconds) {
            if (instanceId != null) put("instanceId", instanceId)
            putJsonObject("input") {
                put("text", text)
                put("clientMessageId", clientMessageId)
                if (images.isNotEmpty()) {
                    putJsonArray("images") {
                        for (image in images) {
                            addJsonObject {
                                put("mediaType", image.mediaType.trim().lowercase())
                                put("base64", image.base64Data)
                                if (image.name != null) put("name", image.name)
                            }
                        }
                    }
                }
            }
            put("placement", placement.wire)
        }.agentObjectOrEmpty()
        val accepted = reply.agentBoolean("accepted")
            ?: throw DshProtocolException("agent-backends: submit result unknown")
        return AgentSubmitReceipt(accepted, reply.agentString("reason"), reply.agentBoolean("dropped") ?: false,
            reply.agentBoolean("queued") == true)
    }

    suspend fun submission(key: String, instance: String?, id: String): AgentDelivery? {
        requireText(id, "clientMessageId")
        return AgentDelivery.read(session("submission", key, 6.seconds) {
            put("clientMessageId", id)
            if (instance != null) put("instanceId", instance)
        }, id)
    }

    suspend fun withdrawQueued(key: String, instance: String, id: String): Boolean {
        requireText(id, "clientMessageId")
        requireText(instance, "instanceId")
        return AgentDelivery.read(session("withdraw-input", key, 10.seconds) {
            put("clientMessageId", id)
            put("instanceId", instance)
        }, id) == AgentDelivery.Withdrawn
    }

    /**
     * Stops [turn]; an already ended turn is left alone. Throws [DshRemoteException] when the
     * Host could not confirm; a confirmed cancel still ends with the turn's own `turn.end`.
     */
    suspend fun cancel(key: String, turn: AgentTurnTarget? = null) {
        val receipt = session("cancel", key, 15.seconds) {
            if (turn != null) {
                putJsonObject("target") {
                    put("instanceId", turn.instanceId)
                    put("turnToken", turn.turnToken)
                }
            }
        }.agentObjectOrEmpty()
        val outcome = receipt.agentString("outcome")
        if (outcome != "unknown" && outcome != "failed") return
        throw DshRemoteException(
            if (outcome == "unknown") "agent-backends/cancel-result-unknown" else "agent-backends/cancel-failed",
            receipt["error"].agentObjectOrEmpty().agentString("message")
                ?: "The Host reported the cancellation as $outcome",
            receipt,
        )
    }

    /** Null when this answer was first; else the outcome another client's answer had. */
    suspend fun respondPermission(
        key: String,
        requestId: String,
        decision: AgentPermissionDecision,
        optionId: String? = null,
        message: String? = null,
    ): String? {
        requireText(requestId, "requestId")
        val note = message?.trim()
        return session("permission", key) {
            put("requestId", requestId)
            putJsonObject("decision") {
                put("kind", decision.wire)
                if (optionId != null) put("optionId", optionId)
                if (!note.isNullOrEmpty()) put("message", note)
            }
        }.agentObjectOrEmpty().agentString("already")
    }

    /** Null [answers] cancels the ask. */
    suspend fun answerQuestion(key: String, requestId: String, answers: List<AgentQuestionAnswer>?) {
        requireText(requestId, "requestId")
        session("question", key) {
            put("requestId", requestId)
            if (answers == null) {
                put("answers", JsonNull)
            } else {
                putJsonObject("answers") {
                    putJsonArray("answers") {
                        for (answer in answers) {
                            addJsonObject {
                                putJsonArray("selected") { answer.selected.forEach { add(it) } }
                                if (answer.custom != null) put("custom", answer.custom)
                            }
                        }
                    }
                }
            }
        }
    }

    /** Reads a live session without attaching to or detaching from it. */
    suspend fun capabilities(key: String): AgentSessionCapabilities =
        AgentSessionCapabilities.fromJson(session("capabilities", key, CONFIG_TIMEOUT))

    /** False when the backend refused the switch. */
    suspend fun setModel(key: String, model: String): Boolean {
        requireText(model, "model")
        return session("model", key, CONFIG_TIMEOUT) { put("model", model) }
            .agentObjectOrEmpty().agentString("kind") == "switched"
    }

    suspend fun setMode(key: String, mode: String): AgentModeChange {
        requireText(mode, "mode")
        val reply = session("mode", key, CONFIG_TIMEOUT) { put("mode", mode) }.agentObjectOrEmpty()
        return AgentModeChange(
            reply.agentString("mode") ?: mode,
            reply.agentBoolean("synthetic") ?: reply.agentBoolean("syntheticBypass") ?: false,
        )
    }

    /** Null returns to the backend's default. */
    suspend fun setEffort(key: String, effort: String?) {
        require(effort == null || effort.isNotBlank()) { "effort must not be blank" }
        session("effort", key, CONFIG_TIMEOUT) { put("effort", effort) }
    }

    suspend fun compact(key: String) {
        session("compact", key, 5.minutes)
    }

    suspend fun init(key: String) {
        session("init", key)
    }

    suspend fun handoff(key: String): AgentHandoff = AgentHandoff.fromJson(session("handoff", key))

    /** The session's own sign-in; returns once the person finished or left it. */
    suspend fun login(key: String) {
        session("auth", key, 15.minutes) { put("action", "login") }
    }

    /** [full] also lists sections, files, skills and tools where the backend can. */
    suspend fun contextUsage(key: String, full: Boolean = false): AgentContextUsage =
        AgentContextUsage.fromJson(session("context", key) { if (full) put("detail", "full") })

    suspend fun setGoal(key: String, objective: String, tokenBudget: Long? = null) {
        requireText(objective, "objective")
        require(tokenBudget == null || tokenBudget > 0) { "tokenBudget must be positive" }
        session("goal", key) {
            put("action", "set")
            put("objective", objective)
            if (tokenBudget != null) put("tokenBudget", tokenBudget)
        }
    }

    suspend fun pauseGoal(key: String) = goal(key, "pause")

    suspend fun resumeGoal(key: String) = goal(key, "resume")

    suspend fun clearGoal(key: String) = goal(key, "clear")

    /** False when the backend did not know [agentId]. */
    suspend fun stopSubagent(key: String, agentId: String): Boolean {
        requireText(agentId, "agentId")
        return session("subagent-stop", key) { put("agentId", agentId) }
            .agentObjectOrEmpty().agentBoolean("stopped") ?: false
    }

    /** The newest page of a subagent's transcript, or the [count] messages older than [before]. */
    suspend fun subagentHistory(
        key: String,
        agentId: String,
        before: AgentSubagentPage? = null,
        count: Int = 400,
    ): AgentSubagentPage {
        requireText(agentId, "agentId")
        return AgentSubagentPage.fromJson(
            session("subagent-history", key) {
                put("agentId", agentId)
                if (before != null) {
                    putJsonObject("window") {
                        put("count", count)
                        put("skipFromStart", before.skippedFromStart)
                        if (before.sourceCursor != null) put("sourceCursor", before.sourceCursor)
                    }
                }
            },
        )
    }

    suspend fun reconnectMcpServer(key: String, server: String) {
        requireText(server, "server")
        session("mcp-reconnect", key) { put("server", server) }
    }

    suspend fun setMcpServerEnabled(key: String, server: String, enabled: Boolean) {
        requireText(server, "server")
        session("mcp-toggle", key) {
            put("server", server)
            put("enabled", enabled)
        }
    }

    suspend fun rename(key: String, title: String, instanceId: String? = null) {
        requireText(title, "title")
        session("rename", key) {
            put("title", title)
            if (instanceId != null) put("instanceId", instanceId)
        }
    }

    /** Never extend a confirmation for a saved session to a process that just started. */
    private fun JsonObjectBuilder.sessionTarget(backend: String, sessionId: String, cwd: String?, instanceId: String?) {
        requireText(backend, "backend")
        requireText(sessionId, "sessionId")
        put("backend", backend)
        put("sessionId", sessionId)
        if (!cwd.isNullOrBlank()) put("cwd", cwd)
        if (instanceId != null) put("instanceId", instanceId) else put("expectInactive", true)
    }

    suspend fun renameSession(
        backend: String, sessionId: String, title: String, cwd: String? = null, instanceId: String? = null,
        catalogScope: String? = null,
    ) {
        val trimmed = title.trim()
        require(trimmed.isNotEmpty() && trimmed.length <= 200) { "title must be 1 to 200 characters" }
        val reply = send("session-rename", 20.seconds) {
            sessionTarget(backend, sessionId, cwd, instanceId)
            if (catalogScope != null) put("catalogScope", catalogScope)
            put("title", trimmed)
        }.agentObjectOrEmpty()
        if (reply.agentString("id") != sessionId || reply.agentString("title") != trimmed) {
            throw DshProtocolException("agent-backends: unconfirmed rename")
        }
    }

    /** Use the advertised command exactly once. Never retry an archive as a deletion. */
    suspend fun deleteSession(
        backend: String, sessionId: String, cwd: String? = null, instanceId: String? = null,
        inactiveOnly: Boolean = false, catalogScope: String? = null,
    ): String {
        require(backend == "claude" || backend == "codex")
        require(!inactiveOnly || instanceId == null)
        val archive = backend == "codex"
        val op = if (inactiveOnly && archive) "session-archive" else "session-delete"
        val reply = send(op, 30.seconds) {
            sessionTarget(backend, sessionId, cwd, instanceId)
            if (catalogScope != null) put("catalogScope", catalogScope)
        } as? JsonObject ?: throw DshProtocolException("agent-backends: missing session change result")
        val expected = if (archive) "archived" else "deleted"
        if (reply.agentString("action") != expected && !(inactiveOnly && reply.isEmpty())) {
            throw DshProtocolException("agent-backends: unconfirmed session change")
        }
        return expected
    }

    /** A completed RPC can still mean the Host could not stop this task. */
    suspend fun stopTask(key: String, taskId: String): Boolean {
        requireText(taskId, "taskId")
        return session("task-stop", key) { put("taskId", taskId) }
            .agentObjectOrEmpty().agentBoolean("stopped") == true
    }

    suspend fun taskOutput(key: String, taskId: String): String? {
        requireText(taskId, "taskId")
        return session("task-output", key) { put("taskId", taskId) }.agentObjectOrEmpty().agentString("text")
    }

    suspend fun account(key: String): JsonObject = session("account", key).agentObjectOrEmpty()

    suspend fun accountQuota(key: String, instanceId: String, quotaScope: String? = null): AgentAccountQuota {
        requireText(instanceId, "instanceId")
        return AgentAccountQuota.fromJson(session("account-quota", key, timeout = 20.seconds) {
            put("instanceId", instanceId)
            quotaScope?.let { put("quotaScope", it) }
        }, backendId = key.substringBefore('/'))
    }

    /** MCP servers, skills, subagents and instruction files, as the Host reports them. */
    suspend fun inventory(key: String): JsonObject = session("inventory", key).agentObjectOrEmpty()

    /** Empty when the file does not exist yet. */
    suspend fun instructionFile(key: String, path: String): String {
        requireText(path, "path")
        return session("instruction-file", key) { put("path", path) }.agentObjectOrEmpty().agentString("text").orEmpty()
    }

    suspend fun saveInstructionFile(key: String, path: String, text: String) {
        requireText(path, "path")
        session("instruction-file-save", key) {
            put("path", path)
            put("text", text)
        }
    }

    /**
     * Uploads a file into the session's folder in chunks the channel carries, and returns its
     * path on the Host.
     */
    suspend fun putFile(
        key: String, name: String, bytes: ByteArray, instanceId: String? = null, current: () -> Boolean = { true },
    ): String {
        requireText(name, "name")
        var upload: String? = null
        var at = 0
        while (true) {
            check(current())
            val end = minOf(at + UPLOAD_CHUNK, bytes.size)
            val more = end < bytes.size
            val reply = session("put-file", key) {
                if (instanceId != null) put("instanceId", instanceId)
                put("name", name)
                put("data", Base64.getEncoder().encodeToString(bytes.copyOfRange(at, end)))
                upload?.let { put("upload", it) }
                if (more) put("more", true)
            }.agentObjectOrEmpty()
            check(current())
            if (!more) {
                return reply.agentString("path")?.takeIf { path ->
                    path.isNotBlank() && path.none { it == '\n' || it == '\r' || it == '\u0000' }
                } ?: throw DshProtocolException("agent-backends: upload without path")
            }
            // Without the id the next chunk would start a second, truncated file.
            upload = reply.agentString("upload") ?: throw DshProtocolException("agent-backends: upload without id")
            at = end
        }
    }

    suspend fun commands(key: String): List<AgentCommand> =
        session("commands", key).agentObjectOrEmpty().agentCommands()
            ?: throw DshProtocolException("agent-backends: command inventory unavailable")

    private suspend fun open(
        backend: String,
        sessionId: String?,
        cwd: String?,
        lang: String,
        mode: String?,
        retiredInstance: String? = null,
        catalogScope: String? = null,
    ): AgentAttachment {
        requireText(backend, "backend")
        return AgentAttachment.fromJson(
            send(if (retiredInstance == null) "open" else "resume-retired") {
                put("backend", backend)
                if (retiredInstance != null) put("instanceId", retiredInstance)
                if (catalogScope != null) put("catalogScope", catalogScope)
                putJsonObject("target") {
                    put("kind", if (sessionId == null) "create" else "resume")
                    if (sessionId != null) put("sessionId", sessionId)
                    if (cwd != null) put("cwd", cwd)
                }
                put("lang", lang)
                if (mode != null) put("mode", mode)
            },
        )
    }

    private suspend fun goal(key: String, action: String) {
        session("goal", key) { put("action", action) }
    }

    private suspend fun session(
        op: String,
        key: String,
        timeout: Duration = 90.seconds,
        args: JsonObjectBuilder.() -> Unit = {},
    ): JsonElement? {
        requireText(key, "key")
        return send(op, timeout) {
            put("key", key)
            args()
        }
    }

    private suspend fun send(
        op: String,
        timeout: Duration = 90.seconds,
        args: JsonObjectBuilder.() -> Unit,
    ): JsonElement? = channel.request(op, buildJsonObject(args), timeout)

    private fun requireText(value: String, name: String) {
        require(value.isNotBlank()) { "$name must not be blank" }
    }

    private companion object {
        val CONFIG_TIMEOUT = 12.seconds
        const val UPLOAD_CHUNK = 2 * 1024 * 1024
    }
}
