package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Context
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal data class VoiceProfile(
    val input: Boolean, val base: String, val model: String, val voice: String = "",
    val legacyPreset: String? = null, val instructions: String = "", val route: VoiceSpeechRoute? = null,
) {
    override fun toString() = "VoiceProfile(input=$input)"
    fun endpoint(): HttpUrl {
        route?.let { check(!input); return it.destination() }
        val raw = base.trim().trimEnd('/')
        require(raw.length in 1..1024 && '\\' !in raw && '%' !in raw)
        val uri = URI(raw)
        require(uri.host != null && uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null)
        require(uri.rawPath.orEmpty().split('/').none { it == "." || it == ".." })
        val url = raw.toHttpUrl()
        require(url.isHttps || url.host in setOf("localhost", "127.0.0.1", "::1"))
        return url.newBuilder().apply {
            if (!url.isHttps && url.host == "localhost") host("127.0.0.1")
        }.addPathSegments(if (input) "audio/transcriptions" else "audio/speech").build()
    }

    fun valid() = runCatching { endpoint() }.isSuccess &&
        model.isNotBlank() && model.length <= 256 && model.none { it.isISOControl() } &&
        (input || voice.isNotBlank() && voice.length <= 256 && voice.none { it.isISOControl() }) &&
        instructions.length <= 2048

    fun sameService(other: VoiceProfile): Boolean = input == other.input &&
        runCatching { endpoint() == other.endpoint() }.getOrDefault(false)
}

private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

/** Keep the endpoint and its key in a single encrypted record, separate for input and output.
 * The legacy split records are only imported from the editor, never implicitly used for a request. */
internal class VoiceProfiles(private val prefs: FlutterSharedPrefsStore, private val secrets: SecretStore) {
    val speech = SpeechRoutes(prefs, secrets)
    constructor(context: Context) : this(FlutterSharedPrefsStore(context), FlutterSecureSecretStore(context))

    private fun id(input: Boolean) = if (input) "speech_android_asr_v1" else "speech_android_tts_v1"
    private fun legacy(input: Boolean) = if (input) "speech_asr_cloud_key" else "speech_voice_openai_key"
    private suspend fun presetKey(id: String) = secrets.read("speech_voice_preset_keys")
        ?.let { Json.parseToJsonElement(it).jsonObject.text(id) }.orEmpty()

    private fun saved(input: Boolean, raw: String?): VoiceProfile? {
        val json = raw?.let { Json.parseToJsonElement(it).jsonObject } ?: return null
        return VoiceProfile(input, json.text("base"), json.text("model"), json.text("voice"),
            instructions = json.text("instructions"))
    }

    suspend fun editor(input: Boolean): Pair<VoiceProfile, Boolean> = withContext(Dispatchers.IO) {
        val raw = secrets.read(id(input))
        val current = saved(input, raw)
        if (current != null) return@withContext current to Json.parseToJsonElement(raw!!).jsonObject.text("key").isNotBlank()
        val data = prefs.string(if (input) "speech_asr_cloud_v1" else OUTPUT_KEY)
            ?.let { Json.parseToJsonElement(it).jsonObject } ?: JsonObject(emptyMap())
        if (!input && data.text("source") == "preset") {
            val id = data.text("preset")
            val voice = (data["presetVoices"] as? JsonObject)?.text(id).orEmpty()
            val preset = when (id) {
                "openai" -> VoiceProfile(false, "https://api.openai.com/v1", "gpt-4o-mini-tts",
                    voice.ifBlank { "coral" }, id)
                "siliconflow" -> {
                    val model = "FunAudioLLM/CosyVoice2-0.5B"
                    VoiceProfile(false, "https://api.siliconflow.cn/v1", model,
                        if (':' in voice) voice else "$model:" + voice.ifBlank { "claire" }, id)
                }
                else -> null
            }
            if (preset != null) return@withContext preset to presetKey(id).isNotBlank()
        }
        val profile = if (input) VoiceProfile(true, data.text("base"), data.text("model"))
        else VoiceProfile(false, data.text("openaiBase").ifBlank { "https://api.openai.com/v1" },
            data.text("openaiModel").ifBlank { "gpt-4o-mini-tts" }, data.text("openaiVoice").ifBlank { "alloy" },
            instructions = data.text("openaiInstructions"))
        val recorded = data.text(if (input) "base" else "openaiBase").isNotBlank()
        profile to (recorded && profile.valid() && secrets.contains(legacy(input)))
    }

    suspend fun save(profile: VoiceProfile, newKey: String?) {
        require(profile.route == null && profile.valid())
        val input = profile.input
        val key = if (newKey != null) newKey.trim() else {
            val (before, hasKey) = editor(input)
            if (!hasKey || !before.sameService(profile)) "" else {
                val current = secrets.read(id(input))
                when {
                    current != null -> keyFor(before, current)
                    before.legacyPreset != null -> presetKey(before.legacyPreset)
                    else -> secrets.read(legacy(input)).orEmpty()
                }
            }
        }
        require(key.length <= 4096 && key.all { it.code in 33..126 })
        secrets.write(id(input), buildJsonObject {
            put("base", profile.base.trim())
            put("model", profile.model.trim())
            put("voice", profile.voice.trim())
            if (!input) put("instructions", profile.instructions.trim())
            put("key", key)
        }.toString())
    }

    private fun keyFor(profile: VoiceProfile, raw: String): String {
        check(profile == saved(profile.input, raw))
        return Json.parseToJsonElement(raw).jsonObject.text("key")
    }

    suspend fun service(input: Boolean): VoiceProfile {
        return saved(input, secrets.read(id(input)))?.takeIf { it.valid() } ?: throw VoiceNotConfigured()
    }

    suspend fun output(raw: String?) = when (voiceSource(raw)) {
        "deepseek" -> null
        "openai" -> service(input = false)
        "preset", "custom" -> speech.selected(raw)
        else -> throw VoiceNotConfigured()
    }

    suspend fun token(profile: VoiceProfile): String = profile.route?.let { speech.token(it) }
        ?: keyFor(profile, checkNotNull(secrets.read(id(profile.input))))
    suspend fun deepSeekKey() = secrets.read("deepseek_api_key")?.trim()?.takeIf { it.isNotEmpty() }
}

internal class VoiceNotConfigured(val deepSeek: Boolean = false) : Exception()

private class SpeechStatus(val code: Int) : IOException()

internal fun L10n.cloudFailure(problem: Exception, fallback: String) = when (problem) {
    is VoiceNotConfigured -> if (problem.deepSeek) speechNoCredential else speechCloudNotSetUp
    is SpeechStatus -> when (problem.code) {
        401, 403 -> chatErrApiKey
        402 -> speechBalance
        413 -> speechTooLong
        429 -> speechRateLimited
        in 500..599 -> speechBusy
        else -> fallback
    }
    is IOException -> speechNetwork
    else -> fallback
}

private val speechHttp by lazy {
    OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(90, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            // A second exchange can be billable even when the first reply was lost.
            if (request.tag(AtomicBoolean::class.java)?.compareAndSet(false, true) != true) throw IOException()
            chain.proceed(request)
        }.build()
}

internal suspend fun Request.Builder.exchange(limit: Int, pcm: Boolean = false): ByteArray =
    suspendCancellableCoroutine { result ->
        val call = speechHttp.newCall(tag(AtomicBoolean::class.java, AtomicBoolean()).build())
        result.invokeOnCancellation { call.cancel() }
        if (result.isActive) call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = result.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                result.resumeWith(runCatching {
                    response.use {
                        if (it.code != 200) throw SpeechStatus(it.code)
                        val body = checkNotNull(it.body)
                        if (pcm) check(body.contentType()?.toString()?.substringBefore(';')?.lowercase() in
                            setOf("application/octet-stream", "audio/pcm", "audio/x-pcm"))
                        val source = body.source()
                        check(!source.request(limit.toLong() + 1))
                        source.readByteArray().also { bytes -> check(bytes.isNotEmpty()) }
                    }
                })
            }
        })
    }

private fun JsonObject.body() = toString().toRequestBody("application/json".toMediaType())
private fun ByteArray.transcript(): String {
    val text = Json.parseToJsonElement(toString(Charsets.UTF_8)).jsonObject["text"] as? JsonPrimitive
    return requireNotNull(text?.takeIf { it.isString }).content.trim()
}

/** Only the managed local login supplies this object. No arbitrary path or forwarded port. */
class VoiceAccount(private val port: Int, private val cookie: String) {
    private val root = "http://127.0.0.1:$port/dsh-go/v1/speech"
    private fun request(operation: String = ""): Request.Builder {
        require(port in 1..65535 && cookie.matches(Regex("""dsh-auth-[a-zA-Z0-9_-]+=[^\s;,]+""")))
        return Request.Builder().url(root + operation).header("Cookie", cookie)
    }

    internal suspend fun available(): Boolean {
        val bytes = try {
            withTimeoutOrNull(4000) { request().exchange(4096) } ?: return false
        } catch (unavailable: IOException) { return false }
        return Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject.text("credential") in setOf("account", "api-key")
    }

    internal suspend fun transcribe(recording: ByteArray): String =
        request("/asr").post(recording.toRequestBody("audio/wav".toMediaType())).exchange(256 * 1024).transcript()

    internal suspend fun read(text: String, voice: String): ByteArray =
        request("/tts").post(buildJsonObject { put("text", text); put("voice", voice) }.body())
            .exchange(8 * 1024 * 1024, pcm = true)
}

/** A confirmed transfer stays on this exact route. No retry to a different account, host or API. */
internal class VoiceService private constructor(
    private val profile: VoiceProfile?, private val account: VoiceAccount?,
    private val token: String, private val deepSeekVoice: String,
) {
    val deepSeek get() = profile == null

    companion object {
        suspend fun resolve(
            profile: VoiceProfile?, profiles: VoiceProfiles, account: VoiceAccount?, voice: String,
            current: () -> Boolean,
        ): VoiceService {
            check(current())
            if (profile != null) return VoiceService(profile, null, profiles.token(profile), "")
            val key = if (account != null) "" else profiles.deepSeekKey() ?: throw VoiceNotConfigured(deepSeek = true)
            return VoiceService(null, account, key, if (voice == "tide") voice else "stella")
        }
    }

    private fun request(operation: String) = Request.Builder()
        .url(profile?.endpoint() ?: "https://api.deepseek.com/v1/tools/$operation".toHttpUrl())
        .apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }

    suspend fun transcribe(wav: ByteArray): String {
        if (account != null) return account.transcribe(wav)
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            if (profile != null) {
                addFormDataPart("model", profile.model)
                addFormDataPart("response_format", "json")
            }
            addFormDataPart("file", "speech.wav", wav.toRequestBody("audio/wav".toMediaType()))
        }.build()
        val text = request("asr").post(body).exchange(256 * 1024).transcript()
        check(token.isEmpty() || token !in text)
        return text
    }

    suspend fun read(text: String): ByteArray {
        if (account != null) return account.read(text, deepSeekVoice)
        profile?.route?.let { return it.read(text, token) }
        val body = buildJsonObject {
            if (profile != null) {
                put("model", profile.model)
                put("input", text)
                put("voice", profile.voice)
                if (profile.instructions.isNotBlank()) put("instructions", profile.instructions)
                put("response_format", "wav")
            } else {
                put("text", text)
                put("voice_id", deepSeekVoice)
                put("format", "pcm")
                put("filter_markdown", true)
            }
        }
        return request("tts").post(body.body()).exchange(8 * 1024 * 1024, pcm = deepSeek)
    }
}
