package io.github.kouzakiumi.dsh_pocket.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onStart

enum class VoicePhase { Idle, Starting, Listening, Transcribing }

/** One foreground conversation. No send path, saved transcript, or ambient microphone. */
@Composable
fun rememberVoiceSession(
    strings: L10n,
    owner: Any,
    localCarrier: DshCarrier? = null,
    remoteCarrier: DshCarrier? = null,
    account: VoiceAccount? = null,
    current: () -> Boolean = { true },
    onDraft: (String) -> Unit,
    onError: (String) -> Unit,
): VoiceSession = key(owner, localCarrier, remoteCarrier, account, strings.locale) {
    val context = LocalContext.current
    val app = context.applicationContext ?: context
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val draft by rememberUpdatedState(onDraft)
    val error by rememberUpdatedState(onError)
    val owns by rememberUpdatedState(current)
    val session = remember {
        VoiceSession(app, strings, localCarrier, remoteCarrier, account?.takeIf { localCarrier != null },
            scope, { owns() }, { draft(it) }, { error(it) })
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        session.permissionResult(it)
    }
    DisposableEffect(session, lifecycle) {
        session.requestPermission = { permission.launch(Manifest.permission.RECORD_AUDIO) }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> session.resume()
                Lifecycle.Event.ON_PAUSE -> session.pause()
                Lifecycle.Event.ON_STOP -> session.cancel()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.requestPermission = null
            session.pause()
            session.cancel()
        }
    }
    LaunchedEffect(session) { session.observeCallButton() }
    session.prompt?.let { prompt ->
        DshConfirmDialog(prompt.title, prompt.detail, strings.commonContinue, strings.commonCancel,
            { prompt.answer.complete(true) }, { prompt.answer.complete(false) })
    }
    session
}

internal class SpeechPrompt(val title: String, val detail: String) {
    val answer = CompletableDeferred<Boolean>()
}

class VoiceSession internal constructor(
    internal val app: Context,
    private val strings: L10n,
    internal val localCarrier: DshCarrier?,
    internal val remoteCarrier: DshCarrier?,
    internal val account: VoiceAccount?,
    private val scope: CoroutineScope,
    internal val current: () -> Boolean,
    private val onDraft: (String) -> Unit,
    private val onError: (String) -> Unit,
) {
    internal val profiles by lazy { VoiceProfiles(app) }
    internal var prompt by mutableStateOf<SpeechPrompt?>(null)
        private set
    private fun active() = foreground && current()

    private suspend fun confirm(title: String, detail: String) {
        currentCoroutineContext().ensureActive()
        if (!active()) throw CancellationException()
        val request = SpeechPrompt(title, detail)
        prompt = request
        try {
            if (!request.answer.await() || !active()) throw CancellationException()
        } finally {
            if (prompt === request) prompt = null
        }
    }

    private suspend fun cloud(profile: VoiceProfile?, input: Boolean, voice: String = ""): VoiceService {
        if (!active()) throw CancellationException()
        val managed = if (profile == null && account != null && account.available()) account else null
        val destination = when {
            profile != null -> profile.endpoint().toString()
            managed != null -> "${strings.phoneEngineTitle} · ${strings.voiceModeDeepseek}"
            input -> "https://api.deepseek.com/v1/tools/asr"
            else -> "https://api.deepseek.com/v1/tools/tts"
        }
        val description = when {
            !input -> strings.speechVoicePrivacy
            profile == null -> strings.speechCloudNotice
            else -> strings.voiceCloudFooter
        }
        val billing = when {
            profile != null -> profile.model
            managed == null -> strings.hubSettingsApiKey
            input -> strings.voiceModeDeepseekHint
            else -> strings.speechVoiceDeepseekFooter
        }
        confirm(if (input) strings.voiceCloudSection else strings.speechReadAloud, "$destination\n$billing\n\n$description")
        return VoiceService.resolve(profile, profiles, managed, voice, ::active)
    }

    internal val platform = app as? VoicePlatform
    internal fun recordStage(stage: String, backend: String = "unknown", code: Int? = null) {
        runCatching { platform?.recordVoiceStage(app, stage, backend, code) }
    }

    internal fun readEvidence() = VoiceReadEvidence { stage, backend -> recordStage(stage, backend) }
    internal val prefs = FlutterSharedPrefsStore(app)
    var phase by mutableStateOf(VoicePhase.Idle)
        private set
    var reading by mutableStateOf(false)
        private set
    var showCallButton by mutableStateOf(false)
        private set
    var partial by mutableStateOf("")
        private set
    var level by mutableFloatStateOf(0f)
        private set
    internal var error by mutableStateOf<String?>(null)
        private set
    internal var requestPermission: (() -> Unit)? = null
    private var foreground = false
    private var waitingForPermission = false
    private var grantedWhilePaused = false
    private var hold = false
    private var generation = 0L
    private var input: Job? = null
    private var output: Job? = null
    private var stopSignal: CompletableDeferred<Unit>? = null
    private var recognizer: SpeechRecognizer? = null
    private var finalTimeout: Job? = null

    internal suspend fun observeCallButton() {
        prefs.changes(setOf(CALL_KEY)).onStart {
            refreshCallButton()
        }.catch { showCallButton = false }.collect { refreshCallButton() }
    }

    private suspend fun refreshCallButton() {
        showCallButton = withContext(Dispatchers.IO) {
            runCatching { callButtonEnabled(prefs.string(CALL_KEY)) }.getOrDefault(false)
        }
    }

    internal fun resume() {
        foreground = true
        if (grantedWhilePaused) {
            grantedWhilePaused = false
            if (phase == VoicePhase.Starting) begin()
        }
    }

    internal fun pause() {
        foreground = false
        stopReading()
        // Android's own permission dialog pauses the Activity. A genuine stop retires even this request.
        if (!waitingForPermission) cancel()
    }

    internal fun permissionResult(granted: Boolean) {
        if (!waitingForPermission) return
        waitingForPermission = false
        if (phase != VoicePhase.Starting) return
        if (!granted) {
            cancel()
            report(strings.chatVoicePermissionNeeded)
        } else if (foreground) begin() else grantedWhilePaused = true
    }

    fun start(hold: Boolean) {
        if (!active() || phase != VoicePhase.Idle || waitingForPermission) return
        stopReading()
        error = null
        phase = VoicePhase.Starting
        this.hold = hold
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            begin()
            return
        }
        try {
            waitingForPermission = true
            checkNotNull(requestPermission).invoke()
        } catch (_: RuntimeException) {
            waitingForPermission = false
            cancel()
            report(strings.chatVoicePermissionNeeded)
        }
    }

    private fun begin(fallback: Boolean = false) {
        val ticket = ++generation
        input = scope.launch {
            var failure = strings.voiceSettingsFailed
            try {
                val saved = withContext(Dispatchers.IO) { voiceSelection.resolve(prefs.string(INPUT_KEY), remoteCarrier) }
                if (!active()) return@launch
                if (saved == "unselected") {
                    report(strings.voiceRemoteNotReady)
                    return@launch
                }
                val mode = when {
                    fallback && saved != "auto" -> return@launch
                    fallback -> "engine"
                    saved == "auto" && platform != null &&
                        (account?.available() == true || profiles.deepSeekKey() != null) -> "deepseek"
                    else -> saved
                }
                if (!active() || ticket != generation) return@launch
                val relay = mode == "engine" && localCarrier == null && remoteCarrier != null
                if (relay && !voiceSelection.allows(remoteCarrier)) {
                    report(strings.voiceRemoteNotReady)
                    return@launch
                }
                val host = if (relay) remoteCarrier else localCarrier
                val direct = mode == "deepseek" || mode == "cloud"
                val profile = if (mode == "cloud") profiles.service(input = true) else null
                val engine = when (mode) {
                    "engine" -> true
                    "system", "deepseek", "cloud" -> false
                    "auto" -> localCarrier != null && withContext(Dispatchers.IO) { platform?.systemFailed(app) == true }
                    else -> {
                        report(strings.voiceScribeUnsupported)
                        return@launch
                    }
                }
                failure = if (relay) strings.voiceRemoteNotReady else strings.voiceConfigureEngine
                val catalog = if (engine && host != null && active()) {
                    try {
                        host.voiceCatalog(relay).takeIf { it.usable }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) { null }
                } else null
                if (mode == "engine" && catalog == null) {
                    report(failure)
                    return@launch
                }
                ensureActive()
                if (ticket != generation || !active()) return@launch
                if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    report(strings.chatVoicePermissionNeeded)
                    return@launch
                }
                failure = strings.chatVoiceMicrophoneFailed
                val lease = platform?.claimMicrophone()
                if (platform != null && lease == null) {
                    report(strings.chatVoiceMicrophoneBusy)
                    return@launch
                }
                val text = if ((catalog != null || direct) && platform != null) {
                    val finish = CompletableDeferred<Unit>()
                    stopSignal = finish
                    var captions: AutoCloseable? = null
                    val audio = try {
                        captions = platform.liveWords(app, false) { words ->
                            if (ticket == generation && active() && phase == VoicePhase.Listening) partial = words
                        }
                        platform.capture(catalog?.seconds ?: if (mode == "deepseek") 118 else 120, finish, ready = {
                            scope.launch {
                                if (ticket == generation && phase == VoicePhase.Starting) {
                                    phase = VoicePhase.Listening
                                    if (fallback) onError(strings.voiceFallbackStarted)
                                }
                            }
                        }, level = { value ->
                            scope.launch { if (ticket == generation && phase == VoicePhase.Listening) level = value }
                        })
                    } finally {
                        captions?.close()
                        lease?.close()
                        if (stopSignal === finish) stopSignal = null
                    }
                    ensureActive()
                    if (audio == null || audio.size < 44 + 9600 || !active() || ticket != generation) {
                        audio?.fill(0)
                        if (ticket == generation) report(strings.speechNotHeard)
                        return@launch
                    }
                    phase = VoicePhase.Transcribing
                    failure = strings.chatVoiceTranscriptionFailed
                    try {
                        if (direct) {
                            val service = cloud(profile, input = true)
                            if (!active() || ticket != generation) return@launch
                            service.transcribe(audio)
                        } else {
                            checkNotNull(catalog)
                            if (relay) {
                                val provider = catalog.providers.single { it.id == catalog.selected }
                                val type = if (provider.cloud) strings.voiceRemoteCloud else strings.commonRemoteHost
                                confirm(strings.remotePathRelay, "${strings.voiceRemoteHint}\n\n$type · ${provider.name}")
                            }
                            checkNotNull(host).transcribeVoice(catalog, audio) {
                                active() && ticket == generation && (!relay || voiceSelection.allows(remoteCarrier))
                            }
                        }
                    } finally { audio.fill(0) }
                } else {
                    failure = strings.speechListenFailed
                    try {
                        if (mode == "engine" || direct) {
                            report(strings.speechListenFailed)
                            return@launch
                        }
                        try {
                            recognize(ticket, preferDevice = mode == "auto")
                        } catch (problem: RecognitionFailed) {
                            if (localCarrier == null || platform == null || !active() || ticket != generation ||
                                !retryWithVoiceModel(mode, problem.code, phase == VoicePhase.Listening, partial)) throw problem
                            phase = VoicePhase.Starting
                            finalTimeout?.cancel()
                            begin(fallback = true)
                            return@launch
                        }
                    } finally {
                        lease?.close()
                    }
                }
                if (!active() || ticket != generation) return@launch
                if (text.isBlank()) report(strings.speechNotHeard)
                else onDraft(text)
            } catch (_: TimeoutCancellationException) {
                if (ticket == generation) report(strings.voiceErrorSpeechTimeout)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (problem: RecognitionFailed) {
                if (ticket == generation) report(strings.recognitionError(problem.code))
            } catch (problem: Exception) {
                if (ticket == generation) report(strings.cloudFailure(problem, failure))
            } finally {
                if (ticket == generation) clearInput()
            }
        }
    }

    private suspend fun recognize(ticket: Long, preferDevice: Boolean): String {
        val service = if (preferDevice && Build.VERSION.SDK_INT >= 31 &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(app)) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
        } else {
            if (!SpeechRecognizer.isRecognitionAvailable(app)) throw RecognitionFailed(SpeechRecognizer.ERROR_CLIENT)
            SpeechRecognizer.createSpeechRecognizer(app)
        }
        recognizer = service
        val transcript = CompletableDeferred<String>()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, strings.locale.tag)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.packageName)
        }
        try {
            service.setRecognitionListener(object : RecognitionListener {
                fun current() = ticket == generation && recognizer === service && transcript.isActive && active()
                fun first(bundle: Bundle?) = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) {
                    if (current()) level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() { if (current()) awaitFinal(ticket) }
                override fun onError(error: Int) {
                    if (current()) transcript.completeExceptionally(RecognitionFailed(error))
                }
                override fun onResults(results: Bundle?) { if (current()) transcript.complete(first(results)) }
                override fun onPartialResults(partialResults: Bundle?) { if (current()) partial = first(partialResults) }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            phase = VoicePhase.Listening
            service.startListening(intent)
            return withTimeout(65_000) { transcript.await() }.also {
                if (it.isNotEmpty()) scope.launch(Dispatchers.IO) { platform?.diagnostics(app, null) }
            }
        } catch (problem: RecognitionFailed) {
            scope.launch(Dispatchers.IO) { platform?.diagnostics(app, problem.code) }
            throw problem
        } finally {
            if (recognizer === service) recognizer = null
            runCatching { service.cancel() }
            runCatching { service.destroy() }
        }
    }

    private fun awaitFinal(ticket: Long) {
        phase = VoicePhase.Transcribing
        finalTimeout?.cancel()
        finalTimeout = scope.launch {
            delay(6_000)
            if (ticket == generation && phase == VoicePhase.Transcribing) {
                this@VoiceSession.cancel()
                report(strings.speechListenFailed)
            }
        }
    }

    fun release(interrupted: Boolean) {
        if (!hold) return
        if (interrupted || phase == VoicePhase.Starting) cancel() else stop()
    }

    fun stop() {
        if (phase != VoicePhase.Listening) return
        hold = false
        phase = VoicePhase.Transcribing
        stopSignal?.let { it.complete(Unit); return }
        try {
            awaitFinal(generation)
            recognizer?.stopListening()
        } catch (_: RuntimeException) {
            cancel()
            report(strings.speechListenFailed)
        }
    }

    private fun clearInput() {
        finalTimeout?.cancel()
        finalTimeout = null
        input = null
        hold = false
        partial = ""
        level = 0f
        grantedWhilePaused = false
        phase = VoicePhase.Idle
    }

    fun cancel() {
        generation++
        input?.cancel()
        clearInput()
    }

    fun read(text: String) = preview(text) {}

    internal fun preview(text: String, completed: () -> Unit) {
        if (!active() || phase != VoicePhase.Idle) return
        stopReading()
        error = null
        reading = true
        output = scope.launch {
            val evidence = readEvidence()
            try {
                val raw = withContext(Dispatchers.IO) { prefs.string(OUTPUT_KEY) }
                val clean = withContext(Dispatchers.Default) { spokenText(text) }
                if (!active()) return@launch
                if (clean.isBlank()) {
                    report(strings.speechNothingToRead)
                    return@launch
                }
                when (voiceSource(raw)) {
                    "system" -> speakOnDevice(app, strings, clean, ::active, evidence = evidence)
                    "openai", "deepseek", "preset", "custom" -> {
                        val profile = profiles.output(raw)
                        val service = cloud(profile, input = false, voice = deepSeekVoice(raw))
                        for (part in speechChunks(clean, 600)) {
                            ensureActive()
                            if (!active()) return@launch
                            evidence.requested(service.deepSeek)
                            val audio = service.read(part)
                            ensureActive()
                            if (!active()) return@launch
                            playCloudVoice(app, audio, service.deepSeek, ::active, evidence = evidence)
                        }
                    }
                    else -> { report(strings.speechNotSetUp); return@launch }
                }
                ensureActive()
                if (active()) completed()
            } catch (_: TimeoutCancellationException) {
                evidence.failed()
                report(strings.speechReadFailed)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (problem: Exception) {
                evidence.failed()
                report(if (problem is VoiceNotConfigured && !problem.deepSeek) strings.speechNotSetUp
                    else strings.cloudFailure(problem, strings.speechReadFailed))
            } finally {
                if (output === coroutineContext.job) reading = false
            }
        }
    }

    fun stopReading() {
        output?.cancel()
        output = null
        reading = false
    }

    private fun report(message: String) {
        if (!current()) return
        error = message
        onError(message)
    }
}

private class RecognitionFailed(val code: Int) : Exception()
