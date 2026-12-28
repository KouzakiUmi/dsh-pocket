package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentDrawerSource
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityWaitingAnswer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityWaitingApproval
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import java.time.Instant

/** Owned by one shell login, engine visit and selected workspace. The embedded route
 * lends its existing channel to the drawer. No extra live attachment or roster poll. */
class AgentDrawerBinding(internal val backendId: String, private val workspace: String?) {
    private var published by mutableStateOf<ChatAgentDrawerSource?>(null)

    // Evaluate current() only in effects and actions. Reading the route's latest callback
    // from the composing parent would make a new callback invalidate that parent again.
    fun source(live: List<AgentLiveSession>): ChatAgentDrawerSource? = published?.copy(live = live)

    @Composable
    internal fun Bind(
        controller: AgentController, channel: AgentChannel, state: AgentUiState, strings: L10n,
        current: () -> Boolean,
    ) {
        val active by rememberUpdatedState(current)
        val chat = state.chat
        val detection = state.detection
        val backend = state.backends.singleOrNull { it.id == backendId }
        val unavailable = state.listFailed || backend == null || !backend.installed || backend.unchecked ||
            (backend.signInMissing && chat == null)
        val owner = remember(this, controller, channel, detection, unavailable) { Any() }
        val visit = chat?.id
        val running = chat?.timeline?.running == true
        val pending = when {
            chat == null -> null
            chat.timeline.permissions.isNotEmpty() -> strings.activityWaitingApproval
            chat.timeline.questions.isNotEmpty() -> strings.activityWaitingAnswer
            else -> null
        }
        val turn = chat?.timeline?.turns?.lastOrNull()
        val summary = chat?.sessionId?.takeIf { it.isNotBlank() }?.let { id ->
            AgentSessionSummary(id, chat.title.orEmpty(), chat.cwd, turn?.let { Instant.ofEpochMilli(it.end ?: it.start) })
        }
        // Publishing the whole chat or a fresh callback on every frame would invalidate the
        // enclosing shell and, in turn, compose this route again. Only project drawer fields.
        val entry = remember(owner, visit, summary, running, pending, strings.locale) {
            fun owns(): Boolean = published?.owner === owner && active() && controller.state.value.let { latest ->
                latest.detection == detection && (latest.chat == null || latest.chat.backendId == backendId) &&
                    (workspace == null || controller.newChatCwd() == workspace)
            }
            fun sameVisit() = controller.state.value.chat.let { it?.id == visit && it?.sessionId == summary?.id }
            ChatAgentDrawerSource(
                owner, backendId, workspace, strings, active = ::owns, sameVisit = ::sameVisit,
                load = {
                    check(owns() && !unavailable)
                    AgentOperations(channel).sessions(backendId, cwd = workspace, lang = strings.locale.tag)
                },
                onResume = { row ->
                    if (owns() && !unavailable && sameVisit() && controller.state.value.chat?.sessionId != row.id)
                        controller.resume(row, backendId)
                },
                onNew = { if (owns() && !unavailable && sameVisit()) controller.startNew(backendId) },
                current = summary, running = running, pending = pending,
                retryDetection = if (!unavailable) null else ({
                    if (owns() && !controller.state.value.loading) controller.refresh()
                }),
            )
        }
        SideEffect { published = entry }
        DisposableEffect(owner) {
            onDispose { if (published?.owner === owner) published = null }
        }
    }
}
