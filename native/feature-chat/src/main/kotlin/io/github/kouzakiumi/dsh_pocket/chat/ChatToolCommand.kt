package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Retain the submitted object even when the Agent presents a command as a read or a search. */
data class AgentShellInput(val arguments: String, val title: String?, val displayCommand: String? = null) {
    override fun toString() = "AgentShellInput"

    companion object { const val KEY = "agentShellInput" }
}

internal val ToolChatItem.agentShellInput: AgentShellInput?
    get() = (meta as? Map<*, *>)?.get(AgentShellInput.KEY) as? AgentShellInput

private val plainWord = Regex("""[A-Za-z0-9_./:@%+=,-]+""")

/** Display argv using the Agent Host's quoting rules. Never execute this rendering. */
fun commandText(value: JsonElement?): String? = when (value) {
    is JsonPrimitive -> value.content.takeIf { value.isString && it.isNotBlank() }
    is JsonArray -> value.takeIf { args ->
        args.isNotEmpty() && args.all { it is JsonPrimitive && it.isString }
    }?.joinToString(" ") {
        val word = (it as JsonPrimitive).content
        if (plainWord.matches(word)) word else "'" + word.replace("'", "'\\''") + "'"
    }
    else -> null
}

/** A one-line room status is informational only. Leave shell punctuation intact. */
fun commandSummary(args: JsonObject): String? =
    commandText(args["command"] ?: args["cmd"] ?: (args["argv"] as? JsonArray))
        ?.let(::toolSummaryLine)

internal class ToolCommand(
    val submittedText: String?, val parameters: String?, val original: String?, val description: String? = null,
    displayCommand: String? = null,
) {
    val text = submittedText ?: displayCommand
}

/** Only explicit, typed inputs to terminal tools qualify. A title, a result, an
 * unfinished JSON fragment or an editor's "command":"create" never does. */
internal fun ToolChatItem.toolCommand(): ToolCommand? {
    val source = agentShellInput
    if (source == null && chatToolName(name) !in setOf("bash", "pwsh")) return null
    val raw = source?.arguments ?: arguments
    val args = if (raw.length <= 1_048_576 && raw.trimEnd().endsWith('}')) {
        runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
    } else null
    if (args == null) return ToolCommand(null, raw.takeIf(String::isNotBlank), null)
    val key = when {
        "command" in args -> "command"
        "cmd" in args -> "cmd"
        args["argv"] is JsonArray -> "argv"
        else -> null
    }
    val value = key?.let { args[it] }
    val submitted = commandText(value)
    // Pi can supply a complete display command separately from the submitted input.
    // When an input field is malformed, keep the original parameters visible.
    val display = source?.displayCommand?.takeIf { key == null && "argv" !in args && it.isNotBlank() }
    if (submitted == null && display == null) return ToolCommand(null, raw.takeIf { args.isNotEmpty() }, null)
    val description = (args["description"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?.takeIf(String::isNotBlank)
    val extra = args.filterKeys { it != key && !(it == "description" && description != null) }
    return ToolCommand(submitted, extra.takeIf { it.isNotEmpty() }?.let { JsonObject(it).toString() },
        raw.takeIf { value is JsonArray }, description?.takeUnless { it == (submitted ?: display) }, display)
}
