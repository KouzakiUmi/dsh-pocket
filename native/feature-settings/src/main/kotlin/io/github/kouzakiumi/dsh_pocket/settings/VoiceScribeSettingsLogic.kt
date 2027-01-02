package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.VoiceScribeInactive
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal enum class ScribeField(val wire: String) { Language("language"), Prompt("polishPrompt") }
internal enum class ScribeError { Read, Write, Readback }

internal class ScribeProvider(val host: String?, val model: String, val hasKey: Boolean)

internal class ScribeData(
    val language: String, val prompt: String, val providers: List<ScribeProvider>,
    val path: String, val rules: Long, val hotwordsError: String,
) {
    fun value(field: ScribeField): String = if (field == ScribeField.Language) language else prompt

    fun changed(field: ScribeField, value: String) = ScribeData(
        if (field == ScribeField.Language) value else language,
        if (field == ScribeField.Prompt) value else prompt, providers, path, rules, hotwordsError,
    )
}

// Do not keep a provider URL, userinfo, query, or arbitrary extra fields in page state.
private val sensitiveScribeText = Regex(
    """(?i)(?:authorization|bearer\s|cookie|api[-_ ]?key|access[-_ ]?token|sk-[a-z0-9_-]{8,}|https?://\S*[@?])""",
)

internal fun parseScribe(data: JsonObject): ScribeData {
    fun JsonObject.string(name: String) = requireNotNull(get(name).presetString())
    fun String.display() = if (sensitiveScribeText.containsMatchIn(this)) "•••" else this
    val providers = data.getValue("providers").jsonArray.map { item ->
        val row = item.jsonObject
        val url = row.string("url")
        val host = runCatching { URI(url).host }.getOrNull()
        ScribeProvider(host, row.string("model").display(), requireNotNull(row["hasKey"].presetFlag()))
    }
    val hotwords = data.getValue("hotwords").jsonObject
    return ScribeData(
        data.string("language"), data.string("polishPrompt"), providers, hotwords.string("path").display(),
        requireNotNull(hotwords["rules"].presetNumber()), hotwords.string("error").display(),
    )
}

internal interface ScribeTransport {
    suspend fun read(current: () -> Boolean): ScribeData
    suspend fun write(field: ScribeField, value: String, current: () -> Boolean)
}

internal class DirectScribeTransport(private val carrier: HttpWsCarrier, private val entry: String) : ScribeTransport {
    override suspend fun read(current: () -> Boolean) =
        parseScribe(checkNotNull(readWhenReady(current) { carrier.voiceScribeSettings(entry, current = current) }))

    override suspend fun write(field: ScribeField, value: String, current: () -> Boolean) {
        when (field) {
            ScribeField.Language -> carrier.voiceScribeSettings(entry, language = value, current = current)
            ScribeField.Prompt -> carrier.voiceScribeSettings(entry, polishPrompt = value, current = current)
        }
    }
}

/** Owns one mounted plugin instance. A retired editor never becomes active again on a later login. */
internal class ScribeController(
    private val transport: ScribeTransport, private val current: () -> Boolean,
) {
    var data by mutableStateOf<ScribeData?>(null)
        private set
    var error by mutableStateOf<ScribeError?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var retired by mutableStateOf(false)
        private set
    private var version = 0

    fun invalidate() {
        retired = true
        version++
        data = null
        error = null
        loading = false
        saving = false
    }

    private fun valid(): Boolean {
        if (!retired && !current()) invalidate()
        return !retired
    }

    suspend fun refresh() {
        if (!valid() || saving) return
        val read = ++version
        fun active() = valid() && read == version
        loading = true
        error = null
        try {
            val next = transport.read(::active)
            if (active()) data = next
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: VoiceScribeInactive) {
            if (active()) {
                // No editor can exist before the first load. Allow retry while the plugin starts.
                if (data == null) error = ScribeError.Read else invalidate()
            }
        } catch (_: Exception) {
            if (active()) error = ScribeError.Read
        } finally {
            if (active()) loading = false
        }
    }

    suspend fun save(shown: ScribeData, field: ScribeField, raw: String): Boolean {
        if (!valid() || saving || data !== shown) return false
        val value = raw.trim()
        if (field == ScribeField.Prompt && value.length > 8000) return false
        if (value == shown.value(field)) return true
        saving = true
        version++
        loading = false
        error = null
        try {
            transport.write(field, value, ::valid)
            if (!valid()) return false
            data = shown.changed(field, value)
            try {
                val confirmed = transport.read(::valid)
                if (!valid()) return false
                data = confirmed
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: VoiceScribeInactive) {
                invalidate()
                return false
            } catch (_: Exception) {
                if (!valid()) return false
                error = ScribeError.Readback
            }
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: VoiceScribeInactive) {
            invalidate()
            return false
        } catch (_: Exception) {
            if (valid()) error = ScribeError.Write
            return false
        } finally {
            saving = false
        }
    }
}
