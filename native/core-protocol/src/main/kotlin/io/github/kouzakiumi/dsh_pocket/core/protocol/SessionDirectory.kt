package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import java.io.EOFException
import java.io.IOException
import java.math.BigDecimal
import java.net.SocketException
import java.time.Instant
import kotlin.time.Duration
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Projection values returned by `session/projections` or embedded in a session-list row. */
data class SessionProjections(
    val asOfSeq: Int,
    val values: JsonObject,
    val kind: String? = null,
) {
    fun has(key: String): Boolean = values.containsKey(key)

    val title: String? get() = values.stringValue("title")
    val agentPreset: String? get() = values.stringValue("agentPreset")
    val permissionPreset: String? get() = values.objectValue("permissions")?.stringValue("currentValue")
    val conversationContinuation: Int?
        get() = values.intValue("conversationContinuation")?.takeIf { it >= 0 }

    val lastUsedModel: ModelSelection?
        get() = modelSelectionFromJson(values.objectValue("modelSelection")?.get("lastUsed"))

    /** Selection the next request will use, falling back to [lastUsedModel] as Dart does. */
    val nextModel: ModelSelection?
        get() = modelSelectionFromJson(values.objectValue("modelSelection")?.get("next")) ?: lastUsedModel

    val blank: Boolean? get() = values.objectValue("sessionListMetadata")?.booleanValue("blank")
    val tokenUsage: JsonObject? get() = values.objectValue("tokenUsage")
    val imageLimits: JsonObject? get() = values.objectValue("imageLimits")

    /** Merge one projection value; later sequence numbers win. */
    fun withValue(key: String, value: JsonElement?, seq: Int): SessionProjections {
        if (seq < asOfSeq) return this
        val next = LinkedHashMap<String, JsonElement>(values)
        next[key] = value ?: JsonNull
        return SessionProjections(seq, JsonObject(next), kind)
    }

    companion object {
        val empty = SessionProjections(-1, JsonObject(emptyMap()))

        internal fun fromJson(json: JsonElement?): SessionProjections {
            val map = json as? JsonObject ?: JsonObject(emptyMap())
            return SessionProjections(
                asOfSeq = map.intValue("asOfSeq") ?: -1,
                values = map.objectValue("values") ?: JsonObject(emptyMap()),
                kind = map.stringValue("kind"),
            )
        }
    }
}

/** One `session/list` row. The unfiltered Host list also contains archived and subagent sessions. */
data class SessionSummary(
    val sessionId: String,
    val updatedAt: Instant,
    val running: Boolean,
    val blank: Boolean,
    val agentAvailable: Boolean,
    val cwd: String? = null,
    val parentSessionId: String? = null,
    val origin: String? = null,
    val projections: SessionProjections = SessionProjections.empty,
    val projectionsKind: String? = null,
    val raw: JsonObject = JsonObject(emptyMap()),
) {
    val title: String? get() = projections.title
    val isSubagent: Boolean get() = origin == "subagent"

    companion object {
        internal fun fromJson(json: JsonElement?): SessionSummary? {
            val map = json as? JsonObject ?: return null
            val sessionId = map.stringValue("sessionId")?.takeIf { it.isNotBlank() } ?: return null
            val hints = map.objectValue("projections")
            return SessionSummary(
                sessionId = sessionId,
                updatedAt = map.epochMillisValue("updatedAt")?.let(Instant::ofEpochMilli) ?: Instant.EPOCH,
                running = map.booleanValue("running") == true,
                blank = map.booleanValue("blank") == true,
                agentAvailable = map.booleanValue("agentAvailable") == true,
                cwd = map.stringValue("cwd"),
                parentSessionId = map.stringValue("parentSessionId"),
                origin = map.stringValue("origin"),
                projections = hints?.let { SessionProjections.fromJson(it) } ?: SessionProjections.empty,
                projectionsKind = hints?.stringValue("kind"),
                raw = map,
            )
        }
    }
}

/** Result of `session/create`. */
data class SessionCreated(val sessionId: String, val agentPreset: String? = null)

/** One ranked `session/search` hit. */
data class SessionSearchHit(val sessionId: String, val snippet: String)

/** One page of `session/search`; [hasMore] means the Host cut the ranked list. */
data class SessionSearchPage(
    val items: List<SessionSearchHit>, val hasMore: Boolean, val canLoadMore: Boolean = false,
)

// OkHttp can discover a pooled socket was closed only after writing the request. A
// header EOF is wrapped by HttpUnary, a truncated body can escape directly from body.string().
internal fun Exception.isInterruptedRead(): Boolean {
    // Coroutine stack-trace recovery may copy a transport exception, retaining the
    // original as its cause. Only unwrap transport copies, never a refusal or cancellation.
    var failure: Throwable = this
    while (failure is DshTransportException) failure = failure.cause ?: return false
    return failure is EOFException || failure is IOException && (
        failure.message?.startsWith("unexpected end of stream", ignoreCase = true) == true ||
            failure is SocketException && listOf("Connection reset", "Broken pipe", "ECONNRESET", "EPIPE")
                .any { failure.message.orEmpty().contains(it, ignoreCase = true) }
    )
}

/** Retry only a broken, idempotent read. A retry re-enters the same registration
 * with a fresh RPC id. Never rerun a whole form load, mutation or send. */
private suspend inline fun <T> recoverRead(endpoint: String, call: () -> T): T {
    currentCoroutineContext().ensureActive()
    return try {
        call()
    } catch (failure: Exception) {
        if (!endpoint.recoversRead() || !failure.isInterruptedRead()) throw failure
        currentCoroutineContext().ensureActive()
        if (currentCoroutineContext()[InterruptedReadBudget]?.claim() == false) throw failure
        call()
    }
}

internal fun String.recoversRead() = this == "models/catalog" || this == "settings/describe" ||
    this == "session/list" || this == "session/projections"

suspend fun DshCarrier.callWithReadRecovery(
    endpoint: String, args: JsonObject, timeout: Duration? = null, verify: suspend () -> Unit,
): DshRpcResult = recoverRead(endpoint) {
    verify()
    call(endpoint, args, timeout)
}

/** Unwrap gateway errors before the settings UI maps them to a display issue.
 * Only explicitly requested page reads may wait for registration. */
suspend fun DshCarrier.settingsRpc(
    endpoint: String, args: JsonObject, timeout: Duration? = null,
    readyWhile: (() -> Boolean)? = null, verify: suspend () -> Unit,
): JsonElement? {
    suspend fun request(): JsonElement? = when (val result = callWithReadRecovery(endpoint, args, timeout, verify)) {
        is DshRpcResult.Ok -> result.value
        is DshRpcResult.Error -> throw result.error
    }
    if (readyWhile == null) return request()
    return when (endpoint) {
        "settings/describe", "credentials/describe", "models/catalog",
        "llm/listProviders", "llm/listConfigurableProviders", "appAuth/list" -> readWhenReady(readyWhile) { request() }
        else -> request()
    }
}

/** One selectable reasoning effort of a model. */
data class ReasoningEffort(val id: String, val name: String, val description: String? = null)

/** The adapter's encoding of the lowest offered level on this exact route. */
data class MinimumReasoning(val effort: String, val maxTokens: Int, val adaptive: Boolean? = null)

/** One model row in `models/catalog`; [provider] is inherited from its group. */
data class ModelInfo(
    val provider: String,
    val id: String,
    val name: String,
    val description: String? = null,
    val efforts: List<ReasoningEffort> = emptyList(),
    val minimumReasoning: MinimumReasoning? = null,
    val defaultEffort: String? = null,
)

data class ProviderGroup(val id: String, val name: String, val models: List<ModelInfo>)

data class ModelProviderFailure(val provider: String, val name: String, val message: String)

data class AuxiliaryModelTask(
    val id: String, val settingsNs: String, val label: JsonElement?,
    val defaultModel: String, val defaultEffort: String, val notice: String?, val rowId: String?,
)

/** `models/catalog` response. Re-read it after provider credentials change. */
data class ModelCatalog(
    val defaultSelection: ModelSelection?,
    val routableProviders: List<String>,
    val groups: List<ProviderGroup>,
    val failures: List<ModelProviderFailure>,
    val auxiliarySlots: List<AuxiliaryModelTask>? = null,
    val auxiliaryAutomatic: ModelSelection? = null,
    val auxiliaryUsesPrimary: Boolean = false,
) {
    val models: List<ModelInfo> get() = groups.flatMap { it.models }

    companion object {
        internal fun fromJson(json: JsonElement?): ModelCatalog {
            val map = json as? JsonObject ?: JsonObject(emptyMap())
            val groups = map.arrayValue("groups")?.mapNotNull { groupElement ->
                val group = groupElement as? JsonObject ?: return@mapNotNull null
                val providerId = group.stringValue("id") ?: ""
                ProviderGroup(
                    id = providerId,
                    name = group.stringValue("name") ?: providerId,
                    models = group.arrayValue("models")?.mapNotNull { modelElement ->
                        val model = modelElement as? JsonObject ?: return@mapNotNull null
                        val reasoning = model.objectValue("reasoning")
                        ModelInfo(
                            provider = providerId,
                            id = model.stringValue("id") ?: "",
                            name = model.stringValue("name") ?: model.stringValue("id") ?: "",
                            description = model.stringValue("description"),
                            efforts = reasoning?.arrayValue("efforts")?.mapNotNull { effortElement ->
                                val effort = effortElement as? JsonObject ?: return@mapNotNull null
                                ReasoningEffort(
                                    id = effort.stringValue("id") ?: "",
                                    name = effort.stringValue("name") ?: effort.stringValue("id") ?: "",
                                    description = effort.stringValue("description"),
                                )
                            } ?: emptyList(),
                            minimumReasoning = minimumReasoningFromJson(reasoning?.get("minimum")),
                            defaultEffort = reasoning?.stringValue("defaultEffort"),
                        )
                    } ?: emptyList(),
                )
            } ?: emptyList()
            return ModelCatalog(
                defaultSelection = modelSelectionFromJson(map["default"]),
                auxiliaryAutomatic = modelSelectionFromJson(map["auxiliaryAutomatic"]),
                auxiliaryUsesPrimary = map.stringValue("auxiliaryAutomatic") == "primary",
                auxiliarySlots = map.arrayValue("auxiliarySlots")?.mapNotNull { value ->
                    val task = value as? JsonObject ?: return@mapNotNull null
                    val id = task.stringValue("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val ns = task.stringValue("settingsNs") ?: return@mapNotNull null
                    if (ns != "auxiliary-model-$id") return@mapNotNull null
                    AuxiliaryModelTask(id, ns, task["label"], task.stringValue("defaultModel") ?: "auxiliary",
                        task.stringValue("defaultEffort") ?: "inherit", task.stringValue("notice"), task.stringValue("rowId"))
                }?.distinctBy { it.id },
                routableProviders = stringListOrEmpty(map["routableProviders"]),
                groups = groups,
                failures = map.arrayValue("failures")?.mapNotNull { failureElement ->
                    val failure = failureElement as? JsonObject ?: return@mapNotNull null
                    ModelProviderFailure(
                        provider = failure.stringValue("id") ?: "",
                        name = failure.stringValue("name") ?: "",
                        message = failure.stringValue("message") ?: "",
                    )
                } ?: emptyList(),
            )
        }
    }
}

/** Persistence acknowledgement for the next-session default. */
enum class ModelDefaultSaveStatus { SAVED, SKIPPED, FAILED, UNKNOWN }

data class ModelDefaultSave(val status: ModelDefaultSaveStatus, val code: String? = null) {
    companion object {
        internal fun fromJson(json: JsonElement?): ModelDefaultSave? {
            val map = json as? JsonObject ?: return null
            val status = when (map.stringValue("status")) {
                "saved" -> ModelDefaultSaveStatus.SAVED
                "skipped" -> ModelDefaultSaveStatus.SKIPPED
                "failed" -> ModelDefaultSaveStatus.FAILED
                else -> ModelDefaultSaveStatus.UNKNOWN
            }
            return ModelDefaultSave(status, map.stringValue("code"))
        }
    }
}

/** Result of `session/selectModel`; [defaultSave] is absent on older Hosts. */
data class ModelSelectionResult(
    val selected: ModelSelection,
    val defaultSave: ModelDefaultSave? = null,
    /** Older hosts can return success without "selected". The request is only a hint in that case. */
    val selectedReported: Boolean = true,
)

/** Registered workspace row. */
data class Workspace(
    val workspaceId: String,
    val path: String,
    val title: String,
    val sessionIds: List<String>,
    val createdAt: Instant? = null,
    val updatedAt: Instant? = null,
    val defaultEnvironmentId: String? = null,
) {
    companion object {
        internal fun fromJson(json: JsonElement?): Workspace {
            val map = json as? JsonObject ?: JsonObject(emptyMap())
            return Workspace(
                workspaceId = map.stringValue("workspaceId") ?: "",
                path = map.stringValue("path") ?: "",
                title = map.stringValue("title") ?: "",
                sessionIds = stringListOrEmpty(map["sessionIds"]),
                defaultEnvironmentId = map.stringValue("defaultEnvironmentId")?.takeIf { it.isNotBlank() },
                createdAt = parseIsoInstant(map.stringValue("createdAt")),
                updatedAt = parseIsoInstant(map.stringValue("updatedAt")),
            )
        }
    }
}

/** Result of `workspace/create`; [created] is false when the path was already registered. */
data class WorkspaceCreation(val workspace: Workspace, val created: Boolean)

/**
 * One-shot session, workspace and model RPCs for one connected Host.
 *
 * This is deliberately only the unary directory surface mirrored from Dart's
 * `session_api.dart` and `workspaces_api.dart`. It does not open `session/follow`,
 * `workspace/follow`, or `session/control`, does not retry failed writes, and does
 * not invent a one-shot workspace-list endpoint. `listModels` uses the current
 * `models/catalog` endpoint only; capability detection and the legacy
 * `session/modelCatalog` fallback belong to the integration layer because
 * [SessionRpc] exposes neither endpoint capabilities nor classified retry policy.
 *
 * Model writes are thin endpoint wrappers. They do not decide whether [sessionId]
 * is the active main session or a subagent; that ownership/routing fence belongs
 * to the session-generation integration layer.
 */
class SessionDirectory internal constructor(private val rpc: SessionRpc) {
    /** Read an attachment in a stored session without activating a chat or exposing write commands. */
    suspend fun image(sessionId: String, reference: ImageAttachment) =
        SessionCommands(sessionId, rpc).image(reference)

    /** `session/list`: every stored session, newest first, including archived and subagent rows. */
    suspend fun listSessions(): List<SessionSummary> {
        val args = buildJsonObject { putJsonObject("_request") {} }
        val result = recoverRead(ENDPOINT_SESSION_LIST) { callObject(ENDPOINT_SESSION_LIST, args) }
        val items = result["items"] as? JsonArray
            ?: throw DshProtocolException("$ENDPOINT_SESSION_LIST returned no items array")
        return items.mapIndexed { index, item ->
            SessionSummary.fromJson(item)
                ?: throw DshProtocolException("$ENDPOINT_SESSION_LIST returned invalid item at index $index")
        }
    }

    /**
     * `session/create`. Pass [workspaceId] to attach the session to a workspace, [cwd]
     * for a bare directory, or neither for the Host process cwd. [sessionId] adopts or
     * resumes an existing stored session.
     */
    suspend fun createSession(
        cwd: String? = null,
        workspaceId: String? = null,
        agentPreset: String? = null,
        sessionId: String? = null,
    ): SessionCreated {
        requireOptionalNonBlank(cwd, "cwd")
        requireOptionalNonBlank(workspaceId, "workspaceId")
        requireOptionalNonBlank(agentPreset, "agentPreset")
        requireOptionalNonBlank(sessionId, "sessionId")
        val result = callObject(
            ENDPOINT_SESSION_CREATE,
            buildJsonObject {
                putJsonObject("request") {
                    if (workspaceId != null) put("workspaceId", workspaceId)
                    if (cwd != null) put("cwd", cwd)
                    if (sessionId != null) put("sessionId", sessionId)
                    if (agentPreset != null) put("agentPreset", agentPreset)
                }
            },
        )
        val created = SessionCreated(
            sessionId = result.stringValue("sessionId") ?: "",
            agentPreset = result.stringValue("agentPreset"),
        )
        if (created.sessionId.isBlank()) {
            throw DshProtocolException("$ENDPOINT_SESSION_CREATE returned no sessionId")
        }
        return created
    }

    /** `workspace/archiveSession`; returns the complete archived set after the write. */
    suspend fun archiveSession(sessionId: String, stopActivity: Boolean? = null): List<String> {
        requireNonBlank(sessionId, "sessionId")
        val result = callObject(
            ENDPOINT_ARCHIVE_SESSION,
            buildJsonObject {
                putJsonObject("request") {
                    put("sessionId", sessionId)
                    if (stopActivity != null) put("stopActivity", stopActivity)
                }
            },
        )
        return requiredStringList(result, "archivedSessionIds", ENDPOINT_ARCHIVE_SESSION)
    }

    /** `workspace/unarchiveSession`; returns the complete archived set after the write. */
    suspend fun unarchiveSession(sessionId: String): List<String> {
        requireNonBlank(sessionId, "sessionId")
        val result = callObject(
            ENDPOINT_UNARCHIVE_SESSION,
            buildJsonObject {
                putJsonObject("request") {
                    put("sessionId", sessionId)
                }
            },
        )
        return requiredStringList(result, "archivedSessionIds", ENDPOINT_UNARCHIVE_SESSION)
    }

    /** `session/rename`; pins the title, stopping automatic titling. */
    suspend fun renameSession(sessionId: String, title: String): String {
        requireNonBlank(sessionId, "sessionId")
        requireNonBlank(title, "title")
        val result = callObject(
            ENDPOINT_SESSION_RENAME,
            buildJsonObject {
                putJsonObject("request") {
                    put("sessionId", sessionId)
                    put("title", title)
                }
            },
        )
        return result.stringValue("title") ?: title
    }

    /** `session/search` convenience returning only the hit list. */
    suspend fun searchSessions(query: String): List<SessionSearchHit> = searchSessionsPage(query).items

    /**
     * `session/search`: ranked current user/assistant text hits. The Host owns
     * query validation and may refuse when its opt-in index is disabled.
     */
    suspend fun searchSessionsPage(query: String): SessionSearchPage {
        val result = callObject(
            ENDPOINT_SESSION_SEARCH,
            buildJsonObject {
                putJsonObject("request") {
                    put("query", query)
                }
            },
        )
        val items = result.arrayValue("items")?.map { item ->
            val map = item as? JsonObject ?: JsonObject(emptyMap())
            SessionSearchHit(
                sessionId = map.stringValue("sessionId") ?: "",
                snippet = map.stringValue("snippet") ?: "",
            )
        } ?: emptyList()
        return SessionSearchPage(items, result.booleanValue("hasMore") == true)
    }

    /** `session/projections`: non-activating read; `null` means the session is unknown. */
    suspend fun projections(sessionId: String): SessionProjections? {
        requireNonBlank(sessionId, "sessionId")
        val args = buildJsonObject { putJsonObject("request") { put("sessionId", sessionId) } }
        val result = recoverRead(ENDPOINT_SESSION_PROJECTIONS) { rpc.call(ENDPOINT_SESSION_PROJECTIONS, args) }
        if (result == null || result is JsonNull) return null
        if (result !is JsonObject) {
            throw DshProtocolException("$ENDPOINT_SESSION_PROJECTIONS returned a non-object result")
        }
        return SessionProjections.fromJson(result)
    }

    /** Reads the effective next-request model through the existing `session/projections` endpoint. */
    suspend fun readModelSelection(sessionId: String): ModelSelection? = projections(sessionId)?.nextModel

    /** `models/catalog` on the current endpoint. There is no automatic legacy fallback here. */
    suspend fun listModels(): ModelCatalog {
        val args = JsonObject(emptyMap())
        val result = recoverRead(ENDPOINT_MODELS_CATALOG) { rpc.call(ENDPOINT_MODELS_CATALOG, args) }
        if (result !is JsonObject) {
            throw DshProtocolException("$ENDPOINT_MODELS_CATALOG returned a non-object result")
        }
        return ModelCatalog.fromJson(result)
    }

    /** Switch this session's model, retaining only the normalized selection. */
    suspend fun setModel(
        sessionId: String,
        provider: String,
        model: String,
        reasoningEffort: String? = null,
    ): ModelSelection = setModelResult(sessionId, provider, model, reasoningEffort).selected

    /**
     * `session/selectModel`. If the Host omits or corrupts the normalized selection,
     * retain the requested selection exactly as Dart does; a default-save failure does
     * not undo an accepted session selection.
     */
    suspend fun setModelResult(
        sessionId: String,
        provider: String,
        model: String,
        reasoningEffort: String? = null,
    ): ModelSelectionResult {
        requireNonBlank(sessionId, "sessionId")
        requireNonBlank(provider, "provider")
        requireNonBlank(model, "model")
        requireOptionalNonBlank(reasoningEffort, "reasoningEffort")
        val result = callObject(
            ENDPOINT_SELECT_MODEL,
            buildJsonObject {
                putJsonObject("request") {
                    put("sessionId", sessionId)
                    put("provider", provider)
                    put("model", model)
                    if (reasoningEffort != null) put("reasoningEffort", reasoningEffort)
                }
            },
        )
        val reported = modelSelectionFromJson(result["selected"])
            ?.takeIf { it.provider.isNotBlank() && it.model.isNotBlank() }
        return ModelSelectionResult(
            selected = reported ?: ModelSelection(provider, model, reasoningEffort),
            defaultSave = ModelDefaultSave.fromJson(result["defaultSave"]),
            selectedReported = reported != null,
        )
    }

    /** `workspace/create`: registers [path], or returns the existing workspace for it. */
    suspend fun createWorkspace(path: String): WorkspaceCreation {
        requireNonBlank(path, "path")
        val result = callObject(
            ENDPOINT_WORKSPACE_CREATE,
            buildJsonObject {
                putJsonObject("request") {
                    put("path", path)
                }
            },
        )
        return WorkspaceCreation(
            workspace = requiredWorkspace(result["workspace"], ENDPOINT_WORKSPACE_CREATE),
            created = result.booleanValue("created") == true,
        )
    }

    /** `workspace/rename`: set a unique, non-blank title. */
    suspend fun renameWorkspace(workspaceId: String, title: String): Workspace {
        requireNonBlank(workspaceId, "workspaceId")
        requireNonBlank(title, "title")
        val result = callObject(
            ENDPOINT_WORKSPACE_RENAME,
            buildJsonObject {
                putJsonObject("request") {
                    put("workspaceId", workspaceId)
                    put("title", title)
                }
            },
        )
        return requiredWorkspace(result["workspace"], ENDPOINT_WORKSPACE_RENAME)
    }

    /** `workspace/delete`: unregisters the workspace; its folder and sessions remain. */
    suspend fun deleteWorkspace(workspaceId: String) {
        requireNonBlank(workspaceId, "workspaceId")
        rpc.call(
            ENDPOINT_WORKSPACE_DELETE,
            buildJsonObject {
                putJsonObject("request") {
                    put("workspaceId", workspaceId)
                }
            },
        )
    }

    /** `workspace/insertBefore`; without [beforeId], moves the workspace to the end. */
    suspend fun moveWorkspace(workspaceId: String, beforeId: String? = null): List<String> {
        requireNonBlank(workspaceId, "workspaceId")
        requireOptionalNonBlank(beforeId, "beforeId")
        val result = callObject(
            ENDPOINT_WORKSPACE_MOVE,
            buildJsonObject {
                putJsonObject("request") {
                    put("workspaceId", workspaceId)
                    if (beforeId != null) put("beforeWorkspaceId", beforeId)
                }
            },
        )
        return requiredStringList(result, "workspaceIds", ENDPOINT_WORKSPACE_MOVE)
    }

    /** The optional global check is diagnostic. It grants no authority to replace the environment. */
    suspend fun checkWorkspaceResources(directories: List<String>): List<String> {
        val reply = callObject("workspace/checkResources", workspaceResourceRequest(directories))
        return workspaceDirectories(reply["unavailable"]) ?: throw DshProtocolException("Invalid workspace resources")
    }

    suspend fun updateWorkspaceEnvironment(environmentId: String, directories: List<String>): WorkspaceEnvironment {
        requireNonBlank(environmentId, "environmentId")
        val reply = callObject("workspace/updateEnvironment", workspaceResourceRequest(directories, environmentId))
        return WorkspaceEnvironment.fromJson(reply["environment"])?.takeIf { it.environmentId == environmentId }
            ?: throw DshProtocolException("Invalid workspace environment")
    }

    /** `workspace/pinSession`; returns the pin set, most recently pinned first. */
    suspend fun pinSession(sessionId: String): List<String> {
        requireNonBlank(sessionId, "sessionId")
        val result = callObject(
            ENDPOINT_PIN_SESSION,
            buildJsonObject {
                putJsonObject("request") {
                    put("sessionId", sessionId)
                }
            },
        )
        return requiredStringList(result, "pinnedSessionIds", ENDPOINT_PIN_SESSION)
    }

    /** `workspace/unpinSession`; returns the remaining pin set. */
    suspend fun unpinSession(sessionId: String): List<String> {
        requireNonBlank(sessionId, "sessionId")
        val result = callObject(
            ENDPOINT_UNPIN_SESSION,
            buildJsonObject {
                putJsonObject("request") {
                    put("sessionId", sessionId)
                }
            },
        )
        return requiredStringList(result, "pinnedSessionIds", ENDPOINT_UNPIN_SESSION)
    }

    private suspend fun callObject(endpoint: String, args: JsonObject): JsonObject {
        val result = rpc.call(endpoint, args)
        return result as? JsonObject
            ?: throw DshProtocolException("$endpoint returned a non-object result")
    }

    companion object {
        /** Directory operations before a session has been selected. Never opens a follow. */
        fun from(carrier: DshCarrier, verifyRead: suspend () -> Unit = {}) = SessionDirectory(SessionRpc { endpoint, args ->
            if (endpoint.recoversRead()) {
                verifyRead()
                if (!carrier.allowsEndpoint(endpoint)) throw DshCarrierRefusedException("unsupported", endpoint)
            }
            when (val result = carrier.call(endpoint, args)) {
                is DshRpcResult.Ok -> result.value
                is DshRpcResult.Error -> throw result.error
            }
        })

        const val ENDPOINT_SESSION_LIST = "session/list"
        const val ENDPOINT_SESSION_CREATE = "session/create"
        const val ENDPOINT_ARCHIVE_SESSION = "workspace/archiveSession"
        const val ENDPOINT_UNARCHIVE_SESSION = "workspace/unarchiveSession"
        const val ENDPOINT_SESSION_RENAME = "session/rename"
        const val ENDPOINT_SESSION_SEARCH = "session/search"
        const val ENDPOINT_SESSION_PROJECTIONS = "session/projections"
        const val ENDPOINT_MODELS_CATALOG = "models/catalog"
        const val ENDPOINT_SELECT_MODEL = "session/selectModel"
        const val ENDPOINT_WORKSPACE_CREATE = "workspace/create"
        const val ENDPOINT_WORKSPACE_RENAME = "workspace/rename"
        const val ENDPOINT_WORKSPACE_DELETE = "workspace/delete"
        const val ENDPOINT_WORKSPACE_MOVE = "workspace/insertBefore"
        const val ENDPOINT_PIN_SESSION = "workspace/pinSession"
        const val ENDPOINT_UNPIN_SESSION = "workspace/unpinSession"
    }
}

private fun modelSelectionFromJson(json: JsonElement?): ModelSelection? {
    val map = json as? JsonObject ?: return null
    val provider = map.stringValue("provider") ?: return null
    val model = map.stringValue("model") ?: return null
    return ModelSelection(provider, model, map.stringValue("reasoningEffort"))
}

private fun minimumReasoningFromJson(json: JsonElement?): MinimumReasoning? {
    val map = json as? JsonObject ?: return null
    val effort = map.stringValue("effort")?.takeIf { it.isNotEmpty() } ?: return null
    val maxTokens = map.intValue("maxTokens")?.takeIf { it > 0 } ?: return null
    return MinimumReasoning(effort, maxTokens, map.booleanValue("adaptive"))
}

private fun requiredWorkspace(json: JsonElement?, endpoint: String): Workspace {
    val workspace = Workspace.fromJson(json)
    if (workspace.workspaceId.isBlank()) {
        throw DshProtocolException("$endpoint returned no valid workspace")
    }
    return workspace
}

private fun requiredStringList(map: JsonObject, key: String, endpoint: String): List<String> {
    val array = map[key] as? JsonArray
        ?: throw DshProtocolException("$endpoint returned no $key array")
    return array.mapIndexed { index, element ->
        (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?: throw DshProtocolException("$endpoint returned a non-string $key item at index $index")
    }
}

private fun stringListOrEmpty(json: JsonElement?): List<String> =
    (json as? JsonArray)?.mapNotNull { element ->
        (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    } ?: emptyList()

private fun parseIsoInstant(value: String?): Instant? {
    if (value.isNullOrEmpty()) return null
    return runCatching { Instant.parse(value) }.getOrNull()
}

private fun requireNonBlank(value: String, name: String) {
    require(value.isNotBlank()) { "$name must not be blank" }
}

private fun requireOptionalNonBlank(value: String?, name: String) {
    require(value == null || value.isNotBlank()) { "$name must not be blank" }
}

private fun JsonObject.objectValue(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.arrayValue(key: String): JsonArray? = this[key] as? JsonArray

private fun JsonObject.stringValue(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonObject.booleanValue(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

private fun JsonObject.intValue(key: String): Int? =
    longValue(key)?.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()

private fun JsonObject.longValue(key: String): Long? {
    val primitive = (this[key] as? JsonPrimitive)?.takeIf { !it.isString } ?: return null
    primitive.content.toLongOrNull()?.let { return it }
    val decimal = runCatching { BigDecimal(primitive.content) }.getOrNull() ?: return null
    return runCatching { decimal.toBigIntegerExact().longValueExact() }.getOrNull()
}

private fun JsonObject.epochMillisValue(key: String): Long? = longValue(key)
