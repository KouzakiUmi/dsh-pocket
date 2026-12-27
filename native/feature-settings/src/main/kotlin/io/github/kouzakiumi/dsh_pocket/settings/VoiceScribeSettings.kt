package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

@Composable
internal fun VoiceScribeSettings(
    carrier: DshCarrier, entryId: String, strings: L10n, current: () -> Boolean, onBack: () -> Unit,
) = key(PresetOwnerKey(carrier), entryId) {
    val active by rememberUpdatedState(current)
    val controller = remember {
        if (carrier is HttpWsCarrier && entryId.isNotBlank()) {
            ScribeController(DirectScribeTransport(carrier, entryId)) { active() }
        } else null
    }
    VoiceScribePage(controller, strings, current(), carrier.kind == "relay", onBack)
}

private class ScribeEdit(val shown: ScribeData, val field: ScribeField) {
    val input = EngineField(
        listOf(field.wire),
        EngineSpec(EngineKind.Text,
            role = if (field == ScribeField.Prompt) "textarea" else null,
            max = if (field == ScribeField.Prompt) 8000.toBigDecimal() else null),
        current = JsonPrimitive(shown.value(field)), inherited = null,
        user = JsonPrimitive(shown.value(field)).takeIf { shown.value(field).isNotEmpty() },
    )
}

@Composable
internal fun VoiceScribePage(
    controller: ScribeController?, s: L10n, active: Boolean, relay: Boolean, onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var editor by remember(controller) { mutableStateOf<ScribeEdit?>(null) }
    BackHandler(onBack = onBack)
    DisposableEffect(controller) { onDispose { controller?.invalidate() } }
    LaunchedEffect(controller, active) {
        if (!active) {
            controller?.invalidate()
            editor = null
        } else controller?.refresh()
    }
    val changed = !active || controller?.retired == true
    val data = controller?.data
    val busy = controller?.saving == true || controller?.loading == true
    val enabled = !changed && !busy && controller != null && editor == null
    val message = when (controller?.error) {
        ScribeError.Read -> s.voiceScribeReadFailed
        ScribeError.Readback -> s.voiceScribeSavedReadFailed
        ScribeError.Write -> s.voiceScribeSaveUnconfirmed
        null -> null
    }
    fun refresh() {
        if (enabled) scope.launch { controller?.refresh() }
    }
    fun title(field: ScribeField) = if (field == ScribeField.Prompt) s.voiceScribePolishPrompt else s.voiceScribeLanguage
    DshSettingsScaffold(
        title = s.voiceScribeTitle, onNavigateBack = onBack, backContentDescription = s.commonBack,
        modifier = Modifier.testTag("voice-scribe-settings"),
        actions = {
            if (controller != null) TextButton(::refresh, Modifier.testTag("scribe-refresh"), enabled = enabled) {
                Text(s.voiceScribeRefresh)
            }
        },
    ) {
        when {
            changed -> item { Text(s.voiceScribeHostChanged, Modifier.padding(16.dp)) }
            controller == null -> item {
                Text(if (relay) s.webRelayUnavailable else s.voiceScribeUnsupported, Modifier.padding(16.dp))
            }
            data == null && message != null -> item {
                Column(Modifier.padding(16.dp)) {
                    Text(message)
                    TextButton(::refresh, enabled = enabled) { Text(s.commonRetry) }
                }
            }
            data == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else -> {
                if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                item {
                    DshSettingsSection(footer = message) {
                        for (field in ScribeField.entries) {
                            val fallback = if (field == ScribeField.Prompt) s.voiceScribeBuiltInPrompt else s.voiceScribePluginDefault
                            DshSettingsRow(title(field), Modifier.testTag("scribe-" + field.wire),
                                value = data.value(field).ifEmpty { fallback }, enabled = enabled,
                                onClick = { if (enabled && data === controller.data) editor = ScribeEdit(data, field) })
                        }
                    }
                }
                if (data.providers.isNotEmpty()) item {
                    DshSettingsSection(title = s.voiceScribeProviders) {
                        for (provider in data.providers) DshSettingsRow(provider.model, subtitle = listOfNotNull(
                            provider.host, if (provider.hasKey) s.voiceScribeKeySet else s.voiceScribeNoKey,
                        ).joinToString(" · "))
                    }
                }
                item {
                    DshSettingsSection(title = s.voiceScribeHotwords) {
                        DshSettingsRow(s.voiceScribeHotwordRules(data.rules), danger = data.hotwordsError.isNotEmpty(),
                            subtitle = data.hotwordsError.ifEmpty { data.path }.ifBlank { null })
                    }
                }
            }
        }
    }
    val edit = editor
    if (!changed && controller != null && edit != null) {
        EngineValueEditor(
            s, edit.input, title(edit.field), busy,
            failure = EngineIssue.Unconfirmed.takeIf { controller.error == ScribeError.Write },
            onDismiss = { editor = null },
            onSubmit = { value ->
                if (editor === edit && !busy) scope.launch {
                    if (editor === edit && controller.save(edit.shown, edit.field, value.presetString().orEmpty())) {
                        if (editor === edit) editor = null
                    }
                }
            },
        )
    }
}
