package io.github.kouzakiumi.dsh_pocket.chat

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSwitch
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

/** The input model and widgets are shared by local reply cards and plugin panels.
 * The owner supplies values, validation messages and an edit callback. No RPCs live here. */
val visualInputTypes = setOf(
    "textField", "number", "stepper", "toggle", "slider", "select", "segmented", "chips", "date", "time", "rating",
)

private fun JsonElement?.presetString() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonElement?.presetFlag() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
private fun JsonObject.field(key: String) = this[key].presetString()?.takeIf { it.isNotBlank() }
private fun JsonObject.flag(key: String) = this[key] == JsonPrimitive(true)
internal fun String.controlCut(max: Int): String =
    if (codePointCount(0, length) <= max) this else substring(0, offsetByCodePoints(0, max))

private val fieldSegment = Regex("[A-Za-z_][A-Za-z0-9_-]{0,63}")
private val readSegment = Regex("""\.([^.\[\]]+)|\[(\d+)]""")

fun visualWritablePath(bind: String): Boolean {
    if (bind.length > 256 || !bind.startsWith("data.")) return false
    val parts = bind.drop(5).split('.')
    return parts.size <= 16 && parts.all {
        fieldSegment.matches(it) && it != "__proto__" && it != "prototype" && it != "constructor"
    }
}

fun JsonElement.visualValueAt(path: String): JsonElement? {
    if (!path.startsWith("data") || path.length > 2048) return null
    var at = 4
    var value = this
    var depth = 0
    while (at < path.length && ++depth <= 16) {
        val part = readSegment.matchAt(path, at) ?: return null
        val key = part.groupValues[1].ifEmpty { part.groupValues[2] }
        value = when (value) {
            is JsonObject -> value[key]
            is JsonArray -> value.getOrNull(key.toIntOrNull() ?: return null)
            else -> null
        } ?: return null
        at = part.range.last + 1
    }
    return value.takeIf { at == path.length && it != JsonNull }
}

internal fun JsonElement?.panelText(limit: Int = 2000): String? =
    (this as? JsonPrimitive)?.contentOrNull?.controlCut(limit)

internal fun JsonElement?.panelNumber(default: Double = 0.0): Double =
    (this as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && abs(it) <= 1e12 } ?: default

internal fun Double.panelNumberText() = if (this == toLong().toDouble()) toLong().toString() else toString()

data class VisualControl(
    val path: String, val type: String, val raw: JsonObject, val children: List<VisualControl> = emptyList(),
    val error: String? = null,
) {
    val bind = raw.field("bind")
    val readOnly = raw.flag("readOnly") || bind == null
    val number = type in setOf("stepper", "number", "slider", "rating")
    val range = type == "slider" && raw.flag("range")
    val multi = type == "chips" && raw.flag("multi")
    val min = if (type == "rating") 0.0 else raw["min"].panelNumber(if (type in listOf("stepper", "number")) -1e9 else 0.0)
    val max = if (type == "rating") raw["max"].panelNumber(5.0).toInt().coerceIn(1, 10).toDouble()
        else raw["max"].panelNumber(if (type in listOf("stepper", "number")) 1e9 else 100.0)
    val step = raw["step"].panelNumber(1.0)
    val maxLength = raw["maxLength"].panelNumber(256.0).toInt().coerceIn(1, 2000)
    val minLength = raw["minLength"].panelNumber().toInt().coerceIn(0, maxLength)
    val lines = raw["maxLines"].panelNumber(if (raw.flag("multiline")) 4.0 else 1.0).toInt().coerceIn(1, 8)
    val fields: List<VisualControl> get() =
        if (type in visualInputTypes && !readOnly && error == null) listOf(this) else children.flatMap { it.fields }

    fun defaultValue(): JsonElement = when {
        type == "toggle" -> JsonPrimitive(false)
        multi -> JsonArray(emptyList())
        range -> JsonArray(listOf(JsonPrimitive(min), JsonPrimitive(max)))
        number && type != "number" && max > min -> JsonPrimitive(0.0.coerceIn(min, max))
        else -> JsonPrimitive("")
    }

    fun options(data: JsonElement): List<Pair<String, String>> {
        val list = raw["options"]
        val path = (list as? JsonObject)?.takeIf { it.size == 1 }?.field("$")
        val array = (if (path == null) list else data.visualValueAt(path)) as? JsonArray ?: return emptyList()
        return array.take(24).mapNotNull {
            val label = (it.presetString() ?: (it as? JsonObject)?.field("label"))?.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val value = (it as? JsonObject)?.field("value") ?: label
            if (value.length > 200) null else label.controlCut(80) to value
        }.distinctBy { it.second }
    }

    fun validate(value: JsonElement, data: JsonElement, s: L10n): String? {
        val text = value.presetString()
        if (value == JsonNull || text?.isBlank() == true || value is JsonArray && value.isEmpty()) {
            return if (raw.flag("required")) s.plugInputRequired else null
        }
        if (number) {
            val numbers = if (range) {
                if (value !is JsonArray || value.size != 2) return s.plugInputInvalidValue
                value.toList()
            } else listOf(value)
            val parsed = numbers.map {
                val n = (it as? JsonPrimitive)?.doubleOrNull?.takeIf(Double::isFinite) ?: return s.plugInputNumber
                if (n !in min..max) return s.plugInputBounds(min.panelNumberText(), max.panelNumberText())
                if (type == "rating" && n != round(n)) return s.plugInputInvalidValue
                n
            }
            if (range && parsed.first() > parsed.last()) return s.plugInputInvalidValue
        }
        if (text != null) {
            if (text.codePointCount(0, text.length) !in minLength..maxLength) {
                return s.plugInputLength(minLength.toLong(), maxLength.toLong())
            }
            val pattern = raw.field("pattern")
            if (pattern != null && controlPatterns[pattern]?.matches(text) != true) return s.plugInputPattern
        }
        when (type) {
            "textField" -> if (text == null) return s.plugInputInvalidValue
            "toggle" -> if (value.presetFlag() == null) return s.plugInputInvalidValue
            "date" -> {
                val date = visualInputDate(text) ?: return s.plugInputDate
                if (date < (visualInputDate(raw.field("minDate")) ?: date) || date > (visualInputDate(raw.field("maxDate")) ?: date))
                    return s.plugInputDate
            }
            "time" -> if (text == null || text.length != 5 || runCatching { LocalTime.parse(text) }.isFailure) return s.plugInputTime
            "select", "segmented", "chips" -> {
                val selected = if (multi) value as? JsonArray ?: return s.plugInputInvalidValue else listOf(value)
                val keys = options(data).map { it.second }.toSet()
                if (selected.any { it.presetString() !in keys }) return s.plugInputInvalidValue
            }
        }
        return null
    }

    fun submitted(value: JsonElement) = if (number && value.presetString() != null)
        value.presetString()?.toDoubleOrNull()?.takeIf(Double::isFinite)?.let { JsonPrimitive(it) } ?: JsonNull else value
}

fun visualInputDate(raw: String?) = raw?.takeIf { it.length == 10 }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    ?.takeIf { it.year in 1900..2100 }

private val controlPatterns = mapOf(
    "email" to Regex("""[^\s@]+@[^\s@.]+(?:\.[^\s@.]+)+"""),
    "integer" to Regex("""[+-]?[0-9]+"""),
    "decimal" to Regex("""[+-]?(?:[0-9]+(?:\.[0-9]+)?|\.[0-9]+)"""),
    "alphanumeric" to Regex("[A-Za-z0-9]+"),
    "slug" to Regex("[a-z0-9]+(?:-[a-z0-9]+)*"),
)

val visualPatternNames: Set<String> get() = controlPatterns.keys

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VisualInput(
    node: VisualControl, s: L10n, label: String, value: JsonElement, data: JsonElement,
    error: String?, locked: Boolean = false, shown: String? = null, change: (JsonElement) -> Unit,
) {
    val enabled = !locked && !node.readOnly && label.isNotBlank()
    val text = value.panelText(2000).orEmpty()
    val current = value.panelNumber().coerceIn(node.min, node.max.takeIf { it > node.min } ?: node.min)
    val tag = Modifier.testTag("input:" + (node.bind ?: node.path))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (node.type) {
            "number", "textField" -> OutlinedTextField(
                value = text, enabled = enabled, onValueChange = { change(JsonPrimitive(it)) },
                modifier = tag.fillMaxWidth(), label = { Text(label) },
                placeholder = { Text(node.raw.field("placeholder").orEmpty().controlCut(200)) },
                singleLine = node.lines == 1, maxLines = node.lines, isError = error != null,
                keyboardOptions = KeyboardOptions(keyboardType = if (node.number) KeyboardType.Decimal else KeyboardType.Text),
            )
            "toggle" -> {
                val checked = value.presetFlag() == true
                Row(tag.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Switch,
                    onValueChange = { change(JsonPrimitive(it)) }), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f))
                    DshSwitch(checked, onCheckedChange = null, enabled = enabled, mergeWithRowSemantics = true)
                }
            }
            "stepper" -> Row(tag.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f))
                IconButton(onClick = { change(JsonPrimitive((current - node.step).coerceAtLeast(node.min))) },
                    enabled = enabled && current > node.min,
                    modifier = Modifier.semantics { contentDescription = s.plugInputDecrease(label) }) { Text("−") }
                Text(shown ?: current.panelNumberText())
                IconButton(onClick = { change(JsonPrimitive((current + node.step).coerceAtMost(node.max))) },
                    enabled = enabled && current < node.max,
                    modifier = Modifier.semantics { contentDescription = s.plugInputIncrease(label) }) { Text("+") }
            }
            "slider" -> {
                val divisions = ((node.max - node.min) / node.step).roundToInt().coerceIn(1, 1000)
                fun tick(n: Double) = ((n - node.min) / node.step).coerceIn(0.0, divisions.toDouble()).toFloat()
                fun number(n: Float) = JsonPrimitive((node.min + n.roundToInt() * node.step).coerceIn(node.min, node.max))
                val domain = 0f..divisions.toFloat()
                if (node.range) {
                    val pair = value as? JsonArray
                    val start = pair?.getOrNull(0).panelNumber(node.min).coerceIn(node.min, node.max)
                    val end = pair?.getOrNull(1).panelNumber(node.max).coerceIn(start, node.max)
                    Text(label + "   " + (shown ?: (start.panelNumberText() + " – " + end.panelNumberText())))
                    RangeSlider(tick(start)..tick(end), { change(JsonArray(listOf(number(it.start), number(it.endInclusive)))) },
                        modifier = tag, enabled = enabled, valueRange = domain, steps = divisions - 1)
                } else {
                    Text(label + "   " + (shown ?: current.panelNumberText()))
                    Slider(tick(current), { change(number(it)) }, modifier = tag, enabled = enabled,
                        valueRange = domain, steps = divisions - 1)
                }
            }
            "select", "chips", "segmented" -> {
                Text(label)
                val options = node.options(data)
                if (node.type == "select") {
                    var open by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(onClick = { open = true }, modifier = tag.fillMaxWidth(), enabled = enabled && options.isNotEmpty()) {
                            Text(options.firstOrNull { it.second == text }?.first ?: node.raw.field("placeholder") ?: s.plugInputChoose)
                        }
                        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                            options.forEach { (title, key) ->
                                DropdownMenuItem(text = { Text(title) }, onClick = {
                                    open = false
                                    change(JsonPrimitive(key))
                                })
                            }
                        }
                    }
                } else if (node.type == "segmented") {
                    SingleChoiceSegmentedButtonRow(tag.preferHorizontalChild().horizontalScroll(rememberScrollState())) {
                        options.forEachIndexed { index, (title, key) ->
                            SegmentedButton(selected = text == key, onClick = { change(JsonPrimitive(key)) },
                                enabled = enabled, shape = SegmentedButtonDefaults.itemShape(index, options.size)) { Text(title) }
                        }
                    }
                } else {
                    val selected = (value as? JsonArray).orEmpty().mapNotNull { it.presetString() }.toSet()
                    FlowRow(tag.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((title, key) in options) {
                            val active = if (node.multi) key in selected else text == key
                            FilterChip(selected = active, enabled = enabled, onClick = {
                                if (!node.multi) change(JsonPrimitive(key)) else {
                                    val next = if (active) selected - key else selected + key
                                    change(JsonArray(next.map { JsonPrimitive(it) }))
                                }
                            }, label = { Text(title) })
                        }
                    }
                }
            }
            "rating" -> {
                Text(label)
                Row(tag.preferHorizontalChild().horizontalScroll(rememberScrollState())) {
                    for (n in 1..node.max.toInt()) {
                        IconButton(enabled = enabled, onClick = { change(JsonPrimitive(n)) },
                            modifier = Modifier.semantics { contentDescription = s.plugInputRating(label, n.toLong(), node.max.toLong()) }) {
                            Text(if (current >= n) "★" else "☆", style = MaterialTheme.typography.headlineSmall)
                        }
                    }
                }
            }
            "date", "time" -> {
                Text(label)
                var open by remember { mutableStateOf(false) }
                OutlinedButton(onClick = { open = true }, modifier = tag.fillMaxWidth(), enabled = enabled) {
                    Text(text.ifBlank { node.raw.field("placeholder") ?: s.plugInputChoose })
                }
                val context = LocalContext.current
                if (open && enabled) DisposableEffect(node, context) {
                    val picker = if (node.type == "date") {
                        val first = visualInputDate(node.raw.field("minDate")) ?: LocalDate.of(1900, 1, 1)
                        val last = visualInputDate(node.raw.field("maxDate")) ?: LocalDate.of(2100, 12, 31)
                        val day = (visualInputDate(text) ?: LocalDate.now()).coerceIn(first, last)
                        DatePickerDialog(context, { _, year, month, dayOfMonth ->
                            change(JsonPrimitive(LocalDate.of(year, month + 1, dayOfMonth).toString()))
                        }, day.year, day.monthValue - 1, day.dayOfMonth).apply {
                            datePicker.minDate = first.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                            datePicker.maxDate = last.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        }
                    } else {
                        val time = runCatching { LocalTime.parse(text) }.getOrDefault(LocalTime.now())
                        TimePickerDialog(context, { _, hour, minute ->
                            change(JsonPrimitive(LocalTime.of(hour, minute).toString()))
                        }, time.hour, time.minute, true)
                    }
                    picker.setOnDismissListener { open = false }
                    picker.show()
                    onDispose { picker.setOnDismissListener(null); picker.dismiss() }
                }
            }
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}
