package io.github.kouzakiumi.dsh_pocket.computer

import java.io.Closeable
import java.io.IOException
import java.net.Proxy
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

internal class DshTarget(val port: Int, val token: String) {
    fun matches(port: Int, digest: ByteArray): Boolean =
        this.port == port && MessageDigest.isEqual(tokenDigest(), digest)

    fun tokenDigest(): ByteArray = MessageDigest.getInstance("SHA-256").digest(token.toByteArray())

    companion object {
        fun read(body: JSONObject): DshTarget? {
            if (body.opt("installed") == false || body.opt("running") == false) return null
            val port = body.opt("port") as? Int
            val token = body.opt("token") as? String
            if (body.opt("installed") != true || body.opt("running") != true || port == null ||
                port !in 1..65535 || token == null || token.isBlank() || token.length > 2048 ||
                token.any { it.isISOControl() }
            ) throw ComputerFailure("protocol")
            return DshTarget(port, token)
        }
    }
}

/** Agent Host metadata is outside the DSH RPC mux. It is read only through this login's loopback. */
internal class ComputerDiscovery(private val port: Int, private val cookie: String) : Closeable {
    private val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .addNetworkInterceptor { chain ->
            if (chain.request().tag(AtomicBoolean::class.java)?.compareAndSet(false, true) != true) {
                throw IOException("Request already sent")
            }
            chain.proceed(chain.request())
        }
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun ping() {
        request("agent-host?ping=1", 10)
    }

    suspend fun dsh(startInstalled: Boolean): DshTarget? {
        val seen = request("dsh", 20) ?: return null
        if (startInstalled && seen.opt("installed") == true && seen.opt("running") == false) {
            return request("dsh", 60, start = true)?.let(DshTarget::read)
        }
        return DshTarget.read(seen)
    }

    private suspend fun request(path: String, seconds: Long, start: Boolean = false): JSONObject? {
        val request = Request.Builder()
            .url("http://127.0.0.1:$port/dsh-go/v1/$path")
            .header("Cookie", cookie)
            .tag(AtomicBoolean::class.java, AtomicBoolean())
            .apply {
                if (start) post("""{"action":"start"}""".toRequestBody("application/json".toMediaType()))
            }.build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            call.timeout().timeout(seconds, TimeUnit.SECONDS)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(ComputerFailure("unreachable")))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            when {
                                it.code == 401 || it.code == 403 -> throw ComputerFailure("refused")
                                path == "dsh" && it.code == 404 -> null // Older Agent Host.
                                start && it.code in listOf(409, 502) -> null // Agent service is independent.
                                it.code != 200 -> throw ComputerFailure("unreachable")
                                else -> {
                                    val bytes = it.peekBody(8193L).bytes()
                                    if (bytes.size > 8192) throw ComputerFailure("protocol")
                                    JSONObject(bytes.decodeToString(throwOnInvalidSequence = true))
                                }
                            }
                        }
                    }
                    continuation.resumeWith(result)
                }
            })
        }
    }

    override fun close() {
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }
}
