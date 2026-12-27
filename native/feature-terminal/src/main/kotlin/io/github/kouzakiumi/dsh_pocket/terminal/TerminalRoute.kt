package io.github.kouzakiumi.dsh_pocket.terminal

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** Connection identity, even if two carriers compare equal after reconnect. */
private class TerminalOwnerKey(private val carrier: DshCarrier, private val origin: AgentTerminal?) {
    override fun equals(other: Any?) = other is TerminalOwnerKey && carrier === other.carrier && origin === other.origin
    override fun hashCode() = 31 * System.identityHashCode(carrier) + System.identityHashCode(origin)
}

/** One carrier and owner's terminals. Closing releases streams; the carrier stays open. */
private class TerminalBinding(
    val carrier: DshCarrier, val owner: String, parent: CoroutineScope, val origin: AgentTerminal?,
    preferences: TerminalPreferences?,
) {
    private val api = TerminalApi(carrier, origin?.current ?: { true })
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    val controller = TerminalController(api, owner, scope, origin = origin, preferences = preferences)

    fun close() {
        controller.shutdown()
        // Outlives the view model so the Host observers are released.
        CoroutineScope(Dispatchers.Default).launch { api.dispose() }
    }
}

internal class TerminalRouteModel : ViewModel() {
    private var binding: TerminalBinding? = null

    fun bind(
        carrier: DshCarrier, owner: String, origin: AgentTerminal? = null, preferences: TerminalPreferences? = null,
    ): TerminalController {
        binding?.let {
            if (it.carrier === carrier && it.owner == owner && it.origin === origin) return it.controller
            it.close()
        }
        return TerminalBinding(carrier, owner, viewModelScope, origin, preferences).also {
            binding = it
            it.controller.load()
        }.controller
    }

    fun release(controller: TerminalController? = null) {
        if (controller != null && binding?.controller !== controller) return
        binding?.close()
        binding = null
    }

    override fun onCleared() = release()
}

/**
 * The terminals of the conversation [sessionId] on the Host behind [carrier]. Leaving detaches
 * and keeps the programs running. The caller keeps owning the carrier and applies no insets.
 */
@Composable
fun TerminalRoute(carrier: DshCarrier, sessionId: String, strings: L10n, onBack: () -> Unit) {
    TerminalContent(carrier, sessionId, strings, null, onBack)
}

@Composable
fun AgentTerminalRoute(terminal: AgentTerminal, strings: L10n, onBack: () -> Unit) {
    TerminalContent(terminal.carrier, terminal.owner, strings, terminal, onBack)
}

@Composable
private fun TerminalContent(
    carrier: DshCarrier, sessionId: String, strings: L10n, origin: AgentTerminal?, onBack: () -> Unit,
) {
    val model: TerminalRouteModel = viewModel { TerminalRouteModel() }
    val app = LocalContext.current.applicationContext
    val preferences = remember(app) { TerminalPreferenceStore(FlutterSharedPrefsStore(app)) }
    val controller = remember(model, TerminalOwnerKey(carrier, origin), sessionId) {
        model.bind(carrier, sessionId, origin, preferences)
    }
    val activity = LocalActivity.current
    DisposableEffect(controller, activity) {
        onDispose {
            if (activity?.isChangingConfigurations != true) model.release(controller)
        }
    }
    key(controller) {
        LifecycleResumeEffect(controller) {
            controller.resume()
            onPauseOrDispose {}
        }
        val state by controller.state.collectAsState()
        val generation = state.generation
        val leave = {
            model.release(controller)
            onBack()
        }
        BackHandler(onBack = leave)
        TerminalScreen(
            state,
            strings,
            TerminalScreenActions(
                onBack = leave,
                onReload = controller::load,
                onSelect = controller::select,
                onCreate = controller::create,
                onLoadShells = controller::loadShells,
                onClose = controller::closeTerminal,
                onRename = controller::rename,
                onReconnect = controller::reconnect,
                onInput = { controller.accepts(generation) && controller.input(it) },
                onPaste = { controller.accepts(generation) && controller.paste(it) },
                onKey = { if (controller.accepts(generation)) controller.key(it) },
                onFontSize = { if (controller.state.value.generation == generation) controller.resizeFont(it) },
                onResize = { columns, rows ->
                    if (controller.state.value.generation == generation) controller.resize(columns, rows)
                },
            ),
        )
    }
}
