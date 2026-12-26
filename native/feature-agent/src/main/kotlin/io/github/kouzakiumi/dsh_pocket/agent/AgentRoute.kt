package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSocketChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** One channel and controller for one carrier. Closing it does not close the carrier. */
private class AgentBinding(
    val carrier: DshCarrier,
    val lang: String,
    parent: CoroutineScope,
) {
    private val channel = AgentSocketChannel(carrier)
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    val controller = AgentController(AgentOperations(channel), channel.pushes, scope, lang)

    fun close() {
        scope.cancel()
        // Outlives the view model so the Host observers are released.
        CoroutineScope(Dispatchers.Default).launch { channel.close() }
    }
}

internal class AgentRouteModel : ViewModel() {
    private var binding: AgentBinding? = null

    fun bind(carrier: DshCarrier, lang: String): AgentController {
        binding?.let {
            if (it.carrier === carrier && it.lang == lang) return it.controller
            it.close()
        }
        return AgentBinding(carrier, lang, viewModelScope).also { binding = it }.controller
    }

    override fun onCleared() {
        binding?.close()
        binding = null
    }
}

/**
 * External agent sessions of the Host behind [carrier]. The caller keeps owning the carrier
 * and applies no insets; [onBack] leaves the route from its first page.
 */
@Composable
fun AgentRoute(carrier: DshCarrier, strings: L10n, onBack: () -> Unit, disabled: Set<String> = emptySet()) {
    val model: AgentRouteModel = viewModel { AgentRouteModel() }
    val lang = strings.locale.tag
    val controller = remember(model, carrier, lang) { model.bind(carrier, lang) }
    val state by controller.state.collectAsState()

    LaunchedEffect(controller) {
        if (controller.state.value.chat == null) controller.refresh()
    }
    BackHandler {
        when {
            state.chat != null -> controller.leaveChat()
            state.history != null -> controller.closeHistory()
            else -> onBack()
        }
    }
    // Hide disabled backends from new chat choices without ending live sessions.
    val visible = remember(state.backends, disabled) { state.backends.filterNot { it.id in disabled } }
    AgentScreen(state.copy(backends = visible), strings, controller.actions(onBack))
}

private fun AgentController.actions(onBack: () -> Unit) = AgentScreenActions(
    controls = this.controlActions(),
    onBack = onBack,
    onRefresh = this::refresh,
    onNew = this::startNew,
    onHistory = this::openHistory,
    onCloseHistory = this::closeHistory,
    onResume = this::resume,
    onAttach = this::attach,
    onLeaveChat = this::leaveChat,
    onReconnect = this::reconnect,
    onSend = this::send,
    onStop = this::stop,
    onRespond = this::respond,
    onAnswer = this::answerQuestion,
    onDismissNotice = this::dismissNotice,
)
