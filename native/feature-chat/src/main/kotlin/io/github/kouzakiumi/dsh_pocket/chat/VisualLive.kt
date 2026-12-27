package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round
import kotlinx.serialization.json.*

internal class LiveReply(val block: MarkdownBlock.CodeBlock, val data: JsonObject)
internal class ReplyInput(val node: VisualControl, val label: String, val value: JsonElement) : ReplyPart
internal class ReplyForm(val children: List<ReplyPart>, val submit: String?, val label: String? = null) : ReplyPart {
    val fields = buildList<ReplyInput> {
        fun collect(part: ReplyPart) {
            when (part) {
                is ReplyForm -> error("Nested form")
                is ReplyInput -> if (!part.node.readOnly) add(part)
                is ReplyPart.Group -> part.items.forEach(::collect)
                is ReplyLayout -> part.items.forEach(::collect)
                else -> Unit
            }
        }
        children.forEach(::collect)
    }
}

private fun JsonObject.withValue(bind: String, value: JsonElement): JsonObject {
    require(visualWritablePath(bind))
    val keys = bind.drop(5).split('.')
    fun write(node: JsonElement?, i: Int): JsonElement {
        if (i == keys.size) return value
        val parent = (node as? JsonObject).orEmpty()
        return JsonObject(parent + (keys[i] to write(parent[keys[i]], i + 1)))
    }
    return write(this, 0).jsonObject
}

private fun JsonElement.choiceValue(): JsonElement = when {
    this is JsonArray -> JsonArray(map { it.choiceValue() })
    this is JsonPrimitive && !isString && doubleOrNull != null -> JsonPrimitive(panelNumber().panelNumberText())
    else -> this
}

/** Bind controls before evaluating calc, so even untouched fields contribute to dependent values.
 * Private names cannot collide with supplied names or authorize a plugin event. */
internal fun prepareLiveReply(source: JsonObject, edits: JsonObject): JsonObject? {
    val taken = mutableSetOf<String>()
    var data = source["data"]?.jsonObject ?: JsonObject(emptyMap())
    val reserved = data.keys.toMutableSet()
    fun reserve(node: JsonObject) {
        node["bind"].panelText()?.removePrefix("data.")?.substringBefore('.')?.let { reserved += it }
        (node["children"] as? JsonArray)?.filterIsInstance<JsonObject>()?.forEach(::reserve)
        if (node["type"].panelText() in sectionKinds) {
            (node["items"] as? JsonArray)?.filterIsInstance<JsonObject>()?.forEach(::reserve)
        }
    }
    reserve(source)
    var next = 0
    var count = 0
    fun assign(input: JsonObject): JsonObject {
        val type = input["type"].panelText()
        if (type !in visualInputTypes) {
            val field = if (type in sectionKinds) "items" else "children"
            // Structural children are template nodes. A binding is only a source of values.
            if (field in input) require(input[field] is JsonArray)
            val children = input[field] as? JsonArray ?: return input
            return JsonObject(input + (field to JsonArray(children.map {
                val child = it.jsonObject
                require("$" !in child && "=" !in child)
                if (field == "children") require(child["type"] is JsonPrimitive)
                assign(child)
            })))
        }
        require(++count <= 32)
        val requested = input["bind"].panelText()?.removePrefix("data.")
        val key = if (requested == null) {
            while ("_input$next" in reserved) next++
            "_input" + next++
        } else requested
        val bind = "data.$key"
        require(visualWritablePath(bind) && taken.none { it == bind || it.startsWith("$bind.") || bind.startsWith("$it.") })
        taken += bind
        val raw = input.toMutableMap()
        raw["bind"] = JsonPrimitive(bind)
        val choice = type in setOf("select", "segmented", "chips")
        if (choice && raw["options"] is JsonArray) {
            raw["options"] = JsonArray(raw.getValue("options").jsonArray.map {
                if (it is JsonObject && "value" in it) JsonObject(it + ("value" to it.getValue("value").choiceValue()))
                else it.choiceValue()
            })
        }
        val control = VisualControl(bind, requireNotNull(type), JsonObject(raw))
        var value = edits[bind] ?: data.visualValueAt(bind) ?: raw["value"]
        if (value is JsonObject) value = resolveVisualValues(JsonObject(mapOf("value" to value)), data)["value"]
        if (value == null || value == JsonNull) {
            value = if (type == "slider" && !control.range) JsonPrimitive(control.min) else control.defaultValue()
        }
        val seed = requireNotNull(value)
        data = data.withValue(bind, if (choice) seed.choiceValue() else seed)
        return JsonObject(raw)
    }
    val template = assign(source)
    if (count == 0) return null
    require(data.toString().length <= 65536)
    return JsonObject(template + ("data" to data))
}

internal fun replyInput(type: String, raw: JsonObject, data: JsonObject): ReplyInput {
    raw.only("label", "bind", "value", "unit", "prefix", "placeholder", "options", "min", "max", "step",
        "range", "multi", "minDate", "maxDate", "maxLength", "minLength", "maxLines", "multiline", "required",
        "readOnly", "pattern", "hint", "help", "id")
    val bind = requireNotNull(raw["bind"].panelText()).also { require(visualWritablePath(it)) }
    val label = requireNotNull(raw["label"].panelText(200)).trim()
    require(label.isNotEmpty() && label.none { it.isISOControl() || it.category == CharCategory.FORMAT })
    val node = VisualControl(bind, type, raw)
    if ("pattern" in raw) require(raw["pattern"].panelText() in visualPatternNames)
    if (node.number) require(node.max > node.min && node.step >= 1e-9)
    if (type == "slider") {
        val count = (node.max - node.min) / node.step
        require(count in 1.0..1000.0 && abs(count - round(count)) <= 1e-7)
    }
    val min = raw["minDate"]?.let { requireNotNull(visualInputDate(it.panelText())) }
    val max = raw["maxDate"]?.let { requireNotNull(visualInputDate(it.panelText())) }
    require(min == null || max == null || min <= max)
    val value = data.visualValueAt(bind) ?: node.defaultValue()
    require(value is JsonPrimitive || value is JsonArray && value.size <= 24 && value.all { it is JsonPrimitive })
    return ReplyInput(node, label, value)
}

private val wordUnit = Regex("^[A-Za-z\\u4e00-\\u9fff]")
private val controlPrecision = MathContext(15, RoundingMode.HALF_UP)

/** Mirrors dshUiLiveNumber. Fifteen significant digits retain fine steps and remove the
 * accumulated noise from a sequence such as 0.1 + 0.2 without snapping to the step grid. */
internal fun liveNumber(n: Double): String {
    val clean = BigDecimal.valueOf(n).round(controlPrecision).stripTrailingZeros()
    return NumberFormat.getNumberInstance(Locale.US).apply {
        maximumFractionDigits = clean.scale().coerceIn(0, 15)
        roundingMode = RoundingMode.HALF_UP
    }.format(clean)
}

internal fun VisualControl.liveValue(value: JsonElement): JsonElement = when {
    value is JsonPrimitive && value.isString -> JsonPrimitive(value.content.controlCut(maxLength))
    type == "stepper" || type == "slider" -> {
        fun clean(raw: JsonElement): JsonPrimitive {
            val n = BigDecimal.valueOf(raw.panelNumber()).round(controlPrecision).toDouble()
            return JsonPrimitive(n.coerceIn(min, max))
        }
        if (range && value is JsonArray) JsonArray(value.map(::clean)) else clean(value)
    }
    else -> value
}

private fun VisualControl.numberLabel(number: String): String {
    val unit = raw["unit"].panelText(12).orEmpty()
    val prefix = raw["prefix"].panelText(12).orEmpty()
    return prefix + number + (if (wordUnit.containsMatchIn(unit)) " " else "") + unit
}

internal fun ReplyInput.shown(data: JsonObject, s: L10n): String {
    val options = node.options(data)
    fun option(value: JsonElement): String = options.firstOrNull { it.second == value.panelText() }?.first ?: "—"
    if (value is JsonArray) return if (node.range) {
        node.numberLabel(value.joinToString(" – ") { liveNumber(it.panelNumber()) })
    } else value.joinToString("、", transform = ::option).ifBlank { "—" }
    val text = value.panelText()?.takeIf { it.isNotBlank() } ?: return "—"
    return when (node.type) {
        "toggle" -> if (value == JsonPrimitive(true)) s.viewUiYes else s.viewUiNo
        "rating" -> value.panelNumber().toInt().toString() + "/" + node.max.toInt()
        "slider", "stepper" -> node.numberLabel(liveNumber(value.panelNumber().coerceIn(node.min, node.max)))
        "number" -> node.numberLabel(text)
        "select", "segmented", "chips" -> option(value)
        else -> text
    }
}

internal fun ReplyForm.submission(data: JsonObject, s: L10n): String {
    fun flat(value: String) = value.replace(Regex("[\\r\\n\\t\\u2028\\u2029]+"), " ").trim()
    return s.viewUiReplyForm(fields.joinToString("；") { flat(it.label) + "=" + flat(it.shown(data, s)) })
}

private class Edits(
    val data: JsonObject, val errors: MutableMap<String, String>, val change: (String, JsonElement) -> Unit,
)

private val LocalEdits = compositionLocalOf<Edits?> { null }
private val LocalFormLocked = compositionLocalOf { false }

@Composable
internal fun VisualBody(card: VisualReply, s: L10n, draft: ((String) -> Unit)?) {
    val live = card.live
    var edited by rememberSaveable(live?.block) { mutableStateOf("{}") }
    val changes = remember(edited) { Json.parseToJsonElement(edited).jsonObject }
    val current = remember(card, changes) {
        if (live == null || changes.isEmpty()) card else parseVisualReply(live.block, changes = changes)
    }
    val rendered = current ?: card
    val errors = remember(live?.block) { mutableStateMapOf<String, String>() }
    val inputs = rendered.live?.let { state ->
        Edits(state.data, errors) { bind, value ->
            errors.remove(bind)
            val next = JsonObject(changes + (bind to value)).toString()
            if (next.length <= CARD_BYTES) edited = next else errors[bind] = s.plugInputInvalidValue
        }
    }
    val history = LocalVisualInteraction.current
    val mode = remember(history, rendered) { history.forCard(rendered) }
    CompositionLocalProvider(LocalEdits provides inputs, LocalVisualInteraction provides mode) {
        if (current == null) Text(s.plugInputInvalidValue, color = MaterialTheme.colorScheme.error)
        VisualCardActions(rendered, s) {
            VisualPart(rendered.body, s, draft?.takeIf { current != null && mode == VisualInteraction.Ready }?.let { add ->
                { answer: String, other: String? -> add(rendered.answer(answer, other)) }
            }, rendered.title)
        }
    }
}

@Composable
internal fun LiveInput(field: ReplyInput, s: L10n) {
    val state = LocalEdits.current ?: return
    val node = field.node
    val locked = LocalFormLocked.current
    VisualInput(node, s, field.label, field.value, state.data, state.errors[node.path],
        locked = locked, shown = field.shown(state.data, s)) { value ->
        if (!locked && !node.readOnly) {
            state.change(node.path, node.liveValue(value))
        }
    }
}

@Composable
internal fun LiveForm(
    form: ReplyForm, s: L10n, draft: ((String, String?) -> Unit)?, title: String?,
) {
    val state = LocalEdits.current ?: return
    val immediate = LocalVisualReplyImmediate.current
    val mode = LocalVisualInteraction.current
    val locked = mode == VisualInteraction.Expired || mode is VisualInteraction.Answered
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        form.label?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
        CompositionLocalProvider(LocalFormLocked provides locked) {
            form.children.forEach { VisualPart(it, s, null, title) }
        }
        if (draft != null) Button(onClick = {
            var valid = true
            for (field in form.fields) {
                val node = field.node
                val why = node.validate(field.value, state.data, s)
                if (why != null) {
                    state.errors[node.path] = why
                    valid = false
                } else state.errors.remove(node.path)
            }
            if (valid) draft.invoke(form.submission(state.data, s), null)
        }, enabled = form.fields.isNotEmpty(), modifier = Modifier.testTag("dsh-ui-form-submit")) {
            Text(form.submit ?: s.commonSend)
        }
        val note = when {
            mode is VisualInteraction.Answered && mode.part === form -> s.viewUiSubmitted
            locked -> s.viewUiExpired
            mode == VisualInteraction.Running -> s.viewUiSubmitAfterEnd
            draft != null && !immediate -> s.pullRequestDraft
            else -> null
        }
        if (note != null) Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
