package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.serialization.json.*

/** HTTP may not report a release. A missing version requests legacy arguments until
 * the gateway names the incompatible descriptor, never after a dispatched read fails. */
internal fun supportsWorkspaceLocations(version: String?): Boolean {
    val value = version?.trim()?.removePrefix("v")?.substringBefore('+') ?: return false
    val parts = value.substringBefore('-').split('.').map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return false }
    if (parts.size != 3) return false
    val floor = listOf(0, 4, 0)
    for (i in parts.indices) if (parts[i] != floor[i]) return parts[i] > floor[i]
    if ('-' !in value) return true
    val pre = value.substringAfter('-').split('.')
    return pre.first() == "rc" && (pre.getOrNull(1)?.toIntOrNull() ?: 0) >= 1
}

private val drivePath = Regex("""^[A-Za-z]:[/\\]""")

/** Cache only the argument shape. A session may move between hosts or worktrees. */
internal class WorkspaceFileTarget(private val carrier: DshCarrier, private val sessionId: String) {
    @Volatile private var located = false

    fun retry(endpoint: String, target: JsonObject, error: DshRemoteException): Boolean {
        if ("location" in target || error.code != "gateway/arguments-invalid" ||
            error.details?.get("endpoint") != JsonPrimitive(endpoint) ||
            !error.message.contains("missing \"location\"") ||
            endpoint != "workspaceFiles/search" && !error.message.contains("unexpected \"path\"")
        ) return false
        located = true
        return true
    }

    suspend fun resolve(path: String, search: Boolean = false): JsonObject {
        require(path.isEmpty() || validWorkspaceFilePath(path))
        if (!located && !supportsWorkspaceLocations(carrier.hostVersion)) return buildJsonObject {
            put("workspaceFileScopeId", sessionId)
            if (!search) put("path", path.ifEmpty { "." })
        }
        fun unavailable(): Nothing =
            throw DshRemoteException("workspace-file/host-unavailable", "Session execution directory unavailable")
        fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
        if (!carrier.allowsEndpoint(SessionDirectory.ENDPOINT_SESSION_PROJECTIONS)) unavailable()
        val snapshot = SessionDirectory.from(carrier).projections(sessionId)?.values ?: unavailable()
        val raw = snapshot["workingDirectoryHost"]
        val host = if (raw == null || raw is JsonNull) null else raw as? JsonObject ?: unavailable()
        val id = if (host == null) null else host.text("id") ?: unavailable()
        val cwd = (if (host == null) snapshot.text("workingDirectory") else host.text("cwd")) ?: unavailable()
        val windows = drivePath.containsMatchIn(cwd) || cwd.startsWith("\\\\")
        if (!windows && !cwd.startsWith('/')) unavailable()
        val separator = if (windows) '\\' else '/'
        val absolute = if (path.isEmpty()) cwd else {
            val root = if (cwd.endsWith('/') || cwd.endsWith(separator)) cwd else cwd + separator
            root + path.replace('/', separator)
        }
        return buildJsonObject {
            put("workspaceFileScopeId", sessionId)
            putJsonObject("location") {
                put("path", absolute)
                if (id != null) put("hostId", id)
            }
        }
    }
}
