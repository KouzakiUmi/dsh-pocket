package io.github.kouzakiumi.dsh_pocket.relay

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

private fun L10n.path(id: String?) = when (id) {
    "lan" -> remotePathLan
    "p2p" -> remotePathP2p
    "turn" -> remotePathTurn
    "relay" -> remotePathRelay
    else -> remoteNetworkUnknownPath
}

private fun L10n.reason(reason: RelayFallback) = when (reason) {
    RelayFallback.NoWebRtc -> remoteNetworkFallbackWebrtcUnavailable
    RelayFallback.DirectFailed -> remoteNetworkFallbackDirectFailed
    RelayFallback.DirectTimeout -> remoteNetworkFallbackDirectTimeout
    RelayFallback.TurnUnavailable -> remoteNetworkFallbackTurnUnavailable
    RelayFallback.TurnFailed -> remoteNetworkFallbackTurnFailed
    RelayFallback.TurnTimeout -> remoteNetworkFallbackTurnTimeout
    RelayFallback.UnknownPath -> remoteNetworkFallbackPathUnverified
}

@Composable
fun RelayConnectionRow(
    carrier: DshCarrier, s: L10n, name: String, enabled: Boolean, current: () -> Boolean,
    leading: @Composable () -> Unit, switchToPhone: () -> Unit,
) {
    val relay = carrier as? RelayCarrier
    val network = relay?.network
    var open by remember(network) { mutableStateOf(false) }
    val live = relay != null && !relay.lost.collectAsState().value && relay.current() && current()
    val isCurrent by rememberUpdatedState(current)
    val state = network?.state?.collectAsState()?.value
    val detail = if (live) listOfNotNull(s.remoteConnected, state?.path?.let { s.path(it) })
        .joinToString(" · ") else s.remoteNetworkDisconnected
    DshSettingsRow(s.remoteActiveHost(name), Modifier.testTag("remote-network"),
        subtitle = detail, leading = leading, enabled = enabled,
        onClick = if (!live || network == null) null else ({ if (current()) open = true }),
        trailing = {
            TextButton(switchToPhone, Modifier.testTag("remote-local"), enabled = enabled) {
                Text(s.remoteSwitchToPhone)
            }
        })
    if (open && network != null && relay != null) {
        RelayNetworkSheet(s, name, network, connected = live, current = { open && relay.current() && isCurrent() },
            dismiss = { open = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RelayNetworkSheet(
    s: L10n, name: String, network: RelayNetwork, connected: Boolean, current: () -> Boolean, dismiss: () -> Unit,
) {
    val snapshot by network.state.collectAsState()
    val active by rememberUpdatedState(current)
    val scope = rememberCoroutineScope()
    var busy by remember(network) { mutableStateOf(false) }
    var failed by remember(network) { mutableStateOf(false) }
    fun time(ms: Long?) = ms?.let { s.remoteNetworkMilliseconds(it) } ?: s.remoteNetworkUnmeasured
    DshBottomSheet(dismiss, Modifier.testTag("remote-network-details"), title = s.remoteNetworkDetails,
        closeContentDescription = s.commonClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text(s.remoteNetworkAutomatic + "\n" + s.remoteNetworkSnapshotHint,
                Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.bodySmall)
            DshSettingsSection {
                val shown = snapshot.takeIf { connected }
                DshSettingsRow(s.remoteHost, value = name)
                DshSettingsRow(s.hostDetailsConnectionType, value = "DSH Remote")
                DshSettingsRow(s.commonStatus, value = if (connected) s.remoteConnected else s.remoteOffline)
                DshSettingsRow(s.remoteNetworkCurrentPath, value = s.path(shown?.path))
                DshSettingsRow(s.remoteNetworkConnectDuration, value = time(shown?.setupMs))
                DshSettingsRow(s.remoteNetworkRoundTripTime, value = time(shown?.ice?.latencyMs))
                if (shown?.path != null && shown.path != "relay") {
                    DshSettingsRow(s.remoteNetworkLocalIpVersion, value = shown.ice?.localIp ?: s.remoteNetworkUnknownPath)
                    DshSettingsRow(s.remoteNetworkRemoteIpVersion, value = shown.ice?.remoteIp ?: s.remoteNetworkUnknownPath)
                    DshSettingsRow(s.remoteNetworkIceProtocol, value = shown.ice?.protocol ?: s.remoteNetworkUnknownPath)
                }
                if (shown != null) {
                    val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    DshSettingsRow(s.remoteNetworkObservedAt, value = date.format(Date(shown.observedAt)))
                    shown.fallback?.let { DshSettingsRow(s.remoteNetworkFallback, subtitle = s.reason(it)) }
                }
            }
            if (!connected || failed) {
                Text(if (connected) s.remoteNetworkMeasureFailed else s.remoteNetworkDisconnected,
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            }
            Button({
                if (active() && !busy && connected) {
                    busy = true
                    failed = false
                    scope.launch {
                        try {
                            val measured = network.refresh { active() }
                            if (active()) failed = !measured
                        } finally { busy = false }
                    }
                }
            }, Modifier.fillMaxWidth().padding(16.dp).testTag("remote-network-refresh"),
                enabled = connected && !busy) {
                Text(if (busy) s.remoteNetworkMeasuring else s.remoteNetworkMeasure)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DrawerNetworkDetails(
    carrier: DshCarrier, s: L10n, name: String, kind: String, current: () -> Boolean, dismiss: () -> Unit,
) {
    val relay = carrier as? RelayCarrier
    val network = relay?.network
    if (relay != null && network != null) {
        RelayNetworkSheet(s, name, network, !relay.lost.collectAsState().value && relay.current() && current(),
            { relay.current() && current() }, dismiss)
        return
    }
    val type = if (kind == "computer") s.remotePairComputer else "SSH"
    DshBottomSheet(dismiss, title = s.remoteNetworkDetails, closeContentDescription = s.commonClose) {
        DshSettingsRow(s.remoteHost, value = name)
        DshSettingsRow(s.hostDetailsConnectionType, value = type)
        DshSettingsRow(s.remoteNetworkCurrentPath, value = if (current()) type else s.remoteNetworkDisconnected)
        if (kind == "ssh") DshSettingsRow(s.hostDetailsSshNetworkHint)
    }
}
