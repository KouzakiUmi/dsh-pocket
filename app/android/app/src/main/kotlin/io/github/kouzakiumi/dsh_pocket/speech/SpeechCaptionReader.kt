package io.github.kouzakiumi.dsh_pocket.speech

import android.content.Context
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import io.github.kouzakiumi.dsh_pocket.settings.VoiceCaptionPaths
import io.github.kouzakiumi.dsh_pocket.settings.withVoiceCaptionModel
import io.github.kouzakiumi.dsh_pocket.voice.StreamingPcm
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** One tap on the recorder already in use. No microphone, files or network of its own.
 * Only partial captions use this local decoder. The selected ASR owns final transcription. */
internal class SpeechCaptionReader(
    context: Context, private val source: String, private val words: (String) -> Unit,
) : AutoCloseable {
    private class Frame(val pcm: ByteArray, val valid: () -> Boolean)
    private val id = next.incrementAndGet()
    private val frames = Channel<Frame>(50, onUndeliveredElement = { it.pcm.fill(0) })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            try {
                withVoiceCaptionModel(context) { files -> listen(files) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Optional captions failing must not terminate a working voice call.
            } catch (_: LinkageError) {
                // An incompatible native library cannot be substituted with a network service.
            } finally {
                close()
            }
        }
    }

    private suspend fun listen(files: VoiceCaptionPaths) {
        val recognizer = OnlineRecognizer(config = OnlineRecognizerConfig(
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = files.encoder, decoder = files.decoder, joiner = files.joiner),
                tokens = files.tokens, modelType = "zipformer", numThreads = 2, debug = false),
            endpointConfig = EndpointConfig(
                rule2 = EndpointRule(true, 1f, 0f),
                rule3 = EndpointRule(false, 0f, 110f)),
        ))
        try {
            val stream = recognizer.createStream()
            try {
                withContext(Dispatchers.Main.immediate) {
                    ensureActive()
                    StreamingPcm.enable(source, id) { tap, pcm, valid ->
                        if (!valid() || !StreamingPcm.current(tap) ||
                            !frames.trySend(Frame(pcm) { StreamingPcm.current(tap) && valid() }).isSuccess) pcm.fill(0)
                    }
                }
                var previous = ""
                var priorOwner: (() -> Boolean)? = null
                for (frame in frames) {
                    try {
                        currentCoroutineContext().ensureActive()
                        if (!frame.valid()) continue
                        if (priorOwner?.invoke() == false) {
                            recognizer.reset(stream)
                            previous = ""
                        }
                        priorOwner = frame.valid
                        val samples = speechSamples(frame.pcm)
                        try { stream.acceptWaveform(samples, 16000) } finally { samples.fill(0f) }
                        var decoded = false
                        while (recognizer.isReady(stream)) {
                            currentCoroutineContext().ensureActive()
                            recognizer.decode(stream)
                            decoded = true
                        }
                        if (!decoded) continue
                        files.passed()
                        val text = recognizer.getResult(stream).text.trim()
                        val endpoint = recognizer.isEndpoint(stream)
                        if (endpoint) recognizer.reset(stream)
                        if (text != previous && (!endpoint || text.isNotEmpty())) {
                            withContext(Dispatchers.Main.immediate) { if (frame.valid()) words(text) }
                        }
                        previous = if (endpoint) "" else text
                    } finally { frame.pcm.fill(0) }
                }
            } finally { stream.release() }
        } finally { recognizer.release() }
    }

    override fun close() {
        StreamingPcm.disable(id)
        frames.cancel()
        scope.cancel()
    }

    private companion object { val next = AtomicLong() }
}

internal fun speechSamples(pcm: ByteArray): FloatArray {
    require(pcm.size % 2 == 0)
    return FloatArray(pcm.size / 2) { i ->
        ((pcm[2 * i].toInt() and 255) or (pcm[2 * i + 1].toInt() shl 8)) / 32768f
    }
}
