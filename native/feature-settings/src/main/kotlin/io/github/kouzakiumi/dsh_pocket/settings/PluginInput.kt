package io.github.kouzakiumi.dsh_pocket.settings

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
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PluginInput(node: ControlNode, drafts: PluginDrafts) {
    val s = drafts.strings
    val label = drafts.resolve(node.raw["label"]).panelText(200).orEmpty()
    val enabled = !node.readOnly && label.isNotBlank()
    val value = drafts.value(node)
    val text = value.panelText(2000).orEmpty()
    val current = value.panelNumber().coerceIn(node.min, node.max.takeIf { it > node.min } ?: node.min)
    val tag = Modifier.testTag("input:" + (node.bind ?: node.path))
    val error = drafts.errors[node.path]
    fun change(new: JsonElement) = drafts.edit(node, new)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (node.type) {
            "number", "textField" -> OutlinedTextField(
                value = text, enabled = enabled, onValueChange = { change(JsonPrimitive(it)) },
                modifier = tag.fillMaxWidth(), label = { Text(label) },
                placeholder = { Text(node.raw.field("placeholder").orEmpty().pluginCut(200)) },
                singleLine = node.lines == 1, maxLines = node.lines, isError = error != null,
                keyboardOptions = KeyboardOptions(keyboardType = if (node.number) KeyboardType.Decimal else KeyboardType.Text),
            )
            "toggle" -> {
                val checked = value.presetFlag() == true
                Row(tag.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch,
                    onValueChange = { change(JsonPrimitive(it)) }), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f))
                    Switch(checked, onCheckedChange = null, enabled = enabled)
                }
            }
            "stepper" -> Row(tag.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f))
                IconButton(onClick = { change(JsonPrimitive((current - node.step).coerceAtLeast(node.min))) },
                    enabled = enabled && current > node.min,
                    modifier = Modifier.semantics { contentDescription = s.plugInputDecrease(label) }) { Text("−") }
                Text(current.panelNumberText())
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
                    Text(label + "   " + start.panelNumberText() + " – " + end.panelNumberText())
                    RangeSlider(tick(start)..tick(end), { change(JsonArray(listOf(number(it.start), number(it.endInclusive)))) },
                        modifier = tag, enabled = enabled, valueRange = domain, steps = divisions - 1)
                } else {
                    Text(label + "   " + current.panelNumberText())
                    Slider(tick(current), { change(number(it)) }, modifier = tag, enabled = enabled,
                        valueRange = domain, steps = divisions - 1)
                }
            }
            "select", "chips", "segmented" -> {
                Text(label)
                val options = node.options(drafts.data)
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
                    SingleChoiceSegmentedButtonRow(tag.horizontalScroll(rememberScrollState())) {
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
                Row(tag.horizontalScroll(rememberScrollState())) {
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
                        val first = inputDate(node.raw.field("minDate")) ?: LocalDate.of(1900, 1, 1)
                        val last = inputDate(node.raw.field("maxDate")) ?: LocalDate.of(2100, 12, 31)
                        val day = (inputDate(text) ?: LocalDate.now()).coerceIn(first, last)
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
