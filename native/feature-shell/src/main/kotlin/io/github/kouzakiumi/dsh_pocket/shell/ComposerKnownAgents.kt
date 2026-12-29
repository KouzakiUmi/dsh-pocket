package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import kotlinx.serialization.json.*

/** A switcher or follow-up menu may use the last successful detection. Asking the host
 * to enumerate backends just to render a menu would start installed ACP agents. */
internal fun knownAgentKey(profile: String) =
    "agent_known." + profile.substringBefore(':') + "." + profile.substringAfter(':')

private fun knownAgent(id: String, label: String, missing: Boolean = false): AgentBackendInfo? {
    if (id.isBlank() || id == "acp:gemini" || id.any(Char::isISOControl)) return null
    return AgentBackendInfo(id, label, acp = id.startsWith("acp:"), installed = true,
        auth = if (missing) "missing" else null)
}

internal fun detectedAgents(rows: List<AgentBackendInfo>, previous: List<AgentBackendInfo> = emptyList()): List<AgentBackendInfo> {
    // A selective probe reports other CLIs as unchecked. Preserve only display
    // hints for those rows. An actual uninstall or removal still retires the hint.
    val saved = previous.associateBy { it.id }
    return rows.mapNotNull {
        when {
            it.unchecked -> saved[it.id]
            it.installed -> knownAgent(it.id, it.label, it.signInMissing)
            else -> null
        }
    }.distinctBy { it.id }
}

// Negative sign-in information lasts only as long as this login. The user can sign in elsewhere.
internal fun encodeKnownAgents(rows: List<AgentBackendInfo>) = buildJsonArray {
    for (row in rows) addJsonObject { put("id", row.id); put("label", row.label) }
}.toString()

internal fun decodeKnownAgents(raw: String?): List<AgentBackendInfo> {
    val rows = raw?.let { runCatching { Json.parseToJsonElement(it) as? JsonArray }.getOrNull() }
    fun JsonObject.text(field: String) = (get(field) as? JsonPrimitive)?.takeIf { it.isString }?.content
    return rows.orEmpty().mapNotNull {
        val item = it as? JsonObject ?: return@mapNotNull null
        knownAgent(item.text("id") ?: return@mapNotNull null, item.text("label") ?: return@mapNotNull null)
    }.distinctBy { it.id }
}
