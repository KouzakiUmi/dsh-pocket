package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal const val SUBAGENT_DEFAULT_MODEL = "defaultModel"

internal val L10n.subagentParentAccess: String get() = when (locale) {
    L10nLocale.Zh -> "允许使用父代理的模型"
    L10nLocale.En -> "Allow the parent agent’s model"
    L10nLocale.Ja -> "親エージェントのモデルを許可"
    L10nLocale.Ko -> "상위 에이전트의 모델 허용"
    L10nLocale.Ru -> "Разрешить модель родительского агента"
    L10nLocale.Es -> "Permitir el modelo del agente principal"
}

internal val L10n.subagentIncludeDefault: String get() = when (locale) {
    L10nLocale.Zh -> "始终允许使用默认模型"
    L10nLocale.En -> "Always allow the default model"
    L10nLocale.Ja -> "既定のモデルを常に許可"
    L10nLocale.Ko -> "기본 모델 항상 허용"
    L10nLocale.Ru -> "Всегда разрешать модель по умолчанию"
    L10nLocale.Es -> "Permitir siempre el modelo predeterminado"
}

internal fun JsonElement.subagentRoute(): EngineRoute? {
    val row = this as? JsonObject ?: return null
    if (row.size != 2) return null
    fun id(key: String) = row.engineText(key)?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
    return EngineRoute(id("provider") ?: return null, id("model") ?: return null)
}

@Composable
internal fun SubagentDefaultModel(
    s: L10n, data: EngineSnapshot, section: EngineSection, field: EngineField, state: EngineScreen,
) {
    val catalog = state.catalog
    val choices = catalog?.models.orEmpty()
    fun label(route: EngineRoute): String {
        val model = choices.firstOrNull { it.provider == route.provider && it.id == route.model }
        if (model == null && catalog != null) return "${route.provider} · ${route.model} · ${s.engineSubagentSavedUnavailable}"
        return "${route.provider} · ${model?.name ?: route.model}"
    }
    val policy = field.inherited?.subagentRoute()?.let { "${s.commonDefault} · ${label(it)}" } ?: s.auxiliaryPrimary
    val enabled = state.canEdit(data, section, field) && !state.loadingModels &&
        (choices.isNotEmpty() || field.modified && (catalog != null || state.modelError))
    var open by remember(data, catalog) { mutableStateOf(false) }
    DshSettingsRow(s.engineDefaultModelTitle, Modifier.testTag("engine.models.default"),
        subtitle = field.value?.subagentRoute()?.let(::label) ?: policy,
        enabled = enabled, onClick = { open = true })
    if (open && enabled) {
        // A failed catalog read must not trap a user on a provider that no longer exists.
        EngineRoutePicker(s, s.engineDefaultModelTitle,
            catalog ?: ModelCatalog(null, emptyList(), emptyList(), emptyList()),
            selected = field.user, policies = listOf(null to policy), dismiss = { open = false },
        ) { next ->
            if (open && state.catalog === catalog && state.canEdit(data, section, field)) {
                open = false
                if (next != field.user) state.change(data, section, listOf(EngineChange(field.path, next)))
            }
        }
    }
}
