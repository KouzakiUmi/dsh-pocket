package io.github.kouzakiumi.dsh_pocket.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.*

internal const val INPUT_KEY = "voice_recognition_mode"
internal const val CALL_KEY = "speech_call_v1"
internal const val OUTPUT_KEY = "speech_voice_v1"

/** Read the saved preference on IO. A relay engine choice only belongs to its live carrier. */
fun readVoiceModeLabel(strings: L10n, prefs: PrefsStore, remote: DshCarrier?): String? =
    strings.voiceModeLabel(voiceSelection.resolve(prefs.string(INPUT_KEY), remote))

internal fun L10n.voiceModeLabel(mode: String): String? = when (mode) {
    "auto" -> voiceModeAuto
    "system" -> voiceModeSystem
    "deepseek" -> voiceModeDeepseek
    "engine" -> voiceModeEngine
    "cloud" -> voiceModeCloud
    else -> null
}

private fun record(raw: String?) = if (raw == null) JsonObject(emptyMap()) else Json.parseToJsonElement(raw).jsonObject
internal fun voiceSource(raw: String?) = record(raw)["source"]?.jsonPrimitive?.content ?: "system"
internal fun deepSeekVoice(raw: String?) = if (record(raw)["deepseekVoice"] == JsonPrimitive("tide")) "tide" else "stella"
internal fun callButtonEnabled(raw: String?) = record(raw)["showInChatHeader"] == JsonPrimitive(true)
internal fun callPause(raw: String?) = record(raw)["pause"]?.jsonPrimitive?.content ?: "normal"
internal fun editVoiceField(raw: String?, field: String, value: JsonPrimitive) =
    JsonObject(record(raw) + (field to value)).toString()

@Composable
fun VoiceSettings(strings: L10n, initialPage: String?, localCarrier: DshCarrier?, onBack: () -> Unit) =
    VoiceSettings(strings, initialPage, localCarrier, remoteCarrier = null, onBack = onBack)

@Composable
fun VoiceSettings(
    strings: L10n,
    initialPage: String? = null,
    localCarrier: DshCarrier? = null,
    remoteCarrier: DshCarrier? = null,
    account: VoiceAccount? = null,
    current: () -> Boolean = { true },
    onBack: () -> Unit,
): Unit = with(strings) {
    val context = LocalContext.current
    val prefs = remember(context) { FlutterSharedPrefsStore(context) }
    val scope = rememberCoroutineScope()
    val owns by rememberUpdatedState(current)
    val host = localCarrier ?: remoteCarrier?.takeIf { it.kind == "remote-relay" }
    val model = LocalVoiceModel.current?.takeIf { it.owns(localCarrier) }
    val relay = localCarrier == null && host != null
    val profiles = remember(context) { VoiceProfiles(context) }
    var deepVoice by remember { mutableStateOf("stella") }
    var reading by rememberSaveable(initialPage) { mutableStateOf(initialPage == "voice-reading") }
    var visible by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf<String?>(null) }
    var source by remember { mutableStateOf<String?>(null) }
    var choices by remember { mutableStateOf(CallChoices()) }
    var showBackdrop by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var cloudEditor by remember(host, reading, visible) { mutableStateOf(false) }
    var speechEditor by remember(host, reading, visible) { mutableStateOf<String?>(null) }
    var preset by remember { mutableStateOf(SpeechPreset.mimo) }
    var previewed by remember(host, reading, visible, revision) { mutableStateOf(false) }
    var catalog by remember(host) { mutableStateOf<VoiceCatalog?>(null) }
    var request by remember(host, visible) { mutableStateOf<VoiceProvider?>(null) }
    val player = rememberVoiceSession(strings, prefs, localCarrier, remoteCarrier, account, current, onDraft = {}, onError = { error = it })
    fun back() {
        player.stopReading()
        if (reading && initialPage != "voice-reading") reading = false else onBack()
    }
    BackHandler { back() }
    LifecycleResumeEffect(context) {
        visible = true
        onPauseOrDispose { visible = false }
    }
    LaunchedEffect(model, visible, reading) {
        if (model != null && visible && !reading) {
            model.refresh()
            model.state.map { it.phase }.distinctUntilChanged().collect { phase ->
                if (phase == EngineVoicePhase.Ready || phase == EngineVoicePhase.Absent) revision++
            }
        }
    }
    LaunchedEffect(visible, revision, reading, host) {
        if (!visible || !owns()) return@LaunchedEffect
        try {
            val saved = withContext(Dispatchers.IO) {
                Triple(prefs.string(INPUT_KEY) ?: "auto", prefs.string(OUTPUT_KEY), CallChoices.parse(prefs.string(CALL_KEY)))
            }
            mode = voiceSelection.resolve(saved.first, remoteCarrier)
            source = voiceSource(saved.second)
            deepVoice = deepSeekVoice(saved.second)
            val selected = record(saved.second)["preset"]?.jsonPrimitive?.content
            preset = SpeechPreset.entries.firstOrNull { it.name == selected } ?: SpeechPreset.mimo
            choices = saved.third
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            error = voiceSettingsFailed
            return@LaunchedEffect
        }
        if (!reading && host != null && owns()) {
            try {
                do {
                    if (!owns()) return@LaunchedEffect
                    val latest = host.voiceCatalog(relay)
                    if (!owns()) return@LaunchedEffect
                    catalog = latest
                    val preparing = latest.providers.any { it.preparing && (model == null || it.id != engineVoiceProvider) }
                    if (preparing) delay(2000)
                } while (preparing)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                catalog = null
            }
        }
    }

    fun save(action: suspend () -> Unit) {
        if (busy || !visible || !owns()) return
        player.stopReading()
        busy = true
        error = null
        scope.launch {
            try {
                if (!owns()) return@launch
                withContext(Dispatchers.IO) { action() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                error = commonSaveFailedRetry
            } finally {
                busy = false
                revision++
            }
        }
    }
    fun field(key: String, name: String, value: JsonPrimitive) = save {
        check(prefs.putString(key, editVoiceField(prefs.string(key), name, value)))
    }
    fun systemSettings(intent: Intent) {
        try { context.startActivity(intent) } catch (_: RuntimeException) { error = voiceSettingsFailed }
    }

    val enabled = !busy && visible && mode != null && owns()
    key(reading) {
        DshSettingsScaffold(if (reading) speechVoiceTitle else voiceSettingsTitle,
            Modifier.testTag(if (reading) "voice-reading" else "voice"), ::back, commonBack) {
            error?.let { message ->
                item("error") { DshSettingsSection { DshSettingsRow(message, subtitle = commonRetry, danger = true,
                    onClick = { error = null; revision++ }) } }
            }
            if (reading) {
                item("source") {
                    DshSettingsSection(title = speechVoiceSource) {
                        VoiceChoice(speechVoiceDeepseek, speechVoiceDeepseekHint, source == "deepseek", enabled) {
                            field(OUTPUT_KEY, "source", JsonPrimitive("deepseek"))
                        }
                        VoiceChoice(speechVoiceSystem, speechVoiceSystemHint, source == "system", enabled) {
                            field(OUTPUT_KEY, "source", JsonPrimitive("system"))
                        }
                        for ((id, title, detail) in listOf(
                            Triple("preset", speechVoicePreset, speechVoicePresetHint),
                            Triple("openai", speechVoiceOpenai, speechVoiceOpenaiHint),
                            Triple("custom", speechVoiceCustom, speechVoiceCustomHint),
                        )) {
                            DshSettingsRow(title, Modifier.testTag("voice-source-$id"), subtitle = detail,
                                trailing = { RadioButton(id == source, onClick = null, enabled = enabled) },
                                enabled = enabled, onClick = {
                                    player.stopReading()
                                    if (id == "openai") cloudEditor = true else speechEditor = id
                                })
                        }
                    }
                    if (source == "system" || source == "deepseek") {
                        Spacer(Modifier.height(DshSpace.lg))
                        DshSettingsSection(
                            title = speechVoiceVoice, footer = speechVoiceDeepseekFooter.takeIf { source == "deepseek" },
                        ) {
                            if (source == "system") DshSettingsRow(speechVoiceVoice, subtitle = commonSettings,
                                onClick = { systemSettings(Intent("com.android.settings.TTS_SETTINGS")) })
                            if (source == "deepseek") {
                                VoiceChoice(speechVoiceStella, null, deepVoice == "stella", enabled) {
                                    field(OUTPUT_KEY, "deepseekVoice", JsonPrimitive("stella"))
                                }
                                VoiceChoice(speechVoiceTide, null, deepVoice == "tide", enabled) {
                                    field(OUTPUT_KEY, "deepseekVoice", JsonPrimitive("tide"))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(DshSpace.lg))
                    DshSettingsSection(footer = speechVoicePrivacy.takeUnless { source == "system" }) {
                        DshSettingsRow(if (player.reading) speechReadAloudStop else speechVoicePreview,
                            Modifier.testTag("voice-preview"), enabled = enabled && source != null,
                            subtitle = when {
                                player.reading -> speechVoicePreviewing
                                previewed -> speechVoicePreviewOk
                                source == "preset" -> preset.label
                                else -> null
                            },
                            onClick = {
                                error = null
                                previewed = false
                                if (player.reading) player.stopReading() else player.preview(speechVoiceHello) { previewed = true }
                            })
                    }
                }
            } else {
                item("reading") {
                    DshSettingsSection(title = speechReadSection, footer = speechReadFooter) {
                        DshSettingsRow(speechVoiceTitle, Modifier.testTag("voice-reading-link"),
                            subtitle = when (source) {
                                "system" -> speechVoiceSystem
                                "deepseek" -> if (deepVoice == "stella") speechVoiceStellaShort else speechVoiceTideShort
                                "preset" -> preset.label
                                "custom" -> speechVoiceCustom
                                "openai" -> speechVoiceOpenai
                                else -> null
                            }, onClick = { reading = true })
                    }
                }
                item("mode") {
                    DshSettingsSection(title = voiceModeSection) {
                        for (choice in listOf("auto", "deepseek", "system", "engine")) {
                            val title = checkNotNull(voiceModeLabel(choice))
                            val detail = when (choice) {
                                "system" -> voiceModeSystemHint
                                "deepseek" -> voiceModeDeepseekHint
                                "engine" -> if (relay) voiceRemoteHint else voiceModeEngineHint
                                else -> voiceModeAutoHint
                            }
                            VoiceChoice(title, detail, choice == mode, enabled && (choice != "engine" || catalog?.usable == true)) {
                                if (choice == "engine" && relay) {
                                    if (owns()) {
                                        voiceSelection.select(host)
                                        mode = choice
                                    }
                                } else save {
                                    check(prefs.putString(INPUT_KEY, choice))
                                    if (owns()) voiceSelection.select(null)
                                }
                            }
                        }
                        DshSettingsRow(voiceModeCloud, subtitle = voiceModeCloudHint,
                            value = if (mode == "cloud") commonDefault else null, enabled = enabled,
                            onClick = { cloudEditor = true })
                        val allowed = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        DshSettingsRow(accessMicTitle, subtitle = if (allowed) phoneControlAllowed else chatVoicePermissionNeeded,
                            onClick = { systemSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null))) })
                        DshSettingsRow(voiceChooseSystem, onClick = { systemSettings(Intent("android.settings.VOICE_INPUT_SETTINGS")) })
                    }
                }
                val current = catalog
                if (model != null) item("voice-model") { VoiceEngineSettings(strings, model, enabled) }
                if (model == null && (current == null || current.providers.isEmpty())) item("catalog") {
                    DshSettingsSection(title = voiceModelSection) {
                        DshSettingsRow(if (relay) voiceRemoteUnavailable else if (host == null) voiceModelWaiting else voiceModelUnsupported,
                            subtitle = commonRetry, onClick = { revision++ })
                    }
                } else if (current != null) items(current.providers.filterNot { model != null && it.id == engineVoiceProvider },
                    key = { "voice-${it.id}" }, contentType = { "provider" }) { provider ->
                    DshSettingsSection(title = if (relay) "$voiceModelSection · $remotePathRelay" else voiceModelSection,
                        footer = if (relay) voiceRemoteFooter else null) {
                        val active = current.selected == provider.id && provider.ready
                        val action = when {
                            active -> voiceModelReady
                            provider.ready -> voiceRemoteUse
                            provider.phase == "cancelling" -> commonStopping
                            provider.phase == "unavailable" -> stateChatModelUnavailable
                            provider.preparing -> commonCancel
                            provider.phase == "failed" -> voiceModelRedownload
                            else -> voiceModelDownload
                        }
                        val location = if (provider.cloud) voiceRemoteCloud else if (relay) commonRemoteHost else null
                        DshSettingsRow(provider.name, subtitle = if (provider.preparing) voiceModelPreparing else location,
                            value = action, enabled = enabled && !active && provider.phase !in setOf("unavailable", "cancelling"), onClick = {
                                if (!provider.ready && !provider.preparing) request = provider
                                else save { checkNotNull(host).updateVoice(provider) }
                            })
                    }
                }
                if (context.applicationContext is VoicePlatform) {
                    item("live-words") { VoiceCaptionSettings(strings, enabled) }
                }
                item("call") {
                    DshSettingsSection(title = speechCallSection, footer = speechCallFooter) {
                        DshSettingsSwitchRow(speechCallBargeIn, choices.bargeIn,
                            { field(CALL_KEY, "bargeIn", JsonPrimitive(it)) }, subtitle = speechCallBargeInHint, enabled = enabled)
                        DshSettingsSwitchRow(speechCallSpoken, choices.spoken,
                            { field(CALL_KEY, "spoken", JsonPrimitive(it)) }, subtitle = speechCallSpokenHint, enabled = enabled)
                        DshSettingsSwitchRow(speechCallSpeaker, choices.speaker,
                            { field(CALL_KEY, "speaker", JsonPrimitive(it)) }, subtitle = speechCallSpeakerHint, enabled = enabled)
                        DshSettingsSwitchRow(speechCallCue, choices.cue,
                            { field(CALL_KEY, "cue", JsonPrimitive(it)) }, subtitle = speechCallCueHint, enabled = enabled)
                        DshSettingsSwitchRow(speechCallBackground, choices.background,
                            { field(CALL_KEY, "background", JsonPrimitive(it)) }, Modifier.testTag("call-background"),
                            subtitle = speechCallBackgroundHint, enabled = enabled)
                        DshSettingsSwitchRow(speechCallInHeader, player.showCallButton,
                            { field(CALL_KEY, "showInChatHeader", JsonPrimitive(it)) }, Modifier.testTag("voice-call-header"),
                            subtitle = speechCallInHeaderHint, enabled = enabled)
                        DshSettingsRow(speechBackdropTitle, value = if (choices.backdrop == "image") speechBackdropImage
                            else speechBackdropSea, enabled = enabled, onClick = { showBackdrop = true })
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            CallChoiceRow(speechCallPause, listOf("quick" to speechCallPauseQuick,
                                "normal" to speechCallPauseNormal, "patient" to speechCallPausePatient),
                                choices.pause, enabled) { field(CALL_KEY, "pause", JsonPrimitive(it)) }
                            Text(speechCallPauseHint, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
    if (showBackdrop) {
        LaunchedEffect(prefs) {
            prefs.changes(setOf(CALL_KEY)).collect {
                choices = withContext(Dispatchers.IO) { CallChoices.parse(prefs.string(CALL_KEY)) }
            }
        }
        VoiceCallSettings(strings, player, choices, {}, inCall = false) { showBackdrop = false; revision++ }
    }
    speechEditor?.let { id ->
        VoiceSpeechEditor(strings, profiles.speech, preset.takeIf { id == "preset" }, current = { owns() && visible },
            dismiss = { speechEditor = null }, saved = { speechEditor = null; revision++; error = null })
    }
    if (cloudEditor) VoiceProfileDialog(strings, profiles, input = !reading, onClose = { cloudEditor = false }) { profile, key ->
        cloudEditor = false
        save {
            profiles.save(profile, key)
            if (profile.input) {
                check(prefs.putString(INPUT_KEY, "cloud"))
                if (owns()) voiceSelection.select(null)
            }
            else check(prefs.putString(OUTPUT_KEY, editVoiceField(prefs.string(OUTPUT_KEY), "source", JsonPrimitive("openai"))))
        }
    }
    request?.let { selected ->
        DshConfirmDialog(voiceModelDownload, selected.name, voiceModelDownload, commonCancel, {
            request = null
            if (selected in catalog?.providers.orEmpty()) save { checkNotNull(host).updateVoice(selected) }
        }, { request = null })
    }
}

@Composable
private fun VoiceChoice(title: String, detail: String?, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    DshSettingsRow(title, subtitle = detail, enabled = enabled, onClick = { if (!selected) onClick() },
        trailing = { RadioButton(selected, onClick = null, enabled = enabled) })
}

@Composable
private fun VoiceProfileDialog(
    strings: L10n, profiles: VoiceProfiles, input: Boolean, onClose: () -> Unit,
    onSave: (VoiceProfile, String?) -> Unit,
): Unit = with(strings) {
    var saved by remember { mutableStateOf<VoiceProfile?>(null) }
    var hasKey by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(VoiceProfile(input, "", "")) }
    // Neither the typed credential nor an existing one enters saved instance state.
    var replacement by remember(draft.base) { mutableStateOf("") }
    var clear by remember(draft.base) { mutableStateOf(false) }
    val keep = hasKey && saved?.sameService(draft) == true
    LaunchedEffect(profiles, input) {
        try {
            val (value, stored) = profiles.editor(input)
            draft = value
            saved = value
            hasKey = stored
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) { failed = true }
    }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = onClose,
        title = { Text(if (input) voiceCloudSection else speechVoiceOpenai) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (failed) Text(voiceSettingsFailed)
                else if (saved == null) LinearProgressIndicator()
                else {
                    Text(if (input) voiceCloudFooter else speechVoicePrivacy)
                    val unsafe = draft.base.isNotBlank() && runCatching { draft.endpoint() }.isFailure
                    OutlinedTextField(draft.base, { draft = draft.copy(base = it.take(1024)) },
                        singleLine = true, isError = unsafe, label = { Text(speechVoiceBase) },
                        supportingText = { Text(if (unsafe) speechInsecure else if (input) voiceCloudBaseHelper else speechVoiceBaseHelper) })
                    OutlinedTextField(draft.model, { draft = draft.copy(model = it.take(256)) },
                        singleLine = true, label = { Text(speechVoiceModel) },
                        supportingText = { if (input) Text(voiceCloudModelHelper) })
                    if (!input) OutlinedTextField(draft.voice, { draft = draft.copy(voice = it.take(256)) },
                        singleLine = true, label = { Text(speechVoiceVoice) },
                        supportingText = { Text(speechVoiceVoiceHelper) })
                    if (!input) OutlinedTextField(draft.instructions, { draft = draft.copy(instructions = it.take(2048)) },
                        label = { Text(speechVoiceStyle) }, supportingText = { Text(speechVoiceStyleHelper) })
                    OutlinedTextField(replacement, { replacement = it.take(4096) },
                        singleLine = true, enabled = !clear, label = { Text(mediaSettingsApiKey) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(),
                        supportingText = { Text(if (keep && !clear) engineProviderKeepStoredKey else speechVoiceKeyHelper) })
                    if (keep) DshSettingsSwitchRow("$commonClear · $mediaSettingsApiKey", clear, { clear = it })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = saved != null && draft.valid(), onClick = {
                onSave(draft, if (keep && replacement.isBlank() && !clear) null else if (clear) "" else replacement)
            }) { Text(commonSave) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(commonCancel) } },
    )
}
