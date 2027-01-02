package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.ChatPanelGesture
import io.github.kouzakiumi.dsh_pocket.chat.ChatPanelSlide
import io.github.kouzakiumi.dsh_pocket.chat.ChatReadOnlyBar
import io.github.kouzakiumi.dsh_pocket.chat.ChatScreenState
import io.github.kouzakiumi.dsh_pocket.chat.chatBackdrop
import io.github.kouzakiumi.dsh_pocket.chat.ChatTopBar
import io.github.kouzakiumi.dsh_pocket.chat.LocalHeaderCatalog
import io.github.kouzakiumi.dsh_pocket.chat.modelRouteLabel
import io.github.kouzakiumi.dsh_pocket.chat.rememberChatPanelSlide
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshBackdropOverlay
import io.github.kouzakiumi.dsh_pocket.core.design.dshBackdrop
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatTranscript
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

private enum class TeamTab { Members, Tasks, Messages }

/** Equality of two credentials or endpoint descriptions is not ownership of a live connection. */
internal class TeamConnection(private val carrier: DshCarrier) {
    override fun equals(other: Any?) = other is TeamConnection && other.carrier === carrier
    override fun hashCode() = System.identityHashCode(carrier)
}

/** [sessionId] is the DSH team's root. The shell replaces the roster with a chat destination. */
@Composable
fun AgentTeamPage(
    carrier: DshCarrier,
    sessionId: String,
    strings: L10n,
    onBack: () -> Unit,
    current: () -> Boolean,
    workOnly: Boolean = true,
    drafts: ChildDrafts? = null,
    unavailable: (@Composable (failed: Boolean, refresh: () -> Unit) -> Unit)? = null,
    onOpenSubagent: ((SubagentNode) -> Unit)? = null,
) {
    key(TeamConnection(carrier), sessionId, workOnly) {
        AgentTeamPageBody(carrier, sessionId, strings, onBack, current, workOnly, onOpenSubagent, unavailable)
    }
}

@Composable
private fun AgentTeamPageBody(
    carrier: DshCarrier,
    sessionId: String,
    strings: L10n,
    onBack: () -> Unit,
    current: () -> Boolean,
    workOnly: Boolean,
    onOpenSubagent: ((SubagentNode) -> Unit)?,
    unavailable: (@Composable (failed: Boolean, refresh: () -> Unit) -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    val isCurrent by rememberUpdatedState(current)
    var live by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { live = false } }
    fun active() = live && isCurrent()
    var ticket by remember { mutableIntStateOf(0) }
    var board by remember { mutableStateOf<TeamBoard?>(null, referentialEqualityPolicy()) }
    var loading by remember { mutableStateOf(sessionId.isNotBlank()) }
    var failed by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf(TeamTab.Members) }
    fun refresh() {
        if (!active() || loading || switching || sessionId.isBlank()) return
        loading = true
        ticket++
    }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(ticket, lifecycle) {
        if (!active() || sessionId.isBlank()) return@LaunchedEffect
        val generation = ticket
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            fun owned() = active() && generation == ticket
            observeTeam(carrier, sessionId, ::owned) { result, error ->
                if (owned()) {
                    if (!error) board = result
                    failed = error
                    loading = false
                }
            }
        }
    }
    fun toggle(shown: TeamBoard) {
        val enabled = shown.enabled ?: return
        if (!active() || board !== shown || workOnly || switching || loading || failed) return
        switching = true
        notice = null
        scope.launch {
            try {
                if (!active() || board !== shown) return@launch
                val applied = setTeamMode(carrier, sessionId, !enabled)
                if (!active()) return@launch
                if (applied) {
                    if (enabled) notice = strings.botsTeamModeOffDone
                    loading = true
                    ticket++
                } else notice = strings.botsTeamModeUnsupported
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (active()) notice = strings.botsTeamModeFailed
            } finally {
                switching = false
            }
        }
    }
    BackHandler { if (active()) onBack() }
    Box(Modifier.fillMaxSize().dshBackdrop().testTag("agent-team")) {
        LocalDshBackdropOverlay.current?.invoke()
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ if (active()) onBack() }) { Icon(DshIcons.ArrowBack, strings.commonBack) }
            Text(strings.botsAgentTeam, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(::refresh, enabled = !loading && !switching) { Text(strings.pluginsRefresh) }
        }
        if (loading || switching) LinearProgressIndicator(Modifier.fillMaxWidth())
        notice?.let { Text(it, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium) }
        val shown = board
        when {
            sessionId.isBlank() -> Text(strings.botsOpenChatFirst, Modifier.padding(16.dp))
            loading -> Unit
            shown == null && unavailable != null -> unavailable(failed, ::refresh)
            failed -> AgentReadError(strings.botsTeamReadFailed, strings, ::refresh)
            shown == null -> Text(strings.botsNoTeamOnHost, Modifier.padding(16.dp))
            shown.enabled == false -> {
                val hint = buildList {
                    add(strings.botsTeamModeHint)
                    if (shown.tasks.isNotEmpty() || shown.members.any { !it.lead }) add(strings.botsTeamModeKept)
                    if (workOnly) add(strings.pickerTeamLocation)
                }
                DshSettingsRow(strings.botsTeamModeOff, subtitle = hint.joinToString("\n"))
                if (!workOnly) DshSettingsRow(strings.botsTeamModeOn, Modifier.testTag("agent-team-enable"),
                    enabled = !switching, onClick = { toggle(shown) })
            }
            else -> {
                val running = shown.members.count { it.running }
                val completed = shown.tasks.count { it.status == "completed" }
                val status = if (running > 0) strings.botsMembersWorking(running.toLong()) else strings.botsTeamStandby
                val totals = listOf(strings.botsMembers + " " + shown.members.size,
                    strings.botsTasks + " " + shown.tasks.size, strings.commonCompleted + " " + completed)
                DshSettingsRow(shown.title?.takeIf { it.isNotBlank() } ?: status,
                    subtitle = (listOfNotNull(status.takeIf { !shown.title.isNullOrBlank() }) + totals).joinToString(" · "))
                shown.failure?.let { DshSettingsRow(strings.botsTeamRecordUnreadable, subtitle = it, danger = true) }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    val labels = listOf(strings.botsMembers, strings.botsTasks, strings.botsMessages)
                    TeamTab.entries.forEachIndexed { index, choice ->
                        SegmentedButton(
                            selected = choice == tab,
                            onClick = { if (active() && board === shown) tab = choice },
                            shape = SegmentedButtonDefaults.itemShape(index, labels.size),
                            modifier = Modifier.testTag("agent-team-" + choice.name),
                        ) { Text(labels[index], maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
                Column(Modifier.weight(1f)) {
                    when (tab) {
                        TeamTab.Members -> TeamRoster(shown, strings, onOpenSubagent != null) { row ->
                            if (active() && board === shown && !loading && !switching && !failed && tab == TeamTab.Members) {
                                if (row.lead && row.id == sessionId) onBack()
                                else shown.address(row)?.let { onOpenSubagent?.invoke(it) }
                            }
                        }
                        TeamTab.Tasks -> TeamTasks(shown.tasks, strings)
                        TeamTab.Messages -> TeamMessages(carrier, shown, strings) { active() && tab == TeamTab.Messages }
                    }
                }
                if (!workOnly && shown.enabled == true) {
                    DshSettingsRow(strings.botsTeamModeTurnOff, Modifier.testTag("agent-team-disable"),
                        enabled = !switching, onClick = { toggle(shown) })
                }
            }
        }
        }
    }
}

/** Reacquire membership on the destination, without keeping the old roster alive.
 * A new parent, removed member or changed mode must not inherit this visit's grant. */
@Composable
internal fun TeamMemberVisit(
    carrier: DshCarrier, root: String, address: SubagentNode, strings: L10n,
    current: () -> Boolean, drafts: ChildDrafts?, back: () -> Unit,
    quickPanelEnabled: Boolean = false,
    quickPanel: (@Composable (ChatPanelSlide) -> Unit)? = null,
) {
    val owns by rememberUpdatedState(current)
    val leave by rememberUpdatedState(back)
    val lifecycle = LocalLifecycleOwner.current
    var ticket by remember { mutableIntStateOf(0) }
    var board by remember(ticket) { mutableStateOf<TeamBoard?>(null) }
    var failed by remember(ticket) { mutableStateOf(false) }
    var closed by remember { mutableStateOf(false) }
    fun active() = !closed && owns()
    fun finish() {
        if (!active()) return
        closed = true
        leave()
    }
    LaunchedEffect(ticket, lifecycle) {
        if (root.isBlank() || address.parent != root || !address.teamMember) {
            finish()
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                observeTeam(carrier, root, ::active, waitForDirectory = true) { result, error ->
                    if (active()) {
                        failed = error
                        board = result
                        if (!error && result?.visited(address) == null) finish()
                    }
                }
                // A read-only host may provide just one projection and no control stream.
                // Keep that snapshot until this destination actually stops.
                awaitCancellation()
            } finally {
                board = null
            }
        }
    }
    val roster = board
    val member = roster?.visited(address)
    if (roster != null && member != null && !failed) {
        ChildPromptScreen(carrier, root, member, strings, load = { readTeamMember(carrier, roster, member) },
            onBack = ::finish, current = { active() && !failed && board?.visited(address) != null }, drafts = drafts,
            quickPanelEnabled = quickPanelEnabled, quickPanel = quickPanel)
    } else {
        BackHandler(onBack = ::finish)
        Box(Modifier.fillMaxSize().dshBackdrop()) {
            LocalDshBackdropOverlay.current?.invoke()
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                AgentPanelBack(address.label ?: strings.stateSubagent, strings, ::finish)
                if (failed) AgentReadError(strings.botsTeamReadFailed, strings) { if (active()) ticket++ }
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
internal fun ChildConversation(
    carrier: DshCarrier, parent: String, member: TeamMember,
    strings: L10n,
    load: suspend () -> ChatTranscript?,
    onBack: () -> Unit,
    current: () -> Boolean,
    quickPanelEnabled: Boolean = false,
    quickPanel: (@Composable (ChatPanelSlide) -> Unit)? = null,
) {
    var rows by remember { mutableStateOf<ChatTranscript?>(null) }
    var failed by remember { mutableStateOf(false) }
    var request by remember { mutableIntStateOf(0) }
    LaunchedEffect(request) {
        if (!current()) return@LaunchedEffect
        failed = false
        val result = try {
            load()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        if (current()) {
            rows = result
            failed = result == null
        }
    }
    val slide = if (quickPanel != null) rememberChatPanelSlide(member.id, quickPanelEnabled) else null
    val content: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxSize().chatBackdrop().navigationBarsPadding()
                .then(if (slide != null) ChatPanelGesture(slide, quickPanelEnabled) else Modifier)
                .testTag("agent-team-conversation"),
        ) {
            ChatTopBar(ChatScreenState(sessionKey = member.id, title = member.name, subtitle = strings.chatReadOnlySubagent,
                sessionReady = rows != null), strings, onNavigateBack = { if (current()) onBack() },
                onTitle = slide?.let { panel -> { panel.open() } },
                headerActions = {
                    TextButton({ if (current()) request++ }, enabled = rows != null) { Text(strings.pluginsRefresh) }
                })
            val transcript = rows
            when {
                failed -> AgentReadError(strings.stateChatHistoryFailed, strings) { if (current()) request++ }
                transcript == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> key(transcript) {
                    var window by remember { mutableStateOf(transcript.olderWindow()) }
                    val ticket = request
                    ChildTimeline(strings, transcript.items, window) { target ->
                        fun valid() = current() && request == ticket && rows === transcript && window == target
                        val page = childPage(carrier, parent, member.id, member.mode, target, current = ::valid)
                        if (valid()) {
                            transcript.prependHistory(page)
                            window = transcript.olderWindow()
                        }
                    }
                    ChatReadOnlyBar(
                        strings.chatReadOnlySubagent,
                        Modifier.padding(horizontal = DshSpace.floatInset, vertical = DshSpace.sm),
                    )
                }
            }
        }
    }
    BackHandler(enabled = slide?.visible != true) { if (current()) onBack() }
    if (slide != null && quickPanel != null) {
        Box(Modifier.fillMaxSize()) {
            content()
            androidx.compose.runtime.CompositionLocalProvider(LocalChildPanelModel provides member.selectedModel) {
                quickPanel(slide)
            }
        }
    } else {
        content()
    }
}

@Composable
private fun TeamRoster(board: TeamBoard, strings: L10n, canOpen: Boolean, onMember: (TeamMember) -> Unit) {
    LazyColumn {
        items(board.members, key = { it.id }) { member ->
            val status = when {
                member.phase == "failed" -> strings.commonFailed
                member.phase == "provisioning" -> strings.statePreparing
                member.running -> strings.commonRunning
                else -> strings.stateNotRunning
            }
            val model = member.selectedModel?.let { modelRouteLabel(it, LocalHeaderCatalog.current) } ?: member.model
            val detail = listOfNotNull(strings.botsCurrent.takeIf { member.lead }, status, model, member.error,
                if (member.lead) strings.botsOwner else member.duty?.takeUnless { it == member.name })
            DshSettingsRow(member.name, Modifier.testTag("agent-team-member-" + member.id),
                subtitle = detail.joinToString(" · "), subtitleMaxLines = 5,
                onClick = if (member.lead || canOpen && board.address(member) != null) ({ onMember(member) }) else null)
        }
        if (board.members.none { !it.lead }) item { Text(strings.botsTeamCreateHint, Modifier.padding(16.dp)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TeamTasks(tasks: List<TeamTask>, strings: L10n) {
    var selected by remember { mutableStateOf<String?>(null) }
    LazyColumn {
        if (tasks.isEmpty()) item { Text(strings.botsNoTasks, Modifier.padding(16.dp)) }
        val groups = listOf("pending" to strings.botsTodo, "in_progress" to strings.commonInProgress,
            "completed" to strings.commonDone)
        for ((status, label) in groups) {
            val group = tasks.filter { it.status == status }
            if (group.isEmpty()) continue
            item { Text(label + " · " + group.size, Modifier.padding(16.dp), style = MaterialTheme.typography.titleSmall) }
            items(group) { task ->
                DshSettingsRow(task.subject, subtitle = if (task.warnings.isNotEmpty()) strings.botsWriteOverlap
                    else task.owner ?: strings.botsUnassigned, onClick = { selected = task.id })
            }
        }
    }
    tasks.singleOrNull { it.id == selected }?.let { task ->
        DshBottomSheet(title = task.subject, closeContentDescription = strings.commonClose, onDismissRequest = { selected = null }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val status = when {
                    task.status == "completed" -> strings.commonCompleted
                    task.status == "in_progress" -> strings.commonInProgress
                    task.ready -> strings.botsReadyToStart
                    else -> strings.botsWaitingDependencies
                }
                Text(status, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleSmall)
                task.description?.takeIf { it.isNotBlank() }?.let { SelectionContainer { Text(it, Modifier.padding(16.dp)) } }
                DshSettingsRow(strings.botsOwner, subtitle = task.owner ?: strings.botsUnassigned)
                DshSettingsRow(strings.botsTaskId, subtitle = task.id)
                if (task.dependencies.isNotEmpty()) DshSettingsRow(strings.botsDependencies,
                    subtitle = task.dependencies.joinToString(strings.botsNameSeparator))
                if (task.scopes.isNotEmpty()) DshSettingsRow(strings.botsWriteScopes, subtitle = task.scopes.joinToString("\n"))
                if (task.warnings.isNotEmpty()) DshSettingsRow(strings.botsWriteOverlap,
                    subtitle = task.warnings.joinToString("\n"), danger = true)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TeamMessages(carrier: DshCarrier, board: TeamBoard, strings: L10n, current: () -> Boolean) {
    val activity = remember(board) { board.mailboxes() }
    val latestActivity by rememberUpdatedState(activity)
    var request by remember { mutableIntStateOf(0) }
    val addresses = activity.map { it.id to it.mode }
    var inbox by remember(addresses) { mutableStateOf<TeamInbox?>(null) }
    var selected by remember(addresses) { mutableStateOf<TeamMessage?>(null) }
    val names = remember(board) { board.members.associate { it.id to it.name } }
    val clock = remember(strings) { DateFormat.getTimeInstance(DateFormat.SHORT) }
    fun heading(message: TeamMessage): String {
        val sender = message.name ?: message.from?.let(names::get) ?: strings.botsMembers
        return sender + " → " + (names[message.to] ?: strings.botsMembers)
    }
    LaunchedEffect(request, activity) {
        if (!current()) return@LaunchedEffect
        val result = try {
            readTeamInbox(carrier, board)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            TeamInbox(emptyList(), true)
        }
        if (current() && latestActivity == activity) inbox = result
    }
    val value = inbox
    if (value == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    LazyColumn {
        if (value.incomplete) item {
            AgentReadError(if (value.messages.isEmpty()) strings.botsMessagesReadFailed else strings.botsMessagesIncomplete, strings) {
                if (current() && inbox === value) {
                    inbox = null
                    request++
                }
            }
        } else if (value.messages.isEmpty()) item { Text(strings.botsNoMemberMessages, Modifier.padding(16.dp)) }
        items(value.messages) { message ->
            val preview = if (message.body.length <= 220) message.body else
                message.body.take(if (message.body[219].isHighSurrogate()) 219 else 220) + "…"
            DshSettingsRow(heading(message) + " · " + clock.format(Date(message.time)), subtitle = preview,
                onClick = { if (current()) selected = message })
        }
    }
    selected?.let { message ->
        DshBottomSheet(title = heading(message), subtitle = clock.format(Date(message.time)),
            closeContentDescription = strings.commonClose, onDismissRequest = { selected = null }) {
            SelectionContainer {
                Text(message.body, Modifier.verticalScroll(rememberScrollState()).padding(16.dp))
            }
        }
    }
}
