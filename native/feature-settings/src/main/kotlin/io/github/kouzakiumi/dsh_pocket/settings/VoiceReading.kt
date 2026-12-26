package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeout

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
internal suspend fun speakOnDevice(app: Context, strings: L10n, text: String) {
    val job = currentCoroutineContext().job
    val audio = requireNotNull(app.getSystemService(AudioManager::class.java))
    val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attrs)
        .setOnAudioFocusChangeListener { if (it < 0) job.cancel() }
        .build()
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
        reader.setAudioAttributes(attrs)
        check(audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        for ((index, part) in speechChunks(text, minOf(1000, TextToSpeech.getMaxSpeechInputLength())).withIndex()) {
            job.ensureActive()
            val id = "read-$index"
            val finished = CompletableDeferred<Boolean>()
            reader.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) { if (utteranceId == id) finished.complete(true) }
                @Deprecated("Android legacy callback")
                override fun onError(utteranceId: String?) { if (utteranceId == id) finished.complete(false) }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    if (utteranceId == id) finished.complete(false)
                }
            })
            check(reader.speak(part, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS)
            check(withTimeout(300_000) { finished.await() })
        }
    } finally {
        runCatching { reader.stop() }
        runCatching { reader.shutdown() }
        runCatching { audio.abandonAudioFocusRequest(focus) }
    }
}
