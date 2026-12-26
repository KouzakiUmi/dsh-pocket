package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*

@Composable
private fun ModelSearch(s: L10n, query: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = query, onValueChange = onChange, label = { Text(s.engineProviderSearchModels) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("provider-model-search"),
        singleLine = true,
    )
}

@Composable
internal fun ProviderCandidates(
    state: ProviderState, controller: ProviderController, s: L10n, back: () -> Unit,
) {
    val present = remember(state.draft) { state.draft?.models.orEmpty().mapTo(hashSetOf()) { it.id } }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val filtered = remember(state.candidates, query) {
        state.candidates.filter { it.id.contains(query.trim(), true) || it.label.contains(query.trim(), true) }
    }
    val available = remember(filtered, present) { filtered.map { it.id }.toSet() - present }
    val all = selected.containsAll(available)
    DshSettingsScaffold(
        title = s.engineProviderSelectModels, modifier = Modifier.imePadding(),
        onNavigateBack = back, backContentDescription = s.commonBack,
        actions = {
            TextButton(
                onClick = { controller.adopt(selected) }, enabled = selected.isNotEmpty(),
                modifier = Modifier.testTag("provider-adopt"),
            ) { Text(s.engineProviderAddModels(selected.size.toLong())) }
        },
    ) {
        item("search") { ModelSearch(s, query) { query = it } }
        item("count") {
            DshSettingsSection {
                DshSettingsRow(
                    if (all) s.engineProviderDeselectAll else s.engineProviderSelectAll,
                    subtitle = s.engineProviderCandidateCount(filtered.size.toLong()),
                    modifier = Modifier.testTag("provider-select-all"),
                    enabled = available.isNotEmpty(), showChevron = false,
                    onClick = { selected = if (all) selected - available else selected + available },
                )
                if (filtered.isEmpty()) DshSettingsRow(s.engineProviderNoMatchingModels)
            }
        }
        items(filtered, key = { "candidate-${it.id}" }, contentType = { "candidate" }) { model ->
            val existing = model.id in present
            val checked = existing || model.id in selected
            DshSettingsSection {
                DshSettingsRow(
                    model.label, modifier = Modifier.testTag("provider-candidate-${model.id}"),
                    subtitle = if (existing) s.engineProviderAlreadyAdded else model.summary(s, state.current),
                    enabled = !existing, trailing = { Checkbox(checked, null, enabled = !existing) },
                    onClick = { selected = if (checked) selected - model.id else selected + model.id },
                )
            }
        }
    }
}

@Composable
internal fun ProviderDefaultPicker(
    state: ProviderState, controller: ProviderController, s: L10n, back: () -> Unit,
) {
    val snapshot = state.snapshot ?: return
    val defaults = snapshot.defaults ?: return
    val models = remember(snapshot) { snapshot.catalog.orEmpty().distinctBy { it.provider to it.id } }
    var selected by remember { mutableStateOf(defaults.selection) }
    var mode by remember { mutableStateOf(defaults.remember) }
    var query by remember { mutableStateOf("") }
    val current = selected
    val active = models.singleOrNull { current != null && it.provider == current.provider && it.id == current.model }
    val filtered = remember(query, models) {
        models.filter { model ->
            listOf(model.provider, model.id, model.name).any { it.contains(query.trim(), ignoreCase = true) }
        }
    }
    val valid = current != null && active != null &&
        (current.reasoningEffort == null || active.efforts.any { it.id == current.reasoningEffort })
    val inherited = active != null && current?.reasoningEffort == null && defaults.inheritedEffort
    DshSettingsScaffold(
        title = s.viewModelSelect, modifier = Modifier.imePadding().testTag("provider-default-picker"),
        onNavigateBack = back, backContentDescription = s.commonBack,
        actions = {
            TextButton(
                onClick = { if (current != null) controller.saveDefault(current, mode) },
                enabled = !state.busy && valid && !inherited,
                modifier = Modifier.testTag("provider-default-save"),
            ) { Text(s.commonSave) }
        },
        bottomBar = { ProviderNotice(state, s) },
    ) {
        item("mode") {
            DshSettingsSection(footer = when {
                inherited -> s.engineNewChatDefaultsInheritedEffort
                defaults.remember == null -> s.engineNewChatDefaultsLegacy
                else -> s.engineNewChatDefaultsHint
            }) {
                if (defaults.remember != null) DshSettingsSwitchRow(
                    s.engineNewChatUseLast, checked = mode == true,
                    subtitle = if (mode == false) s.engineNewChatUseFixed else null,
                    onCheckedChange = { mode = it }, enabled = !state.busy,
                    modifier = Modifier.testTag("provider-default-last"),
                )
                DshSettingsRow(
                    active?.name ?: s.viewModelSelect,
                    subtitle = active?.let { "${it.provider} · ${it.id}" },
                )
                if (active != null && current != null && active.efforts.isNotEmpty()) {
                    DshSettingsDivider()
                    DshSettingsRow(s.viewModelEffort)
                    active.efforts.forEach { level ->
                        DshSettingsRow(
                            s.providerEffort(level.id), modifier = Modifier.testTag("provider-effort-${level.id}"),
                            enabled = !state.busy, onClick = { selected = current.copy(reasoningEffort = level.id) },
                            trailing = { RadioButton(level.id == current.reasoningEffort, null) },
                        )
                    }
                }
            }
        }
        item("search") { ModelSearch(s, query) { query = it } }
        if (filtered.isEmpty()) item("none") { DshSettingsSection { DshSettingsRow(s.engineProviderNoMatchingModels) } }
        items(filtered, key = { "default-${it.provider.length}-${it.provider}-${it.id}" }, contentType = { "model" }) { model ->
            DshSettingsSection {
                DshSettingsRow(
                    model.name, subtitle = "${model.provider} · ${model.id}",
                    modifier = Modifier.testTag("provider-default-${model.provider}-${model.id}"),
                    enabled = !state.busy, onClick = { selected = model.asProviderSelection() },
                    trailing = { RadioButton(selected = active == model, onClick = null) },
                )
            }
        }
    }
}
