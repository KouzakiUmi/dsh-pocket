package io.github.kouzakiumi.dsh_pocket.settings

import android.os.SystemClock
import androidx.compose.runtime.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatSession
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

/** All state changes happen on main, including callbacks from the host's recording thread.
 * The job outlives sheets and recompositions, but never the owning call route. */
internal class VoiceCallController(
    parent: CoroutineScope,
    private val s: L10n,
    private val voice: VoiceSession,
    private val title: String,
    session: suspend () -> NativeChatSession?,
) : VoiceCallEvents {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    private val services = VoiceCallServices(voice, s)
    private val chat = VoiceCallConversation(scope, session, ::live, ::reply, ::waitForDecision) { end(CallEnd.Failed) }
    private var device: VoiceCallDevice? = null
    private var captions: AutoCloseable? = null
    private var input: CallInput? = null
    private var output = CallOutput()
    private var playing: VoiceCallPlayback? = null
    private var recognition: Job? = null
    private var playback: Job? = null
    private var cue: Job? = null
    private var confirmation: Job? = null
    private var overlapStarted = 0L
    private var overlap = false
    private var cutAt: String? = null
    private var hinted = false
    private var hidden = false
    private var asking = false
    private var promoted = false
    private var waiting = false
    private var recognizing = 0L
    private var turn = 0L
    private var skipped = -1L
    private var replyDone = true
    private var readable = ""
    private var spoken = 0
    private var readingEvidence = voice.readEvidence()
    private var currentPhase by mutableStateOf(CallPhase.Starting)
    var phase: CallPhase
        get() = currentPhase
        private set(value) {
            if (currentPhase != value && value == CallPhase.Listening) voice.recordStage("listening")
            currentPhase = value
        }
    var ended by mutableStateOf<CallEnd?>(null)
        private set
    var choices by mutableStateOf(CallChoices())
        private set
    var muted by mutableStateOf(false)
        private set
    var speaker by mutableStateOf(true)
        private set
    var level by mutableFloatStateOf(0f)
        private set
    var since by mutableLongStateOf(0L)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var caption by mutableStateOf("")
        private set
    var heard by mutableStateOf("")
        private set
    var prompt by mutableStateOf<SpeechPrompt?>(null)
        private set
    val turns = mutableStateListOf<CallTurn>()

    private fun live() = scope.isActive && ended == null && voice.current() && (!hidden || promoted || asking)
    private fun canHear() = live() && !muted && !waiting && prompt == null
    private suspend fun settings() = withContext(Dispatchers.IO) { CallChoices.parse(voice.prefs.string(CALL_KEY)) }

    fun start(permission: suspend (Boolean) -> Boolean) {
        voice.recordStage("call_started")
        voice.cancel()
        voice.stopReading()
        scope.launch {
            try {
                choices = settings()
                val selected = services.input() ?: return@launch end(CallEnd.NoRecognizer)
                val reader = services.output()
                if (!authorize(selected, reader)) return@launch hangUp()
                input = selected
                output = reader
                asking = true
                val allowed = try { permission(choices.background) } finally { asking = false }
                if (!allowed) return@launch end(CallEnd.Permission)
                if (hidden || !live()) return@launch end(CallEnd.Background)
                voice.recordStage("preparing")
                val saved = settings()
                choices = saved
                val opened = voice.platform?.openCall(voice.app, saved.pause, saved.bargeIn, saved.speaker, this@VoiceCallController)
                    ?: return@launch end(CallEnd.Microphone)
                device = opened
                if (!live()) return@launch end(CallEnd.Failed)
                voice.recordStage("capture_started")
                speaker = opened.speaker(saved.speaker)
                since = SystemClock.elapsedRealtime()
                phase = CallPhase.Listening
                if (saved.background) opened.background(true, title)
                captions = voice.platform?.liveWords(voice.app, true, ::words)
                observeChoices()
            } catch (cancel: CancellationException) {
                if (isActive) end(CallEnd.Failed)
                throw cancel
            } catch (_: Exception) {
                end(CallEnd.Microphone)
            }
        }
    }

    private suspend fun authorize(selected: CallInput, reader: CallOutput): Boolean {
        if (!live()) return false
        val notices = listOfNotNull(selected.notice, reader.notice)
        if (notices.isEmpty()) return true
        if (hidden) return false
        val details = listOfNotNull(s.speechCallFooter, s.speechCallBackgroundHint.takeIf { choices.background }) + notices
        val request = SpeechPrompt(s.speechCallTile, details.joinToString("\n\n"))
        prompt = request
        device?.mute(true)
        return try {
            request.answer.await() && live() && !hidden
        } finally {
            if (prompt === request) {
                prompt = null
                device?.mute(muted || waiting)
            }
        }
    }

    private fun observeChoices() {
        scope.launch {
            voice.prefs.changes(setOf(CALL_KEY)).collect {
                val previous = choices
                choices = settings()
                if (!live()) return@collect
                device?.configure(choices.pause, choices.bargeIn)
                if (previous.pause != choices.pause && overlap && confirmation?.isActive == true) scheduleCut()
                if (previous.background != choices.background) {
                    if (!choices.background) promoted = false
                    device?.background(choices.background && !hidden, title)
                }
            }
        }
        scope.launch {
            val changed = voice.prefs.changes(setOf(INPUT_KEY, OUTPUT_KEY)).map { Unit }
            merge(changed, voiceSelection.changes.drop(1).map { Unit }).collectLatest {
                if (!live()) return@collectLatest
                val selected = services.input() ?: return@collectLatest
                val reader = services.output()
                if (authorize(selected, reader)) {
                    input = selected
                    output = reader
                }
            }
        }
    }

    fun backgrounded() {
        hidden = true
        if (!asking && (!promoted || prompt != null)) end(CallEnd.Background)
    }

    fun resumed() { hidden = false }

    override fun backgroundChanged(active: Boolean) {
        promoted = choices.background && active
        if (hidden && !promoted && !asking) end(CallEnd.Background)
    }

    private fun waitForDecision(value: Boolean) {
        if (waiting == value) return
        waiting = value
        syncMute()
    }

    override fun toggleMute() {
        if (ended != null) return
        muted = !muted
        syncMute()
    }

    private fun syncMute() {
        val off = muted || waiting || prompt != null
        device?.mute(off)
        if (off) {
            level = 0f
            heard = turns.lastOrNull()?.you.orEmpty()
            recognizing++
            recognition?.cancel()
            if (overlap) carryOn()
            if (phase == CallPhase.Hearing || phase == CallPhase.Thinking && replyDone) phase = CallPhase.Listening
        }
    }

    fun toggleSpeaker() {
        if (live()) device?.let { speaker = it.speaker(!speaker) }
    }

    override fun failure() = end(CallEnd.Failed)
    override fun hangUp() = end(CallEnd.HungUp)
    override fun micLevel(value: Float) {
        if (!voice.current()) end(CallEnd.Failed)
        else if (canHear() && phase != CallPhase.Speaking) level = value
    }

    override fun speechStarted(overPlayback: Boolean) {
        if (!canHear()) return
        heard = ""
        cue?.cancel()
        if (playing != null && (overPlayback || phase == CallPhase.Speaking)) {
            if (!choices.bargeIn) return
            overlap = true
            if (output.service == null) cutIn() else {
                playing?.duck(true)
                overlapStarted = SystemClock.elapsedRealtime()
                scheduleCut()
            }
        } else phase = CallPhase.Hearing
    }

    private fun words(text: String) {
        if (!canHear() || !overlap && phase != CallPhase.Hearing) return
        heard = text.trim()
        if (overlap && heard.codePointCount(0, heard.length) >= 4 && overWords(heard) == OverWords.Speech) cutIn()
    }

    private fun scheduleCut() {
        confirmation?.cancel()
        confirmation = scope.launch {
            delay((choices.confirmMs - (SystemClock.elapsedRealtime() - overlapStarted)).coerceAtLeast(0))
            cutIn()
        }
    }

    private fun cutIn() {
        if (!overlap) return
        voice.recordStage("interrupted")
        overlap = false
        confirmation?.cancel()
        cutAt = caption
        if (turns.isNotEmpty()) turns[turns.lastIndex] = turns.last().copy(answer = caption, cut = true)
        stopVoice()
        if (!replyDone) chat.interrupt()
        replyDone = true
        phase = CallPhase.Hearing
    }

    private fun carryOn() {
        heard = turns.lastOrNull()?.you.orEmpty()
        overlap = false
        confirmation?.cancel()
        playing?.duck(false)
        phase = if (playing == null) CallPhase.Listening else CallPhase.Speaking
    }

    override fun utterance(wav: ByteArray, durationMs: Int) {
        if (live()) voice.recordStage("utterance_ready")
        if (!canHear() || durationMs < 350) {
            wav.fill(0)
            if (overlap) carryOn() else if (phase == CallPhase.Hearing) phase = CallPhase.Listening
            return
        }
        confirmation?.cancel()
        val interrupted = overlap || cutAt != null
        val route = input ?: return wav.fill(0)
        val ticket = ++recognizing
        recognition?.cancel()
        if (!overlap) phase = CallPhase.Thinking
        error = null
        recognition = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val text = try {
                voice.recordStage("recognizing", "cloud")
                route.recognize(wav).trim().also { voice.recordStage("recognized", "cloud") }
            } catch (cancel: CancellationException) {
                if (!isActive) throw cancel
                voice.recordStage("failed", "cloud")
                ""
            } catch (failure: Exception) {
                voice.recordStage("failed", "cloud")
                if (ticket == recognizing && canHear() && !overlap) error = if (failure is CallUtteranceTooLong)
                    s.speechTooLong else s.cloudFailure(failure, s.speechListenFailed)
                ""
            } finally { wav.fill(0) }
            if (ticket != recognizing || !canHear()) return@launch
            val words = if (interrupted) overWords(text) else OverWords.Speech
            if (overlap && words == OverWords.Agreement) return@launch carryOn()
            if (overlap) cutIn()
            if (text.isEmpty() || words != OverWords.Speech) {
                phase = CallPhase.Listening
                return@launch
            }
            send(text, ticket)
        }
    }

    private fun send(text: String, ticket: Long) {
        val mine = ++turn
        stopVoice()
        chat.forget()
        turns.add(CallTurn(text))
        readingEvidence = voice.readEvidence()
        heard = text
        caption = ""
        readable = ""
        spoken = 0
        val message = callPrompt(s, text, choices.spoken && !hinted, cutAt)
        hinted = true
        cutAt = null
        replyDone = ticket == skipped
        if (!replyDone) {
            phase = CallPhase.Thinking
            if (choices.cue) cue = scope.launch {
                delay(1200)
                if (phase == CallPhase.Thinking && turns.lastOrNull()?.answer.isNullOrEmpty() && live()) {
                    runCatching { playThinkingCue(voice.app, ::live) }
                }
            }
        }
        scope.launch {
            val sent = try {
                chat.send(message) { turn == mine && canHear() }
            } catch (cancel: CancellationException) {
                if (!isActive) throw cancel
                false
            } catch (_: Exception) { false }
            if (!sent && live() && turn == mine && recognizing == ticket) {
                cue?.cancel()
                error = s.speechCallSendFailed
                replyDone = true
                phase = CallPhase.Listening
            }
        }
    }

    private fun reply(text: String, done: Boolean) {
        if (!live() || replyDone || turns.isEmpty()) return
        val previous = turns.last()
        if (previous.answer.isEmpty() && text.isNotEmpty()) voice.recordStage("reply_received")
        if (text.isNotEmpty()) cue?.cancel()
        turns[turns.lastIndex] = previous.copy(answer = text)
        if (!text.startsWith(previous.answer)) {
            stopVoice()
            spoken = 0
            caption = ""
            phase = CallPhase.Thinking
        }
        replyDone = done
        if (done) cue?.cancel()
        readable = speakableReply(text, done)
        if (playback?.isActive != true && spoken < readable.length) readNext()
        else if (done && playback?.isActive != true) {
            caption = text
            if (phase != CallPhase.Hearing) phase = CallPhase.Listening
        }
    }

    private fun readNext() {
        val evidence = readingEvidence
        playback = scope.launch {
            try {
                while (live() && spoken < readable.length) {
                    val start = spoken
                    val part = speechChunks(readable.substring(start), 600).first()
                    val source = output
                    if (source.unavailable) throw VoiceNotConfigured()
                    val service = source.service
                    if (service != null) evidence.requested(service.deepSeek)
                    val bytes = service?.read(part)
                    try {
                        ensureActive()
                        if (!live()) return@launch
                        val progress = VoiceCallPlayback { fraction ->
                            if (isActive && live()) {
                                val at = start + (fraction.coerceIn(0f, 1f) * part.length).toInt()
                                caption = readable.take(at).trimEnd { it.isHighSurrogate() }
                                if (phase != CallPhase.Hearing) phase = CallPhase.Speaking
                            }
                        }
                        playing = progress
                        device?.playing(true)
                        if (bytes == null) speakOnDevice(voice.app, s, part, ::live, progress, evidence)
                        else playCloudVoice(voice.app, bytes, checkNotNull(service).deepSeek, ::live, progress, evidence)
                        ensureActive()
                        spoken += part.length
                        caption = readable.take(spoken)
                    } finally {
                        bytes?.fill(0)
                        if (playback === coroutineContext.job) {
                            playing = null
                            device?.playing(false)
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                if (!isActive) throw cancel
                evidence.failed()
                error = s.speechReadFailed
            } catch (failure: Exception) {
                evidence.failed()
                if (live()) error = s.cloudFailure(failure, s.speechReadFailed)
            } finally {
                if (playback === coroutineContext.job && live()) {
                    if (replyDone || error != null) {
                        caption = turns.last().answer
                        if (phase != CallPhase.Hearing) phase = CallPhase.Listening
                    } else if (phase != CallPhase.Hearing) phase = CallPhase.Thinking
                }
            }
        }
    }

    private fun stopVoice() {
        cue?.cancel()
        playback?.cancel()
        playback = null
        playing = null
        device?.playing(false)
    }

    fun skip() {
        if (phase != CallPhase.Speaking && phase != CallPhase.Thinking) return
        skipped = recognizing
        stopVoice()
        replyDone = true
        caption = turns.lastOrNull()?.answer.orEmpty()
        phase = CallPhase.Listening
    }

    private fun end(reason: CallEnd) {
        if (ended != null) return
        voice.recordStage("call_ended", code = reason.ordinal)
        ended = reason
        phase = CallPhase.Ended
        prompt?.answer?.complete(false)
        prompt = null
        scope.cancel()
        stopVoice()
        captions?.close()
        captions = null
        device?.close()
        device = null
        input = null
        output = CallOutput()
        level = 0f
    }
}
