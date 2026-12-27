// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

internal enum class RelayFallback { NoWebRtc, DirectFailed, DirectTimeout, TurnUnavailable, TurnFailed, TurnTimeout, UnknownPath }

/** Nothing from an ICE candidate survives the callback except these labels and the selected RTT. */
internal class RelayIce(
    val path: String?, val latencyMs: Long?, val localIp: String?, val remoteIp: String?, val protocol: String?,
)

internal class IceRow(val type: String, val fields: Map<String, Any?>)

private class Ip(val family: String, val local: Boolean)

private fun IceRow?.ip(): Ip? {
    val address = (this?.fields?.get("address") ?: this?.fields?.get("ip")) as? String ?: return null
    if (address.length !in 2..45) return null
    if (':' in address) {
        // Numeric IPv6 only. Never resolve a hostname from a candidate.
        if (address.any { it !in "0123456789abcdefABCDEF:." }) return null
        val bytes = runCatching { java.net.InetAddress.getByName(address).address }.getOrNull() ?: return null
        if (bytes.size != 16) return null
        val first = bytes[0].toInt() and 255
        val overlay = bytes.take(6) == listOf(0xfd, 0x7a, 0x11, 0x5c, 0xa1, 0xe0).map { it.toByte() }
        val local = first == 0xfe && bytes[1].toInt() and 0xc0 == 0x80 ||
            first and 0xfe == 0xfc && !overlay || bytes.take(15).all { it.toInt() == 0 } && bytes[15].toInt() == 1
        return Ip("IPv6", local)
    }
    if (address.any { it !in "0123456789." }) return null
    val parts = address.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
    if (parts.size != 4) return null
    val (a, b) = parts
    return Ip("IPv4", a == 10 || a == 127 || a == 192 && b == 168 || a == 169 && b == 254 || a == 172 && b in 16..31)
}

/** Match peer_connection.dart. A missing or ambiguous current pair must never fall back to stale stats. */
internal fun selectedNetwork(rows: Map<String, IceRow>): RelayIce? {
    val ids = rows.values.filter { it.type == "transport" }
        .mapNotNull { it.fields["selectedCandidatePairId"] as? String }.distinct()
    val pairs = rows.filterValues { it.type == "candidate-pair" && it.fields["state"] != "failed" }
    val pair = when {
        ids.isNotEmpty() -> ids.singleOrNull()?.let(pairs::get)
        pairs.values.any { it.fields["selected"] == true } -> pairs.values.singleOrNull { it.fields["selected"] == true }
        else -> pairs.values.singleOrNull { it.fields["nominated"] == true && it.fields["state"] == "succeeded" }
    } ?: return null
    fun candidate(field: String, type: String) =
        (pair.fields[field] as? String)?.let(rows::get)?.takeIf { it.type == type }
    val local = candidate("localCandidateId", "local-candidate")
    val remote = candidate("remoteCandidateId", "remote-candidate")
    val left = local.ip()
    val right = remote.ip()
    val a = local?.fields?.get("candidateType")
    val b = remote?.fields?.get("candidateType")
    val direct = setOf("host", "prflx")
    val path = when {
        local == null && remote == null -> null
        a == "relay" || b == "relay" -> "turn"
        a == "host" && b == "host" && left?.local != false && right?.local != false -> "lan"
        a is String && b is String && a in direct && b in direct && left?.local == true && right?.local == true -> "lan"
        a == "host" && left?.local == true && b == "prflx" && right == null -> "lan"
        b == "host" && right?.local == true && a == "prflx" && left == null -> "lan"
        else -> "p2p"
    }
    val rtt = (pair.fields["currentRoundTripTime"] as? Number)?.toDouble()?.takeIf { it in 0.0..3600.0 }
    val protocol = listOfNotNull(local, remote).mapNotNull {
        when (it.fields["protocol"]) {
            "udp", "UDP" -> "UDP"
            "tcp", "TCP" -> "TCP"
            else -> null
        }
    }.distinct().singleOrNull()
    return RelayIce(path, rtt?.let { (it * 1_000_000).roundToLong() / 1_000 }, left?.family, right?.family, protocol)
}

internal class RelayNetworkSnapshot(
    val path: String?, val setupMs: Long, val ice: RelayIce?, val fallback: RelayFallback?,
    val observedAt: Long = System.currentTimeMillis(),
)

internal class RelayNetwork(
    private val relay: Boolean,
    private val setupMs: Long,
    private val fallback: RelayFallback?,
    initial: RelayIce?,
    private val inspect: suspend () -> RelayIce?,
) {
    private fun snapshot(ice: RelayIce?) = RelayNetworkSnapshot(
        if (relay) "relay" else ice?.path, setupMs, if (relay) null else ice,
        fallback ?: RelayFallback.UnknownPath.takeIf { !relay && ice?.path == null },
    )
    private val latest = MutableStateFlow(snapshot(initial))
    val state = latest.asStateFlow()
    private var revision = 0

    // The original refresh reads native getStats only. No network probing or synthetic relay RTT.
    suspend fun refresh(current: () -> Boolean): Boolean {
        if (!current()) return false
        val request = ++revision
        val measured = if (relay) null else try {
            withTimeoutOrNull(3_000L) { inspect() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        currentCoroutineContext().ensureActive()
        if (request != revision || !current()) return false
        latest.value = snapshot(measured)
        return measured?.latencyMs != null
    }
}
