// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote/lib/src/carrier/remote_endpoints.dart.
package io.github.kouzakiumi.dsh_pocket.relay

import kotlinx.serialization.json.JsonObject

// Host refusals are authoritative. Only a smaller set of reads may be redispatched
// after RESPONSE_TOO_LARGE, which happens *after* the original call ran.
private val REPLAYABLE = setOf(
    "agentBackends/image",
    "agentPresets/list",
    "agentPresets/read",
    "commands/list",
    "connectors/scanImports",
    "credentials/describe",
    "directoryPicker/list",
    "fileReferences/list",
    "llm/listConfigurableProviders",
    "llm/listProviders",
    "messageFeedback/list",
    "permissionPresets/catalog",
    "pluginInventory/list",
    "pluginRecommendations/describe",
    "pluginManager/listBundles",
    "pluginManager/listPlugins",
    "schedule/list",
    "schedule/catalog",
    "schedule/history",
    "session/attachment",
    "session/list",
    "session/page",
    "session/projections",
    "session/search",
    "session/modelCatalog",
    "models/catalog",
    "sessionReferenceResolver/candidates",
    "settings/describe",
    "skills/list",
    "speech/catalog",
    "subagents/list",
    "workspaceFiles/list",
    "workspaceFiles/stat",
    "workspaceFiles/read",
    "workspaceFiles/readBytes",
    "workspaceFiles/readAll",
    "workspaceFiles/readRelated",
    "officeKit/render",
    "officeToPdf/render",
)

private val BOT_READS = setOf(
    "image",
    "markdown-image",
    "file-download",
    "file-text",
    "avatar",
    "avatar-library",
    "background-picture",
    "usage",
    "usage-summary",
    "chat",
    "room-chat",
    "earlier",
    "exchange",
    "exchange-text",
    "group-rows",
    "group-search",
    "group-relay-replies",
    "room-progress",
    "agent-chat",
    "bot-task-read",
    "browser-frame",
    "memory-view",
    "memory-history",
    "diagnostics",
    "diagnostics-log",
    "models",
    "presets",
    "providers",
    "schedules",
    "folders",
    "folder-list",
    "notices",
    "hello",
)

internal val STREAMS = setOf(
    "\$events",
    "agentBackends/watch",
    "claudeCodeMods/watchBand",
    "connectorAccounts/watch",
    "connectors/watchServers",
    "deviceHub/presence",
    "dsBot/feed",
    "hostTerminal/follow",
    "hostTerminal/retain",
    "job/follow",
    "job/list",
    "mcpManager/watch",
    "officeKit/generation",
    "officeToPdf/generation",
    "remoteAccess/follow",
    "session/control",
    "session/follow",
    "sessionAutoResume/watch",
    "sessionStatus/follow",
    "speech/follow",
    "terminal/follow",
    "terminal/retain",
    "userQuestions/attachWait",
    "workspace/follow",
    "workspaceFiles/changes",
)

internal val ALLOWED = STREAMS + REPLAYABLE + setOf(
    "\$events/result",
    "agentBackends/call",
    "dsBot/call",
    "actionCards/act",
    "agentPresets/select",
    "agentTeams/setEnabled",
    "claudeCodeMods/pressBand",
    "commands/execute",
    "connectorAccounts/cancel",
    "connectorAccounts/start",
    "connectors/importServers",
    "connectors/removeServer",
    "connectors/saveServer",
    "connectors/setServerEnabled",
    "cotTranslation/limits",
    "cotTranslation/translate",
    "credentials/set",
    "credentials/unset",
    "deviceHub/list",
    "deviceHub/requestLogout",
    "directoryPicker/createDirectory",
    "fileUploads/upload",
    "goals/clear",
    "goals/complete",
    "goals/create",
    "goals/edit",
    "goals/get",
    "goals/pause",
    "goals/resume",
    "job/kill",
    "llm/discoverModels",
    "mcpManager/probe",
    "mcpManager/restart",
    "messageFeedback/delete",
    "messageFeedback/put",
    "models/initializeDefaultModel",
    "pluginManager/installBundle",
    "pluginManager/setBundleEnabled",
    "pluginManager/setPluginEnabled",
    "schedule/delete",
    "schedule/edit",
    "schedule/run",
    "schedule/update",
    "session/canOpenWorkspacePath",
    "session/cancel",
    "session/create",
    "session/fork",
    "session/initializeDefaultModel",
    "session/prompt",
    "session/rename",
    "session/selectModel",
    "session/updateQueue",
    "session/workspacePathApplications",
    "sessionAutoResume/decide",
    "sessionStatus/mark",
    "settings/mutate",
    "hostTerminal/capabilities",
    "hostTerminal/close",
    "hostTerminal/create",
    "hostTerminal/environment",
    "hostTerminal/list",
    "hostTerminal/rename",
    "hostTerminal/resize",
    "hostTerminal/write",
    "settings/replace",
    "settings/update",
    "speech/cancelPreparation",
    "speech/configure",
    "speech/prepare",
    "speech/transcribe",
    "subagents/interruptByParent",
    "subagents/interruptByUser",
    "subagents/prompt",
    "terminal/close",
    "terminal/create",
    "terminal/environment",
    "terminal/list",
    "terminal/rename",
    "terminal/resize",
    "terminal/shells",
    "terminal/write",
    "userQuestions/answer",
    "workspace/archiveSession",
    "workspace/create",
    "workspace/delete",
    "workspace/initializeDefault",
    "workspace/insertBefore",
    "workspace/insertSessionBefore",
    "workspace/pinSession",
    "workspace/rename",
    "workspace/unarchiveSession",
    "workspace/unpinSession",
)

internal fun mayReplay(endpoint: String, args: JsonObject): Boolean {
    if (endpoint != "dsBot/call") return endpoint in REPLAYABLE
    val operation = args["endpoint"].text() ?: return false
    val regenerate = (args["payload"] as? JsonObject)?.get("regenerate").flag() == true
    return operation in BOT_READS && !(operation == "memory-view" && regenerate)
}

private fun supports(version: String?, patch: Int, stage: String, revision: Int): Boolean {
    val core = version?.trim()?.removePrefix("v")?.substringBefore('+') ?: return false
    val triplet = core.substringBefore('-').split('.').map { it.toIntOrNull() ?: return false }
    if (triplet.size != 3) return false
    val floor = listOf(0, 2, patch)
    for (index in 0..2) if (triplet[index] != floor[index]) return triplet[index] > floor[index]
    if ('-' !in core) return true
    val pre = core.substringAfter('-').split('.')
    if (pre[0] != stage) return pre[0].toIntOrNull() == null && pre[0] > stage
    return (pre.getOrNull(1)?.toIntOrNull() ?: -1) >= revision
}

internal fun hostEndpoint(endpoint: String, version: String?): String = when (endpoint) {
    "models/catalog" -> if (supports(version, 3, "alpha", 4)) endpoint else "session/modelCatalog"
    "models/initializeDefaultModel" -> if (supports(version, 3, "alpha", 4)) endpoint else "session/initializeDefaultModel"
    "officeKit/render", "officeKit/generation" ->
        if (supports(version, 2, "rc", 2)) endpoint else endpoint.replaceFirst("officeKit", "officeToPdf")
    else -> endpoint
}
