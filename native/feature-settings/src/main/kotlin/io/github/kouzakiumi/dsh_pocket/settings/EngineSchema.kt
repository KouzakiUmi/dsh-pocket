package io.github.kouzakiumi.dsh_pocket.settings

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.regex.Pattern
import kotlinx.serialization.json.*

internal fun JsonObject.engineText(name: String): String? =
    (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.engineBool(name: String): Boolean? =
    (get(name) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.number(): BigDecimal? {
    val raw = (this as? JsonPrimitive)?.takeUnless { it.isString || it is JsonNull }?.content ?: return null
    return raw.takeIf { it.length <= 64 }?.toBigDecimalOrNull()?.takeIf {
        it.scale() in -320..350 && it.toDouble().isFinite()
    }
}

/** Keep missing fields distinct from an explicit JSON null. Compare numbers as the engine does. */
internal fun sameEngineValue(left: JsonElement?, right: JsonElement?): Boolean = when {
    left === right -> true
    left is JsonObject && right is JsonObject -> left.keys == right.keys &&
        left.all { (key, value) -> sameEngineValue(value, right[key]) }
    left is JsonArray && right is JsonArray -> left.size == right.size &&
        left.indices.all { sameEngineValue(left[it], right[it]) }
    left.number() != null && right.number() != null -> left.number()!!.compareTo(right.number()!!) == 0
    else -> left == right
}

internal enum class EngineKind { Switch, Choice, Number, Text, Flags, Group, Array, Tuple, Dict, Json, Secret, Hidden, Unsupported }

internal enum class EngineUnit { None, Milliseconds, Seconds, Bytes, Percentage }

internal data class EngineSpec(
    val kind: EngineKind,
    val title: String? = null,
    val help: String? = null,
    val role: String? = null,
    val disabled: Boolean = false,
    val required: Boolean = false,
    val collapsed: Boolean = false,
    val default: JsonElement? = null,
    val min: BigDecimal? = null,
    val max: BigDecimal? = null,
    val step: BigDecimal? = null,
    val pattern: String? = null,
    val flags: String = "",
    val choices: List<JsonElement> = emptyList(),
    val bits: Map<String, Int> = emptyMap(),
    val members: Map<String, EngineSpec> = emptyMap(),
    val inner: EngineSpec? = null,
    val tuple: List<EngineSpec> = emptyList(),
    val key: EngineSpec? = null,
    val mediaCatalog: JsonElement? = null,
) {
    // A whole-object editor must never rewrite a credential, hidden child or disabled branch.
    val containsProtected: Boolean get() = disabled || kind in setOf(EngineKind.Secret, EngineKind.Hidden, EngineKind.Unsupported) ||
        members.values.any { it.containsProtected } || inner?.containsProtected == true || tuple.any { it.containsProtected } ||
        key?.containsProtected == true

    fun unit(name: String): EngineUnit = when {
        kind != EngineKind.Number -> EngineUnit.None
        role == "slider" && max?.toDouble() == 1.0 && (min?.toDouble() ?: 0.0) == 0.0 -> EngineUnit.Percentage
        name.endsWith("Ms") -> EngineUnit.Milliseconds
        name.endsWith("Bytes") -> EngineUnit.Bytes
        name.endsWith("Seconds") || name.endsWith("Sec") -> EngineUnit.Seconds
        else -> EngineUnit.None
    }

    fun display(number: BigDecimal, unit: EngineUnit): String {
        val typed = when (unit) {
            EngineUnit.Milliseconds -> number.movePointLeft(3)
            EngineUnit.Percentage -> number.movePointRight(2)
            else -> number
        }
        return typed.stripTrailingZeros().toPlainString()
    }

    fun input(value: JsonElement?, name: String): String = when {
        value == null -> ""
        kind == EngineKind.Number && value.number() != null -> display(value.number()!!, unit(name))
        kind == EngineKind.Text && value is JsonPrimitive && value.isString -> value.content
        kind == EngineKind.Secret -> ""
        else -> value.toString()
    }

    fun parse(input: String, name: String): JsonElement {
        val value = try {
            when (kind) {
                EngineKind.Text, EngineKind.Secret -> JsonPrimitive(input)
                EngineKind.Number -> {
                    val typed = input.trim().takeIf { it.length <= 64 }?.toBigDecimalOrNull()
                        ?.takeIf { it.scale() in -320..350 && it.toDouble().isFinite() } ?: invalidEngine()
                    val stored = when (unit(name)) {
                        EngineUnit.Milliseconds -> typed.movePointRight(3).setScale(0, RoundingMode.HALF_UP)
                        EngineUnit.Percentage -> typed.movePointLeft(2)
                        else -> typed
                    }
                    Json.parseToJsonElement(stored.stripTrailingZeros().toPlainString())
                }
                else -> Json.parseToJsonElement(input)
            }
        } catch (_: IllegalArgumentException) {
            invalidEngine()
        }
        if (!accepts(value)) invalidEngine()
        return value
    }

    private fun within(number: BigDecimal): Boolean =
        (min == null || number >= min) && (max == null || number <= max)

    private fun numeric(number: BigDecimal): Boolean {
        if (!within(number)) return false
        val increment = step?.abs()?.takeIf { it.signum() > 0 } ?: return true
        val base = min ?: BigDecimal.ZERO
        // Schemastery 3.18.5 shifts decimal places for ordinary fractions but
        // uses the direct JS remainder for scientific-notation steps.
        return if (increment < BigDecimal("0.000001") || increment >= BigDecimal("1e21")) {
            (number.toDouble() - base.toDouble()) % increment.toDouble() == 0.0
        } else number.subtract(base).remainder(increment).signum() == 0
    }

    fun accepts(value: JsonElement): Boolean = when (kind) {
        EngineKind.Text, EngineKind.Secret -> value is JsonPrimitive && value.isString &&
            (!required || value.content.isNotEmpty()) && within(value.content.length.toBigDecimal()) &&
            matches(value.content)
        EngineKind.Switch -> value is JsonPrimitive && !value.isString && value.booleanOrNull != null
        EngineKind.Choice -> choices.any { sameEngineValue(it, value) } || inner?.accepts(value) == true
        EngineKind.Number -> value.number()?.let(::numeric) == true
        EngineKind.Flags -> value is JsonPrimitive && !value.isString && value.intOrNull != null
        EngineKind.Json -> true
        EngineKind.Array -> value is JsonArray && within(value.size.toBigDecimal()) &&
            value.all { inner?.accepts(it) == true }
        EngineKind.Tuple -> value is JsonArray && within(value.size.toBigDecimal()) &&
            tuple.indices.all { index -> value.getOrNull(index)?.let(tuple[index]::accepts) ?: !tuple[index].required }
        EngineKind.Dict -> value is JsonObject && within(value.size.toBigDecimal()) &&
            value.all { (name, item) ->
                validEngineKey(name) && key?.accepts(JsonPrimitive(name)) != false && inner?.accepts(item) == true
            }
        EngineKind.Group -> value is JsonObject && value.keys.all { it in members } &&
            members.all { (name, child) -> value[name]?.let(child::accepts) ?: !child.required }
        else -> false
    }

    private fun matches(value: String): Boolean {
        if (pattern == null) return true
        if (pattern.length > 2048) return false
        var options = 0
        if ('i' in flags) options = options or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        if ('m' in flags) options = options or Pattern.MULTILINE
        if ('s' in flags) options = options or Pattern.DOTALL
        return try {
            Pattern.compile(pattern, options).matcher(LimitedInput(value)).find()
        } catch (_: IllegalArgumentException) {
            // A JS-only expression is still checked by the engine.
            true
        } catch (_: IllegalStateException) {
            false
        } catch (_: StackOverflowError) {
            false
        }
    }
}

private class LimitedInput(private val text: String) : CharSequence {
    private var remaining = 200_000
    override val length get() = text.length
    override fun get(index: Int): Char {
        check(--remaining >= 0)
        return text[index]
    }
    override fun subSequence(startIndex: Int, endIndex: Int) = text.subSequence(startIndex, endIndex)
    override fun toString() = text
}

internal fun validEngineKey(key: String) = key.isNotBlank() && key.none { it.isISOControl() } &&
    key !in setOf("__proto__", "prototype", "constructor")

/** Schemastery wire format. The graph is untrusted and may contain lazy cycles or aliases. */
internal class EngineSchema(
    private val envelope: JsonObject, private val locale: String,
    private val auxiliaryPolicies: Set<String> = emptySet(),
) {
    private val refs = envelope["refs"] as? JsonObject
    private var remaining = 4096
    private val unsupported = EngineSpec(EngineKind.Unsupported, disabled = true)

    fun read(): EngineSpec = resolve(if (refs == null) envelope else envelope["uid"], false, 0)

    private fun node(value: JsonElement?): JsonObject? = when (value) {
        is JsonObject -> value
        is JsonPrimitive -> refs?.get(value.content) as? JsonObject
        else -> null
    }

    private fun localized(value: JsonElement?): String? = when (value) {
        is JsonPrimitive -> value.takeIf { it.isString }?.content
        is JsonObject -> value.engineText(locale) ?: value.engineText(if (locale == "zh") "zh-CN" else "en")
            ?: value.engineText("en") ?: value.values.filterIsInstance<JsonPrimitive>().firstOrNull { it.isString }?.content
        else -> null
    }?.trim()?.takeIf { it.isNotEmpty() }?.take(1000)

    private fun resolve(
        address: JsonElement?,
        locked: Boolean,
        depth: Int,
        wrapper: JsonObject = JsonObject(emptyMap()),
        auxiliaryModel: Boolean = false,
    ): EngineSpec {
        if (depth >= 32 || --remaining < 0) return unsupported
        val raw = node(address) ?: return unsupported
        val metadata = raw["meta"] as? JsonObject ?: JsonObject(emptyMap())
        val meta = JsonObject(metadata + wrapper)
        val role = meta.engineText("role")
        val disabled = locked || metadata.engineBool("disabled") == true || wrapper.engineBool("disabled") == true
        val type = raw.engineText("type")
        if (metadata.engineBool("hidden") == true || wrapper.engineBool("hidden") == true) {
            if (role == "credential-ref") return EngineSpec(EngineKind.Hidden, role = role, default = meta["default"])
            if (type in setOf("lazy", "transform")) {
                val child = resolve(raw["inner"], disabled, depth + 1)
                if (child.role == "credential-ref") return child
            }
            return EngineSpec(EngineKind.Hidden)
        }
        if (type in setOf("lazy", "transform")) {
            val nested = resolve(raw["inner"], disabled, depth + 1, meta, auxiliaryModel)
            // A wrapper must never erase a secret role on either side.
            if (metadata.engineText("role") == "secret") return nested.copy(kind = EngineKind.Secret, default = null)
            return nested
        }
        val options = (raw["list"] as? JsonArray).orEmpty()
        if (type == "union") {
            val concrete = options.filterNot { child ->
                val branch = node(child)
                branch?.engineText("type") == "const" && (branch["value"] == null || branch["value"] is JsonNull)
            }
            if (concrete.size == 1 && concrete.size < options.size && node(concrete.first())?.engineText("type") != "const") {
                return resolve(concrete.first(), disabled, depth + 1, meta)
            }
        }
        fun child(raw: JsonElement?) = resolve(raw, disabled, depth + 1)
        val kind = when {
            role == "secret" || metadata.engineText("role") == "secret" -> EngineKind.Secret
            role == "credential-ref" || metadata.engineText("role") == "credential-ref" -> EngineKind.Hidden
            type == "object" || type == "intersect" -> EngineKind.Group
            type == "boolean" -> EngineKind.Switch
            type == "string" -> EngineKind.Text
            type == "number" -> EngineKind.Number
            type == "bitset" -> EngineKind.Flags
            type == "array" -> EngineKind.Array
            type == "dict" -> EngineKind.Dict
            type == "tuple" -> EngineKind.Tuple
            type == "any" -> EngineKind.Json
            type == "union" -> EngineKind.Choice
            type == "const" -> EngineKind.Hidden
            else -> EngineKind.Unsupported
        }
        val spec = EngineSpec(
            kind = kind, title = localized(meta["title"]), help = localized(meta["description"]) ?: meta.engineText("comment"),
            role = role, disabled = disabled, required = meta.engineBool("required") == true,
            collapsed = meta.engineBool("collapse") == true,
            default = meta["default"]?.takeIf { kind != EngineKind.Secret && it is JsonPrimitive },
            min = meta["min"].number(), max = meta["max"].number(), step = meta["step"].number(),
            pattern = (meta["pattern"] as? JsonObject)?.engineText("source"),
            flags = (meta["pattern"] as? JsonObject)?.engineText("flags").orEmpty(),
            mediaCatalog = (meta["extra"] as? JsonObject)?.get(MEDIA_CATALOG)
                ?: (metadata["extra"] as? JsonObject)?.get(MEDIA_CATALOG),
        )
        return when (kind) {
            EngineKind.Group -> {
                val members = linkedMapOf<String, EngineSpec>()
                if (type == "intersect") {
                    for (item in options) {
                        val part = child(item)
                        for ((key, field) in part.members) {
                            members[key] = if (part.collapsed) field.copy(collapsed = true) else field
                        }
                    }
                } else {
                    (raw["dict"] as? JsonObject).orEmpty().filterKeys(::validEngineKey).forEach { (key, item) ->
                        members[key] = if (depth == 0 && key == "model" && auxiliaryPolicies.isNotEmpty())
                            resolve(item, disabled, depth + 1, auxiliaryModel = true) else child(item)
                    }
                }
                spec.copy(members = members)
            }
            EngineKind.Choice -> {
                val nodes = options.map { node(it) ?: return unsupported }
                if (nodes.any { (it["meta"] as? JsonObject)?.engineText("role") == "secret" }) return unsupported
                val types = nodes.map { it.engineText("type") }
                when {
                    // DSH mixes the task policies with one exact provider/model object.
                    // Keep the union atomic and opt in only from the dedicated scoped editor.
                    auxiliaryModel && types.count { it == "object" } == 1 -> {
                        if (nodes.any { n ->
                                val m = n["meta"] as? JsonObject
                                m?.engineBool("disabled") == true || m?.engineBool("hidden") == true || m?.get("role") != null
                            }) return unsupported
                        val fixed = types.indexOf("object")
                        val route = child(options[fixed])
                        val keys = setOf("provider", "model")
                        if ((nodes[fixed]["dict"] as? JsonObject)?.keys != keys ||
                            route.containsProtected || route.members.keys != keys ||
                            route.members.values.any { it.kind != EngineKind.Text || !it.required || it.role != null }) return unsupported
                        val policies = nodes.filterIndexed { index, _ -> index != fixed }.map {
                            if (it.engineText("type") != "const" || it.engineText("value") !in auxiliaryPolicies) return unsupported
                            it.getValue("value")
                        }
                        if (policies.toSet() != auxiliaryPolicies.map(::JsonPrimitive).toSet() ||
                            policies.size != auxiliaryPolicies.size) return unsupported
                        spec.copy(choices = policies, inner = route)
                    }
                    types.all { it == "const" } -> {
                        val choices = nodes.mapNotNull { it["value"]?.takeUnless { v -> v is JsonNull } }
                        if (choices.isEmpty()) unsupported else spec.copy(choices = choices)
                    }
                    types.all { it == "string" || it == "const" } -> spec.copy(kind = EngineKind.Text)
                    else -> unsupported
                }
            }
            EngineKind.Array -> spec.copy(inner = child(raw["inner"]))
            EngineKind.Dict -> spec.copy(inner = child(raw["inner"]), key = raw["sKey"]?.let(::child))
            EngineKind.Tuple -> spec.copy(tuple = options.map(::child))
            EngineKind.Flags -> {
                val bits = (raw["bits"] as? JsonObject).orEmpty().mapNotNull { (name, mask) ->
                    mask.number()?.let { name to it.toInt() }
                }.toMap()
                if (bits.isEmpty()) unsupported else spec.copy(bits = bits)
            }
            else -> spec
        }
    }
}
