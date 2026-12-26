package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import io.github.kouzakiumi.dsh_pocket.chat.ChatJumpToBottom
import io.github.kouzakiumi.dsh_pocket.chat.ChatTimeline
import io.github.kouzakiumi.dsh_pocket.chat.buildChatTimelineLabels
import io.github.kouzakiumi.dsh_pocket.chat.rememberChatTimelineState
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class TeamTab { Members, Tasks, Messages }

/** Equality of two credentials or endpoint descriptions is not ownership of a live connection. */
internal class TeamConnection(private val carrier: DshCarrier) {
    override fun equals(other: Any?) = other is TeamConnection && other.carrier === carrier
    override fun hashCode() = System.identityHashCode(carrier)
}

/** [sessionId] is the DSH team's root. Member previews are scoped to this page. */
@Composable
fun AgentTeamPage(
    carrier: DshCarrier,
    sessionId: String,
    strings: L10n,
    onBack: () -> Unit,
    current: () -> Boolean,
    workOnly: Boolean = true,
) {
    key(TeamConnection(carrier), sessionId, workOnly) {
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
        var member by remember { mutableStateOf<TeamMember?>(null) }
        fun refresh() {
            if (!active() || loading || switching || sessionId.isBlank()) return
            loading = true
            ticket++
        }
        LaunchedEffect(ticket) {
            if (!active() || sessionId.isBlank()) return@LaunchedEffect
            try {
                val result = readTeam(carrier, sessionId)
                if (active()) {
                    board = result
                    failed = false
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (active()) failed = true
            } finally {
                if (active()) loading = false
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
        val owner = board
        val child = member
        if (child != null && owner != null) {
            ChildPreview(carrier, owner.lead, child, strings, load = { readTeamMember(carrier, owner, child) },
                onBack = { member = null },
                current = { active() && board === owner && member === child })
            return@key
        }
        BackHandler { if (active()) onBack() }
        Column(Modifier.fillMaxSize().safeDrawingPadding().testTag("agent-team")) {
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
                            TeamTab.Members -> TeamRoster(shown, strings) { row ->
                                if (active() && board === shown && !loading && !switching && member == null &&
                                    tab == TeamTab.Members) member = row
                            }
                            TeamTab.Tasks -> TeamTasks(shown.tasks, strings)
                            TeamTab.Messages -> TeamMessages(carrier, shown, strings) { active() && board === shown }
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

@Composable
internal fun ChildConversation(
    title: String,
    strings: L10n,
    load: suspend () -> List<ChatItem>?,
    onBack: () -> Unit,
    current: () -> Boolean,
) {
    var rows by remember { mutableStateOf<List<ChatItem>?>(null) }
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
    BackHandler { if (current()) onBack() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().testTag("agent-team-conversation")) {
        AgentPanelBack(title, strings, { if (current()) onBack() }) {
            TextButton({ if (current()) request++ }, enabled = rows != null) { Text(strings.pluginsRefresh) }
        }
        val items = rows
        when {
            failed -> AgentReadError(strings.stateChatHistoryFailed, strings) { if (current()) request++ }
            items == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            items.isEmpty() -> Text(strings.chatTimelineChronicleEmpty, Modifier.padding(16.dp))
            else -> Box(Modifier.fillMaxSize()) {
                val timeline = rememberChatTimelineState()
                ChatTimeline(items, remember(strings) { buildChatTimelineLabels(strings) }, state = timeline)
                if (!timeline.pinned) ChatJumpToBottom(timeline, strings, 0, Modifier.align(Alignment.BottomEnd))
            }
        }
    }
}

@Composable
private fun TeamRoster(board: TeamBoard, strings: L10n, onMember: (TeamMember) -> Unit) {
    LazyColumn {
        items(board.members, key = { it.id }) { member ->
            val status = when {
                member.phase == "failed" -> strings.commonFailed
                member.phase == "provisioning" -> strings.statePreparing
                member.running -> strings.commonRunning
                else -> strings.stateNotRunning
            }
            val detail = listOfNotNull(strings.botsCurrent.takeIf { member.lead }, status, member.error,
                if (member.lead) strings.botsOwner else member.duty?.takeUnless { it == member.name }, member.model)
            DshSettingsRow(member.name, Modifier.testTag("agent-team-member-" + member.id),
                subtitle = detail.joinToString(" · "),
                onClick = if (member.lead || member.phase != "active" || member.mode == "external") null
                    else ({ onMember(member) }))
        }
        if (board.members.none { !it.lead }) item { Text(strings.botsTeamCreateHint, Modifier.padding(16.dp)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TeamTasks(tasks: List<TeamTask>, strings: L10n) {
    var selected by remember(tasks) { mutableStateOf<TeamTask?>(null) }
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
                    else task.owner ?: strings.botsUnassigned, onClick = { selected = task })
            }
        }
    }
    selected?.let { task ->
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
    var request by remember { mutableIntStateOf(0) }
    var inbox by remember { mutableStateOf<TeamInbox?>(null) }
    var selected by remember { mutableStateOf<TeamMessage?>(null) }
    val names = remember(board) { board.members.associate { it.id to it.name } }
    val clock = remember(strings) { DateFormat.getTimeInstance(DateFormat.SHORT) }
    fun heading(message: TeamMessage): String {
        val sender = message.name ?: message.from?.let(names::get) ?: strings.botsMembers
        return sender + " → " + (names[message.to] ?: strings.botsMembers)
    }
    LaunchedEffect(request) {
        if (!current()) return@LaunchedEffect
        val result = try {
            readTeamInbox(carrier, board)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            TeamInbox(emptyList(), true)
        }
        if (current()) inbox = result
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
