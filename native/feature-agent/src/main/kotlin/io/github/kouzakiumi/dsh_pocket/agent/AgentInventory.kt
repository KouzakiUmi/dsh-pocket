package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.*

internal enum class InventoryPart { Settings, Mcp, Skills, Instructions }
internal class AgentServer(val name: String, val status: String, val tools: Long?, val scope: String?) {
    val disabled get() = status == "disabled"

    fun detail(s: L10n, acp: Boolean) = listOfNotNull(
        when (status) {
            "connected" -> s.agentMcpConnected
            "failed" -> s.agentMcpFailed
            "needs-auth" -> s.agentMcpNeedsAuth
            "disabled" -> s.agentMcpDisabled
            "unknown" -> s.agentInventoryMcpStatusUnreported
            else -> if (acp) s.agentInventoryMcpStatusUnreported else s.agentMcpPending
        }, tools?.let(s::agentMcpTools), scopeText(s, scope),
    ).joinToString(" · ")
}

internal class AgentResource(val name: String, val description: String?)
internal class AgentInstruction(val path: String, val exists: Boolean, val scope: String) {
    val name get() = path.substringAfterLast('/').substringAfterLast('\\')
    fun detail(s: L10n) = listOfNotNull(scopeText(s, scope), if (exists) path else s.agentInstructionNew).joinToString(" · ")
}

private fun scopeText(s: L10n, scope: String?) = when (scope) {
    "project" -> s.agentScopeProject
    "user" -> s.agentScopeUser
    "local" -> s.agentScopeLocal
    else -> null
}

/** Inventory entries are capabilities of this attachment, not free-form server names or paths. */
internal class AgentInventory(
    private val key: String, private val attachment: AgentWorkId, source: JsonObject,
) {
    private fun <T> JsonObject.rows(
        field: String, id: String = "name", make: (JsonObject, String) -> T,
    ): List<T> = (this[field] as? JsonArray).orEmpty().mapNotNull { raw ->
        val row = raw as? JsonObject ?: return@mapNotNull null
        val value = row.text(id)?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) } ?: return@mapNotNull null
        make(row, value)
    }

    val servers = source.rows("mcpServers") { row, name ->
        AgentServer(name, row.text("status") ?: "pending", row.long("toolCount")?.takeIf { it >= 0 }, row.text("scope"))
    }
    val skills = source.rows("skills") { row, name -> AgentResource(name, row.text("description")) }
    val subagents = source.rows("subagents") { row, name -> AgentResource(name, row.text("description")) }
    val files = source.rows("instructionFiles", "path") { row, path ->
        AgentInstruction(path, row.flag("exists") == true, row.text("scope") ?: "project")
    }.filter { file -> file.name.isNotEmpty() && ".." !in file.path.split('/', '\\') }

    private fun owns(chat: AgentChat) = chat.connection == AgentConnection.Connected &&
        chat.key == key && chat.activity.attachment === attachment

    fun canManage(chat: AgentChat, row: AgentServer, reconnect: Boolean) = owns(chat) &&
        !chat.backendId.startsWith("acp:") && servers.singleOrNull { it.name == row.name } === row &&
        if (reconnect) chat.capabilities.mcpReconnect && !row.disabled else chat.capabilities.mcpToggle

    fun canEdit(chat: AgentChat, row: AgentInstruction) = owns(chat) && files.singleOrNull { it.path == row.path } === row
}
