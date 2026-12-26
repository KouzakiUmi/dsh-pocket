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
    onDraft: (String) -> Unit,
    onError: (String) -> Unit,
): VoiceSession = key(owner, localCarrier, strings.locale) {
    val context = LocalContext.current
    val app = context.applicationContext ?: context
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val draft by rememberUpdatedState(onDraft)
    val error by rememberUpdatedState(onError)
    val session = remember { VoiceSession(app, strings, localCarrier, scope, { draft(it) }, { error(it) }) }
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
    session
}

class VoiceSession internal constructor(
    private val app: Context,
    private val strings: L10n,
    private val localCarrier: DshCarrier?,
    private val scope: CoroutineScope,
    private val onDraft: (String) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val platform = app as? VoicePlatform
    private val prefs = FlutterSharedPrefsStore(app)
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
    internal var reviewed by mutableStateOf<String?>(null)
    internal var error by mutableStateOf<String?>(null)
        private set
    internal var requestPermission: (() -> Unit)? = null
    private var foreground = false
    private var waitingForPermission = false
    private var grantedWhilePaused = false
    private var hold = false
    private var review = false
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

    fun start(hold: Boolean) = startInput(hold, false)
    internal fun dictateForReview() = startInput(false, true)

    private fun startInput(held: Boolean, forReview: Boolean) {
        if (!foreground || phase != VoicePhase.Idle || waitingForPermission) return
        stopReading()
        error = null
        reviewed = null
        phase = VoicePhase.Starting
        review = forReview
        hold = held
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

    private fun begin() {
        val ticket = ++generation
        input = scope.launch {
            var failure = strings.voiceSettingsFailed
            try {
                val mode = withContext(Dispatchers.IO) { prefs.string(INPUT_KEY) ?: "auto" }
                val local = localCarrier
                val engine = when (mode) {
                    "engine" -> true
                    "system" -> false
                    "auto" -> local != null && withContext(Dispatchers.IO) { platform?.systemFailed(app) == true }
                    else -> {
                        report(strings.voiceScribeUnsupported)
                        return@launch
                    }
                }
                failure = strings.voiceConfigureEngine
                val catalog = if (engine && local != null) {
                    try {
                        local.voiceCatalog().takeIf { it.usable }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) { null }
                } else null
                if (mode == "engine" && catalog == null) {
                    report(failure)
                    return@launch
                }
                ensureActive()
                if (ticket != generation || !foreground) return@launch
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
                val text = if (catalog != null && local != null && platform != null) {
                    val finish = CompletableDeferred<Unit>()
                    stopSignal = finish
                    val audio = try {
                        platform.capture(catalog.seconds, finish, ready = {
                            scope.launch {
                                if (ticket == generation && phase == VoicePhase.Starting) phase = VoicePhase.Listening
                            }
                        }, level = { value ->
                            scope.launch { if (ticket == generation && phase == VoicePhase.Listening) level = value }
                        })
                    } finally {
                        lease?.close()
                        if (stopSignal === finish) stopSignal = null
                    }
                    ensureActive()
                    if (audio == null || !foreground || ticket != generation) {
                        if (ticket == generation) report(strings.speechNotHeard)
                        return@launch
                    }
                    phase = VoicePhase.Transcribing
                    failure = strings.chatVoiceTranscriptionFailed
                    local.transcribeVoice(catalog, audio)
                } else {
                    failure = strings.speechListenFailed
                    try {
                        if (mode == "engine") {
                            report(strings.voiceConfigureEngine)
                            return@launch
                        }
                        recognize(ticket, preferDevice = mode == "auto")
                    } finally {
                        lease?.close()
                    }
                }
                if (!foreground || ticket != generation) return@launch
                if (text.isBlank()) report(strings.speechNotHeard)
                else if (review) reviewed = text else onDraft(text)
            } catch (_: TimeoutCancellationException) {
                if (ticket == generation) report(strings.voiceErrorSpeechTimeout)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (problem: RecognitionFailed) {
                if (ticket == generation) report(strings.recognitionError(problem.code))
            } catch (_: Exception) {
                if (ticket == generation) report(failure)
            } finally {
                if (ticket == generation) clearInput()
            }
        }
    }

    private suspend fun recognize(ticket: Long, preferDevice: Boolean): String {
        val pause = if (review) withContext(Dispatchers.IO) { callPause(prefs.string(CALL_KEY)) } else null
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
            if (pause != null) putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                when (pause) { "quick" -> 700L; "patient" -> 1600L; else -> 1000L })
        }
        try {
            service.setRecognitionListener(object : RecognitionListener {
                fun current() = ticket == generation && recognizer === service && transcript.isActive && foreground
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
        reviewed = null
    }

    internal fun confirmReview() {
        val text = reviewed.orEmpty().trim()
        if (foreground && text.isNotEmpty()) {
            reviewed = null
            onDraft(text)
        }
    }

    fun read(text: String) {
        if (!foreground || phase != VoicePhase.Idle) return
        stopReading()
        error = null
        reading = true
        output = scope.launch {
            try {
                val source = withContext(Dispatchers.IO) { voiceSource(prefs.string(OUTPUT_KEY)) }
                if (source != "system") {
                    report(strings.speechNotSetUp)
                    return@launch
                }
                val clean = withContext(Dispatchers.Default) { spokenText(text) }
                if (clean.isBlank()) report(strings.speechNothingToRead)
                else speakOnDevice(app, strings, clean)
            } catch (_: TimeoutCancellationException) {
                report(strings.speechReadFailed)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                report(strings.speechReadFailed)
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
        error = message
        onError(message)
    }
}

private class RecognitionFailed(val code: Int) : Exception()
