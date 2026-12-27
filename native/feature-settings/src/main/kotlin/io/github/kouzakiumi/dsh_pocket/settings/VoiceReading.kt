package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** One set of stages per reading, not per chunk. The TTS callbacks can run off the main thread. */
internal class VoiceReadEvidence(private val record: (String, String) -> Unit) {
    private var backend: String? = null
    private var opening = false
    private var started = false
    private var failed = false

    @Synchronized fun requested(deepSeek: Boolean) {
        if (backend != null) return
        val name = if (deepSeek) "deepseek" else "unknown"
        backend = name
        record("synthesis_requested", name)
    }

    @Synchronized fun opening() {
        if (opening || failed || backend != "deepseek") return
        opening = true
        record("playback_opening", "deepseek")
    }

    @Synchronized fun started() {
        val name = backend ?: return
        if (started || failed) return
        started = true
        record("playback_started", name)
    }

    @Synchronized fun failed() {
        val name = backend ?: return
        if (failed) return
        failed = true
        record("failed", name)
    }
}

/** A call already holds communication focus. Only the live turn owns these callbacks. */
internal class VoiceCallPlayback(
    val progress: (Float) -> Unit,
) {
    private var duck = false
    private var player: MediaPlayer? = null
    fun attach(value: MediaPlayer?) {
        player = value
        duck(duck)
    }
    fun duck(value: Boolean) {
        duck = value
        val volume = if (value) .25f else 1f
        runCatching { player?.setVolume(volume, volume) }
    }
}

private fun communicationAudio() = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

/** Original 360 ms call UI cue, generated only for an unanswered turn. */
internal suspend fun playThinkingCue(app: Context, current: () -> Boolean) {
    val pcm = withContext(Dispatchers.Default) {
        val frames = 8640
        val buffer = ByteBuffer.allocate(frames * 2).order(ByteOrder.LITTLE_ENDIAN)
        fun pulse(t: Double, hz: Double) = if (t < 0) 0.0 else
            sin(2 * PI * hz * t) * minOf(1.0, t / .008) * exp(-t / .07)
        repeat(frames) { i ->
            val t = i / 24000.0
            buffer.putShort(((pulse(t, 659.25) + pulse(t - .11, 987.77)) * 3276.7).roundToInt().toShort())
        }
        buffer.array()
    }
    if (current()) playCloudVoice(app, pcm, true, current, VoiceCallPlayback {})
}

// Same exclusions as the existing read-aloud path. Strip credentials before any TTS call.
private val privateKey = Regex("(?s)-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----.*?(?:-----END [A-Z0-9 ]*PRIVATE KEY-----|$)")
private val credential = Regex(
    "(?:sk-|AIza|gh[pousr]_|github_pat_|glpat-|npm_|hf_|AKIA|ASIA|LTAI|AKID|xox[baprs]-|(?:sk|rk)_(?:live|test)_|whsec_)[A-Za-z0-9_-]{8,}" +
        "|eyJ[A-Za-z0-9_-]+[.]eyJ[A-Za-z0-9_-]+[.][A-Za-z0-9_-]+" +
        "|(?i:bearer|password|api[_-]?key|token)[\\s:=]+[^\\s,;]+",
)
private val link = Regex("""(!?)\[([^\]\n]{0,1024})\]\([^\n)]*\)""")
private val url = Regex("(?:[a-zA-Z][a-zA-Z0-9+.-]{0,30}://|www[.])[^\\s]+")
private val lineMarker = Regex("^\\s{0,3}(?:#{1,6}\\s+|>\\s?|[-*+]\\s+|\\d{1,3}[.)]\\s+)")
private val html = Regex("<[^>\\n]{1,80}>")

internal fun spokenText(markdown: String): String {
    var fence: String? = null
    return privateKey.replace(markdown, " ").lineSequence().mapNotNull { raw ->
        val line = raw.trim()
        val boundary = listOf("```", "~~~", "\$\$").firstOrNull { line.startsWith(it) }
        if (boundary != null) {
            if (fence == boundary) fence = null
            else if (fence == null && (line.length == boundary.length || !line.endsWith(boundary))) fence = boundary
            return@mapNotNull null
        }
        if (fence != null || line.isEmpty() || line.startsWith('|') && line.endsWith('|')) return@mapNotNull null
        val labels = link.replace(line) { if (it.groupValues[1].isEmpty()) it.groupValues[2] else "" }
        val safe = credential.replace(url.replace(labels, " "), " ")
        lineMarker.replace(html.replace(safe, " "), "")
            .replace("**", "").replace("__", "").replace("`", "").replace("~~", "").trim()
            .takeIf { it.isNotEmpty() }
    }.joinToString("\n")
}

internal fun speechChunks(text: String, maximum: Int): Sequence<String> = sequence {
    require(maximum >= 2)
    var from = 0
    while (from < text.length) {
        var end = (from + maximum).coerceAtMost(text.length)
        if (end < text.length) {
            val pause = (end - 1 downTo from + maximum / 2).firstOrNull { text[it] in "。！？.!?\n " }
            if (pause != null) end = pause + 1
            if (text[end - 1].isHighSurrogate()) end--
        }
        yield(text.substring(from, end))
        from = end
    }
}

/** A player belongs to one explicit read. No cached text, files or cross-session replay. */
private suspend fun withSpeechFocus(app: Context, call: VoiceCallPlayback?, play: suspend (AudioAttributes) -> Unit) {
    if (call != null) return play(communicationAudio())
    val job = currentCoroutineContext().job
    val audio = requireNotNull(app.getSystemService(AudioManager::class.java))
    val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attrs)
        .setOnAudioFocusChangeListener { if (it < 0) job.cancel() }
        .build()
    check(audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
    try {
        play(attrs)
    } finally {
        runCatching { audio.abandonAudioFocusRequest(focus) }
    }
}

internal suspend fun speakOnDevice(
    app: Context, strings: L10n, text: String, current: () -> Boolean, call: VoiceCallPlayback? = null,
    evidence: VoiceReadEvidence? = null,
) {
    val job = currentCoroutineContext().job
    val ready = CompletableDeferred<Int>()
    val reader = TextToSpeech(app) { ready.complete(it) }
    try {
        check(withTimeout(10_000) { ready.await() } == TextToSpeech.SUCCESS)
        val locale = Locale.forLanguageTag(strings.locale.tag)
        check(reader.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE)
        // Never substitute a network-only synthesis voice for an on-device selection.
        if (reader.voice?.isNetworkConnectionRequired != false) {
            val offline = reader.voices?.firstOrNull { it.locale.language == locale.language && !it.isNetworkConnectionRequired }
            check(offline != null && reader.setVoice(offline) == TextToSpeech.SUCCESS)
        }
        withSpeechFocus(app, call) { attrs ->
            reader.setAudioAttributes(attrs)
            val handler = if (call == null) null else Handler(Looper.getMainLooper())
            var offset = 0
            for ((index, part) in speechChunks(text, minOf(1000, TextToSpeech.getMaxSpeechInputLength())).withIndex()) {
                job.ensureActive()
                if (!current()) return@withSpeechFocus
                val id = "read-$index"
                val base = offset
                offset += part.length
                val finished = CompletableDeferred<Boolean>()
                reader.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    private fun update(utteranceId: String?, position: Int) {
                        if (utteranceId == id) handler?.post {
                            if (job.isActive && finished.isActive && current()) {
                                call?.progress((base + position).toFloat() / text.length)
                            }
                        }
                    }
                    override fun onStart(utteranceId: String?) {
                        if (utteranceId == id && job.isActive && finished.isActive) evidence?.started()
                        update(utteranceId, 0)
                    }
                    override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) = update(utteranceId, end)
                    override fun onDone(utteranceId: String?) { if (utteranceId == id) finished.complete(true) }
                    @Deprecated("Android legacy callback")
                    override fun onError(utteranceId: String?) { if (utteranceId == id) finished.complete(false) }
                    override fun onError(utteranceId: String?, errorCode: Int) {
                        if (utteranceId == id) finished.complete(false)
                    }
                })
                evidence?.requested(false)
                check(reader.speak(part, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS)
                check(withTimeout(300_000) { finished.await() })
            }
        }
    } finally {
        runCatching { reader.stop() }
        runCatching { reader.shutdown() }
    }
}

/** Decode bytes only. No URLs from server responses, external players or temporary recordings. */
private class SpeechBytes(private val data: ByteArray) : MediaDataSource() {
    override fun getSize() = data.size.toLong()
    override fun close() = Unit
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position < 0 || position >= data.size) return -1
        val start = position.toInt()
        val count = minOf(size, data.size - start)
        data.copyInto(buffer, offset, start, start + count)
        return count
    }
}

internal suspend fun playCloudVoice(
    app: Context, bytes: ByteArray, pcm: Boolean, current: () -> Boolean, call: VoiceCallPlayback? = null,
    evidence: VoiceReadEvidence? = null,
) {
    evidence?.opening()
    val encoded = if (pcm) {
        // DeepSeek PCM is mono, 24 kHz, signed little-endian 16 bit.
        require(bytes.size % 2 == 0)
        ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + bytes.size).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(24000).putInt(48000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(bytes.size)
            .array() + bytes
    } else {
        val magic = String(bytes, 0, minOf(12, bytes.size), Charsets.ISO_8859_1)
        require((magic.startsWith("RIFF") && magic.startsWith("WAVE", 8)) || magic.startsWith("OggS") ||
            magic.startsWith("ID3") || magic.startsWith("fLaC") || magic.startsWith("ftyp", 4) ||
            (bytes.size > 1 && bytes[0] == (-1).toByte() && bytes[1].toInt() and 0xe0 == 0xe0))
        bytes
    }
    val player = MediaPlayer()
    val prepared = CompletableDeferred<Unit>()
    val finished = CompletableDeferred<Unit>()
    try {
        player.setOnPreparedListener { prepared.complete(Unit) }
        player.setOnCompletionListener { finished.complete(Unit) }
        player.setOnErrorListener { _, _, _ ->
            val failure = IllegalStateException()
            prepared.completeExceptionally(failure)
            finished.completeExceptionally(failure)
            true
        }
        if (call != null) player.setAudioAttributes(communicationAudio())
        player.setDataSource(SpeechBytes(encoded))
        player.prepareAsync()
        withTimeout(10_000) { prepared.await() }
        withSpeechFocus(app, call) {
            currentCoroutineContext().ensureActive()
            if (!current()) return@withSpeechFocus
            call?.attach(player)
            player.start()
            evidence?.started()
            withTimeout(300_000) {
                if (call != null) {
                    val length = player.duration.coerceAtLeast(1)
                    while (!finished.isCompleted && current()) {
                        call.progress((player.currentPosition.toFloat() / length).coerceIn(0f, 1f))
                        withTimeoutOrNull(55L) { finished.await() }
                    }
                }
                if (current()) finished.await()
            }
        }
    } finally {
        call?.attach(null)
        player.release()
        if (encoded !== bytes) encoded.fill(0)
    }
}
