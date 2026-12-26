package io.github.kouzakiumi.dsh_pocket.shell

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private object LocalThemePicker : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

internal fun shellAccent(context: Context, snapshot: AppearanceSnapshot, pack: ThemePack?): DshAccent {
    if (pack != null) return DshAccent.fromThemePack(pack)
    if (snapshot.accentSource == AccentSourcePreference.CUSTOM) return DshAccent.derive(snapshot.accentCustomColor.toInt())
    if (snapshot.accentSource == AccentSourcePreference.WALLPAPER) {
        val rgb = runCatching {
            when {
                Build.VERSION.SDK_INT >= 31 -> context.getColor(android.R.color.system_accent1_600)
                Build.VERSION.SDK_INT >= 27 -> WallpaperManager.getInstance(context)
                    .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb()
                else -> null
            }
        }.getOrNull()
        if (rgb != null) return DshAccent.derive(rgb)
    }
    return DshAccent.preset(snapshot.accentPresetId)
}

internal fun AppLanguagePreference.displayName(strings: L10n): String = when (this) {
    AppLanguagePreference.SYSTEM -> strings.localeSystem
    AppLanguagePreference.ZH -> strings.localeZh
    AppLanguagePreference.EN -> strings.localeEn
    AppLanguagePreference.JA -> strings.localeJa
    AppLanguagePreference.RU -> strings.localeRu
    AppLanguagePreference.ES -> strings.localeEs
    AppLanguagePreference.KO -> strings.localeKo
}

internal fun accentPresets(strings: L10n) = mapOf(
        "mist" to strings.shellAccentMist, "daiqing" to strings.shellAccentDaiqing,
        "dusk" to strings.shellAccentDusk, "turquoise" to strings.shellAccentTurquoise,
        "amber" to strings.shellAccentAmber, "graphite" to strings.shellAccentGraphite,
    )

@Composable
internal fun AppearanceChoices(
    model: ShellModel, snapshot: AppearanceSnapshot, pack: ThemePack?, strings: L10n, showLanguage: Boolean = true,
) {
    val saving by model.saving.collectAsState()
    val failed by model.saveFailed.collectAsState()
    if (showLanguage) ChoiceRow("language", strings.engineLanguageTitle, strings, snapshot.language,
        AppLanguagePreference.entries, saving, { it.displayName(strings) }) { model.save { setLanguage(it) } }
    val installed by produceState<List<ThemePack>>(emptyList(), model, pack?.id) {
        value = withContext(Dispatchers.IO) { model.installedThemes() }
    }
    ChoiceRow("pack", strings.engineFieldTheme, strings, pack,
        listOf(null) + ThemePack.BUILT_INS + installed, saving,
        { it?.displayName(strings.locale.tag) ?: strings.commonDefault }) { model.save { setThemePack(it?.id) } }
    val picker = rememberLauncherForActivityResult(LocalThemePicker) { uri ->
        if (uri != null) model.importTheme(uri)
    }
    var pickerFailed by remember { mutableStateOf(false) }
    DshSettingsRow(strings.pluginsImportLocal, subtitle = strings.pluginsWorkshopKindTheme + " · ZIP",
        enabled = !saving, onClick = {
            pickerFailed = runCatching {
                picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            }.isFailure
        })
    if (pickerFailed) Text(strings.dsImportFailed)
    val presets = accentPresets(strings)
    if (pack == null) {
        fun AppearancePrefs.selectAccent(source: AccentSourcePreference): Boolean =
            setAccentSource(source) && (snapshot.themePackId == null || setThemePack(null))
        val choices = presets + ("custom" to strings.phoneAccentCustom) +
            if (Build.VERSION.SDK_INT >= 27) mapOf("wallpaper" to strings.pluginsFollowWallpaper) else emptyMap()
        val current = if (snapshot.accentSource == AccentSourcePreference.PRESET) snapshot.accentPresetId
            else snapshot.accentSource.wireValue
        var editing by remember { mutableStateOf(false) }
        ChoiceRow("accent", strings.shellAccentColor, strings, current, choices.keys.toList(), saving,
            { choices[it] ?: strings.phoneAccentCustom }) { id ->
            when (id) {
                "custom" -> editing = true
                "wallpaper" -> model.save { selectAccent(AccentSourcePreference.WALLPAPER) }
                else -> model.save { setAccentPreset(id) && selectAccent(AccentSourcePreference.PRESET) }
            }
        }
        if (editing) {
            var hex by remember { mutableStateOf("%06X".format(snapshot.accentCustomColor and 0xffffffL)) }
            val rgb = hex.takeIf { it.matches(Regex("[0-9a-fA-F]{6}")) }?.toLongOrNull(16)
            AlertDialog(onDismissRequest = { editing = false },
                title = { Text(strings.shellAccentColor) },
                text = {
                    OutlinedTextField(hex, { hex = it.trim().removePrefix("#").take(6) },
                        singleLine = true, prefix = { Text("#") }, isError = rgb == null)
                },
                confirmButton = { TextButton(enabled = rgb != null, onClick = {
                    if (rgb != null) {
                        editing = false
                        model.save { setAccentCustomColor(rgb or 0xff000000L) && selectAccent(AccentSourcePreference.CUSTOM) }
                    }
                }) { Text(strings.commonSave) } },
                dismissButton = { TextButton(onClick = { editing = false }) { Text(strings.commonCancel) } },
            )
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
internal fun <T> ChoiceRow(tag: String, title: String, strings: L10n, current: T, values: List<T>,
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
