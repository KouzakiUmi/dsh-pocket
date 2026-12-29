package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.serialization.json.JsonElement

/** Only these numeric thread settings are writable. Bounds are Pocket's UI and
 * transport limits, not Codex defaults. Null removes one individual override. */
enum class CodexLaunchField(val key: String, val range: IntRange) {
    ProjectDocs("project_doc_max_bytes", 1024..1_048_576),
    ToolOutput("tool_output_token_limit", 512..65_536),
}

data class CodexLaunchPatch(val field: CodexLaunchField, val value: Int?) {
    init { require(value == null || value in field.range) }
}

data class CodexLaunchSettings(
    val projectDocMaxBytes: Int? = null,
    val toolOutputTokenLimit: Int? = null,
) {
    operator fun get(field: CodexLaunchField): Int? = when (field) {
        CodexLaunchField.ProjectDocs -> projectDocMaxBytes
        CodexLaunchField.ToolOutput -> toolOutputTokenLimit
    }

    companion object {
        fun fromJson(json: JsonElement?): CodexLaunchSettings? {
            val map = json.agentObject() ?: return null
            // Invalid data must not confirm a reset. An empty object is a
            // supported host with both settings inherited from the CLI.
            for (field in CodexLaunchField.entries) {
                if (field.key in map && map.agentInt(field.key)?.let { it in field.range } != true) return null
            }
            return CodexLaunchSettings(
                map.agentInt(CodexLaunchField.ProjectDocs.key),
                map.agentInt(CodexLaunchField.ToolOutput.key),
            )
        }
    }
}
