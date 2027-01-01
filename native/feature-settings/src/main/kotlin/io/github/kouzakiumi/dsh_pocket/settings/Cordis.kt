package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionDirectory
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class CordisId(val session: String, val plugin: String)
internal data class CordisPackage(
    val id: String,
    val name: String,
    val purpose: String,
    val host: Boolean,
    val client: Boolean,
) {
    fun makeup(s: L10n) = when {
        host && client -> s.catalogCordisHostClient
        host -> s.catalogCordisHostOnly
        client -> s.catalogCordisClientOnly
        else -> "—"
    }
}

internal enum class CordisStatus {
    Idle, Pending, Starting, Running, Failed;

    fun label(s: L10n) = when (this) {
        Idle -> s.stateNotRunning
        Pending -> s.stateCordisPending
        Starting -> s.stateCordisStarting
        Running -> s.commonRunning
        Failed -> s.stateCordisRunFailed
    }
}

internal data class CordisFailure(val phase: String?, val message: String?) {
    fun label(s: L10n) = when (phase) {
        "approval" -> s.stateCordisNoApproval
        "host-load", "host-apply" -> s.stateCordisBackendFailed
        "client-load", "client-apply" -> s.stateCordisClientLoadFailed
        "client-render" -> s.stateCordisRenderFailed
        else -> s.stateCordisFailed
    }
}

/** A failed upgrade can leave an older version running. Keep both identities. */
internal data class CordisPlugin(
    val id: CordisId,
    val packages: List<CordisPackage>,
    val shown: CordisPackage?,
    val run: String?,
    val lastAttempt: String?,
    val status: CordisStatus,
    val failure: CordisFailure?,
) {
    val name get() = shown?.name?.takeIf { it.isNotBlank() } ?: id.plugin
    val running get() = run != null

    companion object {
        fun parse(row: JsonObject): CordisPlugin? {
            val id = CordisId(row.field("agentId") ?: return null, row.field("pluginId") ?: return null)
            val packages = row.rows("packages").mapNotNull {
                CordisPackage(it.field("packageId") ?: return@mapNotNull null, it.field("name").orEmpty().trim(),
                    it.field("purpose").orEmpty().trim(), it.flag("hasHostHalf"), it.flag("hasClientHalf"))
            }
            fun version(key: String) = packages.firstOrNull { it.id == row.field(key) }
            val shown = version("nextPackageId") ?: version("currentPackageId") ?: packages.lastOrNull()
            val running = row.nested("activeRun").field("pluginRunId")
            val latest = row.nested("latestRun").takeIf { it.field("pluginRunId") != null && it.field("packageId") != null }
            val status = when {
                latest?.field("status") == "awaiting-approval" -> CordisStatus.Pending
                latest?.field("status") == "failed" && latest.field("packageId") == shown?.id -> CordisStatus.Failed
                running != null -> CordisStatus.Running
                latest?.field("status") == "starting-host" -> CordisStatus.Starting
                else -> CordisStatus.Idle
            }
            val error = (latest?.get("error") as? JsonObject)?.takeIf { status == CordisStatus.Failed }
            return CordisPlugin(id, packages, shown, running, latest?.field("pluginRunId"), status,
                error?.let { CordisFailure(it.field("phase"), it.field("message")) })
        }
    }
}

/** Stable within each part, with approval requests first. */
internal fun cordisGroups(rows: List<CordisPlugin>, session: String?): List<List<CordisPlugin>> {
    val (mine, others) = rows.partition { it.id.session == session }
    return listOf(mine, others).filter { it.isNotEmpty() }.map { group ->
        group.sortedBy { it.status != CordisStatus.Pending }
    }
}

internal enum class CordisAction(val endpoint: String) {
    Stop("dynamicCordisRunner/stopFromPanel"),
    Remove("dynamicCordisRunner/undefineFromPanel"),
}

internal class CordisClient(private val host: PresetHost, private val relay: Boolean) {
    private val inventoryEndpoint = "dynamicCordisRunner/inventory"
    val supported get() = !relay && host.allows(inventoryEndpoint)
    fun allows(action: CordisAction) = supported && host.allows(action.endpoint)

    suspend fun inventory(): List<CordisPlugin> = readWhenReady(host::live) { readInventory() }

    private suspend fun readInventory(): List<CordisPlugin> {
        check(supported)
        val response = host.request(inventoryEndpoint) as? JsonArray ?: throw DshProtocolException("Invalid Cordis inventory")
        val rows = response.filterIsInstance<JsonObject>().mapNotNull { CordisPlugin.parse(it) }
        if (rows.distinctBy { it.id }.size != rows.size) throw DshProtocolException("Duplicate Cordis identity")
        return rows
    }

    suspend fun titles(current: () -> Boolean = { true }): Map<String, String> {
        if (!host.allows("session/list")) return emptyMap()
        host.verify()
        val rows = readWhenReady({ host.live() && current() }, optionalRoute = true) {
            SessionDirectory.from(host.carrier).listSessions()
        }
        host.verify()
        return rows.associate { it.sessionId to it.title.orEmpty().trim() }
    }

    /** Recheck the exact row before mutating. Stop and remove are never automatically retried. */
    suspend fun change(shown: CordisPlugin, action: CordisAction, current: () -> Boolean): Boolean {
        if (!allows(action) || !current() || (action == CordisAction.Stop && !shown.running)) return false
        val fresh = readInventory().singleOrNull { it.id == shown.id }
        if (fresh != shown || !current()) return false
        val response = host.request(action.endpoint, buildJsonObject {
            put("agentId", shown.id.session)
            put("pluginId", shown.id.plugin)
        }).presetObject()
        return response.flag("ok") || (action == CordisAction.Stop && response.field("reason") == "not-running")
    }
}
