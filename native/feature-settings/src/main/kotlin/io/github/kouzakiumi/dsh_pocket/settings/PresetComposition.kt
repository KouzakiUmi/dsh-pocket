package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.*
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import org.yaml.snakeyaml.nodes.Tag

internal const val PERSONA_MODULE = "@deepseek-ai/dsh-persona"
internal const val PRESET_MODULE = "@deepseek-ai/dsh-agent-preset"

internal enum class PresetRowKind { Tool, Skill, Context }

internal class PresetRow(
    val id: String,
    val module: String,
    val children: List<String>,
    val disabled: Boolean,
    val condition: String?,
    val node: MappingNode,
) {
    val windowsOnly = condition?.replace(" ", "")?.contains("!=='win32'") == true
    val kind: PresetRowKind = (children + module).joinToString(" ").let { names ->
        when {
            "skill" in names -> PresetRowKind.Skill
            id.startsWith("tool-") || "dsh-tool-" in names || "/tools" in names ||
                "terminal" in names || id == "present" -> PresetRowKind.Tool
            else -> PresetRowKind.Context
        }
    }
}

private fun ScalarNode.flag(): Boolean {
    require(tag == Tag.BOOL)
    return value.lowercase().toBooleanStrict()
}

private fun yamlString(value: String) = JsonPrimitive(value).toString()
    .replace("\u0085", "\\u0085").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")

/** Only top-level plugin switches and persona text are editable. Rebuilding the
 * entire document would lose verbatim JS predicates, templates and block scalars. */
internal class PresetComposition private constructor(
    val source: String,
    val rows: List<PresetRow>,
    val prompt: String,
    val complete: Boolean,
) {
    val hasPersona = rows.any { it.module == PERSONA_MODULE }
    val switchable = rows.filter { it.module != PERSONA_MODULE && !it.windowsOnly }
    val enabled = rows.filterNot { it.disabled }.mapTo(mutableSetOf()) { it.id }

    fun render(
        enabled: Set<String> = this.enabled,
        prompt: String = this.prompt,
        complete: Boolean = this.complete,
    ): String {
        if (enabled == this.enabled && prompt == this.prompt && complete == this.complete) return source
        val lines = source.lines()
        val omitted = mutableSetOf<Int>()
        val insert = mutableMapOf<Int, MutableList<String>>()
        fun append(index: Int, line: String) {
            insert.getOrPut(index) { mutableListOf() }.add(line)
        }
        fun removeScalar(owner: MappingNode, field: String, indentation: Int) {
            val first = owner.keyLine(field) ?: return
            val value = owner.field(field) as ScalarNode
            require(lines[first].startsWith(" ".repeat(indentation) + field + ":"))
            val last = value.endMark.line - if (value.endMark.column == 0) 1 else 0
            require(last >= first && last < lines.size)
            omitted.addAll(first..last)
        }

        for (row in switchable) {
            val on = row.id in enabled
            if (on == !row.disabled) continue
            removeScalar(row.node, "disabled", 2)
            if (!on) append((row.node.field("name") as ScalarNode).endMark.line, "  disabled: true")
        }
        if (prompt != this.prompt || complete != this.complete) {
            val persona = rows.single { it.module == PERSONA_MODULE }.node
            val config = persona.field("config") as? MappingNode
            val first = if (config != null) {
                config.requireBlock()
                val line = requireNotNull(persona.keyLine("config"))
                require(lines[line].matches(Regex("  config:\\s*(?:#.*)?")))
                removeScalar(config, "prefix", 4)
                removeScalar(config, "complete", 4)
                line
            } else {
                (persona.field("name") as ScalarNode).endMark.line.also { append(it, "  config:") }
            }
            append(first, "    prefix: ${yamlString(prompt)}")
            if (complete) append(first, "    complete: true")
        }
        val result = buildList {
            lines.forEachIndexed { i, line ->
                if (i !in omitted) add(line)
                insert[i]?.let { addAll(it) }
            }
        }.joinToString(if ("\r\n" in source) "\r\n" else "\n")
        val checked = parse(result)
        require(checked.enabled == enabled && checked.prompt == prompt && checked.complete == complete)
        require(checked.rows.map { it.id to it.module } == rows.map { it.id to it.module })
        return result
    }

    companion object {
        fun parse(text: String): PresetComposition {
            require(text.none { it == '\u0085' || it == '\u2028' || it == '\u2029' })
            val ids = mutableSetOf<String>()
            var persona = false
            var prompt = ""
            var complete = false
            val rows = presetRows(text, allowPredicates = true).map { row ->
                row.requireBlock()
                val module = requireNotNull(row.string("name"))
                val id = if (row.field("id") == null) module else requireNotNull(row.string("id"))
                require(module.length in 1..256 && id.length in 1..256 && ids.add(id))
                val disabled = row.field("disabled")?.let { it as ScalarNode }
                val predicate = disabled?.takeIf { it.tag.value == JS_TAG }?.value
                val config = row.field("config")
                if (module == PERSONA_MODULE) {
                    require(!persona)
                    persona = true
                    if (config != null) {
                        require(config is MappingNode)
                        if (config.field("prefix") != null) prompt = requireNotNull(config.string("prefix"))
                        config.field("complete")?.let { complete = (it as ScalarNode).flag() }
                    }
                }
                val children = (config as? SequenceNode)?.value.orEmpty().mapNotNull {
                    (it as? MappingNode)?.string("name")
                }
                PresetRow(id, module, children, predicate == null && disabled?.flag() == true, predicate, row)
            }
            require(rows.isNotEmpty())
            return PresetComposition(text, rows, prompt, complete)
        }
    }
}

private val legalId = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")
internal fun validPresetId(id: String) = id.length in 1..40 && legalId.matches(id)

internal fun presetIdError(s: L10n, id: String, taken: Set<String>): String? = when {
    id.isEmpty() -> s.featuresPresetIdRequired
    id.length > 40 -> s.featuresPresetIdLength
    !legalId.matches(id) -> s.featuresPresetIdFormat
    id in taken -> s.featuresPresetIdTaken
    else -> null
}

internal fun presetIdFromName(name: String): String? = name.lowercase()
    .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).trimEnd('-').ifEmpty { null }

internal fun freePresetId(stem: String, taken: Set<String>): String {
    for (n in 1..taken.size + 1) {
        val suffix = if (n == 1) "" else "-$n"
        val id = stem.take(40 - suffix.length).trimEnd('-') + suffix
        if (id !in taken) return id
    }
    error("No ID")
}

internal fun validPresetPackage(name: String) = name.length in 1..214 &&
    name.matches(Regex("(?:@[A-Za-z0-9][A-Za-z0-9_.-]*/)?[A-Za-z0-9][A-Za-z0-9_.-]*"))

internal class PresetBundle(
    val id: String,
    val name: String,
    val description: String,
    plugins: String,
    order: Int?,
    val replacing: String? = null,
) {
    val directory = "dsh-preset-$id"
    val packageName = replacing ?: "@local/$directory"
    init {
        require(validPresetId(id) && validPresetPackage(packageName))
        require(name.isNotBlank() && name.none { it.isISOControl() || it == '\u2028' || it == '\u2029' })
        require(plugins.length <= PRESET_YAML_LIMIT)
    }

    val packageJson = Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("name", packageName)
        put("version", "1.0.0")
        put("private", true)
        put("type", "module")
        putJsonObject("dsh") { putJsonObject("bundle") { put("patch", "./cordis.patch.yml") } }
    })

    val patch = buildList {
        add("- insert:")
        add("    - id: preset-$id")
        add("      name: '$PRESET_MODULE'")
        add("      config:")
        // Numeric and yes/no-like identifiers must also remain strings in YAML.
        add("        id: ${yamlString(id)}")
        add("        name: ${yamlString(name)}")
        if (description.isNotEmpty()) add("        description: ${yamlString(description)}")
        if (order != null) add("        order: $order")
        add("        plugins:")
        for (line in plugins.lineSequence()) add(if (line.isEmpty()) "" else "          $line")
    }.joinToString("\n").also { yaml ->
        // Reject documents that cannot safely be nested under the declaration.
        val inserted = presetRows(yaml, allowPredicates = true).single().field("insert") as SequenceNode
        val declaration = inserted.value.single() as MappingNode
        val config = declaration.field("config") as MappingNode
        require(config.string("id") == id && config.string("name") == name && config.field("plugins") is SequenceNode)
    }

    fun request(s: L10n): String {
        val intro = if (replacing == null) s.featuresPresetCreateRequest(name, id, directory)
            else s.featuresPresetUpdateRequest(name, id, replacing, directory)
        return "$intro`$directory/package.json`\n```json\n$packageJson\n```\n\n" +
            "`$directory/cordis.patch.yml`\n```yaml\n$patch\n```"
    }
}
