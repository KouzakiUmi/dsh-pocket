package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import io.github.kouzakiumi.dsh_pocket.core.protocol.worktreeFrames
import kotlinx.serialization.json.*

internal const val WORKTREE_UI_MODULE = "@deepseek-ai/dsh-client-ui-worktree"

internal fun List<PluginBundle>.ownsWorktreeUi() = any { bundle ->
    bundle.enabled && bundle.error == null && bundle.rows.any { it.moduleName == WORKTREE_UI_MODULE }
}

internal enum class WorktreeAction(val method: String) {
    Request("requestWorktree"), Cancel("cancelWorktree"), Stop("stopCreation"),
    Retry("retryWorktree"), Fetched("retryWorktree"), Restore("restoreWorktree"), Leave("continueInProject");

    val endpoint get() = "worktreeUi/$method"
}

/** A request may still be recorded after success. Only an unfulfilled request can be cancelled. */
internal class WorktreeReading(frame: JsonObject) {
    private val checkout = frame["checkout"] as? JsonObject ?: throw DshProtocolException("Missing checkout")
    private val tree = frame["worktree"] as? JsonObject ?: throw DshProtocolException("Missing worktree")
    private val head = checkout["checkout"] as? JsonObject
    private val request = tree["request"] as? JsonObject
    private val created = tree["created"] as? JsonObject
    private val creation = tree["creation"] as? JsonObject
    private val failure = tree["failure"] as? JsonObject
    val location = created?.get("path").presetString() ?: frame["directory"].presetString()
    val name = request?.get("name").presetString()
    val branch = created?.get("branch").presetString() ?: creation?.get("branch").presetString() ?: name
    val currentBranch = head?.get("branch").presetString()
    val current = currentBranch ?: head?.get("commit").presetString()
    val base = request?.get("from").presetString()
    val prefix = tree["namePrefix"].presetString()
    val blocker = tree["blocker"].presetString()
    val restoring = tree["restoration"] is JsonObject
    val creating = creation != null
    val missing = tree["missing"] is JsonObject
    val waiting = tree["waiting"] == JsonPrimitive("creation")
    val requested = request != null && created == null
    val active = requested || creating || waiting || missing || restoring
    val editable = tree["editable"] == JsonPrimitive(true) && checkout["state"] == JsonPrimitive("ready") && blocker == null
    val inspecting = tree["editable"] == JsonPrimitive(true) && checkout["state"] == JsonPrimitive("pending") && !active
    val failed = failure != null || checkout["message"].presetString() != null
    val actions = buildSet {
        when {
            inspecting -> Unit
            creating || restoring -> if (creation?.get("held") == JsonPrimitive(true)) add(WorktreeAction.Stop)
            missing -> {
                add(WorktreeAction.Restore)
                add(WorktreeAction.Leave)
            }
            else -> {
                if (created == null && (editable ||
                        waiting && failure?.get("exists") == JsonPrimitive(true))) add(WorktreeAction.Request)
                if (waiting) {
                    add(WorktreeAction.Retry)
                    if (failure?.get("phase") == JsonPrimitive("fetch")) add(WorktreeAction.Fetched)
                }
                if (requested || waiting) add(WorktreeAction.Cancel)
            }
        }
    }
}

internal fun worktreeBases(value: JsonElement?): Map<String, String> {
    val result = value as? JsonObject ?: throw DshProtocolException("Missing branches")
    val names = linkedMapOf<String, String>()
    fun include(item: JsonElement?) {
        val row = item as? JsonObject ?: return
        val ref = row["ref"].presetString()?.takeIf { it.isNotBlank() } ?: return
        names[ref] = row["name"].presetString() ?: return
    }
    include(result["current"])
    for (field in listOf("defaults", "local")) (result[field] as? JsonArray)?.forEach(::include)
    (result["remotes"] as? JsonArray)?.forEach { remote ->
        ((remote as? JsonObject)?.get("branches") as? JsonArray)?.forEach(::include)
    }
    return names
}

internal class WorktreeClient(val host: PresetHost, private val sessionId: String) {
    suspend fun supported(): Boolean {
        if (!host.allows("worktreeUi/follow")) return false
        val catalog = CarrierPluginSettingsGateway(host.carrier, host::live)
        return catalog.capabilities().canListBundles && readWhenReady(host::live) { catalog.listBundles() }.ownsWorktreeUi()
    }

    suspend fun follow(update: (WorktreeReading) -> Unit) {
        host.verify()
        host.carrier.worktreeFrames(sessionId).collect {
            host.verify()
            update(WorktreeReading(it))
        }
    }

    suspend fun bases(query: String) = worktreeBases(host.read("worktreeUi/worktreeBases", buildJsonObject {
        put("sessionId", sessionId)
        put("query", query)
    }))

    suspend fun worktreeCleanup(sessionId: String, revision: Int? = null): WorktreeCleanup? {
        val data = host.read("worktreeUi/worktreeCleanup", buildJsonObject {
            put("sessionId", sessionId)
            if (revision != null) put("revision", revision)
        }) as? JsonObject ?: return null
        val version = (data["revision"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: return null
        return WorktreeCleanup(version, data["status"].presetString()?.takeIf { it.isNotBlank() } ?: return null)
    }

    suspend fun revisit() {
        if (host.allows("worktreeUi/revisit")) host.request("worktreeUi/revisit", buildJsonObject { put("sessionId", sessionId) })
    }

    suspend fun apply(
        action: WorktreeAction, shown: WorktreeReading, base: String?, name: String?, current: () -> Boolean,
    ) {
        check(action in shown.actions && current() && supported() && current())
        host.request(action.endpoint, worktreeArgs(action, sessionId, base, name))
        // A held turn with a conflicting branch name needs an explicit retry after its corrected request.
        if (action == WorktreeAction.Request && shown.waiting && current()) {
            host.request(WorktreeAction.Retry.endpoint, worktreeArgs(WorktreeAction.Retry, sessionId))
        }
    }
}

internal fun worktreeArgs(action: WorktreeAction, sessionId: String, base: String? = null, name: String? = null) =
    buildJsonObject {
        put("sessionId", sessionId)
        when (action) {
            WorktreeAction.Request -> {
                put("from", base?.takeIf(String::isNotBlank))
                put("name", name?.trim()?.takeIf(String::isNotEmpty))
            }
            WorktreeAction.Retry, WorktreeAction.Fetched -> put("fetch", action == WorktreeAction.Retry)
            else -> Unit
        }
    }

internal data class WorktreeBranchPage(
    val shown: List<Pair<String, String>>,
    val total: Int,
    val truncated: Boolean,
)

internal fun worktreeBranchPage(branches: Map<String, String>, limit: Int = 60): WorktreeBranchPage {
    val shown = branches.entries.take(limit).map { it.key to it.value }
    return WorktreeBranchPage(shown = shown, total = branches.size, truncated = branches.size > shown.size)
}
