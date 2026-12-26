package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlinx.serialization.json.*

internal const val defaultProviderNamespace = "agent-default-model"
private const val modeField = "rememberLastSelection"
private val selectionFields = listOf("provider", "model", "reasoningEffort")

/** Follow schemastery's uid graph as well as inline schemas. Unknown or cyclic fields stay locked. */
private class ProviderSchema(schema: JsonObject) {
    private val refs = schema["refs"] as? JsonObject
    private val root = if (refs == null) schema else resolve(schema["uid"])

    private fun resolve(value: JsonElement?): JsonObject? = when (value) {
        is JsonObject -> value
        is JsonPrimitive -> refs?.get(value.content) as? JsonObject
        else -> null
    }

    data class Field(val type: String?, val disabled: Boolean)

    fun field(name: String): Field? {
        var budget = 48
        fun walk(node: JsonObject?, find: Boolean, disabled: Boolean): Field? {
            if (node == null || --budget < 0) return null
            val locked = disabled || node.obj("meta")["disabled"] == JsonPrimitive(true)
            return when (val type = node.text("type")) {
                "lazy", "transform" -> walk(resolve(node["inner"]), find, locked)
                "intersect" -> (node["list"] as? JsonArray).orEmpty().asReversed()
                    .firstNotNullOfOrNull { walk(resolve(it), find, locked) }
                "object" -> if (find) walk(resolve(node.obj("dict")[name]), false, locked) else null
                else -> if (find) null else Field(type, locked)
            }
        }
        return walk(root, true, false)
    }
}

internal fun readProviderDefaults(section: JsonObject?, writable: Boolean): ProviderDefaults? {
    if (section == null) return null
    val schema = ProviderSchema(section.obj("schema"))
    val fields = selectionFields.map { schema.field(it) ?: return null }
    if (fields.any { it.type != "string" }) return null
    val mode = schema.field(modeField)?.takeIf { it.type == "boolean" }
    val value = section.obj("value")
    val base = section.obj("base")
    val user = section.obj("user")
    val overridden = (selectionFields + modeField).any { key ->
        when (key) {
            in user -> key in value && user[key] != value[key]
            in base -> base[key] != value[key]
            else -> false
        }
    }
    val route = value.text("provider")
    val model = value.text("model")
    return ProviderDefaults(
        revision = section.revision(),
        selection = if (!route.isNullOrBlank() && !model.isNullOrBlank())
            ModelSelection(route, model, value.text("reasoningEffort")) else null,
        remember = mode?.let { value[modeField] != JsonPrimitive(false) },
        inheritedEffort = base.text("reasoningEffort") != null,
        writable = writable && !overridden && fields.none { it.disabled } && mode?.disabled != true,
    )
}

internal fun providerOp(path: List<String>, value: JsonElement? = null) = buildJsonObject {
    put("op", if (value == null) "unset" else "set")
    put("path", providerStrings(path))
    if (value != null) put("value", value)
}

internal fun defaultProviderOps(
    defaults: ProviderDefaults,
    catalog: List<ModelInfo>,
    selected: ModelSelection,
    remember: Boolean?,
): JsonArray {
    if (!defaults.writable || (remember == null) != (defaults.remember == null)) failProvider(ProviderIssue.ReadOnly)
    val model = catalog.singleOrNull { it.provider == selected.provider && it.id == selected.model }
        ?: failProvider(ProviderIssue.SelectionUnavailable)
    val effort = selected.reasoningEffort
    if (effort != null && model.efforts.none { it.id == effort }) failProvider(ProviderIssue.SelectionUnavailable)
    if (effort == null && defaults.inheritedEffort) failProvider(ProviderIssue.InheritedEffort)
    return buildJsonArray {
        add(providerOp(listOf("provider"), JsonPrimitive(selected.provider)))
        add(providerOp(listOf("model"), JsonPrimitive(selected.model)))
        add(providerOp(listOf("reasoningEffort"), effort?.let(::JsonPrimitive)))
        if (remember != null) add(providerOp(listOf(modeField), JsonPrimitive(remember)))
    }
}
