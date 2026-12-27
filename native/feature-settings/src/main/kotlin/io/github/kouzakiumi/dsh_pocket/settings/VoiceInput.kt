package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Context
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import java.util.Base64
import java.lang.ref.WeakReference
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** Shared app microphone and WAV capture. Only the Android host owns the recorder. */
interface VoicePlatform {
    /** Only the official host installs a managed local engine and owns its model cache. */
    fun voiceRoot(context: Context): java.io.File? = null
    fun voiceNotice(context: Context, line: String?, progress: Int?) {}
    fun liveWords(context: Context, call: Boolean, words: (String) -> Unit): AutoCloseable? = null
    /** The real host supplies a continuous capture. Single-shot dictation is never used as a call. */
    suspend fun openCall(context: Context, pause: String, bargeIn: Boolean, speaker: Boolean,
                         events: VoiceCallEvents): VoiceCallDevice? = null
    fun claimMicrophone(): AutoCloseable?
    fun systemFailed(context: Context): Boolean
    fun diagnostics(context: Context, error: Int?)
    /** Only fixed call/reader stages. Never pass speech, endpoints or exception text. */
    fun recordVoiceStage(context: Context, stage: String, backend: String, code: Int?) {}
    suspend fun capture(
        seconds: Int, stop: CompletableDeferred<Unit>, ready: () -> Unit, level: (Float) -> Unit,
    ): ByteArray?
}

interface VoiceCallEvents {
    fun speechStarted(overPlayback: Boolean)
    fun utterance(wav: ByteArray, durationMs: Int)
    fun micLevel(value: Float)
    fun failure()
    fun toggleMute()
    fun hangUp()
    fun backgroundChanged(active: Boolean)
}

/** One foreground-initiated microphone lease. All callbacks and commands run on main. */
interface VoiceCallDevice : AutoCloseable {
    fun mute(value: Boolean)
    fun speaker(value: Boolean): Boolean
    fun playing(value: Boolean)
    fun configure(pause: String, bargeIn: Boolean)
    fun background(enabled: Boolean, title: String)
}

/** Remote recognition is an explicit choice for one authenticated carrier, never a persisted
 * interpretation of "engine" on another host. Local preferences survive a temporary remote. */
internal class VoiceInputSelection {
    @Volatile private var chosen: WeakReference<Any>? = null
    val changes = MutableStateFlow(0L)

    @Synchronized
    fun select(remote: Any?) {
        chosen = remote?.let { WeakReference(it) }
        changes.value++
    }

    fun allows(remote: Any?) = remote != null && chosen?.get() === remote

    fun resolve(stored: String?, remote: Any?): String = when {
        allows(remote) -> "engine"
        remote != null && stored == "engine" -> "unselected"
        else -> stored ?: "auto"
    }
}

internal val voiceSelection = VoiceInputSelection()

internal fun retryWithVoiceModel(mode: String, code: Int, listening: Boolean, partial: String) =
    mode == "auto" && listening && partial.isBlank() && code !in setOf(6, 7, 9)

internal data class VoiceProvider(
    val id: String, val name: String, val phase: String, val cloud: Boolean = false,
    val resource: String? = null, val completed: Long = 0, val failure: String? = null,
) {
    val ready get() = phase in setOf("ready", "standby", "waking")
    val preparing get() = phase in setOf("checking", "downloading", "loading", "cancelling")
}

internal data class VoiceCatalog(
    val providers: List<VoiceProvider>, val selected: String?, val language: String?, val seconds: Int,
) {
    val usable get() = seconds > 0 && providers.any { it.id == selected && it.ready }
}

private fun JsonElement?.value() = (this as? JsonPrimitive)?.contentOrNull

internal fun localVoiceCatalog(value: JsonObject) = parseVoiceCatalog(value, relay = false)

/** Local fallback never grants remote audio access. Relay choices require a prompt on every recording. */
internal fun parseVoiceCatalog(value: JsonObject, relay: Boolean): VoiceCatalog {
    val selection = value["selection"] as? JsonObject
    val bytes = value["maxAudioBytes"].value()?.toLongOrNull() ?: 4L * 1024 * 1024
    val duration = value["maxDurationSeconds"].value()?.toDoubleOrNull() ?: 120.0
    val seconds = minOf(((bytes.coerceIn(0, 4L * 1024 * 1024) - 44) / 32000).toInt(),
        duration.toInt(), 120).coerceAtLeast(0)
    val providers = (value["providers"] as? JsonArray).orEmpty().mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val location = item["location"].value()
        if (location != "host-local" && !(relay && location == "cloud")) return@mapNotNull null
        val id = item["id"].value()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val preparation = item["preparation"] as? JsonObject
        val phase = preparation?.get("phase").value() ?: "ready"
        val label = (item["name"].value() ?: id).take(120).filterNot {
            it.isISOControl() || it.category == CharCategory.FORMAT || it.category == CharCategory.LINE_SEPARATOR
        }
        VoiceProvider(id, label, phase, location == "cloud", preparation?.get("resource").value(),
            preparation?.get("completedBytes").value()?.toLongOrNull()?.coerceAtLeast(0) ?: 0L,
            (preparation?.get("failure") as? JsonObject)?.get("reason").value())
    }
    require(providers.distinctBy { it.id }.size == providers.size)
    return VoiceCatalog(providers, selection?.get("providerId").value(), selection?.get("language").value(), seconds)
}

private fun DshRpcResult.unwrap() = when (this) {
    is DshRpcResult.Ok -> value
    is DshRpcResult.Error -> throw error
}

internal suspend fun DshCarrier.voiceCatalog(relay: Boolean = false): VoiceCatalog {
    check(relay == (kind == "remote-relay"))
    check(allowsEndpoint("speech/catalog") && allowsEndpoint("speech/transcribe"))
    return parseVoiceCatalog(call("speech/catalog", timeout = 5.seconds).unwrap() as JsonObject, relay)
}

internal suspend fun DshCarrier.updateVoice(provider: VoiceProvider) {
    val action = when {
        provider.ready -> "speech/configure"
        provider.preparing -> "speech/cancelPreparation"
        else -> "speech/prepare"
    }
    check(allowsEndpoint(action))
    call(action, buildJsonObject {
        if (provider.ready) putJsonObject("patch") { put("providerId", provider.id) }
        else put("providerId", provider.id)
    }).unwrap()
}

internal suspend fun DshCarrier.transcribeVoice(catalog: VoiceCatalog, wav: ByteArray, current: () -> Boolean): String {
    require(catalog.usable && wav.size in 45..(44 + 32000 * catalog.seconds))
    val args = withContext(Dispatchers.Default) {
        buildJsonObject {
            putJsonObject("request") {
                put("providerId", requireNotNull(catalog.selected))
                catalog.language?.let { put("language", it) }
                put("audioBase64", Base64.getEncoder().encodeToString(wav))
            }
        }
    }
    check(current())
    val reply = call("speech/transcribe", args, timeout = 90.seconds).unwrap() as JsonObject
    return (reply["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
}

internal fun L10n.recognitionError(code: Int) = when (code) {
    1 -> voiceErrorNetworkTimeout
    2 -> voiceErrorNetwork
    3 -> voiceErrorAudio
    4 -> voiceErrorServer
    5 -> voiceErrorClient
    6 -> voiceErrorSpeechTimeout
    7 -> voiceErrorNoMatch
    8 -> voiceErrorBusy
    9 -> voiceErrorPermission
    10 -> voiceErrorTooManyRequests
    11 -> voiceErrorDisconnected
    12 -> voiceErrorLanguageUnsupported
    13 -> voiceErrorLanguageUnavailable
    14 -> voiceErrorSupportCheck
    15 -> voiceErrorDownloadEvents
    else -> voiceErrorUnknown(code.toLong())
}
