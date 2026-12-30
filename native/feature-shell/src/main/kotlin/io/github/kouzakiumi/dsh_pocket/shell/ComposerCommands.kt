package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.settings.parseHostSkills
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal data class ComposerCommand(
    val name: String, val title: String, val description: String, val hint: String? = null,
    val skill: Boolean = false, val app: Boolean = false,
    val group: String? = null, val glyph: Int? = null,
    val optionalArgument: Boolean = false,
)

private val order = listOf("new", "model", "compact", "permission", "plan", "goal", "feedback", "export", "terminal", "features")

internal fun appCommands(s: L10n) = listOf(
    ComposerCommand("new", s.commonNewChat, s.stateCommandNewDescription, app = true),
    ComposerCommand("model", s.stateModelLabel, s.stateCommandModelDescription, app = true),
    ComposerCommand("export", s.stateCommandExportLabel, s.stateCommandExportDescription, app = true),
    ComposerCommand("terminal", s.botsTerminal, s.terminalCommandHint, app = true),
    ComposerCommand("features", s.stateAllFeatures, s.stateCommandFeaturesDescription, app = true),
)

private fun commandFace(name: String, definition: String?, s: L10n): ComposerCommand? {
    val id = when (name) {
        "permission" -> "permission-presets"
        "plan" -> "plan-mode"
        else -> "command-$name"
    }
    if (definition != null && definition != "@deepseek-ai/dsh-$id") return null
    return when (name) {
        "compact" -> ComposerCommand(name, s.stateCompactLabel, s.stateCommandCompactDescription)
        "permission" -> ComposerCommand(name, s.statePermissionLabel, s.stateCommandPermissionDescription, s.stateCommandPermissionHint)
        "goal" -> ComposerCommand(name, s.stateGoalLabel, s.stateCommandGoalDescription, s.stateCommandGoalHint)
        "plan" -> ComposerCommand(name, s.statePlanLabel, s.stateCommandPlanDescription, s.stateCommandPlanHint)
        "feedback" -> ComposerCommand(name, s.stateFeedbackLabel, s.stateCommandFeedbackDescription, s.stateCommandFeedbackHint)
        else -> null
    }
}

internal fun mergeCommands(s: L10n, host: JsonElement?, skills: JsonElement?) = buildList {
    addAll(appCommands(s))
    for (row in (host as? JsonArray).orEmpty().filterIsInstance<JsonObject>()) {
        fun JsonObject.text(k: String) = (get(k) as? JsonPrimitive)?.takeIf { it.isString }?.content
        val name = row.text("name")?.takeIf { it.isNotBlank() && it.none { c -> c.isISOControl() || c.isWhitespace() || c == '/' } } ?: continue
        val input = row["input"] as? JsonObject
        val face = commandFace(name, row.text("definitionId"), s)
        val hint = if (input == null) null else face?.hint ?: input.text("hint") ?: if (face == null) "" else null
        add(ComposerCommand(name, face?.title ?: name, face?.description ?: row.text("description").orEmpty(), hint))
    }
    for (skill in parseHostSkills(skills)) add(ComposerCommand(skill.name, skill.name, skill.description, "", skill = true))
}.distinctBy { it.name }.sortedBy { order.indexOf(it.name).takeIf { i -> i >= 0 } ?: order.size }

internal fun matchingCommands(commands: List<ComposerCommand>, token: String): List<ComposerCommand> {
    val query = token.trim().lowercase()
    if (query.isEmpty()) return commands
    fun score(c: ComposerCommand): Int? = when {
        c.name.startsWith(query, true) -> 0
        c.title.startsWith(query, true) -> 1
        c.name.contains(query, true) || c.title.contains(query, true) -> 2
        referenceScore(c.name, query) != null -> 3
        else -> null
    }
    return commands.mapNotNull { row -> score(row)?.let { it to row } }.sortedBy { it.first }.map { it.second }
}

internal fun resolveCommand(commands: List<ComposerCommand>, query: String): ComposerCommand? {
    val token = query.takeWhile { !it.isWhitespace() }
    if (token.isEmpty()) return null
    return commands.firstOrNull { it.name.equals(token, true) || it.title.equals(token, true) }
        ?: if (token == query) matchingCommands(commands, token).firstOrNull() else null
}

internal suspend fun DshCarrier.commandCatalog(id: String, s: L10n): List<ComposerCommand> = coroutineScope {
    suspend fun read(endpoint: String, args: JsonObject): JsonElement? = try {
        if (!allowsEndpoint(endpoint)) null else (call(endpoint, args) as? DshRpcResult.Ok)?.value
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { null }
    val skills = async { read("skills/list", buildJsonObject { putJsonObject("request") { put("sessionId", id) } }) }
    mergeCommands(s, read("commands/list", buildJsonObject { put("agentId", id) }), skills.await())
}
