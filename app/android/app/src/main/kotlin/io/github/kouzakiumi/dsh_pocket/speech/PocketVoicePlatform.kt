package io.github.kouzakiumi.dsh_pocket.speech

import android.content.Context
import io.github.kouzakiumi.dsh_pocket.files.GuestFiles
import io.github.kouzakiumi.dsh_pocket.runtime.DshService
import io.github.kouzakiumi.dsh_pocket.nativemedia.MicArbiter
import io.github.kouzakiumi.dsh_pocket.settings.VoicePlatform
import io.github.kouzakiumi.dsh_pocket.settings.VoiceCallDevice
import io.github.kouzakiumi.dsh_pocket.settings.VoiceCallEvents
import io.github.kouzakiumi.dsh_pocket.voice.VoiceDiagnostics
import io.github.kouzakiumi.dsh_pocket.voice.WavRecorder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class PocketVoicePlatform : VoicePlatform {
    override fun voiceRoot(context: Context) = GuestFiles.rootfs(context)

    override fun voiceNotice(context: Context, line: String?, progress: Int?) {
        DshService.setVoiceLine(context, line, progress)
    }

    override fun liveWords(context: Context, call: Boolean, words: (String) -> Unit): AutoCloseable =
        SpeechCaptionReader(context, if (call) "call" else "dictation", words)

    override suspend fun openCall(
        context: Context, pause: String, bargeIn: Boolean, speaker: Boolean, events: VoiceCallEvents,
    ): VoiceCallDevice? {
        val lease = claimMicrophone() ?: return null
        return PocketCallDevice.open(context, lease, events, pause, bargeIn, speaker)
    }

    override fun claimMicrophone(): AutoCloseable? {
        if (MicArbiter.dictating) return null
        val token = MicArbiter.beginDictation()
        return AutoCloseable { MicArbiter.endDictation(token) }
    }

    override fun systemFailed(context: Context): Boolean {
        val environment = VoiceDiagnostics.environment(context)
        return (!environment.recognizerAvailable && environment.onDeviceAvailable != true) ||
            VoiceDiagnostics.unreliable(context, environment)
    }

    override fun diagnostics(context: Context, error: Int?) {
        val environment = VoiceDiagnostics.environment(context)
        if (error == null) VoiceDiagnostics.success(context, environment)
        else VoiceDiagnostics.failure(context, environment, error, "listen")
    }

    override fun recordVoiceStage(context: Context, stage: String, backend: String, code: Int?) {
        io.github.kouzakiumi.dsh_pocket.diagnostics.DiagnosticsEvidence.record(
            context.applicationContext, "voiceStages", mapOf("stage" to stage, "backend" to backend, "code" to code),
        ) { _, _ -> }
    }

    override suspend fun capture(
        seconds: Int, stop: CompletableDeferred<Unit>, ready: () -> Unit, level: (Float) -> Unit,
    ): ByteArray? = withContext(Dispatchers.IO) {
        val job = coroutineContext.job
        val recorder = WavRecorder(
            maxSeconds = seconds.coerceIn(1, 120),
            onLevel = { level(it.toFloat()) },
            onLimit = { stop.complete(Unit) },
            onError = { stop.completeExceptionally(IllegalStateException("record")) },
            isCurrentCapture = { job.isActive },
        )
        try {
            ensureActive()
            check(recorder.start())
            ready()
            withTimeout((seconds + 5L) * 1000) { stop.await() }
            recorder.finish()
        } finally {
            // Release has to join the capture thread even on lifecycle cancellation.
            recorder.discard()
        }
    }
}
