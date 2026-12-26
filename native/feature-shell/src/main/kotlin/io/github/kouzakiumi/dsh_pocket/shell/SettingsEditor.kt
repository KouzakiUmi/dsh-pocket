package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.AppLanguagePreference

internal fun chatSizeLabel(scale: Float) = (scale * 16f).toString().removeSuffix(".0")

internal fun parseChatSize(input: String): Double? {
    val text = input.trim()
    if (!text.matches(Regex("[0-9]+(?:[.][0-9]+)?"))) return null
    return text.toDoubleOrNull()?.takeIf { it in 8.0..32.0 }
}

/** Kept above the settings list so opening the IME can never evict a live editor. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsEditor(
    target: ShellPage, strings: L10n, model: ShellModel, config: ShellConfiguration, dismiss: () -> Unit,
) {
    val saving by model.saving.collectAsState()
    DshBottomSheet(onDismissRequest = dismiss, title = target.title(strings)) {
        when (target) {
            ShellPage.Language -> Column(
                Modifier.heightIn(max = LocalConfiguration.current.screenHeightDp.dp * 0.62f)
                    .verticalScroll(rememberScrollState()).selectableGroup().padding(bottom = 16.dp),
            ) {
                DshSettingsSection {
                    AppLanguagePreference.entries.forEachIndexed { index, language ->
                        val selected = config.appearance.language == language
                        if (index != 0) DshSettingsDivider()
                        DshSettingsRow(
                            language.displayName(strings),
                            modifier = Modifier.testTag("option-language-$index").selectable(
                                selected, enabled = !saving, role = Role.RadioButton,
                                onClick = {
                                    if (!selected) model.save { setLanguage(language) }
                                    dismiss()
                                },
                            ),
                            trailing = if (!selected) null else ({
                                ChatGlyph(0xe02f, size = 20, color = MaterialTheme.colorScheme.primary)
                            }),
                        )
                    }
                }
            }
            ShellPage.ChatTextSize -> ChatSizeEditor(strings, config.options.chat.textScale, saving, dismiss) { points ->
                model.change { textSize(points) }
                dismiss()
            }
            else -> Unit
        }
    }
}

@Composable
private fun ChatSizeEditor(strings: L10n, scale: Float, saving: Boolean, dismiss: () -> Unit, save: (Double) -> Unit) {
    val focus = remember { FocusRequester() }
    fun selected(label: String) = TextFieldValue(label, selection = TextRange(0, label.length))
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(selected(chatSizeLabel(scale))) }
    val points = parseChatSize(input.text)
    Column(
        Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = input, onValueChange = { input = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("chat-text-size"),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            supportingText = { Text(strings.numberRange("8", "32")) }, isError = points == null,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(strings.chatPreview, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = { input = selected("16") }) { Text(strings.remoteRestoreDefault) }
        }
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Text(strings.viewEmptySubtitle, Modifier.fillMaxWidth().padding(16.dp),
                fontSize = (points?.toFloat() ?: scale * 16f).sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = dismiss, modifier = Modifier.weight(1f)) { Text(strings.commonCancel) }
            Button(
                enabled = points != null && !saving, onClick = { points?.let(save) },
                modifier = Modifier.weight(1f).testTag("save-chat-text-size"),
            ) { Text(strings.commonSave) }
        }
    }
    LaunchedEffect(focus) { focus.requestFocus() }
}
