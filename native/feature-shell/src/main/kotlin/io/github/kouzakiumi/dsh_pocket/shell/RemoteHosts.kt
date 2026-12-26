package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.computer.ComputerSettings
import io.github.kouzakiumi.dsh_pocket.computer.agentCarrier
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.relay.RelaySettings
import io.github.kouzakiumi.dsh_pocket.ssh.SshSettings

private enum class Destination { SSH, COMPUTER, RELAY, LOCAL }

internal fun ShellEntry.opensRemote() = this is ShellEntry.Pairing || this == ShellEntry.RelaySwitch ||
    (this is ShellEntry.Page && page == ShellPage.Remote)

/** An external link can only present the computer's own consent UI. No credentials in a route. */
@Composable
internal fun RemoteHostPicker(
    strings: L10n,
    model: ChatHostModel,
    source: DshCarrier?,
    offer: ShellEntry.Pairing?,
    reopenRelay: Boolean = false,
    previous: String? = null,
    onAccepted: () -> Unit = {},
    onBack: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val initial = when {
        offer != null -> Destination.COMPUTER
        reopenRelay -> Destination.RELAY
        previous == "ssh" -> Destination.SSH
        previous == "computer" -> Destination.COMPUTER
        previous == "relay" -> Destination.RELAY
        else -> null
    }
    var page by remember(source, offer) { mutableStateOf(if (source == null) initial else null) }
    var confirm by remember(source, offer) { mutableStateOf(if (source == null) null else initial) }
    var attempted by remember(source) { mutableStateOf(false) }
    if (source != null) LifecycleStartEffect(model, source) {
        onStopOrDispose { model.cancelSwitch(source) }
    }

    fun active() = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && model.carrier === source
    fun takeLogin(destination: Destination, current: Boolean, create: () -> ChatConnection): Boolean {
        if (!current || !active() || page != destination || model.connecting) return false
        attempted = true
        val accepted = model.connectRemote(source, create)
        if (accepted) {
            page = null
            onAccepted()
        }
        return accepted
    }
    fun choose(target: Destination) {
        if (!active() || model.connecting) return
        if (source == null) page = target else confirm = target
    }
    fun leavePage() {
        if (offer != null) onBack() else page = null
    }
    BackHandler {
        when {
            model.connecting -> Unit
            page != null -> leavePage()
            else -> onBack()
        }
    }
    val proposed = confirm
    if (proposed != null) DshConfirmDialog(
        title = strings.remoteSwitchHost,
        message = if (proposed == Destination.RELAY && model.relayHost) strings.remoteRelaySwitchWarning
            else strings.remoteSwitchWarning,
        confirmLabel = if (proposed == Destination.LOCAL) strings.remoteSwitchToPhone else strings.commonContinue,
        dismissLabel = strings.commonCancel,
        onDismiss = {
            confirm = null
            if (offer != null) onBack()
        },
        onConfirm = {
            if (active() && confirm == proposed && !model.connecting) {
                confirm = null
                when {
                    proposed == Destination.LOCAL -> model.disconnect()
                    proposed == Destination.RELAY && source != null && model.relayHost -> model.reopenRelay(source)
                    else -> page = proposed
                }
            }
        },
    )
    when (page) {
        Destination.SSH -> SshSettings(strings, ::leavePage) { tunnel ->
            takeLogin(Destination.SSH, tunnel.current()) {
                ChatConnection.forwarded(
                    RemoteProfile("ssh", tunnel.id, tunnel.workingDirectory),
                    tunnel.localPort, tunnel.remotePort, tunnel.cookie, tunnel.lost, tunnel::current, tunnel::close,
                )
            }
        }
        Destination.COMPUTER -> ComputerSettings(strings, offer?.link, ::leavePage) { tunnel ->
            takeLogin(Destination.COMPUTER, tunnel.current()) {
                ChatConnection.forwarded(
                    RemoteProfile("computer", tunnel.id), tunnel.localPort, tunnel.remotePort,
                    tunnel.cookie, tunnel.lost, tunnel::current, tunnel::close, hasDsh = tunnel.hasDsh,
                    agents = { dsh -> tunnel.agentCarrier(dsh) },
                )
            }
        }
        Destination.RELAY -> {
            val origin = model.localOrigin.takeIf { source != null && model.carrier === source }
            RelaySettings(strings, ::leavePage, source.takeIf { origin != null }, origin) { relay ->
                takeLogin(Destination.RELAY, relay.current()) {
                    ChatConnection.relay(relay.id, relay.carrier, relay.lost, relay::current, relay::close)
                }
            }
        }
        else -> DshSettingsScaffold(
            title = strings.remoteManageHosts, onNavigateBack = { if (!model.connecting) onBack() },
            backContentDescription = strings.commonBack, modifier = Modifier.testTag("remote-hosts"),
        ) {
            item {
                DshSettingsSection {
                    if (model.connecting) LinearProgressIndicator()
                    if (model.loginFailed && attempted) DshSettingsRow(strings.remoteErrSignIn)
                    if (model.remoteHost) DshSettingsRow(
                        title = strings.remoteSwitchToPhone, modifier = Modifier.testTag("remote-local"),
                        enabled = !model.connecting, onClick = { choose(Destination.LOCAL) },
                    )
                    DshSettingsRow(
                        title = strings.computerSectionTitle, subtitle = strings.computerSectionFooter,
                        modifier = Modifier.testTag("remote-computer"), enabled = !model.connecting,
                        onClick = { choose(Destination.COMPUTER) },
                    )
                    DshSettingsRow(
                        title = strings.remoteSshHosts, modifier = Modifier.testTag("remote-ssh"),
                        enabled = !model.connecting, onClick = { choose(Destination.SSH) },
                    )
                    DshSettingsRow(
                        title = strings.remotePathRelay, subtitle = strings.remoteRelaySetupHelp,
                        modifier = Modifier.testTag("remote-relay"), enabled = !model.connecting,
                        onClick = { choose(Destination.RELAY) },
                    )
                }
            }
        }
    }
}
