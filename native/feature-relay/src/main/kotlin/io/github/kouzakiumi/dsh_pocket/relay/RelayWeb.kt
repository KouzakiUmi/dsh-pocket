// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote/lib/src/dsh_web.dart. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.net.URI
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

class RelayWebError internal constructor(val code: String) : Exception("DSH Web request failed")

private val rootPattern = Regex("""https://(?:[a-z0-9.-]+|\[[a-f0-9:.]+])(?::[0-9]+)?/?""", RegexOption.IGNORE_CASE)
private val hostLabel = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
private val grantPattern = Regex("[a-zA-Z0-9_-]{43}")
private const val SKEW = 60_000L

/** Accept only the HTTPS root returned on the authenticated session (including self-hosted
 * tunnels). Check the raw wire string before normalization can remove an empty port or '..'. */
private fun rootUri(raw: String): URI? {
    if (!rootPattern.matches(raw)) return null
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (':' !in host && !host.split('.').all(hostLabel::matches)) return null
    if (uri.port != -1 && uri.port !in 1..65535) return null
    val port = if (uri.port == -1 || uri.port == 443) "" else ":${uri.port}"
    return URI("https://$host$port/")
}

/** No bearer injection or JavaScript bridge. The Worker accepts the form only from its
 * own origin, issues a session cookie and redirects to the root. Never log or save this page. */
class RelayWebGrant private constructor(
    private val origin: URI, private val expires: Long, private var secret: String?,
    private val now: () -> Long, private val current: () -> Boolean,
) {
    val root = origin.toString()
    val bootstrap = root + "__remote/session-bootstrap"
    fun allows(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val port = if (uri.port == 443) -1 else uri.port
        return uri.scheme.equals("https", ignoreCase = true) && uri.rawUserInfo == null &&
            uri.host.equals(origin.host, ignoreCase = true) && port == origin.port && !uri.rawAuthority.endsWith(':')
    }

    @Synchronized
    fun takeExchangePage(): String {
        val token = secret ?: throw RelayWebError("GRANT_CONSUMED")
        secret = null
        if (!current()) throw RelayWebError("CONNECTION_NOT_FOUND")
        if (expires <= now() - SKEW) throw RelayWebError("GRANT_EXPIRED")
        return """<!doctype html><meta name="referrer" content="same-origin">""" +
            """<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; form-action 'self'">""" +
            """<form method="post" action="/__remote/session">""" +
            """<input type="hidden" name="browserGrant" value="$token"></form>""" +
            """<script>document.forms[0].submit()</script>"""
    }

    @Synchronized internal fun discard() { secret = null }
    override fun toString() = "RelayWebGrant(redacted)"

    internal companion object {
        fun parse(raw: JsonElement?, now: () -> Long, current: () -> Boolean): RelayWebGrant {
            val result = raw as? JsonObject ?: throw RelayWebError("INVALID_WEB_RESPONSE")
            val origin = result["url"].text()?.let(::rootUri) ?: throw RelayWebError("UNTRUSTED_WEB_URL")
            val token = result["browserGrant"].text()?.takeIf(grantPattern::matches)
                ?: throw RelayWebError("INVALID_WEB_RESPONSE")
            val expires = (result["expiresAt"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toLongOrNull()
                ?: throw RelayWebError("INVALID_WEB_RESPONSE")
            if (expires <= now() - SKEW) throw RelayWebError("GRANT_EXPIRED")
            return RelayWebGrant(origin, expires, token, now, current)
        }
    }
}

/** One coordinator per original Noise session. A reopen always waits for the previous
 * close, including a pop during open or a renderer failure. Never redial or replay. */
class RelayWebService internal constructor(
    private val rpc: TunnelRpc, negotiated: Set<String>, private val current: () -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) {
    companion object {
        fun from(carrier: DshCarrier): RelayWebService? = (carrier as? RelayCarrier)?.web
    }
    private val declared = "dsh.web.v1" in negotiated
    private val lease = Mutex()
    val lost get() = rpc.lost
    val connected get() = !lost.value && current()
    val supported get() = declared && connected

    suspend fun withLease(owner: () -> Boolean, display: suspend (RelayWebGrant) -> Unit) = lease.withLock {
        if (!connected || !owner()) throw RelayWebError("CONNECTION_NOT_FOUND")
        if (!declared) throw RelayWebError("FEATURE_NOT_SUPPORTED")
        currentCoroutineContext().ensureActive()
        try {
            val result = try {
                rpc.request("dsh.web.open", EMPTY, 25.seconds).value
            } catch (failure: DshRemoteException) {
                throw RelayWebError(failure.code)
            } catch (failure: RelayFailure) {
                throw RelayWebError(failure.code)
            }
            currentCoroutineContext().ensureActive()
            if (!connected || !owner()) throw RelayWebError("CONNECTION_NOT_FOUND")
            val grant = RelayWebGrant.parse(result, now) { connected && owner() }
            try { display(grant) } finally { grant.discard() }
        } finally {
            // Request may have reached the host even if cancelled before the reply arrived.
            // On a lost session only the host's expiry applies. Never close a replacement.
            withContext(NonCancellable) {
                if (connected) runCatching {
                    val result = rpc.request("dsh.web.close", EMPTY, 10.seconds).value as? JsonObject
                    if (result?.get("closed") != JsonPrimitive(true)) throw RelayWebError("INVALID_WEB_RESPONSE")
                }
            }
        }
    }
}
