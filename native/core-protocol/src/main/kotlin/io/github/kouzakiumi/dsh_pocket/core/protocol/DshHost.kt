package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.net.URI
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/** Keep follow, RPC and WebSocket connections on the same authenticated mount. */
internal class DshHost(baseUrl: String, private val hostHeader: String?) {
    private val base = baseUrl.toHttpUrl().apply {
        require(username.isEmpty() && password.isEmpty() && query == null && fragment == null)
        require(isHttps || host in LOOPBACK)
        // Only a local forwarder may preserve the original login authority.
        hostHeader?.let { value ->
            require(host in LOOPBACK)
            require(value.isNotEmpty() && value.all { it in '!'..'~' && it != '%' } && !value.endsWith(':'))
            val uri = URI.create("http://$value")
            require(uri.rawAuthority == value && uri.rawUserInfo == null && uri.host != null)
            require(uri.port == -1 || uri.port in 1..65535)
        }
    }
    val loopback = base.host in LOOPBACK
    val directLoopback = loopback && hostHeader == null

    fun request(path: String, cookie: String?): Request.Builder =
        Request.Builder().url(base.newBuilder().addPathSegments(path).build()).apply {
            hostHeader?.let { header("Host", it) }
            cookie?.let { header("Cookie", it) }
        }

    companion object {
        private val LOOPBACK = setOf("127.0.0.1", "::1", "localhost")

        fun validateCookie(value: String) {
            require(value.isNotBlank() && value.all { it in ' '..'~' }) { "Invalid session cookie header" }
        }
    }
}
