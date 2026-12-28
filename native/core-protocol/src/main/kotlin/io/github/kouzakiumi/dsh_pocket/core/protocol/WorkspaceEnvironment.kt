package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.serialization.json.*

/** Full replacement only. Never turn a future resource kind into an editable subset. */
data class WorkspaceEnvironment(
    val environmentId: String,
    val directories: List<String>,
    val updatedAt: String? = null,
) {
    companion object {
        internal fun fromJson(element: JsonElement?): WorkspaceEnvironment? {
            val row = element as? JsonObject ?: return null
            val id = row.environmentId() ?: return null
            val paths = workspaceDirectories(row["resources"]) ?: return null
            if (paths.isEmpty() || paths.distinct().size != paths.size) return null
            return WorkspaceEnvironment(id, paths, (row["updatedAt"] as? JsonPrimitive)?.contentOrNull)
        }
    }
}

internal fun JsonObject.environmentId(): String? =
    (this["environmentId"] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content

internal fun workspaceDirectories(resources: JsonElement?): List<String>? = (resources as? JsonArray)?.map {
    val item = it as? JsonObject ?: return null
    if (item["kind"] != JsonPrimitive("dir")) return null
    (item["path"] as? JsonPrimitive)?.takeIf { path -> path.isString && path.content.isNotBlank() }?.content ?: return null
}

internal fun workspaceResourceRequest(directories: List<String>, environmentId: String? = null) = buildJsonObject {
    require(directories.isNotEmpty() && directories.distinct().size == directories.size)
    require(directories.all { it.isNotBlank() && it.none(Char::isISOControl) })
    putJsonObject("request") {
        if (environmentId != null) put("environmentId", environmentId)
        putJsonArray("resources") {
            directories.forEach { path -> addJsonObject { put("kind", "dir"); put("path", path) } }
        }
    }
}
