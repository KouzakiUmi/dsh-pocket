package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import java.net.URI
import java.net.URLEncoder
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

private const val maxVoiceBytes = 8 * 1024 * 1024
private const val defaultVoiceStyle = "用自然、温柔、带一点俏皮的少女语气说，像在陪朋友聊天。"
private const val defaultVoiceBody = """{"text": "{text}"}"""
private const val placeholder = "{text}"

internal enum class SpeechPreset(
    val label: String, val site: String, val endpoint: String, val choices: List<String>,
    val female: Set<String> = emptySet(), val male: Set<String> = emptySet(), val styled: Boolean = false,
) {
    mimo("小米 MiMo", "platform.xiaomimimo.com", "https://api.xiaomimimo.com/v1/chat/completions",
        listOf("冰糖", "茉莉", "苏打", "白桦", "mimo_default", "Mia", "Chloe", "Milo", "Dean"),
        setOf("冰糖", "茉莉", "Mia", "Chloe"), setOf("苏打", "白桦", "Milo", "Dean"), true),
    openai("OpenAI", "platform.openai.com", "https://api.openai.com/v1/audio/speech",
        listOf("coral", "nova", "shimmer", "sage", "alloy", "ash", "ballad", "echo", "fable", "onyx", "verse"),
        styled = true),
    siliconflow("硅基流动", "cloud.siliconflow.cn", "https://api.siliconflow.cn/v1/audio/speech",
        listOf("claire", "diana", "anna", "bella", "alex", "benjamin", "charles", "david"),
        setOf("claire", "diana", "anna", "bella"), setOf("alex", "benjamin", "charles", "david")),
    bailian("阿里云百炼", "bailian.console.aliyun.com",
        "https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation",
        listOf("Cherry", "Ethan", "Jennifer", "Ryan"), setOf("Cherry", "Jennifer"), setOf("Ethan", "Ryan")),
}

private fun String.voiceHeaders(): Map<String, String> = buildMap {
    require(this@voiceHeaders.length <= 8192)
    for (line in this@voiceHeaders.lineSequence().filter { it.isNotBlank() }) {
        val colon = line.indexOf(':')
        require(colon > 0 && size < 32)
        val key = line.take(colon).trim().lowercase()
        val value = line.drop(colon + 1).trim()
        require(key.matches(Regex("[a-z0-9][a-z0-9_-]{0,63}")) && key !in keys)
        require(key !in setOf("host", "connection", "content-length", "transfer-encoding", "te",
            "trailer", "upgrade", "cookie", "expect", "forwarded", "accept-encoding") &&
            !key.startsWith("proxy-") && !key.startsWith("x-forwarded-"))
        require(value.isNotBlank() && value.all { it.code in 32..126 })
        put(key, value)
    }
}

internal data class VoiceSpeechRoute(
    val preset: SpeechPreset?, val voice: String = preset?.choices?.first().orEmpty(), val style: String = "",
    val url: String = "", val post: Boolean = true, val body: String = defaultVoiceBody, val field: String = "",
) {
    override fun toString() = "VoiceSpeechRoute(source=${preset?.name ?: "custom"})"

    private val audioPath get() = when (preset) {
        SpeechPreset.mimo -> "choices.0.message.audio.data"
        SpeechPreset.bailian -> "output.audio.url"
        null -> field.trim()
        else -> ""
    }

    /** Substitute only an encoded query value, never into the authority, path, or headers. */
    private fun address(text: String): HttpUrl {
        if (preset != null) return preset.endpoint.toHttpUrl()
        val raw = url.trim()
        require(raw.length in 1..2048 && '\\' !in raw && raw.none { it.isISOControl() })
        require(placeholder !in raw.substringBefore('?') && (post || placeholder in raw))
        val expanded = raw.replace(placeholder, URLEncoder.encode(text, "UTF-8").replace("+", "%20"))
        val uri = URI(expanded)
        require(uri.host != null && uri.rawUserInfo == null && uri.rawFragment == null)
        require(uri.rawPath.orEmpty().split('/').none { it == "." || it == ".." })
        val parsed = expanded.toHttpUrl()
        require(parsed.isHttps || uri.host in setOf("localhost", "127.0.0.1", "[::1]"))
        return if (!parsed.isHttps && parsed.host == "localhost") parsed.newBuilder().host("127.0.0.1").build() else parsed
    }

    fun destination(): HttpUrl = address("").newBuilder().query(null).build()

    fun valid() = runCatching {
        address("sample")
        if (preset != null) {
            require(voice.isNotBlank() && voice.length <= 256 && !voice.startsWith("data:", true) &&
                voice.none { it.isISOControl() } && style.length <= 2048)
        } else {
            require(field.length <= 256 && (field.isBlank() ||
                field.trim().split('.').let { it.size <= 20 && it.all(String::isNotBlank) }))
            require(body.length <= 16384)
            if (post) {
                require(placeholder in body || placeholder in url)
                Json.parseToJsonElement(body.replace(placeholder, "sample"))
            }
        }
    }.isSuccess

    fun validSecret(value: String): Boolean = if (preset == null) runCatching { value.voiceHeaders() }.isSuccess
        else value.length in 1..4096 && value.all { it.code in 33..126 }

    fun sameService(other: VoiceSpeechRoute) = preset == other.preset &&
        (preset != null || url.trim() == other.url.trim() && post == other.post)

    fun request(text: String, secret: String): Request.Builder {
        require(valid() && validSecret(secret))
        val request = Request.Builder().url(address(text))
        if (preset == null) {
            val headers = secret.voiceHeaders()
            for ((name, value) in headers) request.header(name, value)
            if (!post) return request.get()
            val escaped = JsonPrimitive(text).toString().drop(1).dropLast(1)
            val json = body.replace(placeholder, escaped)
            Json.parseToJsonElement(json)
            return request.post(json.toRequestBody((headers["content-type"] ?: "application/json").toMediaType()))
        }
        request.header("Authorization", "Bearer $secret")
        if (preset == SpeechPreset.mimo) request.header("api-key", secret)
        val styleText = style.trim().ifBlank { defaultVoiceStyle }
        val json = buildJsonObject {
            when (preset) {
                SpeechPreset.mimo -> {
                    put("model", "mimo-v2.5-tts")
                    putJsonArray("messages") {
                        addJsonObject { put("role", "user"); put("content", styleText) }
                        addJsonObject { put("role", "assistant"); put("content", text) }
                    }
                    putJsonObject("audio") { put("format", "wav"); put("voice", voice.trim()) }
                }
                SpeechPreset.bailian -> {
                    put("model", "qwen3-tts-flash")
                    putJsonObject("input") { put("text", text); put("voice", voice.trim()) }
                }
                else -> {
                    val model = if (preset == SpeechPreset.openai) "gpt-4o-mini-tts" else "FunAudioLLM/CosyVoice2-0.5B"
                    put("model", model)
                    put("input", text)
                    put("voice", if (preset == SpeechPreset.siliconflow && ':' !in voice) "$model:${voice.trim()}" else voice.trim())
                    put("response_format", "wav")
                    if (preset == SpeechPreset.openai) put("instructions", styleText)
                }
            }
        }
        return request.post(json.toString().toRequestBody("application/json".toMediaType()))
    }

    suspend fun read(text: String, secret: String): ByteArray {
        val data = request(text, secret).exchange(if (audioPath.isEmpty()) maxVoiceBytes else 12 * 1024 * 1024)
        return withContext(Dispatchers.Default) {
            decode(data) { target -> Request.Builder().url(target).get().exchange(maxVoiceBytes) }
        }
    }

    internal suspend fun decode(data: ByteArray, fetch: suspend (HttpUrl) -> ByteArray): ByteArray {
        if (audioPath.isEmpty()) return data.also { check(it.size in 1..maxVoiceBytes) }
        var node = Json.parseToJsonElement(data.toString(Charsets.UTF_8))
        for (part in audioPath.split('.')) {
            node = when (val value = node) {
                is JsonObject -> value[part]
                is JsonArray -> value.getOrNull(part.toInt())
                else -> null
            } ?: throw IllegalArgumentException()
        }
        val raw = node.jsonPrimitive.takeIf { it.isString }?.content ?: throw IllegalArgumentException()
        if (raw.startsWith("https://") || raw.startsWith("http://")) {
            val target = raw.toHttpUrl()
            require(target.username.isEmpty() && target.password.isEmpty() && target.fragment == null)
            val source = destination()
            val same = target.scheme == source.scheme && target.host == source.host && target.port == source.port
            val storage = preset == SpeechPreset.bailian && target.isHttps && target.port == 443 &&
                target.host.matches(Regex("""[a-z0-9-]+\.oss-[a-z0-9-]+\.aliyuncs\.com"""))
            // A returned clip never inherits the API request's secret or follows arbitrary redirects.
            require(same || storage)
            return fetch(target).also { require(it.size in 1..maxVoiceBytes) }
        }
        val encoded = if (raw.startsWith("data:")) raw.substringAfter(',') else raw
        return Base64.getDecoder().decode(encoded.filterNot(Char::isWhitespace)).also { require(it.size in 1..maxVoiceBytes) }
    }
}

private fun JsonObject.v(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun String?.voiceData() = this?.let { Json.parseToJsonElement(it).jsonObject } ?: JsonObject(emptyMap())

/** Separate each preset from the generic OpenAI-compatible endpoint. Old credentials are not
 *  sent from a restored preference alone. A user must explicitly save the route first. */
internal class SpeechRoutes(private val prefs: PrefsStore, private val secrets: SecretStore) {
    private fun id(preset: SpeechPreset?) = "speech_android_route_v1_" + (preset?.name ?: "custom")
    private fun decode(preset: SpeechPreset?, raw: String): VoiceSpeechRoute {
        val data = raw.voiceData()
        check(data.v("type") == id(preset))
        return VoiceSpeechRoute(preset, data.v("voice"), data.v("style"), data.v("url"),
            data["post"] == JsonPrimitive(true), data.v("body"), data.v("field"))
    }
    private suspend fun legacy(preset: SpeechPreset) =
        secrets.read("speech_voice_preset_keys").voiceData().v(preset.name).trim()

    suspend fun editor(preset: SpeechPreset?): Pair<VoiceSpeechRoute, Boolean> = withContext(Dispatchers.IO) {
        val saved = secrets.read(id(preset))
        if (saved != null) return@withContext decode(preset, saved) to saved.voiceData().v("key").isNotEmpty()
        val plain = prefs.string(OUTPUT_KEY).voiceData()
        if (preset == null) {
            // Split custom headers have no binding to the editable URL. Do not re-use those credentials.
            VoiceSpeechRoute(null, url = plain.v("customUrl"), post = plain["customPost"] != JsonPrimitive(false),
                body = plain.v("customBody").ifBlank { defaultVoiceBody }, field = plain.v("customField")) to false
        } else {
            val voice = (plain["presetVoices"] as? JsonObject)?.v(preset.name).orEmpty().ifBlank { preset.choices.first() }
            VoiceSpeechRoute(preset, voice, plain.v("presetStyle")) to legacy(preset).isNotBlank()
        }
    }

    suspend fun save(route: VoiceSpeechRoute, replacement: String?) = withContext(Dispatchers.IO) {
        require(route.valid())
        val preset = route.preset
        val id = id(preset)
        val previous = secrets.read(id)
        val secret = when {
            replacement != null -> replacement.trim()
            previous != null -> {
                require(decode(preset, previous).sameService(route))
                previous.voiceData().v("key")
            }
            preset != null -> legacy(preset)
            else -> ""
        }
        require(route.validSecret(secret))
        val source = prefs.string(OUTPUT_KEY)
        val state = source.voiceData().toMutableMap()
        state["source"] = JsonPrimitive(if (preset == null) "custom" else "preset")
        if (preset != null) {
            state["preset"] = JsonPrimitive(preset.name)
            state["cloneOn"] = JsonPrimitive(false)
        }
        val selected = JsonObject(state).toString()
        val record = buildJsonObject {
            put("type", id)
            put("voice", route.voice)
            put("style", route.style)
            put("url", route.url)
            put("post", route.post)
            put("body", route.body)
            put("field", route.field)
            put("key", secret)
        }.toString()
        try {
            secrets.write(id, record)
            check(secrets.read(id) == record)
            check(prefs.putString(OUTPUT_KEY, selected) && prefs.string(OUTPUT_KEY) == selected)
        } catch (failure: Exception) {
            withContext(kotlinx.coroutines.NonCancellable) {
                runCatching { if (previous != null) secrets.write(id, previous) else secrets.delete(id) }
                if (source != selected && prefs.string(OUTPUT_KEY) == selected) {
                    if (source == null) prefs.remove(OUTPUT_KEY) else prefs.putString(OUTPUT_KEY, source)
                }
            }
            throw failure
        }
    }

    suspend fun selected(raw: String?): VoiceProfile {
        val data = raw.voiceData()
        val preset = when (data.v("source")) {
            "preset" -> SpeechPreset.entries.firstOrNull { it.name == data.v("preset") } ?: throw VoiceNotConfigured()
            "custom" -> null
            else -> throw VoiceNotConfigured()
        }
        if (preset == SpeechPreset.mimo && data["cloneOn"] == JsonPrimitive(true)) throw VoiceNotConfigured()
        val stored = secrets.read(id(preset)) ?: throw VoiceNotConfigured()
        val route = decode(preset, stored).takeIf { it.valid() } ?: throw VoiceNotConfigured()
        return VoiceProfile(false, route.destination().toString(), preset?.label ?: "HTTP", route.voice, route = route)
    }

    suspend fun token(route: VoiceSpeechRoute): String {
        val raw = secrets.read(id(route.preset)) ?: throw VoiceNotConfigured()
        check(route == decode(route.preset, raw))
        return raw.voiceData().v("key").also { require(route.validSecret(it)) }
    }
}
