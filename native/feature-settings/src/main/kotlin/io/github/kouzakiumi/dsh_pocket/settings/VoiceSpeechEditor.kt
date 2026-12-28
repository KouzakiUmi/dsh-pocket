package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.*

/** No field or API credential here is saved to an Activity bundle. */
@Composable
internal fun VoiceSpeechEditor(
    s: L10n, routes: SpeechRoutes, initial: SpeechPreset?, current: () -> Boolean,
    dismiss: () -> Unit, saved: () -> Unit,
): Unit = with(s) {
    val scope = rememberCoroutineScope()
    val owns by rememberUpdatedState(current)
    var preset by remember { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var original by remember(preset) { mutableStateOf<VoiceSpeechRoute?>(null) }
    var hasKey by remember(preset) { mutableStateOf(false) }
    var failure by remember(preset) { mutableStateOf(false) }
    var route by remember(preset) { mutableStateOf(VoiceSpeechRoute(preset)) }
    var replacement by remember(preset, route.url, route.post) { mutableStateOf("") }
    var clear by remember(preset, route.url, route.post) { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    val chosen = preset
    val keep = hasKey && original?.sameService(route) == true && !clear
    val valid = original != null && route.valid() &&
        (keep && replacement.isBlank() || route.validSecret(replacement.trim()))
    LaunchedEffect(chosen, generation) {
        try {
            val (previous, stored) = routes.editor(chosen)
            original = previous
            route = previous
            hasKey = stored
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failure = true }
    }
    fun apply() {
        if (!owns() || !valid || busy) return
        busy = true
        failure = false
        scope.launch {
            try {
                if (!owns()) return@launch
                routes.save(route, if (keep && replacement.isBlank()) null else replacement)
                if (owns()) saved()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) { failure = true }
            finally { busy = false }
        }
    }

    AlertDialog(properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text(if (chosen == null) speechVoiceRequest else speechVoiceService) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (chosen != null) {
                    FormGroupSection(title = speechVoiceSource, tag = "voice-group-source") {
                        for (option in SpeechPreset.entries) {
                            DshSettingsRow(option.label, Modifier.testTag("voice-preset-" + option.name),
                                trailing = { RadioButton(option == chosen, onClick = null) },
                                enabled = !busy, onClick = { preset = option })
                        }
                    }
                }
                when {
                    failure && original == null -> TextButton(onClick = { failure = false; generation++ }) { Text(commonRetry) }
                    original == null -> LinearProgressIndicator()
                    else -> {
                        if (chosen == null) {
                            FormGroupSection(title = speechVoiceService, tag = "voice-group-service") {
                                OutlinedTextField(route.url, { route = route.copy(url = it.take(2048)) },
                                    Modifier.testTag("voice-custom-url"), singleLine = true, enabled = !busy,
                                    label = { Text(speechVoiceUrl) }, supportingText = { Text(speechVoiceUrlHelper("{text}")) },
                                    isError = route.url.isNotBlank() && runCatching { route.destination() }.isFailure)
                                Text(speechVoiceMethod)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (post in listOf(true, false)) {
                                        val method = if (post) "POST" else "GET"
                                        FilterChip(route.post == post, { route = route.copy(post = post) },
                                            { Text(method) }, Modifier.testTag("voice-custom-" + method), enabled = !busy)
                                    }
                                }
                            }
                        }
                        FormGroupSection(title = agentAccountViaKey, tag = "voice-group-credentials") {
                            OutlinedTextField(replacement, { replacement = it.take(if (chosen != null) 4096 else 8192) },
                                Modifier.testTag("voice-route-key"), singleLine = chosen != null, enabled = !busy && !clear,
                                label = { Text(if (chosen != null) mediaSettingsApiKey else speechVoiceHeaders) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                visualTransformation = PasswordVisualTransformation(),
                                supportingText = { Text(when {
                                    keep -> engineProviderKeepStoredKey
                                    chosen != null -> speechVoiceKeyWhere(chosen.site)
                                    else -> speechVoiceHeadersHelper
                                }) })
                            if (chosen == null && hasKey && original?.sameService(route) == true) {
                                DshSettingsSwitchRow("$commonClear · $speechVoiceHeaders", clear,
                                    { clear = it; replacement = "" }, enabled = !busy)
                            }
                        }
                        if (chosen != null) {
                            FormGroupSection(title = null, tag = "voice-group-voice") {
                                OutlinedTextField(route.voice, { route = route.copy(voice = it.take(256)) },
                                    Modifier.testTag("voice-preset-name"), singleLine = true, enabled = !busy,
                                    label = { Text(speechVoiceVoice) }, supportingText = { Text(speechVoiceVoiceCustomHelper) })
                                Text(speechVoicePresetVoice)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    for (voice in chosen.choices) {
                                        val label = when (voice) {
                                            in chosen.female -> "$voice · $speechVoiceFemale"
                                            in chosen.male -> "$voice · $speechVoiceMale"
                                            else -> voice
                                        }
                                        FilterChip(route.voice == voice, { route = route.copy(voice = voice) },
                                            { Text(label) }, Modifier.testTag("voice-choice-$voice"), enabled = !busy)
                                    }
                                }
                                if (chosen.styled) OutlinedTextField(route.style, { route = route.copy(style = it.take(2048)) },
                                    Modifier.testTag("voice-preset-style"), enabled = !busy,
                                    label = { Text(speechVoiceStyle) }, supportingText = { Text(speechVoiceStyleHelper) })
                            }
                        } else {
                            FormGroupSection(title = null, tag = "voice-group-request") {
                                if (route.post) OutlinedTextField(route.body, { route = route.copy(body = it.take(16_384)) },
                                    Modifier.testTag("voice-custom-body"), enabled = !busy, minLines = 3,
                                    label = { Text(speechVoiceBody) }, supportingText = { Text(speechVoiceBodyHelper("{text}")) })
                                OutlinedTextField(route.field, { route = route.copy(field = it.take(256)) },
                                    Modifier.testTag("voice-custom-field"), singleLine = true, enabled = !busy,
                                    label = { Text(speechVoiceField) }, supportingText = { Text(speechVoiceFieldHelper) })
                            }
                        }
                    }
                }
                Text(speechVoicePrivacy, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            if (failure) Text(commonSaveFailedRetry, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = ::apply, enabled = valid && !busy, modifier = Modifier.testTag("voice-route-save")) {
                Text(commonSave)
            }
        },
        dismissButton = { TextButton(onClick = dismiss, enabled = !busy) { Text(commonCancel) } })
}
