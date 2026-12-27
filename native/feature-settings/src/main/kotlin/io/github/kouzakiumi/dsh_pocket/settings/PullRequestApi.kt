package io.github.kouzakiumi.dsh_pocket.settings

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal enum class PullFailure { NotFound, Unauthorized, RateLimited, Unavailable }
internal class PullError(
    val failure: PullFailure = PullFailure.Unavailable, val resetAt: Long? = null,
) : Exception(failure.name)

internal class PullReply(val status: Int, val headers: Headers, val json: JsonElement?, val secondary: Boolean = false)
internal fun interface PullTransport {
    suspend fun send(request: Request): PullReply
}

/** No app cookies, Host authentication, URL logging, or automatic redirect of a bearer. */
internal object PullNetwork : PullTransport {
    private val http by lazy {
        OkHttpClient.Builder().retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
            .callTimeout(20, TimeUnit.SECONDS).build()
    }

    override suspend fun send(request: Request): PullReply = suspendCancellableCoroutine { waiter ->
        val call = http.newCall(request)
        waiter.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = waiter.resumeWithException(PullError())
            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        val limit = if (request.url.encodedPath.startsWith("/repos/") && it.code == 200)
                            8L * 1024 * 1024 else 64L * 1024
                        val source = it.body?.source()
                        val text = if (source != null && !source.request(limit + 1)) source.readUtf8() else ""
                        val body = if (it.code == 200 || it.code == 400 && request.method == "POST")
                            Json.parseToJsonElement(text) else null
                        PullReply(it.code, it.headers, body, text.contains("secondary rate limit", ignoreCase = true))
                    }
                } catch (_: Exception) {
                    waiter.resumeWithException(PullError())
                    return
                }
                waiter.resumeWith(Result.success(result))
            }
        })
    }
}

internal fun githubGet(url: HttpUrl, token: String?): Request.Builder {
    require(url.isHttps && url.host == "api.github.com" && url.port == 443 &&
        url.username.isEmpty() && url.password.isEmpty())
    return Request.Builder().url(url).header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28").header("User-Agent", "dsh-go")
        .apply { if (token != null) header("Authorization", "Bearer $token") }
}

/** One cache for one credential on a single mounted conversation. */
internal class PullApi(
    private val token: String?, private val http: PullTransport = PullNetwork,
    private val now: () -> Long = System::currentTimeMillis, private val current: () -> Boolean = { true },
) {
    private class Cached(val tag: String, val body: JsonElement)
    private val cache = linkedMapOf<HttpUrl, Cached>()
    var remaining: Int? = null
        private set
    var resetAt: Long? = null
        private set

    suspend fun get(repo: PullRepo, path: String, args: Map<String, String> = emptyMap()): JsonElement {
        val key = "https://api.github.com/repos/$repo".toHttpUrl().newBuilder().apply {
            if (path.isNotEmpty()) for (segment in path.trimStart('/').split('/')) addPathSegment(segment)
            for ((name, value) in args) addQueryParameter(name, value)
        }.build()
        val cached = cache[key]
        var url = key
        for (hop in 0..2) {
            if (!current()) throw CancellationException()
            val request = githubGet(url, token)
            if (cached != null) request.header("If-None-Match", cached.tag)
            val result = http.send(request.build())
            if (!current()) throw CancellationException()
            val headers = result.headers
            headers["x-ratelimit-remaining"]?.toIntOrNull()?.let { remaining = it }
            headers["x-ratelimit-reset"]?.toLongOrNull()?.takeIf { it in 1..Long.MAX_VALUE / 1000 }
                ?.let { resetAt = it * 1000 }
            when (result.status) {
                301, 302, 307, 308 -> {
                    val next = headers["location"]?.toHttpUrlOrNull() ?: throw PullError()
                    if (!next.isHttps || next.host != "api.github.com" || next.port != 443 ||
                        next.username.isNotEmpty() || next.password.isNotEmpty()) throw PullError()
                    url = next
                }
                200 -> {
                    val body = result.json ?: throw PullError()
                    cache.remove(key)
                    headers["etag"]?.takeIf { it.isNotBlank() }?.let {
                        cache[key] = Cached(it, body)
                        if (cache.size > 64) cache.remove(cache.keys.first())
                    }
                    return body
                }
                304 -> return cached?.body ?: throw PullError()
                401 -> throw PullError(PullFailure.Unauthorized)
                404 -> throw PullError(PullFailure.NotFound)
                403, 429 -> {
                    val retry = headers["retry-after"]?.toLongOrNull()?.takeIf { it in 0..Int.MAX_VALUE.toLong() }
                    val until = when {
                        retry != null -> now() + retry * 1000
                        result.status == 429 || headers["x-ratelimit-remaining"] == "0" -> resetAt
                        result.secondary -> now() + 60_000
                        else -> throw PullError(PullFailure.NotFound)
                    }
                    throw PullError(PullFailure.RateLimited, until)
                }
                else -> throw PullError()
            }
        }
        throw PullError()
    }
}
