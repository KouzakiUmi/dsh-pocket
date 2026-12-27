package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSwitchRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.math.BigDecimal
import kotlinx.serialization.json.*

/** A dialog-local draft. Not saveable or part of the controller's screen state. */
internal class EngineDraft(
    val spec: EngineSpec,
    val name: String,
    private val original: JsonElement?,
    private val depth: Int = 0,
) {
    private val initial = original ?: spec.default
    var text by mutableStateOf(spec.input(initial, name))
    var selected by mutableStateOf(initial)
    var entryName by mutableStateOf(name)
    var included by mutableStateOf(original != null || spec.required)
    val parts = mutableStateListOf<EngineDraft>()
    private val extras = (original as? JsonArray).orEmpty().drop(spec.tuple.size)
    val structured = depth < 6 && when (spec.kind) {
        EngineKind.Array, EngineKind.Tuple -> ((original as? JsonArray)?.size ?: 0) <= 64
        EngineKind.Dict, EngineKind.Group -> ((original as? JsonObject)?.size ?: 0) <= 64
        else -> false
    }

    init {
        if (structured) when (spec.kind) {
            EngineKind.Array -> (original as? JsonArray).orEmpty().forEach { append(it) }
            EngineKind.Tuple -> spec.tuple.forEachIndexed { index, item ->
                parts.add(EngineDraft(item, (index + 1).toString(), (original as? JsonArray)?.getOrNull(index), depth + 1))
            }
            EngineKind.Dict -> (original as? JsonObject).orEmpty().forEach { (key, item) -> append(item, key) }
            EngineKind.Group -> spec.members.forEach { (key, item) ->
                parts.add(EngineDraft(item, key, (original as? JsonObject)?.get(key), depth + 1))
            }
            else -> Unit
        }
    }

    fun append(value: JsonElement? = null, entry: String = "") {
        parts.add(EngineDraft(checkNotNull(spec.inner), entry, value, depth + 1))
    }

    fun changeBit(mask: Int, checked: Boolean) {
        val current = (selected as? JsonPrimitive)?.intOrNull ?: 0
        selected = JsonPrimitive(if (checked) current or mask else current and mask.inv())
    }

    fun value(): JsonElement {
        val result = when {
            spec.kind == EngineKind.Switch -> selected ?: JsonPrimitive(false)
            spec.kind == EngineKind.Choice -> selected ?: invalidEngine()
            spec.kind == EngineKind.Flags -> selected ?: JsonPrimitive(0)
            !structured -> spec.parse(text, name)
            spec.kind == EngineKind.Tuple -> JsonArray(parts.map { it.value() } + extras)
            spec.kind == EngineKind.Array -> JsonArray(parts.map { it.value() })
            spec.kind == EngineKind.Dict || spec.kind == EngineKind.Group -> {
                val fields = linkedMapOf<String, JsonElement>()
                for (part in parts) {
                    if (spec.kind == EngineKind.Group && !part.included) continue
                    val key = part.entryName
                    if (!validEngineKey(key) || key in fields) invalidEngine()
                    fields[key] = part.value()
                }
                JsonObject(fields)
            }
            else -> invalidEngine()
        }
        if (!spec.accepts(result)) invalidEngine()
        return result
    }
}

@Composable
internal fun EngineEditor(
    s: L10n,
    edit: EngineEdit,
    busy: Boolean,
    failure: EngineIssue?,
    local: Boolean,
    configured: Boolean,
    canClear: Boolean,
    labelOverride: String? = null,
    secretNote: String? = null,
    onDismiss: () -> Unit,
    onSubmit: (JsonElement?) -> Unit,
) {
    val field = edit.field
    val label = labelOverride ?: s.fieldTitle(edit.section.ns, field)
    key(edit) {
        EngineValueEditor(s, field, label, busy, failure, local, configured, canClear, secretNote, onDismiss, onSubmit)
    }
}

@Composable
internal fun EngineValueEditor(
    s: L10n, field: EngineField, label: String, busy: Boolean, failure: EngineIssue? = null,
    local: Boolean = false, configured: Boolean = false, canClear: Boolean = true, secretNote: String? = null,
    onDismiss: () -> Unit, onSubmit: (JsonElement?) -> Unit,
) {
    val draft = remember(field) { EngineDraft(field.spec, field.name, field.value) }
    var invalid by remember(field) { mutableStateOf(false) }
    var confirming by remember(field) { mutableStateOf(false) }
    val reset = if (field.secret) s.commonClear else s.engineFieldRestoreDefault
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (field.secret) {
                    Text(secretNote ?: if (local) s.commonThisPhone else s.commonRemoteHost)
                    Text(if (configured) s.engineFieldConfigured else s.engineFieldNotConfigured)
                } else {
                    field.spec.help?.takeUnless { it == label }?.let { Text(it) }
                    if (field.inherited != null) {
                        Text(s.engineFieldDefaultValue(s.engineValue(field, field.inherited)))
                    }
                }
                DraftControl(s, draft, label, !busy, "engine.input")
                if (canClear && (if (field.secret) configured else field.modified)) {
                    TextButton(onClick = { confirming = true }, modifier = Modifier.testTag("engine.reset"), enabled = !busy) {
                        Text(reset)
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (failure != null || invalid) {
                    Text(
                        if (invalid) s.stateSettingsInvalidValue else s.engineProblem(checkNotNull(failure)),
                        Modifier.testTag("engine.editor.error"), color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val result = try { draft.value() } catch (_: EngineFailure) { null }
                    invalid = result == null
                    if (result != null) onSubmit(result)
                },
                modifier = Modifier.testTag("engine.apply"), enabled = !busy && (!field.secret || draft.text.isNotBlank()),
            ) { Text(if (failure != null) s.commonRetry else s.commonSave) }
        },
        dismissButton = { TextButton(onDismiss, enabled = !busy) { Text(s.commonCancel) } },
    )
    if (confirming) DshConfirmDialog(
        title = reset,
        message = if (field.secret) s.agentApiKeyRemoveBody else label,
        confirmLabel = s.commonConfirm, dismissLabel = s.commonCancel,
        onConfirm = { confirming = false; invalid = false; onSubmit(null) },
        onDismiss = { confirming = false }, destructive = field.secret,
    )
}

@Composable
private fun DraftControl(s: L10n, draft: EngineDraft, label: String, enabled: Boolean, tag: String) {
    val spec = draft.spec
    when {
        spec.kind == EngineKind.Switch -> DshSettingsSwitchRow(
            label, draft.selected == JsonPrimitive(true), { draft.selected = JsonPrimitive(it) },
            modifier = Modifier.testTag(tag), enabled = enabled,
        )
        spec.kind == EngineKind.Choice -> {
            val aliases: Set<JsonElement?> = if (draft.name == "transcriptView" && JsonPrimitive("detailed") in spec.choices) {
                setOf(JsonPrimitive("normal"), JsonPrimitive("expanded"))
            } else emptySet()
            val shown = if (draft.selected in aliases) JsonPrimitive("detailed") else draft.selected
            for ((index, option) in spec.choices.withIndex()) {
                if (option in aliases) continue
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val select = { draft.selected = option }
                    RadioButton(
                        selected = sameEngineValue(shown, option),
                        onClick = select, enabled = enabled, modifier = Modifier.testTag("$tag.choice.$index"),
                    )
                    TextButton(select, enabled = enabled) { Text(s.engineOption(option)) }
                }
            }
        }
        spec.kind == EngineKind.Flags -> {
            val value = (draft.selected as? JsonPrimitive)?.intOrNull ?: 0
            for ((name, mask) in spec.bits) {
                DshSettingsSwitchRow(
                    name, value and mask != 0, { draft.changeBit(mask, it) },
                    modifier = Modifier.testTag("$tag.bit.$name"), enabled = enabled && mask != 0,
                )
            }
        }
        draft.structured -> DraftChildren(s, draft, enabled, tag)
        else -> DraftText(s, draft, label, enabled, tag)
    }
}

@Composable
private fun DraftChildren(s: L10n, draft: EngineDraft, enabled: Boolean, tag: String) {
    val spec = draft.spec
    val extendable = spec.kind == EngineKind.Array || spec.kind == EngineKind.Dict
    for ((index, child) in draft.parts.withIndex()) {
        key(child) {
            if (index > 0) HorizontalDivider()
            val label = child.spec.title ?: child.spec.help ?: child.name.ifBlank { "${s.engineFieldItem} ${index + 1}" }
            if (spec.kind == EngineKind.Dict) {
                OutlinedTextField(
                    child.entryName, { child.entryName = it }, enabled = enabled, singleLine = true,
                    label = { Text(s.commonName) }, modifier = Modifier.fillMaxWidth().testTag("$tag.name.$index"),
                )
            }
            if (spec.kind == EngineKind.Group && !child.spec.required) {
                DshSettingsSwitchRow(label, child.included, { child.included = it }, enabled = enabled)
            }
            if (spec.kind != EngineKind.Group || child.included) {
                DraftControl(s, child, label, enabled, "$tag.$index")
            }
            if (extendable) TextButton(
                { draft.parts.remove(child) }, Modifier.testTag("$tag.remove.$index"),
                enabled = enabled && draft.parts.size.toBigDecimal() > (spec.min ?: BigDecimal.ZERO),
            ) { Text(s.engineFieldRemove) }
        }
    }
    if (extendable) TextButton(
        { draft.append() }, Modifier.testTag("$tag.add"),
        enabled = enabled && (spec.max == null || draft.parts.size.toBigDecimal() < spec.max),
    ) { Text(s.commonAdd) }
}

@Composable
private fun DraftText(s: L10n, draft: EngineDraft, label: String, enabled: Boolean, tag: String) {
    val spec = draft.spec
    val secret = spec.kind == EngineKind.Secret
    val multiline = spec.kind !in setOf(EngineKind.Number, EngineKind.Secret) &&
        (spec.kind != EngineKind.Text || spec.role == "textarea" || draft.name in setOf("personaPrefix", "personaSuffix"))
    val unit = spec.unit(draft.name)
    var visible by remember(draft) { mutableStateOf(false) }
    val keyboard = when {
        secret -> KeyboardType.Password
        spec.kind == EngineKind.Number -> KeyboardType.Decimal
        draft.name == "baseURL" || spec.role == "link" -> KeyboardType.Uri
        else -> KeyboardType.Text
    }
    val unitText = s.engineUnit(unit)
    OutlinedTextField(
        value = draft.text, onValueChange = { draft.text = it },
        modifier = Modifier.fillMaxWidth().testTag(tag), enabled = enabled,
        label = { Text(if (unitText.isEmpty()) label else "$label · $unitText") },
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
        visualTransformation = if (secret && !visible) PasswordVisualTransformation() else VisualTransformation.None,
        singleLine = !multiline, minLines = if (multiline) 3 else 1, maxLines = if (multiline) 8 else 1,
    )
    if (secret) TextButton({ visible = !visible }, enabled = enabled) {
        Text(if (visible) s.commonHide else s.engineFieldShow)
    }
    if (spec.kind == EngineKind.Number) {
        val min = spec.min?.takeIf { it > BigDecimal("-9e15") }
        val max = spec.max?.takeIf { it < BigDecimal("9e15") }
        val hints = listOfNotNull(
            min?.let { if (it.signum() > 0 && it < BigDecimal("1e-300")) s.engineFieldGreaterThanZero else s.engineFieldMin(spec.display(it, unit)) },
            max?.let { s.engineFieldMaxBound(spec.display(it, unit)) },
        )
        if (hints.isNotEmpty()) Text(hints.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (increase in listOf(false, true)) {
                val step = when (unit) {
                    EngineUnit.Bytes -> BigDecimal(1024)
                    EngineUnit.Milliseconds, EngineUnit.Percentage -> BigDecimal.ONE
                    else -> spec.step?.abs()?.takeIf { it.signum() > 0 } ?: BigDecimal.ONE
                }
                val number = draft.text.toBigDecimalOrNull()?.takeIf { it.scale() in -320..350 } ?: BigDecimal.ZERO
                val next = (if (increase) number + step else number - step).stripTrailingZeros().toPlainString()
                TextButton(
                    onClick = { draft.text = next },
                    enabled = enabled && runCatching { spec.parse(next, draft.name) }.isSuccess,
                ) { Text(if (increase) s.engineFieldIncrease else s.engineFieldDecrease) }
            }
        }
    }
}
