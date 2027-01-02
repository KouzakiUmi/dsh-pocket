package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DockFoldedKey = "chat_dock_folded"

/** Mounted between pending requests and the composer, only for the live main registration. */
@Composable
fun SessionProgressDock(
    carrier: DshCarrier,
    frame: NativeChatFrame,
    strings: L10n,
    onOpenTrajectory: () -> Unit,
    current: () -> Boolean,
    modifier: Modifier = Modifier,
    stopping: Boolean = false,
    pending: List<PendingHostRequest> = emptyList(),
    reducedMotion: Boolean = false,
    sameClock: Boolean = false,
    hide: Set<String> = emptySet(),
    worktree: WorktreeSession? = null,
    accessory: (@Composable () -> Unit)? = null,
) {
    val actions = frame.actions ?: return
    if (frame.phase != NativeChatFrame.Phase.READY || actions.sessionId != frame.session || !current()) return
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { FlutterSharedPrefsStore(context) }
    val changes = remember(prefs) { Channel<Boolean>(Channel.CONFLATED) }
    var folded by remember(prefs) { mutableStateOf(true) }
    var touched by remember(prefs) { mutableStateOf(false) }
    LaunchedEffect(prefs) {
        val stored = withContext(Dispatchers.IO) { runCatching { prefs.boolean(DockFoldedKey) }.getOrNull() }
        if (!touched && stored != null) folded = stored
        for (value in changes) {
            withContext(Dispatchers.IO) { runCatching { prefs.putBoolean(DockFoldedKey, value) } }
        }
    }
    key(PresetOwnerKey(carrier), frame.session, actions) {
        val owner by rememberUpdatedState(current)
        val host = remember { PresetHost(carrier) { owner() } }
        DisposableEffect(host) { onDispose { host.retire() } }
        val client = remember { SessionProgressClient(host, frame.session) }
        val progress = rememberTimelineProgress(frame).dockClock(sameClock, frame.running).visibleCards(hide)
        val activity = if ("activityStrip" in hide) null
        else if (progress.compactingSince != null) DockActivity(strings.activityCompacting,
            copy = activityCopy(emptyList(), ActivityPhase.Compaction))
        else if (frame.running) dockActivity(
            strings, stopping, pending.filter { it.sessionId == frame.session }.map { it.event },
            frame.items, progress.retry, progress.rateLimited,
        ) else null
        TimelineEditing(host, actions, frame.running) {
            SessionProgressDockContent(
                strings, frame.session, client, progress, frame.goalActivation, activity,
                folded, onFold = { value ->
                    touched = true
                    folded = value
                    changes.trySend(value)
                },
                onTrajectory = { if (host.live()) onOpenTrajectory() },
                modifier = modifier,
                reducedMotion = reducedMotion,
                sameClock = sameClock, running = frame.running,
                worktree = worktree,
                showWhale = "whaleTail" !in hide,
                showTokens = "tokenCount" !in hide,
                accessory = accessory,
            )
        }
    }
}

/** This content has no watch or polling loop. Only the active goal's process-local activation
 * is read on entry, revision change or a turn boundary. A matching host edge wins a late read. */
@Composable
internal fun SessionProgressDockContent(
    s: L10n,
    sessionId: String,
    client: SessionProgressClient,
    progress: NativeChatProgress,
    edge: NativeGoalActivation?,
    activity: DockActivity?,
    folded: Boolean,
    onFold: (Boolean) -> Unit,
    onTrajectory: () -> Unit,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = false,
    sameClock: Boolean = false,
    running: Boolean = activity != null,
    showWhale: Boolean = true,
    showTokens: Boolean = true,
    worktree: WorktreeSession? = null,
    accessory: (@Composable () -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val raw = remember(progress.goal) { progress.goal?.toDockGoal() }
    var result by remember { mutableStateOf<DockGoalResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(error) {
        if (error != null) {
            delay(5000L)
            error = null
        }
    }
    val applied = result?.takeIf { it.covers(raw) }
    LaunchedEffect(result, raw?.ref) {
        if (result != null && applied == null) result = null
    }
    val shown = if (applied != null) applied.after else raw
    val matching = edge?.takeIf { it.matches(sessionId, shown?.ref) && it !== applied?.edgeAtWrite }
    var activation by remember(shown?.ref, matching, applied) {
        mutableStateOf(matching?.activation ?: shown?.activation)
    }
    LaunchedEffect(shown?.ref, shown?.phase, running, matching, applied) {
        if (shown != null && shown.phase == "active" && matching == null) {
            try {
                client.activationFor(shown)?.let { activation = it }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Activation is optional. The action preflight rechecks it and reports any failure.
            }
        }
    }
    val goal = shown?.copy(activation = activation)
    var dialog by remember(goal?.ref, goal?.phase) { mutableStateOf<GoalDialog?>(null) }
    val latestGoal by rememberUpdatedState(goal)
    val todos = remember(progress.todos, running, s) {
        progress.todos.takeIf { it.isNotEmpty() }?.let { DockTodos(it, running, s) }
    }
    val timeline = remember(progress.timeline) { hasTimeline(progress) }
    val cards = buildList {
        if (timeline) add(DockCard.Timeline)
        if (todos != null) add(DockCard.Todos)
        if (goal != null) add(DockCard.Goal)
        if (activity != null) add(DockCard.Activity)
    }
    val typing = LocalConfiguration.current.screenHeightDp < 480 && WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val treeTitle = worktree?.reading?.dockTitle(s)
    if (!typing && (treeTitle != null || cards.isNotEmpty() || error != null)) {
        Column(modifier.fillMaxWidth().padding(horizontal = DshSpace.floatInset).padding(bottom = 2.dp)) {
            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.danger)
            }
            if (treeTitle != null && worktree != null) {
                Row(
                    Modifier.fillMaxWidth().dshGlassSurface(DshThemeTokens.style.pillShape(36f), DshThemeTokens.surfaces.pill)
                        .testTag("progress-worktree").clickable(onClick = worktree::open)
                        .heightIn(min = 36.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChatGlyph(0xe023, size = 20)
                    Text(treeTitle, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    ChatGlyph(0xe00a, size = 20)
                }
                if (cards.isNotEmpty()) Spacer(Modifier.height(6.dp))
            }
            if (cards.isNotEmpty()) ProgressDeck(
                s, cards, folded, onFold, progress, todos, goal, activity, busy,
                reducedMotion = reducedMotion,
                sameClock = sameClock, running = running,
                showWhale = showWhale,
                showTokens = showTokens,
                onGoal = { error = null; dialog = GoalDialog.Actions },
                onTrajectory = onTrajectory,
                accessory = accessory,
            )
        }
    }
    if (goal == null || goal.ref == null || dialog == null) return
    ProgressGoalDialog(s, goal, dialog, !busy && client.writable, { dialog = it }) { action, text ->
        if (!busy && latestGoal?.ref == goal.ref && goal.allows(action) && client.writable) {
            busy = true
            dialog = null
            error = null
            scope.launch {
                try {
                    val refreshed = client.change(goal, action, text)
                    result = DockGoalResult(goal.ref, refreshed.goal, edge)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    error = failure.progressMessage(s, action)
                } finally {
                    busy = false
                }
            }
        }
    }
}
