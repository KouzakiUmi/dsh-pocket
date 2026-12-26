package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.*
import java.util.Locale

@Composable
internal fun AppearanceChoices(model: ShellModel, snapshot: AppearanceSnapshot, strings: L10n) {
    val saving by model.saving.collectAsState()
    val failed by model.saveFailed.collectAsState()
    ChoiceRow("language", strings.engineLanguageTitle, strings, snapshot.language,
        AppLanguagePreference.entries, saving, {
            if (it == AppLanguagePreference.SYSTEM) strings.commonFollowSystem else {
                val locale = Locale.forLanguageTag(it.wireValue)
                locale.getDisplayLanguage(locale)
            }
        }) { model.save { setLanguage(it) } }
    ChoiceRow("pack", strings.engineFieldTheme, strings, ThemePack.builtInById(snapshot.themePackId),
        listOf(null) + ThemePack.BUILT_INS, saving, { pack ->
            if (pack == null) strings.commonDefault
            else (if (strings.locale == L10nLocale.Zh) pack.titleZh else pack.titleEn) ?: pack.name
        }) { model.save { setThemePack(it?.id) } }
    val presets = mapOf(
        "mist" to strings.shellAccentMist, "daiqing" to strings.shellAccentDaiqing,
        "dusk" to strings.shellAccentDusk, "turquoise" to strings.shellAccentTurquoise,
        "amber" to strings.shellAccentAmber, "graphite" to strings.shellAccentGraphite,
    )
    if (snapshot.themePackId == null) {
        val preset = snapshot.accentPresetId.takeIf { snapshot.accentSource == AccentSourcePreference.PRESET }
        ChoiceRow("accent", strings.shellAccentColor, strings, preset.orEmpty(), presets.keys.toList(), saving,
            { presets[it] ?: strings.phoneAccentCustom }) { id ->
            model.save { setAccentPreset(id) && setAccentSource(AccentSourcePreference.PRESET) }
        }
    }
    ChoiceRow("ui", strings.hubSettingsUiFont, strings, snapshot.uiFont, UiFontPreference.entries, saving, {
        when (it) {
            UiFontPreference.FOLLOW_THEME -> strings.hubSettingsFontFollowTheme
            UiFontPreference.SYSTEM -> strings.commonFollowSystem
            UiFontPreference.SOURCE_HAN -> strings.hubSettingsFontSourceHan
        }
    }) { model.save { setUiFont(it) } }
    ChoiceRow("mono", strings.hubSettingsMonoFont, strings, snapshot.monoFont, MonoFontPreference.entries, saving, {
        when (it) {
            MonoFontPreference.FOLLOW_THEME -> strings.hubSettingsFontFollowTheme
            MonoFontPreference.SYSTEM -> strings.hubSettingsFontSystemMono
            MonoFontPreference.MAPLE -> strings.hubSettingsFontMaple
            MonoFontPreference.JET_BRAINS -> strings.hubSettingsFontJetBrains
        }
    }) { model.save { setMonoFont(it) } }
    if (failed) Text(strings.commonSaveFailedRetry)
}

@Composable
private fun <T> ChoiceRow(tag: String, title: String, strings: L10n, current: T, values: List<T>,
                          saving: Boolean, label: (T) -> String, choose: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    DshSettingsValueRow(title, label(current), Modifier.testTag("choice-$tag"),
        enabled = !saving, onClick = { expanded = true })
    if (expanded) AlertDialog(
        onDismissRequest = { expanded = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                values.forEachIndexed { index, option ->
                    DshSettingsRow(
                        title = label(option),
                        modifier = Modifier.testTag("option-$tag-$index"),
                        trailing = { RadioButton(option == current, onClick = null) },
                        showChevron = false,
                        onClick = { expanded = false; choose(option) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { expanded = false }) { Text(strings.commonCancel) } },
    )
}
