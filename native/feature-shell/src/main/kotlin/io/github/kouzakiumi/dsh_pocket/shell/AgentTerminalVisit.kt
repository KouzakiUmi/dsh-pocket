package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.terminal.AgentTerminal
import io.github.kouzakiumi.dsh_pocket.terminal.AgentTerminalRoute
import io.github.kouzakiumi.dsh_pocket.terminal.agentTerminal
import io.github.kouzakiumi.dsh_pocket.terminal.canRequestAgentTerminal
import kotlinx.coroutines.*

@Composable
internal fun rememberAgentTerminal(model: ChatHostModel, carrier: DshCarrier, current: () -> Boolean): AgentTerminalVisit {
    val login = model.loginIdentity
    val revision = model.modelRevision
    return key(model, login, carrier, revision) {
        val scope = rememberCoroutineScope()
        val active by rememberUpdatedState(current)
        remember {
            AgentTerminalVisit(model, carrier, scope) {
                scope.isActive && model.loginIdentity == login && model.modelRevision == revision &&
                    model.owns(carrier) && active()
            }
        }
    }
}

/** An Agent terminal is a transient destination, never a saved route containing input or cwd. */
internal class AgentTerminalVisit(
    private val model: ChatHostModel,
    private val carrier: DshCarrier,
    private val scope: CoroutineScope,
    private val current: () -> Boolean,
) {
    private class FailedAttempt(val folder: String, val valid: () -> Boolean, val command: String?)
    private var target by mutableStateOf<AgentTerminal?>(null)
    private var opening by mutableStateOf(false)
    private var denied by mutableStateOf<Boolean?>(null)
    private var retryAttempt by mutableStateOf<FailedAttempt?>(null)
    private var request: Any? = null
    val showing get() = target != null
    val available get() = carrier.canRequestAgentTerminal()

    val loginAction: ((String, () -> Boolean) -> Unit)?
        get() = if (!available) null else ({ command, valid ->
            if (available) open("", valid, command)
        })

    fun open(folder: String, valid: () -> Boolean, command: String? = null) {
        if (!current() || !valid() || opening || showing) return
        val selected = model.selection
        val token = Any()
        request = token
        var legacy = false
        var handedOff = false
        denied = null
        retryAttempt = null
        fun active() = request === token && current() && scope.isActive &&
            (handedOff || !legacy || selected == null || model.selection === selected)
        // Opening the terminal removes the composer. It must authorize the entire handshake,
        // then the terminal retains the same route/login owner until the user closes it.
        fun authorized() = active() && (handedOff || valid())
        opening = true
        scope.launch {
            try {
                if (!active() || !valid()) return@launch
                val terminal = agentTerminal(carrier, folder, command, ::authorized) {
                    legacy = true
                    model.terminalSession(carrier, selected) { active() && valid() }
                }
                if (authorized()) {
                    handedOff = true
                    target = terminal
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (active() && valid()) {
                    val refused = failure is DshCarrierRefusedException ||
                        failure is DshHttpException && failure.statusCode in setOf(401, 403) ||
                        failure is DshRemoteException && failure.code in setOf(
                            "TERMINAL_DISABLED", "METHOD_NOT_ALLOWED", "owner-required",
                        )
                    denied = refused
                    retryAttempt = if (refused) null else FailedAttempt(folder, valid, command)
                }
            } finally {
                opening = false
            }
        }
    }

    @Composable
    fun Screen(strings: L10n, onDismiss: () -> Unit = {}) {
        target?.let { terminal ->
            AgentTerminalRoute(terminal, strings) {
                request = null
                target = null
                onDismiss()
            }
        }
    }

    @Composable
    fun Notice(strings: L10n, onDismiss: () -> Unit = {}) {
        if (opening) LinearProgressIndicator()
        denied?.let { refused ->
            val retry = if (!refused) retryAttempt?.takeIf { current() && it.valid() } else null
            AlertDialog(
                onDismissRequest = { denied = null; retryAttempt = null; onDismiss() },
                title = { Text(strings.terminalOpenFailed) },
                text = { Text(if (refused) strings.stateTerminalDisabledOnHost else strings.botsTerminalDisconnected) },
                dismissButton = if (retry == null) null else ({
                    TextButton({ denied = null; retryAttempt = null; onDismiss() }) { Text(strings.commonClose) }
                }),
                confirmButton = if (retry != null) ({
                    TextButton({
                        denied = null
                        retryAttempt = null
                        open(retry.folder, retry.valid, retry.command)
                    }) { Text(strings.commonRetry) }
                }) else ({
                    TextButton({ denied = null; retryAttempt = null; onDismiss() }) { Text(strings.commonClose) }
                }),
            )
        }
    }
}
