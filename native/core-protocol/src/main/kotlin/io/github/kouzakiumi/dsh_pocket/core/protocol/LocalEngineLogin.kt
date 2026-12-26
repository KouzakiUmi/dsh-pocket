package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.net.Proxy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Response

/**
 * Exchanges a `dsh web` launch token for its authority-bound session cookie.
 *
 * The request is intentionally limited to `127.0.0.1`: it never follows a
 * redirect, uses a proxy, retries a failed connection, or includes the token in
 * logs or exception messages. The returned value is the complete `Cookie`
 * header (`dsh-auth-...=...`) expected by [HttpWsCarrier].
 */
public suspend fun loginLocalEngine(port: Int, token: String): String = loginLoopback(port, token, null)

/** Dial the local tunnel while preserving the DSH instance's own loopback authority. */
public suspend fun loginForwardedEngine(port: Int, remotePort: Int, token: String): String {
    require(remotePort in 1..65535) { "Invalid forwarded engine port" }
    return loginLoopback(port, token, "127.0.0.1:$remotePort")
}

private suspend fun loginLoopback(port: Int, token: String, authority: String?): String {
    require(port in 1..65535) { "Invalid local engine port" }
    require(token.isNotEmpty()) { "Launch token must not be empty" }
    val host = DshHost("http://127.0.0.1:$port/", authority)
    val sent = AtomicBoolean()
    val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        // OkHttp may follow up a 503 Retry-After: 0 despite retryOnConnectionFailure(false).
        .addNetworkInterceptor { chain ->
            if (!sent.compareAndSet(false, true)) throw java.io.IOException("login already sent")
            chain.proceed(chain.request())
        }
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()
    val request = try {
        val requestBuilder = host.request("", null)
        val loginUrl = requestBuilder.build().url.newBuilder()
            .addQueryParameter("token", token)
            .build()
        requestBuilder.url(loginUrl).get().build()
    } catch (_: Exception) {
        throw DshTransportException("local engine login request failure")
    }

    try {
        return suspendCancellableCoroutine { continuation ->
            val call = try {
                client.newCall(request)
            } catch (_: Exception) {
                continuation.resumeWith(Result.failure(DshTransportException("local engine login transport failure")))
                return@suspendCancellableCoroutine
            }
            continuation.invokeOnCancellation { call.cancel() }
            try {
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: java.io.IOException) {
                        continuation.resumeWith(
                            Result.failure(DshTransportException("local engine login transport failure")),
                        )
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val result = try {
                            Result.success(readLoginResponse(response))
                        } catch (error: DshException) {
                            Result.failure(error)
                        } catch (_: Exception) {
                            Result.failure(DshProtocolException("invalid local engine login response"))
                        }
                        continuation.resumeWith(result)
                    }
                })
            } catch (_: Exception) {
                continuation.resumeWith(
                    Result.failure(DshTransportException("local engine login transport failure")),
                )
            }
        }
    } finally {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }
}

private fun readLoginResponse(response: Response): String = response.use {
    when (val status = it.code) {
        401 -> throw DshHttpException(401, "launch token rejected")
        302, 303 -> it.headers("Set-Cookie")
            .firstNotNullOfOrNull(::parseAuthCookie)
            ?: throw DshProtocolException("login redirect carried no dsh-auth cookie")
        else -> throw DshHttpException(status, "unexpected local engine login response")
    }
}

private fun parseAuthCookie(raw: String): String? {
    val first = raw.substringBefore(';')
    val separator = first.indexOf('=')
    if (separator <= 0) return null
    val name = first.substring(0, separator).trim()
    if (!name.startsWith("dsh-auth-")) return null
    val value = first.substring(separator + 1).trim()
    if (name.length == "dsh-auth-".length || value.isEmpty()) return null
    val header = "$name=$value"
    return try {
        DshHost.validateCookie(header)
        header
    } catch (_: IllegalArgumentException) {
        null
    }
}
