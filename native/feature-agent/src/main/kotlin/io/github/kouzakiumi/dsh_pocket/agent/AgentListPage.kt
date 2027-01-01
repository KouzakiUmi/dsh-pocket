package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.ChatStatusDot
import io.github.kouzakiumi.dsh_pocket.chat.agentSessionTitles
import io.github.kouzakiumi.dsh_pocket.chat.historyRow
import io.github.kouzakiumi.dsh_pocket.chat.unsavedAgentSessions
import io.github.kouzakiumi.dsh_pocket.chat.agentEndMessage
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.isActive

private const val SESSION_PREVIEW = 3
private const val BACKEND_PREVIEW = 5
private const val HISTORY_SEARCH = 10

// Same host signal as feature-settings' detectionTimedOut. An expired probe cannot confirm absence.
private val AgentBackendInfo.probeTimedOut: Boolean
    get() = !installed && hint?.trim() == "detection timed out"

private fun folder(path: String): String = path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
    .ifBlank { path }

@Composable
private fun sessionClock(strings: L10n) = remember(strings) {
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
        .withLocale(Locale.forLanguageTag(strings.locale.tag))
        .withZone(ZoneId.systemDefault())
}

internal fun prioritizeDefaultBackend(
    ready: List<AgentBackendInfo>,
    defaultBackendId: String?,
): List<AgentBackendInfo> {
    val target = defaultBackendId?.takeIf { it.isNotBlank() } ?: return ready
    val idx = ready.indexOfFirst { it.id == target }
    if (idx <= 0) return ready
    return buildList(ready.size) {
        add(ready[idx])
        ready.forEachIndexed { i, item -> if (i != idx) add(item) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ListPage(state: AgentUiState, strings: L10n, actions: AgentScreenActions) {
    val list = rememberLazyListState()
    val clock = sessionClock(strings)
    // A retained roster can still be browsed after refresh fails. It no longer
    // proves which account a new CLI would use.
    val fresh = !state.listFailed && (state.backends.isNotEmpty() || !state.loading)
    val showProviders = actions.onProviders != null
    val backends = remember(state.detection, state.backends, showProviders) {
        val counts = state.backends.groupingBy { it.id }.eachCount()
        state.backends.filter { it.id.isNotBlank() && counts[it.id] == 1 && (!showProviders || it.id != "acp:dsh") }
    }
    val live = remember(state.detection, state.live) {
        state.live.groupBy { it.key }.values.mapNotNull { it.singleOrNull() }.sortedWith(compareBy<AgentLiveSession> {
            when (it.status) { "requires-action" -> 0; "running" -> 1; else -> 2 }
        }.thenByDescending { it.lastActive ?: it.startedAt })
    }
    val titles = remember(live, strings) { agentSessionTitles(live.map { it.title }, strings.commonUntitledChat) }
    var allLive by remember { mutableStateOf(false) }
    var allReady by remember { mutableStateOf(false) }
    var showMissing by remember { mutableStateOf(false) }
    val account = state.backends.singleOrNull()?.catalogScope
    var endingLive by remember(account) { mutableStateOf<AgentLiveSession?>(null) }
    var confirmEndAll by remember(account) { mutableStateOf<List<AgentLiveSession>?>(null) }

    endingLive?.let { target ->
        if (actions.onCloseLive != null) DshConfirmDialog(
            title = strings.agentLiveEndTitle,
            message = agentEndMessage(strings, listOf(target)),
            confirmLabel = strings.agentLiveEnd,
            dismissLabel = strings.commonCancel,
            destructive = true,
            onConfirm = {
                endingLive = null
                actions.onCloseLive.invoke(target)
            },
            onDismiss = { endingLive = null },
        )
    }
    confirmEndAll?.let { targets ->
        if (actions.onCloseAllLive != null) DshConfirmDialog(
            title = strings.agentLiveEndAllTitle(targets.size.toLong()),
            message = agentEndMessage(strings, targets),
            confirmLabel = strings.agentLiveEndAll,
            dismissLabel = strings.commonCancel,
            destructive = true,
            onConfirm = {
                confirmEndAll = null
                actions.onCloseAllLive.invoke(targets)
            },
            onDismiss = { confirmEndAll = null },
        )
    }

    LazyColumn(Modifier.fillMaxSize().testTag("agent-list"), state = list, contentPadding = PaddingValues(bottom = 20.dp)) {
        if (state.loading && backends.isEmpty() && live.isEmpty()) item("loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (state.listFailed) item("error") { AgentReadError(strings.featuresLoadFailed, strings, actions.onRefresh) }
        if (live.isNotEmpty()) {
            val limit = maxOf(SESSION_PREVIEW, live.count { it.status == "requires-action" })
            val shownLive = if (allLive) live else live.take(limit)
            item("sessions") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        GroupHeading(strings.chatChats, live.size.toString(), "agent-list-sessions",
                            foldLabel(strings, live.size - limit, allLive), allLive) {
                            allLive = !allLive
                        }
                    }
                    if (live.size > 1 && actions.onCloseAllLive != null) {
                        TextButton(
                            onClick = { confirmEndAll = live.toList() },
                            enabled = !state.changingSessions,
                            modifier = Modifier.padding(end = 12.dp).testTag("agent-list-end-all"),
                        ) { Text(strings.agentLiveEndAll, style = MaterialTheme.typography.labelMedium) }
                    }
                }
            }
            itemsIndexed(shownLive, key = { _, row -> "live:${row.key}" }) { i, row ->
                val backend = state.backends.firstOrNull { it.id == row.backendId }?.label ?: row.backendId
                val moment = (row.lastActive ?: row.startedAt)?.let(clock::format)
                val detail = listOfNotNull(backend, folder(row.cwd), moment).filter(String::isNotBlank).joinToString(" · ")
                val colors = DshThemeTokens.colors
                val (status, tint) = when (row.status) {
                    "running" -> strings.commonRunning to colors.success
                    "requires-action" -> strings.agentLiveWaiting to colors.warning
                    else -> strings.agentLiveIdle to colors.textTertiary
                }
                val visit = key(state.detection) { rememberCoroutineScope() }
                ListCardRow(first = i == 0, last = i == shownLive.lastIndex) {
                    SessionLine(titles[i], detail, AgentTags.live(row.key),
                        onClick = { if (visit.isActive) actions.onAttach(row) },
                        icon = { AgentMark(row.backendId, backend, 26) },
                        trailing = {
                            ChatStatusDot(row.status == "running", tint, Modifier.size(6.dp))
                            Text(status, Modifier.widthIn(max = 96.dp), style = MaterialTheme.typography.labelMedium,
                                color = tint, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (actions.onCloseLive != null) {
                                IconButton(
                                    onClick = { if (visit.isActive) endingLive = row },
                                    enabled = !state.changingSessions,
                                    modifier = Modifier.size(32.dp).testTag("agent-live-end-${row.key}"),
                                ) {
                                    ChatGlyph(0xe002, strings.agentLiveEnd, 16, colors.textTertiary)
                                }
                            }
                        })
                }
            }
        }
        actions.hiveEntry?.let { entry -> item("hive-entry") { entry() } }

        // Undetected backends can still start a session. Only a confirmed absence belongs in the folded group.
        val (available, missing) = backends.partition { it.installed || it.unchecked || it.probeTimedOut }
        val (attention, ready) = available.partition { it.signInMissing || it.unchecked || it.stale || it.probeTimedOut }
        val orderedReady = prioritizeDefaultBackend(ready, actions.defaultBackendId)
        if (available.isNotEmpty()) {
            val limit = (BACKEND_PREVIEW - attention.size).coerceAtLeast(1)
            item("engines") {
                GroupHeading(strings.agentBackendGroup, strings.agentsReady(ready.size.toLong()),
                    "agent-list-available", foldLabel(strings, ready.size - limit, allReady), allReady) {
                    allReady = !allReady
                }
            }
            val rows = (if (allReady) orderedReady else orderedReady.take(limit)) + attention
            itemsIndexed(rows, key = { _, it -> "backend:${it.id}" }) { i, backend ->
                val preferred = backend.id == actions.defaultBackendId
                ListCardRow(first = i == 0, last = i == rows.lastIndex) {
                    key(state.detection, fresh, preferred) { BackendLine(backend, strings, actions, fresh, preferred) }
                }
            }
        } else if (fresh && missing.isEmpty() && !showProviders) {
            item("empty") { Text(strings.hiveNoAgents, Modifier.padding(16.dp)) }
        }
        if (actions.onChannels != null || showProviders || (fresh && actions.onCustom != null)) {
            item("manage") { GroupHeading(strings.agentsManage, null, "agent-list-manage") }
            item("manage-section") {
                DshSettingsSection(Modifier.padding(bottom = 4.dp)) {
                    var hasRow = false
                    actions.onProviders?.let { open ->
                        DshSettingsRow(strings.agentBackendDsh, Modifier.testTag("agents-dsh"),
                            subtitle = strings.agentBackendDshSubtitle, leading = { AgentMark("dsh", strings.agentBackendDsh, 26) },
                            onClick = open)
                        hasRow = true
                    }
                    actions.onChannels?.let { open ->
                        if (hasRow) DshSettingsDivider()
                        val entry = actions.channelEntry
                        if (entry != null) entry(open)
                        else DshSettingsRow(strings.modelChannelsTitle, Modifier.testTag("agents-channels"),
                            leading = { ChatGlyph(0xe0a4) }, onClick = open)
                        hasRow = true
                    }
                    if (fresh && actions.onCustom != null) {
                        if (hasRow) DshSettingsDivider()
                        DshSettingsRow(strings.agentCustomTitle, Modifier.testTag("agent-custom-open"),
                            leading = { ChatGlyph(0xe0c4) }, onClick = actions.onCustom)
                    }
                }
            }
        }
        if (missing.isNotEmpty()) {
            item("absent") {
                GroupHeading(strings.agentBackendNotInstalled, missing.size.toString(), "agent-list-missing",
                    if (showMissing) strings.commonCollapse else strings.commonDetails, showMissing) {
                    showMissing = !showMissing
                }
            }
            if (showMissing) itemsIndexed(missing, key = { _, it -> "backend:${it.id}" }) { i, backend ->
                ListCardRow(first = i == 0, last = i == missing.lastIndex) {
                    key(state.detection, fresh) { BackendLine(backend, strings, actions, fresh) }
                }
            }
        }
    }
}

private fun foldLabel(strings: L10n, hidden: Int, expanded: Boolean): String? = when {
    hidden <= 0 -> null
    expanded -> strings.commonCollapse
    else -> strings.chatTimelineShowMore(hidden.toLong())
}

@Composable
private fun ListCardRow(first: Boolean, last: Boolean, content: @Composable () -> Unit) {
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val r = style.groupRadius
    val shape = DshShapeTokens.cornerShape(
        topStart = if (first) r else 0f,
        topEnd = if (first) r else 0f,
        bottomEnd = if (last) r else 0f,
        bottomStart = if (last) r else 0f,
        style = style.shapes.cornerStyle,
    )
    Column(
        Modifier.fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = if (last) 10.dp else 0.dp)
            .clip(shape)
            .background(surfaces.card.effectiveFill(surfaces.blurEnabled))
            .border(BorderStroke(style.borderWidth, surfaces.card.hairline), shape),
    ) {
        if (!first) DshSettingsDivider()
        content()
    }
}

@Composable
private fun GroupHeading(
    title: String, count: String?, tag: String, action: String? = null, expanded: Boolean = false,
    toggle: () -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().testTag(tag).semantics { heading() }
        .then(if (action == null) Modifier else Modifier.clickable(role = Role.Button, onClick = toggle))
        .heightIn(min = if (action == null) 36.dp else 44.dp).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.weight(3f, fill = false), style = MaterialTheme.typography.labelLarge,
            color = scheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (count != null) Text(count, Modifier.widthIn(max = 88.dp), style = MaterialTheme.typography.labelMedium,
            color = DshThemeTokens.colors.textTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.weight(1f))
        if (action != null) {
            Text(action, Modifier.widthIn(max = 130.dp), style = MaterialTheme.typography.labelMedium,
                color = scheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            ChatGlyph(if (expanded) 0xe008 else 0xe007, size = 16, color = scheme.primary)
        }
    }
}

@Composable
private fun BackendLine(
    backend: AgentBackendInfo, strings: L10n, actions: AgentScreenActions, fresh: Boolean, preferred: Boolean = false,
) {
    val visit = rememberCoroutineScope()
    val usable = backend.installed || backend.unchecked
    val login = actions.onSignIn?.takeIf { usable && backend.offerSignIn }
    val settings = actions.onBackendSettings
    val color = DshThemeTokens.colors
    val note = when {
        backend.unchecked -> strings.agentNotChecked
        backend.probeTimedOut -> strings.agentDetectionTimeout
        !backend.installed -> null
        backend.signInMissing -> strings.agentBackendNeedsLogin
        backend.stale -> strings.agentBackendStale
        else -> null
    }
    val id = backend.id
    val label = backend.label.ifBlank { id }
    val buttons = listOf(login != null, settings != null, usable && backend.resumable, usable).count { it }
    val identity: @Composable RowScope.() -> Unit = {
        AgentMark(id, label, 26)
        Column(Modifier.weight(1f).padding(start = 12.dp, top = 6.dp, bottom = 6.dp)) {
            Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (note != null) Text(note, style = MaterialTheme.typography.labelMedium, color = color.warning)
            else if (preferred) Text(
                strings.commonDefault,
                Modifier.testTag("agent-backend-default-$id"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
    val controls: @Composable RowScope.() -> Unit = {
        if (settings != null) IconButton({ if (visit.isActive) settings(backend) },
            Modifier.testTag("agent-settings-$id"), enabled = fresh) {
            ChatGlyph(0xe03c, "$label · ${strings.agentSettingsTitle}", 20, LocalContentColor.current)
        }
        if (login != null) IconButton({ if (visit.isActive) login(backend) },
            Modifier.testTag("agent-sign-in-$id"), enabled = fresh) {
            ChatGlyph(0xe087, "$label · ${strings.commonSignIn}", 20, LocalContentColor.current)
        }
        if (usable && backend.resumable) IconButton({ if (visit.isActive) actions.onHistory(id) },
            Modifier.testTag(AgentTags.history(id))) {
            ChatGlyph(0xe0ae, "$label · ${strings.agentBackendHistory}", 21, LocalContentColor.current)
        }
        if (usable) {
            val canCreate = fresh && (!backend.signInMissing || backend.loginInSession)
            IconButton({ if (visit.isActive && canCreate) actions.onNew(id) },
                Modifier.testTag(AgentTags.newChat(id)), enabled = canCreate) {
                val style = DshThemeTokens.style
                val shape = DshShapeTokens.cornerShape(style.scaleRadius(8f), style = style.shapes.cornerStyle)
                val scheme = MaterialTheme.colorScheme
                Box(Modifier.size(32.dp).background(if (canCreate) scheme.primaryContainer else Color.Transparent, shape),
                    contentAlignment = Alignment.Center) {
                    ChatGlyph(0xe030, "$label · ${strings.commonNewChat}", 21,
                        if (canCreate) scheme.onPrimaryContainer else LocalContentColor.current)
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag(AgentTags.backend(id)).padding(start = 16.dp, end = 8.dp)) {
        val room = maxWidth - 38.dp - 48.dp * buttons
        if (buttons != 0 && room < 88.dp * LocalDensity.current.fontScale) {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, content = identity)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, content = controls)
            }
        } else {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                identity()
                controls()
            }
        }
    }
}

@Composable
private fun SessionLine(
    title: String, detail: String, tag: String, onClick: () -> Unit,
    icon: @Composable () -> Unit, trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(tag)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        icon()
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            content = trailing)
    }
}

@Composable
internal fun HistoryPage(
    history: AgentHistory, strings: L10n, actions: AgentScreenActions, live: List<AgentLiveSession> = emptyList(),
) {
    val unsaved = remember(history, live) {
        unsavedAgentSessions(history.backendId, history.workspace.takeUnless { history.allFolders }, history.sessions, live)
    }
    val sessions = remember(history.sessions, unsaved) { unsaved.values.map { it.historyRow() } + history.sessions }
    if (history.unsupported) {
        Text(strings.agentBackendHistoryUnsupported, Modifier.padding(16.dp))
        if (unsaved.isEmpty()) return
    }
    val filter = actions.onFilterHistory?.takeIf { history.workspace != null }
    val visit = key(history) { rememberCoroutineScope() }
    // A saved row needs a unique ID both for its lazy key and for Host resume.
    val ambiguous = remember(history.sessions) {
        val ids = mutableSetOf<String>()
        history.sessions.any { it.id.isBlank() || !ids.add(it.id) }
    }
    if (filter != null) {
        val style = DshThemeTokens.style
        val surfaces = DshThemeTokens.surfaces
        val scheme = MaterialTheme.colorScheme
        val shape = DshShapeTokens.cornerShape(style.scaleRadius(8f), style = style.shapes.cornerStyle)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(shape)
            .background(surfaces.card.effectiveFill(surfaces.blurEnabled))
            .border(BorderStroke(style.borderWidth, surfaces.card.hairline), shape)
            .selectableGroup()) {
            for (all in listOf(true, false)) {
                val selected = all == history.allFolders
                val tag = if (all) AgentTags.HistoryAll else AgentTags.HistoryWorkspace
                Row(Modifier.weight(1f).clip(shape).testTag(tag)
                    .background(if (selected) scheme.primaryContainer else Color.Transparent)
                    .selectable(selected, role = Role.Tab) { if (visit.isActive && !selected) filter(history, all) }
                    .heightIn(min = 48.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    val tint = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant
                    ChatGlyph(if (all) 0xe08b else 0xe089, size = 18, color = tint)
                    Text(if (all) strings.remoteWorkspaceAllChats else folder(history.workspace.orEmpty()),
                        Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge,
                        color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    val hasRows = sessions.isNotEmpty() && !ambiguous
    val retry = {
        if (visit.isActive) {
            if (filter == null) actions.onHistory(history.backendId) else filter(history, history.allFolders)
        }
    }
    when {
        history.loading && !hasRows -> LinearProgressIndicator(Modifier.fillMaxWidth())
        (history.failed || ambiguous) && !hasRows -> AgentReadError(strings.agentBackendHistoryFailed, strings, retry)
        sessions.isEmpty() && !history.allFolders && filter != null -> {
            // A scoped Host reply says nothing about saved sessions in other directories.
            val (title, viewAll) = when (strings.locale) {
                L10nLocale.Zh -> "当前工作区没有可继续的会话" to "查看全部对话"
                L10nLocale.En -> "No chats to resume in this workspace" to "View all chats"
                L10nLocale.Ja -> "このワークスペースに再開できる会話はありません" to "すべての会話を表示"
                L10nLocale.Ko -> "이 작업 공간에는 이어서 할 대화가 없습니다" to "모든 대화 보기"
                L10nLocale.Ru -> "В этой рабочей области нет чатов для продолжения" to "Показать все чаты"
                L10nLocale.Es -> "No hay chats para reanudar en este espacio de trabajo" to "Ver todos los chats"
            }
            FeatureEmptyView(
                FeatureKind.workspace, title, Modifier.verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
                compact = true, action = viewAll to { if (visit.isActive) filter(history, true) },
            )
        }
        sessions.isEmpty() -> Text(strings.agentBackendHistoryEmpty, Modifier.padding(16.dp))
        else -> key(history.backendId, history.workspace, history.allFolders) {
            val clock = sessionClock(strings)
            var query by remember { mutableStateOf("") }
            val list = rememberLazyListState()
            val titles = remember(sessions, strings) {
                agentSessionTitles(sessions.map { it.title }, strings.commonUntitledChat)
            }
            val matches = remember(sessions, query, titles) {
                val term = query.trim()
                sessions.indices.filter { i ->
                    val row = sessions[i]
                    term.isEmpty() || titles[i].contains(term, true) || row.cwd.contains(term, true) ||
                        row.model?.contains(term, true) == true
                }
            }
            if (sessions.size > HISTORY_SEARCH) {
                OutlinedTextField(query, { query = it; list.requestScrollToItem(0) },
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("agent-history-search"),
                    singleLine = true, shape = DshThemeTokens.style.cardShape(),
                    leadingIcon = { ChatGlyph(0xe03a, size = 20) }, placeholder = { Text(strings.catalogSearch) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton({ query = ""; list.requestScrollToItem(0) }) {
                            ChatGlyph(0xe002, strings.commonClear, 18)
                        }
                    })
            }
            LazyColumn(Modifier.fillMaxSize().testTag("agent-history-sessions"), state = list,
                contentPadding = PaddingValues(top = 6.dp, bottom = 20.dp)) {
                if (matches.isEmpty()) item { Text(strings.commonNoResults, Modifier.padding(16.dp)) }
                itemsIndexed(matches, key = { _, idx -> sessions[idx].id }) { pos, i ->
                    val session = sessions[i]
                    val provisional = unsaved[session.id]
                    val status = when (provisional?.status) {
                        null -> null
                        "requires-action" -> strings.agentLiveWaiting
                        "running" -> strings.agentBackendRunning
                        else -> strings.agentLiveIdle
                    }
                    val detail = listOfNotNull(status, folder(session.cwd), session.updatedAt?.let(clock::format), session.model)
                        .filter(String::isNotBlank).joinToString(" · ")
                    ListCardRow(first = pos == 0, last = pos == matches.lastIndex) {
                        SessionLine(titles[i], detail, AgentTags.saved(session.id),
                            onClick = {
                                if (visit.isActive) {
                                    if (provisional != null) actions.onAttach(provisional)
                                    else actions.onResume(session, history.backendId)
                                }
                            },
                            icon = { ChatGlyph(0xe0b3, size = 24, color = MaterialTheme.colorScheme.primary) },
                            trailing = { ChatGlyph(0xe006, size = 16, color = DshThemeTokens.colors.textTertiary) })
                    }
                }
                if (history.failed) item("history-read-error") {
                    AgentReadError(strings.agentBackendHistoryFailed, strings, retry)
                }
            }
        }
    }
}
