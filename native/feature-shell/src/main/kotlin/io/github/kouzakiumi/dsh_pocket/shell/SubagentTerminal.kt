package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.agent.verifiedSubagentOwner
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.terminal.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

internal fun SubagentVisitRoute.canOfferTerminal(carrier: DshCarrier, rows: List<SessionSummary>) =
    mode == "continuable" && id.isNotBlank() && id != HOST_TERMINAL_OWNER && childRow(rows) != null &&
        carrier.allowsEndpoint("session/list") && carrier.sessionTerminalEndpoints()

/** Only the previous visit supplies the address. Re-read ownership before any terminal RPC,
 * including when restoring a destination after the Activity was recreated. */
internal suspend fun SubagentVisitRoute.readTerminalOwner(
    carrier: DshCarrier, cwd: String?, current: () -> Boolean,
): String {
    suspend fun checkVisit() {
        currentCoroutineContext().ensureActive()
        check(current())
    }
    checkVisit()
    check(id != HOST_TERMINAL_OWNER && carrier.allowsEndpoint("session/list") && carrier.sessionTerminalEndpoints())
    val directory = SessionDirectory.from(carrier) { checkVisit() }
    val rows = readWhenReady(current) { directory.listSessions() }
    checkVisit()
    val team = if (teamMember) {
        check(carrier.allowsEndpoint("session/projections"))
        checkNotNull(readWhenReady(current) { directory.projections(rootId) }).values
    } else null
    checkVisit()
    val child = checkNotNull(verifiedSubagentOwner(rootId, subagentAddress(), rows, team))
    check(child.cwd == cwd)
    return child.sessionId
}

@Composable
internal fun SubagentTerminal(
    route: SubagentVisitRoute, carrier: DshCarrier, rows: List<SessionSummary>, strings: L10n,
    current: () -> Boolean, back: () -> Unit,
) {
    val folder = remember { route.childRow(rows)?.cwd }
    val available = route.canOfferTerminal(carrier, rows) && route.childRow(rows)?.cwd == folder
    CheckedTerminal(strings, current, back, available) { active ->
        val owner = route.readTerminalOwner(carrier, folder, active)
        sessionTerminal(carrier, owner, active)
    }
}

@Composable
internal fun CheckedTerminal(
    strings: L10n, current: () -> Boolean, back: () -> Unit, available: Boolean,
    open: suspend (() -> Boolean) -> AgentTerminal,
) {
    val live by rememberUpdatedState(current)
    val allowed by rememberUpdatedState(available)
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    var terminal by remember { mutableStateOf<AgentTerminal?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(attempt, available) {
        terminal = null
        failed = !available
        if (!available) return@LaunchedEffect
        val ticket = attempt
        fun active() = scope.isActive && live() && allowed && attempt == ticket
        try {
            val result = open(::active)
            if (active()) terminal = result
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (active()) failed = true
        }
    }
    val target = terminal
    if (target != null && available) AgentTerminalRoute(target, strings, back)
    else TerminalOpening(strings, back, failed, if (available) ({ attempt++ }) else null)
}

@Composable
internal fun TerminalOpening(
    strings: L10n, back: () -> Unit, failed: Boolean = false, retry: (() -> Unit)? = null,
) {
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().safeDrawingPadding().testTag("terminal-opening")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back, Modifier.testTag("terminal-opening-back")) { ChatGlyph(0xe000, strings.commonBack) }
            Text(strings.hubTerminal, style = MaterialTheme.typography.titleMedium)
        }
        if (failed) {
            Text(strings.terminalOpenFailed, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            if (retry != null) TextButton(retry, Modifier.padding(horizontal = 8.dp)) { Text(strings.commonRetry) }
        } else LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}
