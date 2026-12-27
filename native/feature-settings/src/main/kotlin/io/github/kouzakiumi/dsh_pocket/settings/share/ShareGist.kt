package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.IOException
import java.io.InterruptedIOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

/** A successful token stays only with this in-memory login. No preference, Intent or SavedState copy. */
class GistSession {
    internal var token: String? = null
        private set
    internal fun accepted(value: String) { token = value.trim().takeIf(String::isNotEmpty) }
    fun clear() { token = null }
}

internal class ProfileOutput(val title: String, val code: String, date: LocalDate = LocalDate.now()) {
    val file = "dsh-go-profile-${date.format(DateTimeFormatter.BASIC_ISO_DATE)}.dshgo"
    val inline = "$ORIGIN/share/#p=$code".takeIf { it.length <= 1800 }
    fun envelope() = buildJsonObject {
        put("dshgo", 1)
        put("kind", "profile")
        put("name", title)
        put("code", code)
    }.toString() + "\n"
    fun link(id: String): String {
        require(id.matches(Regex("[a-f0-9]{20,40}")))
        val sum = code.substringAfterLast('.')
        require(sum.matches(Regex("[A-Za-z0-9_-]{8}")))
        return "$ORIGIN/share/#gist=$id&c=$sum"
    }
}

internal class GistFailure(val status: Int? = null, val absent: Boolean = false) : Exception()

internal fun L10n.gistProblem(error: Exception, upload: Boolean): String = when {
    error is InterruptedIOException -> pluginsGitHubTimeout
    error is IOException -> pluginsGitHubUnreachable
    !upload && (error is ShareHttpError && error.status == 404 || error is GistFailure && error.status == 404) ->
        pluginsGistNotFound
    !upload && error is GistFailure && error.absent -> pluginsGistNoProfile
    !upload -> pluginsGistReadFailed
    error is GistFailure && error.status in listOf(401, 403) -> pluginsGistTokenInvalid
    error is GistFailure && error.status != null -> pluginsGistCreateHttpFailed(error.status.toLong())
    else -> pluginsGistCreateFailed
}

/** No redirects, automatic POST retries, cookies, external auth or response data in errors. */
internal class GistPublisher(private val client: OkHttpClient = OkHttpClient()) {
    suspend fun create(
        output: ProfileOutput, description: String, input: String, current: () -> Boolean,
    ): String = withContext(Dispatchers.IO) {
        check(current() && output.inline == null)
        val token = input.trim()
        if (token.isEmpty() || token.length > 4096 || token.any { it !in '!'..'~' }) throw GistFailure(401)
        val body = buildJsonObject {
            put("description", description)
            put("public", false)
            putJsonObject("files") { putJsonObject(output.file) { put("content", output.envelope()) } }
        }.toString().encodeToByteArray()
        val call = client.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(15, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS).build().newCall(
                Request.Builder().url("https://api.github.com/gists")
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("Authorization", "Bearer $token")
                    .post(object : RequestBody() {
                        override fun contentType() = "application/json".toMediaType()
                        override fun contentLength() = body.size.toLong()
                        override fun isOneShot() = true
                        override fun writeTo(sink: BufferedSink) {
                            check(current())
                            sink.write(body)
                        }
                    }).build())
        val monitor = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            ensureActive()
            check(current())
            call.execute().use { response ->
                if (response.code != 201) throw GistFailure(response.code)
                val bytes = checkNotNull(response.body).byteStream().bounded(1024 * 1024)
                val value = Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
                if (value["public"] == JsonPrimitive(true)) throw GistFailure()
                ensureActive()
                check(current())
                output.link(value.str("id") ?: throw GistFailure())
            }
        } finally { monitor.cancel() }
    }
}

internal suspend fun fetchProfileGist(
    id: String, fetch: suspend (String, Int) -> ByteArray,
): String {
    require(id.matches(Regex("[0-9a-f]{20,40}")))
    val bytes = fetch("https://api.github.com/gists/$id", FILE_LIMIT)
    val json = Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
    val files = json["files"] as? JsonObject ?: throw GistFailure(404)
    for (file in files.values.filterIsInstance<JsonObject>()) {
        if (file.str("filename")?.endsWith(".dshgo") != true) continue
        if (file["truncated"] != JsonPrimitive(true)) file.str("content")?.let { return it }
        val raw = file.str("raw_url") ?: continue
        if (raw.startsWith("https://gist.githubusercontent.com/")) {
            return fetch(raw, FILE_LIMIT).decodeToString(throwOnInvalidSequence = true)
        }
    }
    throw GistFailure(absent = true)
}
