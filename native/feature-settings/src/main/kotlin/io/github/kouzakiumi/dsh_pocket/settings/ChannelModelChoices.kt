package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

@Composable
internal fun ChannelModelPicker(
    strings: L10n,
    options: List<String>,
    checked: List<String>,
    reasoning: Boolean,
    dismiss: () -> Unit,
    choose: (List<String>) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(checked.toSet()) }
    val matches = remember(query, options) { options.filter { it.contains(query.trim(), ignoreCase = true) } }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (reasoning) strings.channelPiReasoning else strings.modelChannelModelsChoose) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (reasoning) Text(strings.channelPiReasoningHint, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().testTag("channel-picker-search"),
                    singleLine = true,
                    label = { Text(if (reasoning) strings.channelPiReasoningSearch else strings.engineProviderSearchModels) },
                )
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    itemsIndexed(matches, key = { _, id -> id }) { index, id ->
                        val on = id in selected
                        Row(
                            Modifier.fillMaxWidth().testTag("channel-picker-option-$index")
                                .toggleable(on, role = Role.Checkbox) { add ->
                                    selected = if (add) selected + id else selected - id
                                }.heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = on, onCheckedChange = null)
                            Text(id, Modifier.padding(start = 10.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                modifier = Modifier.testTag("channel-picker-confirm"),
                // Preserve the previous order of retained models, including the selected default.
                onClick = { choose(options.filter { it in selected }) },
            ) { Text(if (reasoning) strings.commonConfirm else strings.modelChannelModelsUse(selected.size.toLong())) }
        },
        dismissButton = {
            TextButton(onClick = dismiss, modifier = Modifier.testTag("channel-picker-dismiss")) { Text(strings.commonCancel) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChannelAdvancedMapping(
    strings: L10n,
    models: List<String>,
    mapping: ChannelMapping,
    others: List<ChannelSummary>,
    gateway: Boolean,
    enabled: Boolean,
    onChange: (ChannelMapping) -> Unit,
) {
    var reasoningDialog by remember { mutableStateOf(false) }
    Text(strings.channelSlots, style = MaterialTheme.typography.labelLarge)
    Text(strings.channelSlotsHint, style = MaterialTheme.typography.bodySmall)
    channelSlots.forEach { slot ->
        val title = when (slot) {
            "default" -> strings.commonDefault
            "fast" -> strings.channelSlotFast
            "subagent" -> strings.channelSlotSubagent
            else -> slot.replaceFirstChar { it.uppercase() }
        }
        OutlinedTextField(
            value = mapping.slots[slot].orEmpty(),
            onValueChange = { onChange(mapping.copy(slots = mapping.slots + (slot to it))) },
            label = { Text(title) },
            placeholder = { Text(models.firstOrNull() ?: "model-id") },
            modifier = Modifier.fillMaxWidth().testTag("channel-slot-$slot"),
            enabled = enabled,
            singleLine = true,
        )
    }
    if (gateway && others.isNotEmpty()) {
        Text(strings.channelFallback, style = MaterialTheme.typography.labelLarge)
        Text(strings.channelFallbackHint(CHANNEL_FALLBACK_LIMIT.toLong()), style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            others.forEach { other ->
                val on = other.id in mapping.fallbacks
                FilterChip(
                    selected = on,
                    enabled = enabled && (on || mapping.fallbacks.size < CHANNEL_FALLBACK_LIMIT),
                    onClick = {
                        val next = if (on) mapping.fallbacks - other.id else mapping.fallbacks + other.id
                        onChange(mapping.copy(fallbacks = next))
                    },
                    label = { Text(other.name) },
                    modifier = Modifier.testTag("channel-fallback-${other.id}"),
                )
            }
        }
    }
    val checked = models.filter { it in mapping.reasoning }
    TextButton(
        onClick = { reasoningDialog = true },
        enabled = enabled && models.isNotEmpty(),
        modifier = Modifier.testTag("channel-reasoning"),
    ) {
        Text(strings.channelPiReasoning + " · " + if (models.isEmpty()) strings.channelPiReasoningEmpty
            else strings.channelPiReasoningCount(checked.size.toLong(), models.size.toLong()))
    }
    if (reasoningDialog) {
        ChannelModelPicker(strings, models, checked, reasoning = true, dismiss = { reasoningDialog = false }) {
            onChange(mapping.copy(reasoning = it))
            reasoningDialog = false
        }
    }
}
