package io.github.kouzakiumi.dsh_pocket.shell

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.annotation.RequiresApi
import io.github.kouzakiumi.dsh_pocket.core.design.DshBeat
import io.github.kouzakiumi.dsh_pocket.core.design.DshFeedback
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The 2.3.25 Android motor and SoundPool implementation. The old engine callback and
 * cache-file protocol are replaced by lifecycle ownership and APK asset descriptors.
 */
internal class AndroidFeedback(
    private val context: Context,
    private val fallback: (DshBeat) -> Unit,
) : DshFeedback, AutoCloseable {
    var preferences = FeedbackPreferences()
    private var foreground = false
    private var lastTexture: Long? = null
    private var lastDetent: Long? = null
    private var vibrator: Vibrator? = null

    /** The last haptic started, and until when (uptime ms) it may still be playing. */
    private var lastHaptic: String? = null
    private var lastHapticUntil = 0L
    private var pool: SoundPool? = null
    private val sounds = HashMap<String, Int>()
    private val ready = HashSet<Int>()

    /** The last stream each sound started, so [stop] can cut it short. */
    private val playing = HashMap<String, Int>()

    /** Sounds asked for while still decoding, by load id: the name and when (uptime ms). */
    private val wanted = HashMap<Int, Pair<String, Long>>()
    private val plans = HashMap<String, List<Step>>()
    private var primitives: Primitives? = null
    private var motor: Motor? = null

    /** Starts a tuned motor's later beats (tokened by the haptic's name). */
    private val later = Handler(Looper.getMainLooper())

    /** One beat: ms from the start, 0–1 strength, 0–1 sharpness, and a swell's length in ms (0: a tap). */
    private data class Beat(val at: Int, val intensity: Float, val sharpness: Float, val swell: Int)

    /** A haptic as this phone plays it: [effect] from [at] ms after the start, [length] ms long (a ramp's). */
    private class Step(val at: Int, val effect: VibrationEffect, val length: Int = 0)

    /** How this phone plays a haptic, the finest first (see the class comment). */
    private enum class Motor { COMPOSED, TUNED, AMPLITUDE, BASIC }

    // app/lib/feel/feel_patterns.dart. Keep the original tap order and swell lengths.
    private val patterns = mapOf(
        "tick" to listOf(Beat(0, .40f, .80f, 0)),
        "tap" to listOf(Beat(0, .55f, .60f, 0)),
        "press" to listOf(Beat(0, .75f, .45f, 0)),
        "thud" to listOf(Beat(0, .95f, .20f, 0)),
        "detent" to listOf(Beat(0, .30f, .95f, 0)),
        "threshold" to listOf(Beat(0, .60f, .70f, 0)),
        "on" to listOf(Beat(0, .62f, .85f, 0)),
        "off" to listOf(Beat(0, .45f, .25f, 0)),
        "send" to listOf(Beat(0, .30f, .50f, 40), Beat(45, .62f, .70f, 0)),
        "stream" to listOf(Beat(0, .26f, .35f, 0)),
        "streamBreak" to listOf(Beat(0, .42f, .50f, 0)),
        "streamCode" to listOf(Beat(0, .22f, .90f, 0)),
        "toolStart" to listOf(Beat(0, .45f, .85f, 0)),
        "toolDone" to listOf(Beat(0, .30f, .70f, 0), Beat(55, .42f, .80f, 0)),
        "toolFail" to listOf(Beat(0, .55f, .25f, 0)),
        "settle" to listOf(Beat(0, .35f, .30f, 0)),
        "success" to listOf(Beat(0, .45f, .40f, 0), Beat(110, .85f, .55f, 0)),
        "approval" to listOf(Beat(0, .70f, .60f, 0), Beat(150, .70f, .60f, 0)),
        "question" to listOf(Beat(0, .52f, .35f, 0), Beat(150, .64f, .80f, 0)),
        "error" to listOf(Beat(0, 1f, .35f, 0), Beat(85, .75f, .30f, 0), Beat(170, .50f, .25f, 0)),
        "stopped" to listOf(Beat(0, .50f, .15f, 0)),
        "launch" to listOf(Beat(430, .32f, .30f, 0), Beat(760, .20f, .25f, 240), Beat(1000, .50f, .35f, 0), Beat(1620, .22f, .20f, 290), Beat(1930, .62f, .30f, 0), Beat(2250, .30f, .85f, 0)),
        "modeWork" to listOf(Beat(0, .25f, .60f, 420), Beat(480, .78f, .85f, 0)),
        "micOn" to listOf(Beat(0, .40f, .70f, 0), Beat(65, .55f, .90f, 0)),
        "micOff" to listOf(Beat(0, .55f, .90f, 0), Beat(65, .40f, .70f, 0)),
    )

    init {
        vibrator = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            }?.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && it.hasVibrator() }
        }.getOrNull()
    }

    override val fineMotor: Boolean by lazy {
        runCatching { vibrator?.let { motor(it) } in setOf(Motor.COMPOSED, Motor.TUNED) }.getOrDefault(false)
    }

    fun resume() {
        foreground = true
        if (preferences.sounds && pool == null) runCatching { load() }
    }

    fun pause() {
        foreground = false
        wanted.clear()
        later.removeCallbacksAndMessages(null)
        playing.keys.toList().forEach { stop(it) }
        lastHaptic?.let { runCatching { stop(it) } }
        lastTexture = null
        lastDetent = null
    }

    override fun close() {
        pause()
        pool?.setOnLoadCompleteListener(null)
        pool?.release()
        pool = null
        sounds.clear()
        ready.clear()
    }

    override fun emit(beat: DshBeat, haptic: Boolean, sound: Boolean) {
        if (!foreground) return
        if (haptic && preferences.haptics && (!beat.texture || preferences.stream) && (!beat.fine || fineMotor)) {
            val now = SystemClock.uptimeMillis()
            if (beat.texture) {
                val gap = if (beat == DshBeat.Stream || beat == DshBeat.StreamCode) 90L else 45L
                if (lastTexture?.let { now - it < gap } == true) return
                lastTexture = now
            }
            if (beat == DshBeat.Detent) {
                if (lastDetent?.let { now - it < 35L } == true) return
                lastDetent = now
            }
            runCatching { if (vibrator != null) vibrate(beat.wire) else fallback(beat) }
        }
        if (sound && preferences.sounds && beat.sound != null) runCatching {
            if (pool == null) load()
            play(beat.wire)
        }
    }

    private fun vibrate(name: String) {
        val vibrator = vibrator ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val steps = plans.getOrPut(name) { plan(vibrator, patterns[name] ?: return) ?: return }
        // A new haptic takes over from one still playing, as one vibration does from another.
        later.removeCallbacksAndMessages(null)
        val start = SystemClock.uptimeMillis()
        for (step in steps) {
            if (step.at <= 0) {
                vibrateNow(vibrator, step.effect)
            } else {
                later.postAtTime({
                    vibrateNow(vibrator, step.effect)
                    // Started late on a stalled thread, it still plays for [stop] to cut short.
                    lastHapticUntil = max(lastHapticUntil, SystemClock.uptimeMillis() + step.length + 150)
                }, name, start + step.at)
            }
        }
        lastHaptic = name
        lastHapticUntil = start + (patterns[name]?.maxOfOrNull { it.at + it.swell } ?: 0) + 150
    }

    private fun vibrateNow(vibrator: Vibrator, effect: VibrationEffect) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, TOUCH)
        }
    }

    /** What this phone's motor can do, asked once. */
    private fun motor(vibrator: Vibrator): Motor = motor ?: when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && Primitives(vibrator).also { primitives = it }.crisp ->
            Motor.COMPOSED
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && tunedClicks(vibrator) -> Motor.TUNED
        vibrator.hasAmplitudeControl() -> Motor.AMPLITUDE
        else -> Motor.BASIC
    }.also {
        motor = it
        Log.i(TAG, "haptics: $it")
    }

    /** The motor plays the phone maker's own TICK, CLICK and HEAVY_CLICK (not the framework's stand-ins). */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun tunedClicks(vibrator: Vibrator) = vibrator.areEffectsSupported(*TUNED_CLICKS).all {
        it == Vibrator.VIBRATION_EFFECT_SUPPORT_YES
    }

    private fun plan(vibrator: Vibrator, beats: List<Beat>): List<Step>? {
        if (beats.isEmpty()) return null
        val motor = motor(vibrator)
        if (motor == Motor.COMPOSED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            composed(vibrator, beats)?.let { return listOf(Step(0, it)) }
        }
        if (motor == Motor.TUNED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tuned(vibrator, beats)?.let { return it }
        }
        if (vibrator.hasAmplitudeControl()) return listOf(Step(0, waveform(beats)))
        return predefined(beats)?.let { listOf(Step(0, it)) }
    }

    /**
     * Each tap the motor's own click nearest its strength, each swell a ramp where the motor has
     * amplitude control (the click at its end takes over from it); started on time by [vibrate].
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun tuned(vibrator: Vibrator, beats: List<Beat>): List<Step>? {
        val steps = ArrayList<Step>()
        for ((index, beat) in beats.withIndex()) {
            if (beat.swell > 0) {
                if (!vibrator.hasAmplitudeControl()) continue
                val end = beats.getOrNull(index + 1)?.at ?: (beat.at + beat.swell)
                val length = minOf(beat.swell, end - beat.at)
                if (length > 0) steps.add(Step(beat.at, waveform(listOf(beat.copy(at = 0, swell = length))), length))
            } else {
                val id = when {
                    beat.intensity < 0.55f -> VibrationEffect.EFFECT_TICK
                    beat.intensity < 0.8f -> VibrationEffect.EFFECT_CLICK
                    else -> VibrationEffect.EFFECT_HEAVY_CLICK
                }
                steps.add(Step(beat.at, VibrationEffect.createPredefined(id)))
            }
        }
        return steps.ifEmpty { null }
    }

    /** What the motor can play, asked once (reliable from Android 12). */
    @RequiresApi(Build.VERSION_CODES.S)
    private class Primitives(vibrator: Vibrator) {
        private val ids = intArrayOf(
            VibrationEffect.Composition.PRIMITIVE_CLICK,
            VibrationEffect.Composition.PRIMITIVE_TICK,
            VibrationEffect.Composition.PRIMITIVE_THUD,
            VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
            VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
            VibrationEffect.Composition.PRIMITIVE_SLOW_RISE,
        )
        private val supported = ids.zip(vibrator.arePrimitivesSupported(*ids).toList()).toMap()
        private val lengths = ids.zip(vibrator.getPrimitiveDurations(*ids).toList()).toMap()

        fun has(id: Int) = supported[id] == true
        fun length(id: Int) = lengths[id] ?: 0

        /** The two every tap falls back on. */
        val crisp get() =
            has(VibrationEffect.Composition.PRIMITIVE_CLICK) && has(VibrationEffect.Composition.PRIMITIVE_TICK)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun composed(vibrator: Vibrator, beats: List<Beat>): VibrationEffect? {
        val kit = primitives ?: Primitives(vibrator).also { primitives = it }
        val click = VibrationEffect.Composition.PRIMITIVE_CLICK
        val tick = VibrationEffect.Composition.PRIMITIVE_TICK
        if (!kit.crisp) return null
        // Round taps want the low primitives; a motor without them plays the crisp ones instead.
        fun tap(beat: Beat): Pair<Int, Float> {
            val light = beat.intensity < 0.45f
            val round = beat.sharpness < 0.5f
            val id = when {
                round && light && kit.has(VibrationEffect.Composition.PRIMITIVE_LOW_TICK) ->
                    VibrationEffect.Composition.PRIMITIVE_LOW_TICK
                round && !light && kit.has(VibrationEffect.Composition.PRIMITIVE_THUD) ->
                    VibrationEffect.Composition.PRIMITIVE_THUD
                light -> tick
                else -> click
            }
            // The light primitives are faint at their own full scale: a light beat sits higher in it.
            val scale = if (light) (beat.intensity * 1.8f).coerceIn(0.2f, 1f) else beat.intensity.coerceIn(0.2f, 1f)
            return id to scale
        }
        val composition = VibrationEffect.startComposition()
        var cursor = 0 // where the last primitive ends, ms
        var added = 0
        for ((index, beat) in beats.withIndex()) {
            val (id, scale, start) = if (beat.swell > 0) {
                val rise = if (beat.swell >= 250) VibrationEffect.Composition.PRIMITIVE_SLOW_RISE else VibrationEffect.Composition.PRIMITIVE_QUICK_RISE
                if (!kit.has(rise)) continue
                // The swell ends where it should, however long this motor's rise is...
                val from = max(beat.at, beat.at + beat.swell - kit.length(rise))
                // ...or is left out if it would run into the next beat: the taps keep time with the sound.
                val next = beats.getOrNull(index + 1)
                if (next != null && max(cursor, from) + kit.length(rise) > next.at) continue
                Triple(rise, beat.intensity.coerceIn(0.1f, 1f), from)
            } else {
                val (id, scale) = tap(beat)
                Triple(id, scale, beat.at)
            }
            composition.addPrimitive(id, scale, max(0, start - cursor))
            cursor = max(cursor, start) + kit.length(id)
            added++
        }
        return if (added == 0) null else composition.compose()
    }

    /** A pulse per tap (sharp: shorter and harder), a ramp per swell. */
    private fun waveform(beats: List<Beat>): VibrationEffect {
        val timings = ArrayList<Long>()
        val amplitudes = ArrayList<Int>()
        var cursor = 0
        fun hold(ms: Int, amplitude: Int) {
            if (ms <= 0) return
            timings.add(ms.toLong())
            amplitudes.add(amplitude)
            cursor += ms
        }
        for (beat in beats) {
            hold(beat.at - cursor, 0)
            if (beat.swell > 0) {
                val steps = 4
                val each = max(1, beat.swell / steps)
                for (step in 1..steps) hold(each, amplitude(beat.intensity * step / steps))
            } else {
                hold(if (beat.sharpness >= 0.5f) 12 else 22, amplitude(beat.intensity))
            }
        }
        return VibrationEffect.createWaveform(timings.toLongArray(), amplitudes.toIntArray(), -1)
    }

    private fun amplitude(intensity: Float) = (intensity.coerceIn(0f, 1f) * 255).roundToInt().coerceIn(1, 255)

    /** The phone maker's own effect nearest the pattern. */
    private fun predefined(beats: List<Beat>): VibrationEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val taps = beats.filter { it.swell == 0 }
        val strongest = taps.maxOfOrNull { it.intensity } ?: return null
        val id = when {
            taps.size > 1 -> VibrationEffect.EFFECT_DOUBLE_CLICK
            strongest >= 0.75f -> VibrationEffect.EFFECT_HEAVY_CLICK
            strongest >= 0.45f -> VibrationEffect.EFFECT_CLICK
            else -> VibrationEffect.EFFECT_TICK
        }
        return VibrationEffect.createPredefined(id)
    }

    private fun load() {
        val player = pool ?: SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(SOUNDS)
            .build()
            .also { created ->
                created.setOnLoadCompleteListener { player, id, status ->
                    if (player !== pool) return@setOnLoadCompleteListener
                    val want = wanted.remove(id)
                    if (status != 0) return@setOnLoadCompleteListener
                    ready.add(id)
                    // Asked for while it decoded (the launch sound, right after `load`): still in time?
                    if (want != null && SystemClock.uptimeMillis() - want.second <= LATE_MS) {
                        start(player, want.first, id)
                    }
                }
                pool = created
            }
        for (beat in DshBeat.entries) {
            val file = beat.sound ?: continue
            runCatching {
                context.assets.openFd("sounds/$file.wav").use { sounds[beat.wire] = player.load(it, 1) }
            }
        }
    }

    private fun play(name: String) {
        val player = pool ?: return
        val id = sounds[name] ?: return
        if (id !in ready) {
            // `load` answers before SoundPool has decoded: the sound starts once it has, if still in time.
            wanted[id] = name to SystemClock.uptimeMillis()
            return
        }
        start(player, name, id)
    }

    private fun start(player: SoundPool, name: String, id: Int) {
        if (!foreground || !preferences.sounds || player !== pool) return
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio != null && audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        // Do Not Disturb in any form (priority, alarms, none): the filters after ALL.
        val zen = context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter ?: 0
        if (zen > NotificationManager.INTERRUPTION_FILTER_ALL) return
        val stream = player.play(id, 1f, 1f, 1, 0, 1f)
        if (stream != 0) playing[name] = stream
    }

    /**
     * Cuts [name] short if it is still ringing, or keeps it from starting if it is still decoding
     * (the launch sound, when the launch screen is skipped); and the haptic of that name, if it is
     * the one still playing (the launch's runs over two seconds).
     */
    private fun stop(name: String) {
        if (lastHaptic == name) {
            // Its beats still to come, however late this is (a stalled main thread may not have
            // started them yet); the motor only while it may still be playing.
            later.removeCallbacksAndMessages(null)
            if (SystemClock.uptimeMillis() < lastHapticUntil) vibrator?.cancel()
            lastHaptic = null
        }
        sounds[name]?.let { wanted.remove(it) }
        val stream = playing.remove(name) ?: return
        pool?.stop(stream)
    }

    companion object {
        private const val TAG = "DshFeel"

        /** How late a sound asked for while decoding may still start, ms. */
        private const val LATE_MS = 300L
        private val TUNED_CLICKS = intArrayOf(
            VibrationEffect.EFFECT_TICK,
            VibrationEffect.EFFECT_CLICK,
            VibrationEffect.EFFECT_HEAVY_CLICK,
        )

        /** A vibration before Android 13: sonification is what the system takes as touch feedback. */
        private val TOUCH: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        /** The sounds: with the media volume, mixed with whatever else plays (no focus taken). */
        private val SOUNDS: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }
}
