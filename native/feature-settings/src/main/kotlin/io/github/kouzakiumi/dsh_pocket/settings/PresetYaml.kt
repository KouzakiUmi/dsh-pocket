package io.github.kouzakiumi.dsh_pocket.settings

import java.security.MessageDigest
import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.composer.Composer
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.Node
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import org.yaml.snakeyaml.nodes.Tag
import org.yaml.snakeyaml.parser.ParserImpl
import org.yaml.snakeyaml.reader.StreamReader
import org.yaml.snakeyaml.resolver.Resolver

internal const val PRESET_YAML_LIMIT = 512 * 1024
internal const val JS_TAG = "tag:yaml.org,2002:js"

/** Parse nodes only. The Host's platform predicates are opaque text. No constructor,
 * scripting runtime or object deserialization is involved. */
internal fun presetRows(text: String, allowPredicates: Boolean): List<MappingNode> {
    require(text.length in 1..PRESET_YAML_LIMIT && text.encodeToByteArray().size <= PRESET_YAML_LIMIT)
    val options = LoaderOptions().apply {
        setAllowDuplicateKeys(false)
        setMaxAliasesForCollections(0)
        setNestingDepthLimit(32)
        setCodePointLimit(PRESET_YAML_LIMIT)
        setTagInspector { allowPredicates && it.value == JS_TAG }
    }
    val root = Composer(ParserImpl(StreamReader(text), options), Resolver(), options).singleNode as? SequenceNode
        ?: throw IllegalArgumentException("Expected an entry list")
    require(root.value.size <= 256 && root.flowStyle == DumperOptions.FlowStyle.BLOCK)
    var nodes = 0
    fun checkNode(node: Node, depth: Int) {
        require(++nodes <= 8192 && depth <= 32 && node.anchor == null)
        when (node) {
            is MappingNode -> {
                require(node.tag == Tag.MAP)
                val names = mutableSetOf<String>()
                for (field in node.value) {
                    val key = field.keyNode as? ScalarNode ?: error("Complex key")
                    require(key.tag == Tag.STR && key.anchor == null && names.add(key.value))
                    checkNode(field.valueNode, depth + 1)
                }
            }
            is SequenceNode -> {
                require(node.tag == Tag.SEQ)
                node.value.forEach { checkNode(it, depth + 1) }
            }
            is ScalarNode -> require(node.tag in setOf(Tag.STR, Tag.BOOL, Tag.NULL, Tag.INT, Tag.FLOAT, Tag.TIMESTAMP) ||
                (allowPredicates && node.tag.value == JS_TAG))
            else -> error("Unsupported node")
        }
    }
    checkNode(root, 0)
    return root.value.map { it as? MappingNode ?: error("Expected a mapping") }
}

internal fun MappingNode.field(name: String): Node? =
    value.firstOrNull { (it.keyNode as ScalarNode).value == name }?.valueNode

internal fun MappingNode.string(name: String): String? =
    (field(name) as? ScalarNode)?.takeIf { it.tag == Tag.STR }?.value

internal fun MappingNode.keyLine(name: String): Int? =
    value.firstOrNull { (it.keyNode as ScalarNode).value == name }?.keyNode?.startMark?.line

internal fun MappingNode.requireBlock() = require(flowStyle == DumperOptions.FlowStyle.BLOCK)

/** Keep all unrelated bytes, including comments, line endings and sibling settings. Only
 * remove the obsolete scalar in a block mapping written by DSH. Never guess at flow YAML. */
fun withoutAutoDefaultPreset(patch: String): String? = try {
    val lines = patch.split('\n')
    val omit = mutableSetOf<Int>()
    for (row in presetRows(patch, allowPredicates = false)) {
        if (row.string("id") != "permission" || row.field("insert") != null) continue
        val config = row.field("config") as? MappingNode ?: continue
        if (config.string("defaultPreset") != "auto") continue
        row.requireBlock()
        config.requireBlock()
        val line = requireNotNull(config.keyLine("defaultPreset"))
        val value = config.field("defaultPreset") as ScalarNode
        require(value.startMark.line == line && value.endMark.line == line)
        require(lines[line].matches(Regex(""" +defaultPreset:\s*(?:auto|'auto'|"auto")\s*(?:#.*)?\r?""")))
        omit += line
        if (config.value.size == 1) {
            val owner = requireNotNull(row.keyLine("config"))
            require(owner < line && lines[owner].matches(Regex(" +config:\\s*(?:#.*)?\\r?")))
            omit += owner
        }
    }
    if (omit.isEmpty()) null else {
        val result = buildString {
            lines.forEachIndexed { index, text ->
                if (index !in omit) {
                    append(text)
                    if (index < lines.lastIndex) append('\n')
                }
            }
        }
        // Validate the remaining file before it can replace any bytes in a profile.
        presetRows(result, allowPredicates = false)
        result
    }
} catch (_: Exception) {
    null
}

/** A repair prompt retains only this digest. Never expose or log a profile's YAML. */
fun permissionPatchVersion(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }
