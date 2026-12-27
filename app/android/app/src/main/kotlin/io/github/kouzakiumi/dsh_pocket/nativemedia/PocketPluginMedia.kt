package io.github.kouzakiumi.dsh_pocket.nativemedia

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import io.github.kouzakiumi.dsh_pocket.settings.PluginMediaDevice
import io.github.kouzakiumi.dsh_pocket.settings.PluginMediaHost
import java.io.File

/** NativeMediaPlugin's on-device policy, with one identity-bound handle replacing the Flutter channels. */
class PocketPluginMedia(context: Context? = null) : PluginMediaHost {
    override val microphone = context?.packageManager?.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) == true
    private var active: Device? = null
    @Volatile
    override var available = true
        private set

    override fun activate(
        activity: Activity, owner: String, pluginTitle: String, topDp: Float,
        event: (String, String?, Boolean) -> Unit,
    ): PluginMediaDevice? {
        val lifecycle = (activity as? LifecycleOwner)?.lifecycle ?: return null
        if (!available || activity.isFinishing || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return null
        active?.revoke("replaced")
        if (!available || active != null) return null
        return Device(activity, lifecycle, owner, pluginTitle.take(24), event).also {
            active = it
            it.attach(topDp)
        }
    }

    private inner class Device(
        val activity: Activity, val lifecycle: Lifecycle, val token: String, val title: String,
        val event: (String, String?, Boolean) -> Unit,
    ) : PluginMediaDevice, ClipPlayer.Listener {
        private var player: ClipPlayer? = null
        private var capture: VoiceCapture? = null
        private val mic = MicArbiter.Holder { revoke("dictation") }
        private val overlays = MediaOverlays({ revoke("user") }, { emit("overlay.closed", "user") })
        private val observer = LifecycleEventObserver { _, state ->
            if (state == Lifecycle.Event.ON_STOP || state == Lifecycle.Event.ON_DESTROY) revoke("background")
        }

        fun attach(topDp: Float) {
            overlays.attach(activity)
            overlays.setTop(topDp)
            lifecycle.addObserver(observer)
        }

        private fun onScreen() = active === this && available && !activity.isFinishing &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

        override fun play(file: File, contentType: String): Boolean {
            if (!onScreen()) return false
            val clip = ClipPath.allowed(activity.cacheDir, token, file.path, contentType) ?: return false
            val p = player ?: ClipPlayer(activity.applicationContext, this).also { player = it }
            return p.play(clip)
        }

        override fun pause(): Boolean {
            if (!onScreen() || player?.pause() != true) return false
            capture?.setPlaying(false)
            return true
        }

        override fun resume(): Boolean {
            if (!onScreen() || player?.resume() != true) return false
            capture?.setPlaying(player?.playing == true)
            return true
        }

        override fun stop(): Boolean {
            if (active !== this) return false
            capture?.setPlaying(false)
            return release(player?.release() != false)
        }

        override fun onStarted() { capture?.setPlaying(true) }
        override fun onEnded() = playerEvent("audio.ended")
        override fun onStopped(reason: String) = playerEvent("audio.stopped", reason)
        override fun onError(reason: String) = playerEvent("audio.error", reason)

        private fun playerEvent(kind: String, reason: String? = null) {
            capture?.setPlaying(false)
            emit(kind, reason)
        }

        override fun startVoice(): String? {
            if (!microphone || !onScreen() || activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED) return "permission"
            if (capture?.active == true) return null
            if (!MicArbiter.acquire(mic)) return "busy"
            try {
                if (!overlays.showIndicator(title)) return "indicator"
                val recorder = VoiceCapture(Handler(Looper.getMainLooper()), ::speech) { reason ->
                    if (stopVoice()) emit("voice.error", reason) else revoke("capture")
                }
                capture = recorder
                if (!recorder.start()) return "capture"
                recorder.setPlaying(player?.playing == true)
                return null
            } finally {
                if (capture?.active != true) stopVoice()
            }
        }

        private fun speech(edge: SpeechGate.Edge) {
            if (active !== this || capture?.active != true) return
            when (edge) {
                // Never put a network round trip in the path that interrupts the clip.
                SpeechGate.Edge.START -> if (stop()) emit("voice.speechStart", localStopped = true) else revoke("player")
                SpeechGate.Edge.END -> emit("voice.speechEnd")
                SpeechGate.Edge.NONE -> Unit
            }
        }

        override fun stopVoice(): Boolean {
            if (active !== this) return false
            val closed = capture?.stop() != false
            MicArbiter.release(mic)
            overlays.hideIndicator()
            return release(closed)
        }

        override fun caption(text: String, update: Boolean): Boolean {
            if (!onScreen() || text.length > 480 || text.codePointCount(0, text.length) > 240 ||
                text.toByteArray().size > 1024) return false
            val line = text.replace(Regex("[\\u0000-\\u001f\\u007f]+"), " ").trim()
            return if (update) overlays.updateCaption(line) else overlays.showCaption(line)
        }

        override fun hideCaption() {
            if (active === this) overlays.hideCaption()
        }

        private fun emit(kind: String, reason: String? = null, localStopped: Boolean = false) {
            if (active === this) event(kind, reason, localStopped)
        }

        fun revoke(reason: String) {
            if (active !== this) return
            close()
            event("owner.revoked", reason, false)
        }

        private fun release(success: Boolean): Boolean {
            if (!success) available = false
            return success
        }

        override fun close(): Boolean {
            if (active !== this) return available
            lifecycle.removeObserver(observer)
            release(runCatching { stop() }.getOrDefault(false))
            release(runCatching { stopVoice() }.getOrDefault(false))
            active = null
            overlays.hideAll()
            overlays.attach(null)
            return available
        }
    }
}
