package io.github.kouzakiumi.dsh_pocket.speech

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.github.kouzakiumi.dsh_pocket.nativemedia.NativeTrial
import io.github.kouzakiumi.dsh_pocket.nativemedia.SpeechGates
import io.github.kouzakiumi.dsh_pocket.nativemedia.TurnPause
import io.github.kouzakiumi.dsh_pocket.settings.VoiceCallDevice
import io.github.kouzakiumi.dsh_pocket.settings.VoiceCallEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Owns the call audio route, microphone and service together. A failed open releases all three. */
internal class PocketCallDevice private constructor(
    private val app: Context, private val lease: AutoCloseable, private val events: VoiceCallEvents,
) : VoiceCallDevice, VoiceCallService.Callbacks, CallCapture.Listener {
    private val audio = requireNotNull(app.getSystemService(AudioManager::class.java))
    private val previousMode = audio.mode
    @Suppress("DEPRECATION")
    private val previousSpeaker = if (Build.VERSION.SDK_INT < 31) audio.isSpeakerphoneOn else false
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS && live) events.failure() }
        .build()
    private var live = false
    private var closed = false
    private val capture = CallCapture(Handler(Looper.getMainLooper()), this) { echo ->
        val marks = NativeTrial.marks(app.getSharedPreferences("speech_native", Context.MODE_PRIVATE))
        SpeechGates.create(app.assets, echo, marks)
    }

    companion object {
        private val headsets = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)

        suspend fun open(
            app: Context, lease: AutoCloseable, events: VoiceCallEvents, pause: String, bargeIn: Boolean, speaker: Boolean,
        ): PocketCallDevice? {
            var device: PocketCallDevice? = null
            try {
                if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null
                val call = PocketCallDevice(app, lease, events)
                device = call
                call.configure(pause, bargeIn)
                call.audio.mode = AudioManager.MODE_IN_COMMUNICATION
                if (call.audio.requestAudioFocus(call.focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return null
                call.speaker(speaker)
                // Native model setup may be slow on the first call. Even a cancelled open must
                // finish the recorder's startup before stop() can safely release this lease.
                if (!withContext(Dispatchers.IO) { call.capture.start() }) return null
                currentCoroutineContext().ensureActive()
                call.live = true
                return call
            } finally {
                if (device == null) lease.close() else if (!device.live) device.close()
            }
        }
    }

    override fun onSpeechStart(overPlayback: Boolean) {
        if (live && !capture.muted) events.speechStarted(overPlayback)
    }
    override fun onUtterance(wav: ByteArray, ms: Int) {
        if (live && !capture.muted) events.utterance(wav, ms) else wav.fill(0)
    }
    override fun onLevel(value: Double) { if (live) events.micLevel(value.toFloat()) }
    override fun onError(reason: String) { if (live) events.failure() }
    override fun onToggleMute() { if (live) events.toggleMute() }
    override fun onHangUp() { if (live) events.hangUp() }
    override fun onBackgroundChanged(active: Boolean) { if (live) events.backgroundChanged(active) }

    override fun background(enabled: Boolean, title: String) {
        if (!live) return
        val manager = app.getSystemService(NotificationManager::class.java)
        val visible = manager?.areNotificationsEnabled() == true &&
            manager.getNotificationChannel(VoiceCallService.CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
        if (!enabled || !visible) {
            VoiceCallService.stop()
            events.backgroundChanged(false)
            return
        }
        if (!VoiceCallService.start(app, title, capture.muted, this)) events.backgroundChanged(false)
        else if (VoiceCallService.isRunning) events.backgroundChanged(true)
        // On a fresh start wait for actual promotion before allowing a background capture.
    }

    override fun mute(value: Boolean) {
        if (!live) return
        capture.muted = value
        VoiceCallService.updateMuted(value)
    }

    override fun configure(pause: String, bargeIn: Boolean) {
        capture.pause = TurnPause.of(pause)
        capture.bargeIn = bargeIn
    }

    override fun playing(value: Boolean) { if (live) capture.setPlaying(value) }

    @Suppress("DEPRECATION")
    override fun speaker(value: Boolean): Boolean {
        if (closed) return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val devices = audio.availableCommunicationDevices
                val target = devices.firstOrNull { it.type in headsets } ?: devices.firstOrNull {
                    it.type == if (value) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                }
                if (target != null && audio.setCommunicationDevice(target)) target.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                else audio.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            } else {
                audio.isSpeakerphoneOn = value && audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { it.type in headsets }
                audio.isSpeakerphoneOn
            }
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    override fun close() {
        if (closed) return
        closed = true
        live = false
        try {
            capture.stop()
        } finally {
            VoiceCallService.stop()
            runCatching { audio.abandonAudioFocusRequest(focus) }
            runCatching {
                if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice() else audio.isSpeakerphoneOn = previousSpeaker
            }
            runCatching { audio.mode = previousMode }
            lease.close()
        }
    }
}
