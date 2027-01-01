package io.github.kouzakiumi.dsh_pocket.shell

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.*

internal object LocalThemePicker : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

private fun wallpaperSeed(context: Context, active: Boolean): Int? = runCatching {
    when {
        Build.VERSION.SDK_INT >= 31 -> context.getColor(android.R.color.system_accent1_500)
        // 2.3.26 let older phones opt in. Keep an existing selection usable until it is switched off.
        active && Build.VERSION.SDK_INT >= 27 -> WallpaperManager.getInstance(context)
            .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb()
        else -> null
    }
}.getOrNull()

internal fun shellAccent(context: Context, snapshot: AppearanceSnapshot, pack: ThemePack?): DshAccent {
    if (pack != null) return DshAccent.fromThemePack(pack)
    if (snapshot.accentSource == AccentSourcePreference.CUSTOM) return DshAccent.derive(snapshot.accentCustomColor.toInt())
    if (snapshot.accentSource == AccentSourcePreference.WALLPAPER) {
        val rgb = wallpaperSeed(context, active = true)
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

internal fun accentLabel(strings: L10n, snapshot: AppearanceSnapshot): String = when (snapshot.accentSource) {
    AccentSourcePreference.CUSTOM -> strings.pluginsCustomColor
    AccentSourcePreference.WALLPAPER -> strings.pluginsFollowWallpaper
    AccentSourcePreference.PRESET -> accentPresets(strings)[snapshot.accentPresetId] ?: strings.shellAccentMist
}

@Composable
internal fun rememberWallpaperSeed(active: Boolean): Int? {
    val context = LocalContext.current
    return remember(context, active) { wallpaperSeed(context, active) }
}

internal fun fontSampleDescriptor(tag: String, option: Any, pack: ThemePack?, loadedFonts: Map<String, String>): FontDescriptor? =
    when (tag) {
        "ui" -> when (option) {
            UiFontPreference.FOLLOW_THEME -> FontResolver.previewPackUi(pack, loadedFonts)
            UiFontPreference.SYSTEM -> FontDescriptor.SystemSans
            UiFontPreference.SOURCE_HAN -> FontDescriptor.Named(FontResolver.FAMILY_NOTO_SANS_SC)
            else -> null
        }
        "mono" -> when (option) {
            MonoFontPreference.FOLLOW_THEME -> FontResolver.previewPackMono(pack, loadedFonts)
            MonoFontPreference.JET_BRAINS -> FontDescriptor.Named(FontResolver.FAMILY_JETBRAINS_MONO)
            MonoFontPreference.MAPLE -> FontDescriptor.Named(FontResolver.FAMILY_MAPLE_MONO_NF)
            MonoFontPreference.SYSTEM -> FontDescriptor.SystemMono
            else -> null
        }
        else -> null
    }

private const val FONT_SAMPLE_TEXT = "Ag 永 01"

@Composable
internal fun FontChoiceRows(model: ShellModel, snapshot: AppearanceSnapshot, strings: L10n, saving: Boolean) {
    val style = DshThemeTokens.style
    val context = LocalContext.current
    val packFolder = style.pack?.folderPath
    ChoiceRow("ui", strings.hubSettingsUiFont, strings, snapshot.uiFont, UiFontPreference.entries, saving, {
        when (it) {
            UiFontPreference.FOLLOW_THEME -> strings.hubSettingsFontFollowTheme
            UiFontPreference.SYSTEM -> strings.commonFollowSystem
            UiFontPreference.SOURCE_HAN -> strings.hubSettingsFontSourceHan
        }
    }, sampleFamily = { option ->
        fontSampleDescriptor("ui", option, style.pack, style.loadedFonts)
            ?.let { d -> DshBundledFontLoader.resolveComposeFamily(d, style.fontFamilies, context.assets, packFolder) }
    }) { model.save { setUiFont(it) } }
    ChoiceRow("mono", strings.hubSettingsMonoFont, strings, snapshot.monoFont, MonoFontPreference.entries, saving, {
        when (it) {
            MonoFontPreference.FOLLOW_THEME -> strings.hubSettingsFontFollowTheme
            MonoFontPreference.SYSTEM -> strings.hubSettingsFontSystemMono
            MonoFontPreference.MAPLE -> strings.hubSettingsFontMaple
            MonoFontPreference.JET_BRAINS -> strings.hubSettingsFontJetBrains
        }
    }, sampleFamily = { option ->
        fontSampleDescriptor("mono", option, style.pack, style.loadedFonts)
            ?.let { d -> DshBundledFontLoader.resolveComposeFamily(d, style.fontFamilies, context.assets, packFolder) }
    }) { model.save { setMonoFont(it) } }
}

@Composable
internal fun AppearanceChoices(
    model: ShellModel, snapshot: AppearanceSnapshot, pack: ThemePack?, strings: L10n, showLanguage: Boolean = true,
) {
    val saving by model.saving.collectAsState()
    val failed by model.saveFailed.collectAsState()
    if (showLanguage) ChoiceRow("language", strings.engineLanguageTitle, strings, snapshot.language,
        AppLanguagePreference.entries, saving, { it.displayName(strings) }) { model.save { setLanguage(it) } }
    val wallpaper = rememberWallpaperSeed(snapshot.accentSource == AccentSourcePreference.WALLPAPER)
    AccentPalette(strings, snapshot, wallpaper, saving) { source, preset, color ->
        model.save { chooseAccent(source, preset, color) }
    }
    FontChoiceRows(model, snapshot, strings, saving)
    Column(settingFocus("pluginsFeatureIcons")) {
        TileStylePicker(strings, LocalFeatureTileStyle.current, !saving) {
            model.change { tileStyle(it) }
        }
    }
    ThemePacksSection(model, pack, strings, saving)
    if (failed) ShellSaveErrorBanner(strings, saving, model::retrySave)
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun <T> ChoiceRow(tag: String, title: String, strings: L10n, current: T, values: List<T>,
                          saving: Boolean, label: (T) -> String, sampleFamily: ((T) -> FontFamily?)? = null, choose: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val focus = when (tag) {
        "ui" -> settingFocus("hubSettingsUiFont")
        "mono" -> settingFocus("hubSettingsMonoFont")
        "refresh" -> settingFocus("performanceRefresh")
        else -> Modifier
    }
    DshSettingsValueRow(title, label(current), focus.testTag("choice-$tag"),
        enabled = !saving, onClick = { expanded = true })
    if (expanded && sampleFamily != null) {
        DshBottomSheet(onDismissRequest = { expanded = false }, title = title, modifier = Modifier.testTag("font-sheet-$tag")) {
            DshSheetGroup {
                Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()).selectableGroup()) {
                    values.forEachIndexed { index, option ->
                        val isSelected = option == current
                        val family = sampleFamily(option)
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = !saving) { expanded = false; choose(option) }
                                .semantics { selected = isSelected }
                                .testTag("option-$tag-$index")
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(label(option), fontFamily = family, style = MaterialTheme.typography.bodyLarge)
                                Text(FONT_SAMPLE_TEXT, fontFamily = family, style = MaterialTheme.typography.bodySmall,
                                    color = DshThemeTokens.colors.textTertiary)
                            }
                            DshGlyph(
                                if (isSelected) 0xe053 else 0xe054,
                                size = 20,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else DshThemeTokens.colors.textTertiary,
                            )
                        }
                    }
                }
            }
        }
    } else if (expanded) AlertDialog(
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
