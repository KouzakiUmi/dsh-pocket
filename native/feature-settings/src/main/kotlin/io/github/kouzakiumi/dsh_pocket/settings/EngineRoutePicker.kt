package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderGroup
import kotlinx.serialization.json.JsonElement

internal fun ModelCatalog.providerLabel(group: ProviderGroup): String =
    if (groups.any { it.name == group.name && it.id != group.id }) "${group.name} · ${group.id}" else group.name

/** Keep a long provider catalog out of the settings list. Choosing a row applies it immediately. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EngineRoutePicker(
    s: L10n, title: String, catalog: ModelCatalog, selected: JsonElement?,
    policies: List<Pair<JsonElement?, String>>, dismiss: () -> Unit, choose: (JsonElement?) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    val term = query.trim()
    val matches = remember(catalog, term) {
        catalog.groups.mapNotNull { group ->
            val providerMatches = group.name.contains(term, true) || group.id.contains(term, true)
            val models = group.models.filter { providerMatches || it.name.contains(term, true) || it.id.contains(term, true) }
            if (models.isEmpty()) null else group.copy(models = models)
        }
    }
    LaunchedEffect(term) { list.scrollToItem(0) }
    DshBottomSheet(dismiss, title = title, closeContentDescription = s.commonClose) {
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            label = { Text(s.engineProviderSearchModels) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter).testTag("engine-route-search"),
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).testTag("engine-route-list"),
            state = list, contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            if (term.isEmpty()) itemsIndexed(policies) { index, (value, name) ->
                EngineChoiceRow(name, null, value == selected, "engine-route-policy-$index") { choose(value) }
            }
            for (group in matches) {
                item {
                    Text(catalog.providerLabel(group), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = DshSheetGutter, vertical = 8.dp))
                }
                items(group.models) { model ->
                    val route = EngineRoute(model.provider, model.id).json()
                    EngineChoiceRow(model.name, model.id.takeUnless { it == model.name }, route == selected,
                        "engine-route-${model.provider}-${model.id}") { choose(route) }
                }
            }
            if (matches.isEmpty()) item {
                Text(if (term.isEmpty()) s.engineSubagentNoModels else s.commonNoResults,
                    Modifier.padding(DshSheetGutter), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun EngineChoiceRow(label: String, detail: String?, checked: Boolean, tag: String, pick: () -> Unit) {
    DshSettingsRow(label, Modifier.testTag(tag).semantics { selected = checked }, subtitle = detail,
        trailing = { RadioButton(checked, onClick = null) }, onClick = pick)
}
