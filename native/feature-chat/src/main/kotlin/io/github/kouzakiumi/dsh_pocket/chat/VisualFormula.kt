package io.github.kouzakiumi.dsh_pocket.chat

import kotlin.math.*
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlinx.serialization.json.*

/** 2.3.25 dsh_ui_plugin_formula.dart, live-card grammar. A curve gets only its own x
 * and immutable JSON data. No script engine, property calls or host objects. */
internal class VisualFormula private constructor(private val evaluate: (Double) -> Double) {
    fun at(x: Double): Double? = try {
        evaluate(x).takeIf { it.isFinite() }
    } catch (_: IllegalArgumentException) {
        null
    }

    companion object {
        fun compile(source: String, data: JsonElement? = null, variable: Boolean = true): VisualFormula? {
            if (source.length !in 1..256) return null
            return try {
                val reader = FormulaReader(source, data, variable)
                val formula = reader.expression()
                if (reader.done()) VisualFormula(formula) else null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}

private typealias Evaluation = (Double) -> Double

private val calculatedName = Regex("""[A-Za-z_][A-Za-z0-9_]{0,63}""")

internal fun visualData(root: JsonObject): JsonObject {
    val data = root["data"]?.jsonObject.orEmpty().toMutableMap()
    for ((name, source) in root["calc"]?.jsonObject.orEmpty().entries.take(24)) {
        if (!calculatedName.matches(name) || source !is JsonPrimitive || !source.isString) continue
        val value = VisualFormula.compile(source.content, JsonObject(data), variable = false)?.at(0.0)
        if (value == null) data.remove(name) else data[name] = JsonPrimitive(value)
    }
    return JsonObject(data)
}

internal fun visualNumber(n: Double, digits: Int? = null): String {
    val fixed = digits?.takeIf { it in 0..6 }
    val format = NumberFormat.getNumberInstance(Locale.US).apply {
        minimumFractionDigits = fixed ?: 0
        maximumFractionDigits = fixed ?: 2
        isGroupingUsed = abs(n) >= if (fixed == null) 10000.0 else 1000.0
        roundingMode = RoundingMode.HALF_UP
    }
    return format.format(n).let { if (it.startsWith("-0") && it.toDoubleOrNull() == 0.0) it.drop(1) else it }
}

/** Resolve once, before node validation. A value read from data never becomes another expression. */
internal fun resolveVisualValues(template: JsonObject, data: JsonObject): JsonObject {
    var budget = CARD_BYTES
    fun walk(node: JsonElement): JsonElement {
        if (node is JsonArray) return JsonArray(node.map(::walk))
        if (node !is JsonObject) return node
        if (node.size == 1 && "$" in node) {
            val path = node.getValue("$").jsonPrimitive.content
            require(path.startsWith("data."))
            var at = 4
            var depth = 0
            var value: JsonElement? = data
            while (at < path.length) {
                val step = requireNotNull(property.matchAt(path, at))
                require(++depth <= 16)
                val key = step.groups[1]?.value
                value = if (key == null) (value as? JsonArray)?.getOrNull(step.groupValues[2].toInt())
                    else (value as? JsonObject)?.get(key)
                at += step.value.length
            }
            budget -= value.toString().length
            require(budget >= 0)
            return value ?: JsonPrimitive("—")
        }
        if ("=" in node) {
            node.only("=", "digits", "prefix", "suffix")
            val source = node.getValue("=").jsonPrimitive
            require(source.isString)
            val result = VisualFormula.compile(source.content, data, variable = false)?.at(0.0) ?: return JsonPrimitive("—")
            if (node.size == 1) return if (abs(result) < 1e15 && result == floor(result)) JsonPrimitive(result.toLong())
                else JsonPrimitive(result)
            fun affix(key: String) = (node[key] as? JsonPrimitive)?.takeIf { it.isString && it.content.length <= 12 }?.content.orEmpty()
            val digits = (node["digits"] as? JsonPrimitive)?.intOrNull
            return JsonPrimitive(affix("prefix") + visualNumber(result, digits) + affix("suffix"))
        }
        return JsonObject(node.mapValues { (key, value) ->
            require(key != "type" || value is JsonPrimitive)
            walk(value)
        })
    }
    return walk(template).jsonObject
}
private val literal = Regex("""(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]+)?""")
private val identifier = Regex("""[A-Za-z_][A-Za-z0-9_]*""")
private val property = Regex("""\.([A-Za-z_][A-Za-z0-9_]*)|\[([0-9]{1,6})]""")
private val relations = listOf("<=", ">=", "==", "!=", "<", ">")
private val functions = mapOf(
    "abs" to 1..1, "min" to 2..8, "max" to 2..8, "clamp" to 3..3, "if" to 3..3,
    "sqrt" to 1..1, "pow" to 2..2, "exp" to 1..1, "ln" to 1..1, "log" to 1..1,
    "sin" to 1..1, "cos" to 1..1, "tan" to 1..1, "asin" to 1..1, "acos" to 1..1, "atan" to 1..1,
    "atan2" to 2..2, "hypot" to 2..2, "floor" to 1..1, "ceil" to 1..1, "sign" to 1..1, "round" to 1..2,
)

private fun Double.finite() = also { require(it.isFinite()) }

private fun calculate(name: String, a: DoubleArray): Double = when (name) {
    "abs" -> abs(a[0])
    "min" -> a.min()
    "max" -> a.max()
    "clamp" -> { require(a[1] <= a[2]); max(a[1], min(a[2], a[0])) }
    "sqrt" -> sqrt(a[0])
    "pow" -> a[0].pow(a[1])
    "exp" -> exp(a[0])
    "ln" -> ln(a[0])
    "log" -> log10(a[0])
    "sin" -> sin(a[0])
    "cos" -> cos(a[0])
    "tan" -> tan(a[0])
    "asin" -> asin(a[0])
    "acos" -> acos(a[0])
    "atan" -> atan(a[0])
    "atan2" -> atan2(a[0], a[1])
    "hypot" -> sqrt(a[0] * a[0] + a[1] * a[1])
    "floor" -> floor(a[0])
    "ceil" -> ceil(a[0])
    "sign" -> sign(a[0])
    "round" -> {
        val digits = a.getOrElse(1) { 0.0 }
        require(digits in 0.0..6.0 && digits == floor(digits))
        val scale = 10.0.pow(digits)
        sign(a[0]) * floor(abs(a[0] * scale) + .5) / scale
    }
    else -> throw IllegalArgumentException()
}.finite()

private class FormulaReader(
    private val source: String, private val data: JsonElement?, private val variable: Boolean,
) {
    private var index = 0
    private var tokens = 0
    private var depth = 0
    private fun space() { while (index < source.length && source[index] in " \n\r\t") index++ }
    fun done(): Boolean { space(); return index == source.length }

    private fun token(size: Int) {
        require(++tokens <= 128)
        index += size
    }

    private fun take(text: String): Boolean {
        space()
        if (!source.startsWith(text, index)) return false
        token(text.length)
        return true
    }

    fun expression(): Evaluation {
        require(++depth <= 16)
        val left = additive()
        val op = relations.firstOrNull(::take)
        val right = if (op != null) additive() else null
        depth--
        if (right == null) return left
        return { x ->
            val a = left(x)
            val b = right(x)
            val test = when (op) {
                "<=" -> a <= b
                ">=" -> a >= b
                "==" -> a == b
                "!=" -> a != b
                "<" -> a < b
                else -> a > b
            }
            if (test) 1.0 else 0.0
        }
    }

    private fun additive(): Evaluation = operations("+-", ::term)
    private fun term(): Evaluation = operations("*/%", ::unary)

    private fun operations(allowed: String, operand: () -> Evaluation): Evaluation {
        var value = operand()
        while (true) {
            space()
            val op = source.getOrNull(index)?.takeIf { it in allowed } ?: return value
            token(1)
            val left = value
            val right = operand()
            value = { x ->
                val a = left(x)
                val b = right(x)
                when (op) {
                    '+' -> a + b
                    '-' -> a - b
                    '*' -> a * b
                    '/' -> a / b
                    else -> (a % b).let { if (it < 0) it + abs(b) else it }
                }.finite()
            }
        }
    }

    // A leading minus binds less tightly than the right-associative power operator.
    private fun unary(): Evaluation {
        require(++depth <= 16)
        val result: Evaluation
        if (take("+")) result = unary()
        else if (take("-")) {
            val nested = unary()
            result = { x -> -nested(x) }
        } else {
            val value = atom()
            if (take("^")) {
                val exponent = unary()
                result = { x -> value(x).pow(exponent(x)).finite() }
            } else result = value
        }
        depth--
        return result
    }

    private fun atom(): Evaluation {
        if (take("(")) {
            val value = expression()
            require(take(")"))
            return value
        }
        literal.matchAt(source, index)?.let {
            token(it.value.length)
            val n = it.value.toDouble().finite()
            return { n }
        }
        val name = requireNotNull(identifier.matchAt(source, index)).value
        token(name.length)
        if (variable && name == "x") return { it.finite() }
        if (name == "pi") return { PI }
        if (name == "e") return { E }
        if (!take("(")) {
            require(name !in functions)
            var node = data
            var count = 0
            if (name == "data") {
                while (true) {
                    val segment = property.matchAt(source, index) ?: break
                    require(++count <= 16)
                    index += segment.value.length
                    val key = segment.groups[1]?.value
                    node = if (key != null) (node as? JsonObject)?.get(key)
                    else (node as? JsonArray)?.getOrNull(segment.groupValues[2].toInt())
                }
            }
            if (count == 0) node = (data as? JsonObject)?.get(name)
            val p = node as? JsonPrimitive
            val number = if (p != null && !p.isString && p.booleanOrNull != null) {
                if (p.boolean) 1.0 else 0.0
            } else p?.content?.toDoubleOrNull()
            // Missing data may be in an unchosen branch.
            return { requireNotNull(number).finite() }
        }
        val arity = requireNotNull(functions[name])
        val args = mutableListOf(expression())
        while (take(",")) {
            require(args.size < 8)
            args += expression()
        }
        require(take(")") && args.size in arity)
        if (name == "if") return { x -> if (args[0](x) != 0.0) args[1](x) else args[2](x) }
        return { x -> calculate(name, DoubleArray(args.size) { i -> args[i](x) }) }
    }
}
