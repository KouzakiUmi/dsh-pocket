// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.noise.identityFingerprint
import java.util.TimeZone
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal fun preferredPaths(context: Context): List<String> {
    try {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return TRANSPORTS
        val network = manager.getNetworkCapabilities(manager.activeNetwork) ?: return TRANSPORTS
        if (network.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !network.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            return listOf("p2p", "turn", "relay")
        }
    } catch (_: SecurityException) { }
    return TRANSPORTS
}

/** Authorization is completed before handing the carrier to the shell. */
internal suspend fun connectRelay(
    account: RelayAccount,
    displayed: AuthorizedHost,
    compact: Boolean,
    preferred: List<String>,
    createPeer: ((ByteArray) -> Unit, () -> Unit) -> DataPeer,
): RelaySession {
    val start = System.nanoTime()
    val generation = account.changes.value
    val current = { account.current && generation == account.changes.value }
    val (phone, fresh) = account.approve(displayed)
    val host = fresh.device
    val gateway = account.authorized { account.api.gateway(it, host.id) }
    suspend fun openControl(token: String) = RelayControl.connect(
        account, gateway, token, phone.device.id, host.id, preferred, createPeer, current,
    )
    val token = account.accessToken()
    val transport = try { openControl(token) } catch (e: RelayFailure) {
        if (e.code != "AUTH_INVALID" && e.code != "TOKEN_EXPIRED") throw e
        openControl(account.accessToken(rejected = token))
    }
    val rpc = RelayRpc.open(transport, phone, host)
    try {
        val capabilities = describe(rpc, compact)
        currentCoroutineContext().ensureActive()
        if (!current() || rpc.lost.value) throw RelayFailure("CLIENT_CLOSED")
        val peer = BackupPeer(
            account.api.origin, host.id, host.name, identityFingerprint(host.key).chunked(4).joinToString(" "),
            phone.device.id,
        )
        val network = transport.diagnostics((System.nanoTime() - start) / 1_000_000L)
        val carrier = RelayCarrier(rpc, capabilities, fresh.version, current, peer, network)
        carrier.watchAccount(account.changes, generation)
        return RelaySession(host.id, carrier)
    } catch (failure: Throwable) {
        rpc.close()
        throw failure
    }
}

/** The shell supplies only its own authenticated on-device engine. Its browser callback is
 * bound to loopback. No bearer, cookie or web URL is forwarded to the Remote server. */
internal class PairingAccount(
    private val carrier: DshCarrier?,
    localOrigin: String?,
    version: String,
    locale: String,
) {
    private val origin = localOrigin?.removeSuffix("/")?.takeIf {
        val port = it.substringAfterLast(':').toIntOrNull() ?: return@takeIf false
        port in 1..65535 && it == "http://127.0.0.1:$port"
    }
    val available get() = carrier != null && origin != null
    private val metadata = buildJsonObject {
        put("version", version)
        put("locale", locale)
        put("timezoneOffsetSeconds", TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000)
    }

    private suspend fun callRaw(method: String, args: JsonObject = EMPTY): JsonObject {
        if (origin == null || carrier == null) throw RelayFailure("LOCAL_REQUIRED")
        val endpoint = "account/$method"
        if (!carrier.allowsEndpoint(endpoint)) throw RelayFailure("LOCAL_REQUIRED")
        return when (val result = carrier.call(endpoint, args, 12.seconds)) {
            is DshRpcResult.Ok -> result.value.obj()
            is DshRpcResult.Error -> throw result.error
        }
    }

    private suspend fun call(method: String, args: JsonObject = EMPTY): JsonObject = try {
        callRaw(method, args)
    } catch (_: DshRemoteException) {
        throw RelayFailure("LOCAL_REQUIRED")
    }

    private suspend fun readCall(method: String, args: JsonObject = EMPTY): JsonObject = try {
        readWhenReady({ true }) { callRaw(method, args) }
    } catch (_: DshRemoteException) {
        throw RelayFailure("LOCAL_REQUIRED")
    }

    private fun JsonObject.state() =
        if (this["type"].text() in setOf("snapshot", "credentials-changed")) this["state"].obj() else this

    suspend fun profile(): String? {
        if (readCall("getState").state().str("status") != "credential-stored") return null
        val result = readCall("getProfile", buildJsonObject { put("client", metadata) })
        if (result["status"].text() != "ready") throw RelayFailure("LOCAL_REQUIRED")
        return result["value"].obj().str("id", 256).trim().takeIf { it.isNotEmpty() }
    }

    suspend fun signIn(launchBrowser: suspend (String) -> Unit): String {
        profile()?.let { return it }
        var state = call("startSignIn", buildJsonObject {
            put("client", metadata)
            put("callbackOrigin", origin)
            put("loginSource", "web")
        }).state()
        val attemptId = (state["attempt"] as? JsonObject)?.str("id")
        var sent = false
        try {
            val until = System.nanoTime() + 300_000_000_000L
            while (System.nanoTime() < until) {
                if (state["status"].text() == "credential-stored") return profile() ?: throw RelayFailure("LOCAL_REQUIRED")
                val attempt = state["attempt"].obj()
                if (attempt.str("id") != attemptId) throw RelayFailure("LOGIN_CANCELLED")
                val phase = attempt.str("phase")
                if (phase in setOf("cancelled", "failed", "expired")) throw RelayFailure("LOCAL_REQUIRED")
                val url = attempt["authorizeUrl"].text()
                if (phase == "waiting-browser" && !sent && url != null) {
                    launchBrowser(sameOriginPage("https://platform.deepseek.com", url).toString())
                    sent = true
                }
                delay(1500L)
                state = call("getState").state()
            }
            throw RelayFailure("LOGIN_EXPIRED")
        } finally {
            if (!currentCoroutineContext().isActive && attemptId != null) withContext(NonCancellable) {
                withTimeoutOrNull(3000L) {
                    try { call("cancelSignIn", buildJsonObject { put("attemptId", attemptId) }) } catch (_: Exception) { }
                }
            }
        }
    }
}
