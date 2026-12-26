// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal const val DEFAULT_SERVER = "https://dsh.r2049.cn"
internal const val SERVER_PREF = "remote_relay_server"
internal const val COMPACT_PREF = "remote_compact_history"
internal const val PROVIDERS_PATH = "/api/v1/auth/oauth/providers"
private const val RESPONSE_LIMIT = 2L * 1024 * 1024

/** API errors remain machine-readable without including URL, body or bearer in the message. */
internal class RelayFailure(
    val code: String,
    val status: Int? = null,
    val retryable: Boolean = false,
) : IOException("DSH Remote request failed") {
    val authFailure get() = status != 403 && code in setOf(
        "AUTH_INVALID", "TOKEN_EXPIRED", "AUTH_REQUIRED", "ACCOUNT_AUTH_REQUIRED",
    )
}

internal fun serverOrigin(raw: String): String {
    val text = raw.trim().trimEnd('/').let { if ("://" in it) it else "https://$it" }
    fun refuse(): Nothing = throw RelayFailure("INVALID_SERVER")
    if (text.length > 2048 || text.any { it.isISOControl() || it in "\\@?#%" }) refuse()
    val uri = try { URI(text) } catch (_: Exception) { refuse() }
    if (uri.rawAuthority.isNullOrEmpty() || uri.rawAuthority.endsWith(':') || !uri.rawPath.isNullOrEmpty()) refuse()
    val url = text.toHttpUrlOrNull() ?: refuse()
    if (!url.isHttps && !privateHost(url.host)) refuse()
    return url.toString().removeSuffix("/")
}

// Parse IP literals only. Never resolve a DNS name to decide whether to send a cleartext token.
private fun privateHost(host: String): Boolean {
    if (host == "localhost" || listOf(".local", ".localhost", ".test").any { host.endsWith(it) }) return true
    if (':' in host) {
        val bytes = try { InetAddress.getByName(host).address } catch (_: Exception) { return false }
        if (bytes.size != 16) return false
        return (bytes[0].toInt() and 254) == 252 ||
            ((bytes[0].toInt() and 255) == 254 && (bytes[1].toInt() and 192) == 128) ||
            (bytes.last() == 1.toByte() && bytes.take(15).all { it == 0.toByte() })
    }
    val parts = host.split('.')
    if (parts.size != 4) return false
    val ip = parts.map { s -> s.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == s } ?: return false }
    return when (ip.first()) {
        10, 127 -> true
        172 -> ip[1] in 16..31
        192 -> ip[1] == 168
        169 -> ip[1] == 254
        100 -> ip[1] in 64..127
        else -> false
    }
}

internal fun controlUrl(origin: String) = origin.replaceFirst("http", "ws") + "/ws/v1/connect"

internal fun gatewayOrigin(server: String, route: JsonObject): String {
    val lane = route.str("lane")
    enforce(lane == "standard" || lane == "pro")
    if ("gatewayId" in route) enforce(lane == "standard" && route.str("gatewayId").isNotBlank())
    else if (lane == "standard" && "deviceWsUrl" !in route &&
        ("apiBaseUrl" !in route || route["apiBaseUrl"].text() == server)) return server
    val api = route.str("apiBaseUrl")
    enforce(api == serverOrigin(api) && (api.startsWith("https://") || api == server))
    enforce(route.str("deviceWsUrl") == controlUrl(api))
    return api
}

internal fun sameOriginPage(server: String, text: String): HttpUrl {
    enforce(text.length <= 8192 && text.startsWith("$server/") && text.none { it.isISOControl() || it == '\\' })
    val page = text.toHttpUrlOrNull() ?: invalid()
    enforce(page.newBuilder().encodedPath("/").query(null).fragment(null).build().toString() == "$server/")
    return page
}

internal fun authPath(path: String): String {
    enforce(path.startsWith("/api/v1/auth/") && path.none { it.isWhitespace() || it.isISOControl() || it in "\\#" } &&
        path.substringBefore('?').split('/').none { it == "." || it == ".." || '%' in it })
    return path
}

internal class OAuthProvider(val id: String, val name: String, val start: String)
internal class IceServer(val urls: List<String>, val username: String?, val credential: String?)

internal val relayHttp by lazy {
    OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(12, TimeUnit.SECONDS).connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS).writeTimeout(10, TimeUnit.SECONDS).build()
}

internal class RelayServer(input: String, val http: OkHttpClient = relayHttp) {
    val origin = serverOrigin(input)

    suspend fun request(
        path: String,
        token: String? = null,
        body: String? = null,
        proof: String? = null,
        delete: Boolean = false,
        base: String = origin,
    ): JsonObject {
        enforce(base == origin || (path.startsWith("/api/v1/turn/credentials?") &&
            base.startsWith("https://") && serverOrigin(base) == base))
        val url = sameOriginPage(base, base + path)
        val req = Request.Builder().url(url).header("Accept", "application/json").header("Cache-Control", "no-store")
        if (token != null) {
            enforce(token.all { it.code in 33..126 })
            req.header("Authorization", "Bearer $token")
        }
        if (proof != null) req.header("X-DSH-Pairing-Proof", proof)
        if (delete) req.delete()
        else if (body != null) req.post(body.encodeToByteArray().toRequestBody("application/json".toMediaType()))
        val call = http.newCall(req.build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(RelayFailure("CONNECTION_FAILED", retryable = true))
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val reply = response.use { read(it, path) }
                        continuation.resume(reply)
                    } catch (e: Exception) {
                        continuation.resumeWithException(when (e) {
                            is RelayFailure, is DshProtocolException -> e
                            is IOException -> RelayFailure("CONNECTION_FAILED", retryable = true)
                            else -> RelayFailure("INVALID_MESSAGE")
                        })
                    }
                }
            })
        }
    }

    private fun read(response: Response, path: String): JsonObject {
        val status = response.code
        if (status == 429) throw RelayFailure("RATE_LIMITED", status, true)
        val payload = try {
            val source = response.body?.source()
            if (source == null || source.exhausted()) EMPTY
            else {
                enforce(!source.request(RESPONSE_LIMIT + 1))
                wireObject(source.readByteArray().decodeToString(throwOnInvalidSequence = true))
            }
        } catch (_: Exception) {
            if (response.isSuccessful) invalid()
            EMPTY
        }
        if (response.isSuccessful) return payload
        val detail = payload["error"] as? JsonObject ?: payload
        val code = detail["code"].text()?.takeIf { it.matches(Regex("[A-Z0-9_]{1,96}")) } ?: when (status) {
            401 -> "AUTH_INVALID"
            403 -> "AUTH_REQUIRED"
            404 -> if (path.startsWith("/api/v1/routing/hosts/")) "NOT_FOUND" else "DEVICE_NOT_FOUND"
            409 -> "DEVICE_OWNERSHIP_REQUIRED"
            else -> if (status >= 500) "CONNECTION_FAILED" else "INVALID_MESSAGE"
        }
        throw RelayFailure(code, status, status >= 500 || detail["retryable"].flag() == true)
    }

    suspend fun providers(): List<OAuthProvider> {
        val body = try { request(PROVIDERS_PATH) } catch (e: RelayFailure) {
            if (e.status != 404) throw e
            return listOf("zhihu" to "知乎", "github" to "GitHub").mapNotNull { (id, name) ->
                val path = if (id == "zhihu") "/api/v1/auth/oauth/status" else "/api/v1/auth/oauth/github/status"
                val configured = try { request(path)["configured"].flag() } catch (err: RelayFailure) {
                    if (err.status != 404) throw err
                    false
                }
                if (configured == true) OAuthProvider(id, name, "/api/v1/auth/oauth/qr/start?provider=$id") else null
            }
        }
        val items = body["items"] as? JsonArray ?: invalid()
        enforce(items.size <= 64)
        val ids = mutableSetOf<String>()
        return items.mapNotNull { item ->
            val p = item.obj()
            val id = p.str("id")
            enforce(id.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9_-]{0,127}")) && ids.add(id))
            val name = p.str("displayName", 128)
            enforce(name.isNotBlank())
            authPath(p.str("startUrl"))
            if (p["qrStartUrl"] == null || p["qrStartUrl"] == JsonNull) return@mapNotNull null
            OAuthProvider(id, name, authPath(p.str("qrStartUrl")))
        }
    }

    suspend fun gateway(token: String, id: String): String {
        val route = try { request("/api/v1/routing/hosts/" + segment(id), token) } catch (e: RelayFailure) {
            if (e.status == 404 && e.code in setOf("METHOD_NOT_FOUND", "NOT_FOUND", "REQUEST_FAILED", "INVALID_MESSAGE")) {
                return origin
            }
            throw e
        }
        return gatewayOrigin(origin, route)
    }

    suspend fun ice(gateway: String, token: String, connection: String): List<IceServer> {
        val body = request("/api/v1/turn/credentials?connection_id=" + segment(connection), token, base = gateway)
        val servers = body["iceServers"] as? JsonArray ?: return emptyList()
        return servers.take(32).mapNotNull { item ->
            val server = item as? JsonObject ?: return@mapNotNull null
            val urls = when (val urls = server["urls"]) {
                is JsonArray -> urls.take(16).mapNotNull { it.text() }
                else -> listOfNotNull(urls.text())
            }.filter { it.length <= 2048 && it.substringBefore(':') in setOf("stun", "stuns", "turn", "turns") &&
                it.none { c -> c.isWhitespace() || c.isISOControl() || c == '@' } }
            if (urls.isEmpty()) null else IceServer(urls, server["username"].text(), server["credential"].text())
        }
    }

    fun segment(value: String): String {
        enforce(value.isNotEmpty() && value != "." && value != ".." && '\u0000' !in value)
        return HttpUrl.Builder().scheme("https").host("localhost").addPathSegment(value).build().encodedPath.substring(1)
    }
}
