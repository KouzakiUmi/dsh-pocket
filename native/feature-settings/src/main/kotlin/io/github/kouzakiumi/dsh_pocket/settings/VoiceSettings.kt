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
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal const val INPUT_KEY = "voice_recognition_mode"
internal const val CALL_KEY = "speech_call_v1"
internal const val OUTPUT_KEY = "speech_voice_v1"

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
    val relay = localCarrier == null && host != null
    val profiles = remember(context) { VoiceProfiles(context) }
    var deepVoice by remember { mutableStateOf("stella") }
    var reading by rememberSaveable(initialPage) { mutableStateOf(initialPage == "voice-reading") }
    var visible by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf<String?>(null) }
    var source by remember { mutableStateOf<String?>(null) }
    var pause by remember { mutableStateOf("normal") }
    var error by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var cloudEditor by remember(host, reading, visible) { mutableStateOf(false) }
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
    LaunchedEffect(visible, revision, reading, host) {
        if (!visible || !owns()) return@LaunchedEffect
        try {
            val saved = withContext(Dispatchers.IO) {
                Triple(prefs.string(INPUT_KEY) ?: "auto", prefs.string(OUTPUT_KEY), callPause(prefs.string(CALL_KEY)))
            }
            mode = saved.first
            source = voiceSource(saved.second)
            deepVoice = deepSeekVoice(saved.second)
            pause = saved.third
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
                    val preparing = latest.providers.any { it.preparing }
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
                        if (source == "preset" || source == "custom") DshSettingsRow(
                            if (source == "preset") speechVoicePreset else speechVoiceCustom, subtitle = speechNotSetUp)
                        VoiceChoice(speechVoiceSystem, speechVoiceSystemHint, source == "system", enabled) {
                            field(OUTPUT_KEY, "source", JsonPrimitive("system"))
                        }
                        if (source == "system") DshSettingsRow(speechVoiceVoice, subtitle = commonSettings,
                            onClick = { systemSettings(Intent("com.android.settings.TTS_SETTINGS")) })
                        VoiceChoice(speechVoiceDeepseek, speechVoiceDeepseekFooter, source == "deepseek", enabled) {
                            field(OUTPUT_KEY, "source", JsonPrimitive("deepseek"))
                        }
                        if (source == "deepseek") {
                            VoiceChoice(speechVoiceStella, null, deepVoice == "stella", enabled) {
                                field(OUTPUT_KEY, "deepseekVoice", JsonPrimitive("stella"))
                            }
                            VoiceChoice(speechVoiceTide, null, deepVoice == "tide", enabled) {
                                field(OUTPUT_KEY, "deepseekVoice", JsonPrimitive("tide"))
                            }
                        }
                        DshSettingsRow(speechVoiceOpenai, subtitle = speechVoicePrivacy,
                            value = if (source == "openai") commonDefault else null, enabled = enabled,
                            onClick = { player.stopReading(); cloudEditor = true })
                        DshSettingsRow(if (player.reading) speechReadAloudStop else speechVoicePreview,
                            Modifier.testTag("voice-preview"), enabled = enabled && source in listOf("system", "openai", "deepseek"),
                            onClick = {
                                error = null
                                if (player.reading) player.stopReading() else player.read(speechVoiceHello)
                            })
                    }
                }
            } else {
                item("reading") {
                    DshSettingsSection(title = speechReadSection) {
                        DshSettingsRow(speechVoiceTitle, Modifier.testTag("voice-reading-link"),
                            subtitle = if (source == "system") speechVoiceSystem else null, onClick = { reading = true })
                    }
                }
                item("mode") {
                    DshSettingsSection(title = voiceModeSection) {
                        for (choice in listOf("auto", "system", "engine", "deepseek")) {
                            val title = when (choice) {
                                "system" -> voiceModeSystem
                                "deepseek" -> voiceModeDeepseek
                                "engine" -> voiceModeEngine
                                else -> voiceModeAuto
                            }
                            val detail = when (choice) {
                                "system" -> voiceModeSystemHint
                                "deepseek" -> voiceModeDeepseekHint
                                "engine" -> if (relay) voiceRemoteHint else voiceModeEngineHint
                                else -> if (relay) voiceModeSystemHint else "$voiceModeSystem · $voiceModeEngine"
                            }
                            VoiceChoice(title, detail, choice == mode, enabled && (choice != "engine" || catalog?.usable == true)) {
                                save { check(prefs.putString(INPUT_KEY, choice)) }
                            }
                        }
                        DshSettingsRow(voiceModeCloud, subtitle = voiceCloudFooter,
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
                if (current == null || current.providers.isEmpty()) item("catalog") {
                    DshSettingsSection(title = voiceModelSection) {
                        DshSettingsRow(if (relay) voiceRemoteUnavailable else if (host == null) voiceModelWaiting else voiceModelUnsupported,
                            subtitle = commonRetry, onClick = { revision++ })
                    }
                } else items(current.providers, key = { "voice-${it.id}" }, contentType = { "provider" }) { provider ->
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
                item("call") {
                    DshSettingsSection(title = speechCallSection, footer = speechCallEndBackground) {
                        DshSettingsSwitchRow(speechCallInHeader, player.showCallButton,
                            { field(CALL_KEY, "showInChatHeader", JsonPrimitive(it)) }, Modifier.testTag("voice-call-header"),
                            subtitle = speechCallInHeaderHint, enabled = enabled)
                        if (mode == "auto" || mode == "system") {
                            DshSettingsRow(speechCallPause, subtitle = speechCallPauseHint)
                            listOf("quick" to speechCallPauseQuick, "normal" to speechCallPauseNormal,
                                "patient" to speechCallPausePatient).forEach { (key, label) ->
                                VoiceChoice(label, null, pause == key, enabled) { field(CALL_KEY, "pause", JsonPrimitive(key)) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (cloudEditor) VoiceProfileDialog(strings, profiles, input = !reading, onClose = { cloudEditor = false }) { profile, key ->
        cloudEditor = false
        save {
            profiles.save(profile, key)
            if (profile.input) check(prefs.putString(INPUT_KEY, "cloud"))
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
fun VoiceCallDialog(
    strings: L10n,
    voice: VoiceSession,
    title: String,
    reply: String?,
    onDismiss: () -> Unit,
): Unit = with(strings) {
    DisposableEffect(voice) { onDispose { voice.cancel(); voice.stopReading() } }
    val idle = voice.phase == VoicePhase.Idle
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = onDismiss,
        title = { Text(title.ifBlank { speechCallTile }) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(when (voice.phase) {
                    VoicePhase.Starting -> speechCallStarting
                    VoicePhase.Listening -> chatListeningEllipsis
                    VoicePhase.Transcribing -> chatTranscribingEllipsis
                    VoicePhase.Idle -> if (voice.reading) speechReadAloud else speechCallTranscript
                })
                if (voice.phase == VoicePhase.Listening) {
                    LinearProgressIndicator(progress = { voice.level }, modifier = Modifier.fillMaxWidth())
                    if (voice.partial.isNotEmpty()) Text(voice.partial)
                    Button(onClick = voice::stop) { Text(chatStopVoiceInput) }
                }
                if (idle) {
                    voice.reviewed?.let { text ->
                        OutlinedTextField(text, { voice.reviewed = it },
                            label = { Text(speechCallTranscript) }, minLines = 2, maxLines = 8)
                    }
                    Button(onClick = voice::dictateForReview) { Text(chatVoiceInput) }
                    if (!reply.isNullOrBlank()) TextButton(onClick = {
                        if (voice.reading) voice.stopReading() else voice.read(reply)
                    }) { Text(if (voice.reading) speechReadAloudStop else speechReadAloud) }
                } else TextButton(onClick = voice::cancel) { Text(chatCancelVoiceInput) }
                voice.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Text(speechCallEndBackground, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            if (idle && !voice.reviewed.isNullOrBlank()) {
                Button(onClick = { voice.confirmReview(); onDismiss() }) { Text(commonDone) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(speechCallHangUp) } },
    )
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
                        singleLine = true, label = { Text(speechVoiceModel) })
                    if (!input) OutlinedTextField(draft.voice, { draft = draft.copy(voice = it.take(256)) },
                        singleLine = true, label = { Text(speechVoiceVoice) })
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
