package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsStopMember
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatTimeline
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatTimelineActive
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatTimelineDone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatTimelineEmpty
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonConfirm
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonPaused
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSend
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonStop
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.desktopHiveRooms
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAfresh
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAllDone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAskDeny
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAskAllowForRoom
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAskRejectWithReason
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAskRejectReasonHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAsksApproveAllOnce
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveRecipientKey
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.roomMemberAway
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.roomOther
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAskOwnWords
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAsksTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveBusy
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveEmptyTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveEverybody
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveIdle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveNewRoomHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveNobodyYet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveSend
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonMore
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveNewRoom
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.roomAddTask
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.roomGiveTo
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveWaitsForYou
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveYou
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.roomBoard
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.roomMembersTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateLoading

enum class HiveRoomTab {
    Rooms,
    Board,
    Timeline,
}

/** Explicit answer emitted when the person resolves a pending [HiveHostAsk]. */
data class HiveRoomAskAnswer(
    val sessionKey: String,
    val askId: String,
    val optionId: String? = null,
    val text: String? = null,
    val deny: Boolean = false,
)

/** Immutable UI state for [HiveRoomScreen]. */
@Immutable
data class HiveRoomScreenState(
    val host: HiveHostView = HiveHostView.empty,
    val selectedRoomId: String? = null,
    val activeTab: HiveRoomTab = HiveRoomTab.Board,
    val selectedCellId: String? = null,
    val selectedDeviceIndex: Int? = null,
    val showCanvas: Boolean = true,
    val loading: Boolean = false,
    val error: String? = null,
    val messageDraft: String = "",
    val sending: Boolean = false,
    val recipient: String? = null,
    val inactiveAsks: Set<Pair<String, HiveHostAsk>> = emptySet(),
    val inactiveTasks: Set<String> = emptySet(),
    val answersEnabled: Boolean = true,
    val disabledLocally: Set<String> = emptySet(),
)

/** Callbacks owned by the room/transport integration layer. */
@Immutable
data class HiveRoomCallbacks(
    val onSelectRoom: (String) -> Unit = {},
    val onSelectTab: (HiveRoomTab) -> Unit = {},
    val onSelectCell: (String?) -> Unit = {},
    val onSelectDevice: ((Int) -> Unit)? = null,
    val onOpenMemberChat: ((HiveHostSession) -> Unit)? = null,
    val onAnswerAsk: (HiveRoomAskAnswer) -> Unit = {},
    val onStopMember: ((sessionKey: String) -> Unit)? = null,
    val onStopRoom: ((roomId: String) -> Unit)? = null,
    val onAnswerTask: ((roomId: String, taskId: String, answer: String) -> Unit)? = null,
    val onMessageDraftChange: (roomId: String, text: String) -> Unit = { _, _ -> },
    val onSendMessage: ((roomId: String, text: String) -> Unit)? = null,
    val onCreateRoom: (() -> Unit)? = null,
    val onAddTask: ((String) -> Unit)? = null,
    val onAssign: ((String, String) -> Unit)? = null,
    val onRetry: (() -> Unit)? = null,
    val onBack: (() -> Unit)? = null,
    val onManageMember: ((roomId: String, seatId: String) -> Unit)? = null,
    val onClearRecipient: ((roomId: String) -> Unit)? = null,
    val onAllowInRoom: ((sessionKey: String, ask: HiveHostAsk) -> Unit)? = null,
)

/** Stable test tags for [HiveRoomScreen] Compose UI regressions. */
object HiveRoomTags {
    const val Root = "hive-room-screen"
    const val TopBar = "hive-room-top-bar"
    const val Back = "hive-room-back"
    const val StopRoom = "hive-room-stop"
    const val Loading = "hive-room-loading"
    const val Error = "hive-room-error"
    const val Retry = "hive-room-retry"
    const val Canvas = "hive-room-canvas"
    const val MemberStrip = "hive-room-members"
    const val TabRooms = "hive-room-tab-rooms"
    const val TabBoard = "hive-room-tab-board"
    const val TabTimeline = "hive-room-tab-timeline"
    const val RoomList = "hive-room-list"
    const val Board = "hive-room-board"
    const val Timeline = "hive-room-timeline"
    const val Composer = "hive-room-composer"
    const val ComposerInput = "hive-room-composer-input"
    const val ComposerSend = "hive-room-composer-send"

    fun roomItem(roomId: String): String = "hive-room-item:$roomId"
    fun member(sessionKey: String): String = "hive-member:$sessionKey"
    fun manage(seatId: String): String = "hive-manage:$seatId"
    fun stopMember(sessionKey: String): String = "hive-stop-member:$sessionKey"
    fun ask(askId: String): String = "hive-ask:$askId"
    fun askOption(askId: String, optionId: String): String = "hive-ask-option:$askId:$optionId"
    fun askFreeText(askId: String): String = "hive-ask-free:$askId"
    fun askSubmit(askId: String): String = "hive-ask-submit:$askId"
    fun askDeny(askId: String): String = "hive-ask-deny:$askId"
    fun task(taskId: String): String = "hive-task:$taskId"
    fun taskOption(taskId: String, index: Int): String = "hive-task-option:$taskId:$index"
    fun record(recordId: String): String = "hive-record:$recordId"
}

/**
 * Pure Compose Hive room screen integrating [HiveCanvas], room list, member strip,
 * pending ask/permission cards, task board, and append-only timeline.
 *
 * All mutations (answer ask, answer task, stop member/room, open member chat) are
 * delegated through [callbacks]. All user-visible strings come from [strings].
 */
@Composable
fun HiveRoomScreen(
    state: HiveRoomScreenState,
    strings: L10n,
    callbacks: HiveRoomCallbacks,
    modifier: Modifier = Modifier,
) {
    val currentCallbacks by rememberUpdatedState(callbacks)
    val effectiveRoomId = state.selectedRoomId
    val homeScroll = rememberScrollState()
    val roomView = remember(state.host, effectiveRoomId) {
        effectiveRoomId?.let { state.host.rooms[it]?.view() }
    }
    val summaries = remember(state.host) { state.host.roomSummaries() }
    val canvasLabels = remember(strings) { hiveCanvasLabels(strings) }
    val canvasState = remember(state.host, effectiveRoomId, state.selectedCellId, state.selectedDeviceIndex) {
        state.host.toCanvasState(
            selectedRoomId = effectiveRoomId,
            selectedCellId = state.selectedCellId,
            selectedDeviceIndex = state.selectedDeviceIndex,
        )
    }
    val roomSessions = remember(state.host, effectiveRoomId) {
        if (effectiveRoomId == null) {
            state.host.sessions
        } else {
            roomView?.seats.orEmpty().keys.mapNotNull { seatId ->
                state.host.seatTarget(effectiveRoomId, seatId)?.let { state.host.directSession(it) }
            }
        }
    }
    val pendingAsks = remember(roomSessions) {
        roomSessions.flatMap { session -> session.asks.map { ask -> session to ask } }
    }

    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .testTag(HiveRoomTags.Root),
    ) {
        HiveRoomTopBar(
            title = roomView?.title?.takeIf { it.isNotBlank() } ?: strings.hiveTitle,
            home = effectiveRoomId == null,
            paused = roomView?.paused == true,
            allFinished = roomView?.allFinished == true,
            strings = strings,
            onBack = callbacks.onBack,
            onCreateRoom = callbacks.onCreateRoom,
            onAddTask = if (roomView != null && effectiveRoomId != null && callbacks.onAddTask != null) {
                { currentCallbacks.onAddTask?.invoke(effectiveRoomId) }
            } else null,
            onStopRoom = if (effectiveRoomId != null && roomView?.paused != true && callbacks.onStopRoom != null) {
                { currentCallbacks.onStopRoom?.invoke(effectiveRoomId) }
            } else {
                null
            },
        )

        if (state.loading) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DshSpace.gutter, vertical = DshSpace.sm)
                    .testTag(HiveRoomTags.Loading),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    text = strings.stateLoading,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        if (!state.error.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DshSpace.gutter, vertical = DshSpace.xs)
                    .testTag(HiveRoomTags.Error),
                shape = DshShapeTokens.radiusMd,
                color = colors.errorContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                ) {
                    Icon(
                        imageVector = DshIcons.Warning,
                        contentDescription = null,
                        tint = colors.error,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = state.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onErrorContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (callbacks.onRetry != null) {
                        TextButton(
                            onClick = { currentCallbacks.onRetry?.invoke() },
                            modifier = Modifier.testTag(HiveRoomTags.Retry),
                        ) {
                            Text(text = strings.commonRetry, color = colors.error)
                        }
                    }
                }
            }
        }

        if (effectiveRoomId == null) {
            HiveHome(state, strings, callbacks, homeScroll)
        } else {
            // A room may have several blocking questions. Keep the board and its
            // controls reachable even when all of the question cards are expanded.
            Column(Modifier.fillMaxWidth()
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.53f).dp)
                .verticalScroll(rememberScrollState())) {
                if (state.showCanvas) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = DshSpace.gutter, vertical = DshSpace.xs)
                            .height(160.dp)
                            .testTag(HiveRoomTags.Canvas),
                        shape = DshThemeTokens.style.cardShape(),
                        color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled),
                        border = BorderStroke(DshThemeTokens.style.borderWidth, DshThemeTokens.surfaces.card.hairline),
                    ) {
                        HiveCanvas(
                            state = canvasState,
                            labels = canvasLabels,
                            onSelectCell = callbacks.onSelectCell,
                            onSelectDevice = callbacks.onSelectDevice,
                        )
                    }
                }

                if (roomSessions.isNotEmpty() || !roomView?.seats.isNullOrEmpty()) {
                    HiveMemberStrip(
                        sessions = roomSessions,
                        host = state.host,
                        seats = roomView?.seats.orEmpty(),
                        selectedCellId = state.selectedCellId,
                        strings = strings,
                        onOpenMemberChat = callbacks.onOpenMemberChat,
                        onStopMember = callbacks.onStopMember,
                        onManage = if (effectiveRoomId != null && callbacks.onManageMember != null) {
                            { seat -> callbacks.onManageMember?.invoke(effectiveRoomId, seat) }
                        } else null,
                    )
                }

                HivePendingAsks(pendingAsks, state, strings, callbacks)
            }

            HiveRoomTabBar(
                activeTab = state.activeTab,
                strings = strings,
                onSelectTab = callbacks.onSelectTab,
            )

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (state.activeTab) {
                    HiveRoomTab.Rooms -> HiveRoomListContent(
                        summaries = summaries,
                        selectedRoomId = effectiveRoomId,
                        strings = strings,
                        onSelectRoom = callbacks.onSelectRoom,
                    )
                    HiveRoomTab.Board -> HiveTaskBoardContent(
                        roomId = effectiveRoomId,
                        roomView = roomView,
                        strings = strings,
                        onAnswerTask = callbacks.onAnswerTask,
                        onAssign = callbacks.onAssign,
                        inactiveTasks = state.inactiveTasks,
                    )
                    HiveRoomTab.Timeline -> HiveRoomTimelineContent(
                        roomView = roomView,
                        strings = strings,
                    )
                }
            }

            if (effectiveRoomId != null && callbacks.onSendMessage != null) {
                HorizontalDivider(thickness = 1.dp, color = DshThemeTokens.surfaces.chrome.hairline)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DshThemeTokens.surfaces.chrome.fallbackFill)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = DshSpace.gutter, vertical = DshSpace.sm)
                        .testTag(HiveRoomTags.Composer),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                ) {
                    Column(Modifier.weight(1f)) {
                        state.recipient?.let { id ->
                            val name = roomView?.seats?.get(id)?.displayName ?: id
                            TextButton(
                                onClick = { callbacks.onClearRecipient?.invoke(effectiveRoomId) },
                                modifier = Modifier.testTag("hive-recipient-clear"),
                            ) { Text(strings.hiveRecipientKey(name) + " ×", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        OutlinedTextField(
                            value = state.messageDraft,
                            onValueChange = { text -> callbacks.onMessageDraftChange(effectiveRoomId, text) },
                            maxLines = 5,
                            placeholder = { Text(strings.hiveSayTo(state.recipient?.let {
                                roomView?.seats?.get(it)?.displayName
                            } ?: strings.hiveEverybody), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.fillMaxWidth().testTag(HiveRoomTags.ComposerInput),
                        )
                    }
                    Button(
                        onClick = { callbacks.onSendMessage?.invoke(effectiveRoomId, state.messageDraft) },
                        enabled = !state.sending && state.messageDraft.isNotBlank(),
                        modifier = Modifier.testTag(HiveRoomTags.ComposerSend),
                    ) {
                        Text(strings.hiveSend)
                    }
                }
            }
        }
    }
}

@Composable
internal fun HivePendingAsks(
    pendingAsks: List<Pair<HiveHostSession, HiveHostAsk>>,
    state: HiveRoomScreenState,
    strings: L10n,
    callbacks: HiveRoomCallbacks,
) {
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    if (pendingAsks.isNotEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DshSpace.gutter, vertical = DshSpace.xs),
            verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
        ) {
            Text(
                text = strings.hiveAsksTitle,
                style = MaterialTheme.typography.labelLarge,
                color = colors.primary,
            )
            val once = pendingAsks.mapNotNull { (session, ask) ->
                if (ask.kind != "permission" || (session.key to ask) in state.inactiveAsks) return@mapNotNull null
                ask.options.firstOrNull { it.kind == "allow-once" }?.let {
                    HiveRoomAskAnswer(session.key, ask.id, optionId = it.id)
                }
            }
            if (once.size > 1) TextButton(
                onClick = { once.forEach(callbacks.onAnswerAsk) },
                enabled = state.answersEnabled, modifier = Modifier.testTag("hive-approve-once"),
            ) { Text(strings.hiveAsksApproveAllOnce(once.size.toLong())) }
            for ((session, ask) in pendingAsks) {
                HiveAskCard(
                    session = session,
                    ask = ask,
                    strings = strings,
                    enabled = state.answersEnabled && (session.key to ask) !in state.inactiveAsks,
                    onAnswer = { answer -> focus.clearFocus(); callbacks.onAnswerAsk(answer) },
                    onAllowInRoom = if (session.room != null && callbacks.onAllowInRoom != null &&
                        session.agent != "acp:perch" && !skipsHiveApproval(session.mode)
                    ) ({ callbacks.onAllowInRoom?.invoke(session.key, ask) }) else null,
                )
            }
        }
    }
}

@Composable
private fun HiveRoomTopBar(
    home: Boolean,
    title: String,
    paused: Boolean,
    allFinished: Boolean,
    strings: L10n,
    onBack: (() -> Unit)?,
    onCreateRoom: (() -> Unit)?,
    onAddTask: (() -> Unit)?,
    onStopRoom: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val chrome = DshThemeTokens.surfaces.chrome
    val dshColors = DshThemeTokens.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(chrome.fallbackFill)
            .statusBarsPadding()
            .testTag(HiveRoomTags.TopBar),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DshSpace.xs, vertical = DshSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag(HiveRoomTags.Back),
                ) {
                    Icon(
                        imageVector = DshIcons.ArrowBack,
                        contentDescription = strings.commonBack,
                        tint = colors.onSurface,
                    )
                }
            } else {
                Spacer(modifier = Modifier.width(DshSpace.md))
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (paused || allFinished) {
                    Text(
                        text = if (paused) strings.commonPaused else strings.hiveAllDone,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (paused) dshColors.warning else dshColors.success,
                    )
                }
            }

            if (home && onCreateRoom != null) {
                IconButton(onClick = onCreateRoom, modifier = Modifier.testTag("hive-create-room")) {
                    Text("+", style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.semantics { contentDescription = strings.hiveNewRoom })
                }
            } else if (onCreateRoom != null || onAddTask != null) {
                Box {
                    var expanded by remember { mutableStateOf(false) }
                    TextButton(onClick = { expanded = true }, modifier = Modifier.testTag("hive-actions")) {
                        Text(strings.commonMore, maxLines = 1)
                    }
                    androidx.compose.material3.DropdownMenu(expanded, { expanded = false }) {
                        if (onCreateRoom != null) androidx.compose.material3.DropdownMenuItem(
                            text = { Text(strings.hiveNewRoom) },
                            onClick = { expanded = false; onCreateRoom() },
                            modifier = Modifier.testTag("hive-create-room"),
                        )
                        if (onAddTask != null) androidx.compose.material3.DropdownMenuItem(
                            text = { Text(strings.roomAddTask) },
                            onClick = { expanded = false; onAddTask() },
                            modifier = Modifier.testTag("hive-add-task"),
                        )
                    }
                }
            }
            if (onStopRoom != null) {
                TextButton(
                    onClick = onStopRoom,
                    modifier = Modifier.testTag(HiveRoomTags.StopRoom),
                ) {
                    Text(text = strings.commonStop, color = colors.error)
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = chrome.hairline)
    }
}

@Composable
private fun HiveMemberStrip(
    sessions: List<HiveHostSession>,
    host: HiveHostView,
    seats: Map<String, HiveRoomSeat>,
    selectedCellId: String?,
    strings: L10n,
    onOpenMemberChat: ((HiveHostSession) -> Unit)?,
    onStopMember: ((String) -> Unit)?,
    onManage: ((String) -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val dshColors = DshThemeTokens.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = DshSpace.xs)
            .testTag(HiveRoomTags.MemberStrip),
    ) {
        Text(
            text = strings.roomMembersTitle,
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = DshSpace.gutter, vertical = DshSpace.xxs),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = DshSpace.gutter),
            horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
        ) {
            val members = if (seats.isEmpty()) sessions.map { null to it }
                else seats.values.map { seat -> seat to sessions.singleOrNull { it.seat == seat.id } }
            for ((seat, session) in members) {
                val isSelected = session != null && selectedCellId == session.key
                val away = seat != null && host.place(seat.node) == null
                val mode = session?.mode ?: seat?.mode
                val waiting = session?.waiting == true || !session?.asks.isNullOrEmpty()
                val dotColor = when {
                    away -> colors.outline
                    waiting -> colors.primary
                    session?.busy == true -> dshColors.warning
                    else -> dshColors.success
                }
                val statusLabel = when {
                    away -> strings.roomMemberAway
                    waiting -> strings.hiveWaitsForYou
                    session?.busy == true -> strings.hiveBusy
                    else -> strings.hiveIdle
                }
                Surface(
                    shape = DshShapeTokens.radiusMd,
                    color = if (isSelected) colors.primaryContainer.copy(alpha = 0.45f) else colors.surfaceVariant.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, if (isSelected) colors.primary else DshThemeTokens.surfaces.card.hairline),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = DshSpace.sm, vertical = DshSpace.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                    ) {
                        Row(
                            modifier = Modifier
                                .testTag(HiveRoomTags.member(session?.key ?: seat?.id.orEmpty()))
                                .clickable(enabled = seat != null && onManage != null ||
                                    session != null && onOpenMemberChat != null) {
                                    if (seat != null && onManage != null) onManage(seat.id)
                                    else if (session != null) onOpenMemberChat?.invoke(session)
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                            )
                            Column {
                                Text(
                                    text = seat?.displayName ?: session?.label.orEmpty(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = statusLabel + (mode?.let { " · " + strings.hiveModeName(it) } ?: ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (skipsHiveApproval(mode)) colors.error else colors.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (seat != null && onManage != null) {
                            TextButton(
                                onClick = { onManage(seat.id) },
                                contentPadding = PaddingValues(horizontal = DshSpace.xs, vertical = 0.dp),
                                modifier = Modifier.testTag(HiveRoomTags.manage(seat.id)),
                            ) { Text(strings.commonMore) }
                        }
                        if (seat != null && session?.busy == true && onStopMember != null) {
                            TextButton(
                                onClick = { onStopMember(session.key) },
                                contentPadding = PaddingValues(horizontal = DshSpace.xs, vertical = 0.dp),
                                modifier = Modifier.testTag(HiveRoomTags.stopMember(session.key)),
                            ) {
                                Text(
                                    text = strings.botsStopMember,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HiveAskCard(
    session: HiveHostSession,
    ask: HiveHostAsk,
    strings: L10n,
    enabled: Boolean,
    onAnswer: (HiveRoomAskAnswer) -> Unit,
    onAllowInRoom: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    var freeText by remember(session.key, ask) { mutableStateOf("") }
    var rejectWithReason by remember(session.key, ask) { mutableStateOf(false) }
    var allowInRoom by remember(session.key, ask, enabled) { mutableStateOf(false) }
    var always by remember(session.key, ask, enabled) { mutableStateOf<HiveAskOption?>(null) }
    val permission = ask.kind == "permission"
    val reject = ask.options.firstOrNull { it.kind == "reject" }?.takeIf { permission }
    if (allowInRoom && onAllowInRoom != null) {
        HiveRiskDialog(session.label, strings, { allowInRoom = false }) {
            if (allowInRoom && enabled) {
                allowInRoom = false
                onAllowInRoom()
            }
        }
    }
    always?.let { option ->
        AlertDialog(
            onDismissRequest = { always = null },
            title = { Text(option.label) },
            text = { Text(listOfNotNull(session.label, ask.title, ask.text).joinToString("\n")) },
            confirmButton = {
                TextButton({
                    if (enabled && always == option) {
                        always = null
                        onAnswer(HiveRoomAskAnswer(session.key, ask.id, optionId = option.id))
                    }
                }, Modifier.testTag("hive-ask-always-confirm")) { Text(strings.commonConfirm) }
            },
            dismissButton = { TextButton({ always = null }) { Text(strings.commonCancel) } },
        )
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(HiveRoomTags.ask(ask.id)),
        shape = DshThemeTokens.style.cardShape(),
        color = colors.primaryContainer.copy(alpha = 0.25f),
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(DshSpace.md),
            verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
        ) {
            Text(
                text = "${session.label} · ${ask.title}",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!ask.text.isNullOrBlank()) {
                Text(
                    text = ask.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (ask.options.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    for (option in ask.options) {
                        OutlinedButton(
                            onClick = {
                                if (permission && option.kind in setOf("allow-always", "allow_always")) {
                                    always = option
                                } else onAnswer(
                                    HiveRoomAskAnswer(
                                        sessionKey = session.key,
                                        askId = ask.id,
                                        optionId = option.id,
                                        deny = option.kind == "reject",
                                    ),
                                )
                            },
                            enabled = enabled,
                            contentPadding = PaddingValues(horizontal = DshSpace.md, vertical = DshSpace.xs),
                            modifier = Modifier.testTag(HiveRoomTags.askOption(ask.id, option.id)),
                        ) {
                            Text(text = option.label, maxLines = 1)
                        }
                    }
                    if (permission && onAllowInRoom != null && ask.options.any { it.kind == "allow-once" }) {
                        TextButton(
                            { allowInRoom = true }, Modifier.testTag("hive-allow-room-${ask.id}"), enabled = enabled,
                        ) { Text(strings.hiveAskAllowForRoom(session.label)) }
                    }
                    if (reject != null) TextButton(
                        { rejectWithReason = !rejectWithReason }, enabled = enabled,
                        modifier = Modifier.testTag("hive-reject-reason-${ask.id}"),
                    ) { Text(strings.hiveAskRejectWithReason) }
                }
            }
            if ((!permission && ask.free) || (reject != null && rejectWithReason)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    OutlinedTextField(
                        value = freeText,
                        onValueChange = { if (it.length <= 100_000) freeText = it },
                        enabled = enabled,
                        singleLine = true,
                        placeholder = { Text(if (permission) strings.hiveAskRejectReasonHint else strings.hiveAskOwnWords, maxLines = 1) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag(HiveRoomTags.askFreeText(ask.id)),
                    )
                    Button(
                        onClick = {
                            onAnswer(
                                HiveRoomAskAnswer(
                                    sessionKey = session.key,
                                    askId = ask.id,
                                    optionId = reject?.id,
                                    text = freeText.trim(),
                                    deny = permission,
                                ),
                            )
                        },
                        enabled = enabled && freeText.isNotBlank(),
                        modifier = Modifier.testTag(HiveRoomTags.askSubmit(ask.id)),
                    ) {
                        Text(if (permission) strings.hiveAskDeny else strings.commonSend)
                    }
                }
            }
        }
    }
}

@Composable
private fun HiveRoomTabBar(
    activeTab: HiveRoomTab,
    strings: L10n,
    onSelectTab: (HiveRoomTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DshSpace.gutter, vertical = DshSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        FilterChip(
            selected = activeTab == HiveRoomTab.Rooms,
            onClick = { onSelectTab(HiveRoomTab.Rooms) },
            label = { Text(strings.desktopHiveRooms) },
            modifier = Modifier.testTag(HiveRoomTags.TabRooms),
        )
        FilterChip(
            selected = activeTab == HiveRoomTab.Board,
            onClick = { onSelectTab(HiveRoomTab.Board) },
            label = { Text(strings.roomBoard) },
            modifier = Modifier.testTag(HiveRoomTags.TabBoard),
        )
        FilterChip(
            selected = activeTab == HiveRoomTab.Timeline,
            onClick = { onSelectTab(HiveRoomTab.Timeline) },
            label = { Text(strings.chatTimeline) },
            modifier = Modifier.testTag(HiveRoomTags.TabTimeline),
        )
    }
}

@Composable
private fun HiveRoomListContent(
    summaries: List<HiveRoomSummary>,
    selectedRoomId: String?,
    strings: L10n,
    onSelectRoom: (String) -> Unit,
) {
    if (summaries.isEmpty()) {
        HiveEmptyState(message = strings.hiveEmptyTitle)
        return
    }
    val colors = MaterialTheme.colorScheme
    val dshColors = DshThemeTokens.colors
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag(HiveRoomTags.RoomList),
        contentPadding = PaddingValues(horizontal = DshSpace.gutter, vertical = DshSpace.sm),
        verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        items(summaries, key = { it.id }) { room ->
            val selected = room.id == selectedRoomId
            Surface(
                onClick = { onSelectRoom(room.id) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(HiveRoomTags.roomItem(room.id)),
                shape = DshThemeTokens.style.cardShape(),
                color = if (selected) colors.primaryContainer.copy(alpha = 0.25f) else DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled),
                border = BorderStroke(1.dp, if (selected) colors.primary else DshThemeTokens.surfaces.card.hairline),
            ) {
                Column(
                    modifier = Modifier.padding(DshSpace.md),
                    verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = room.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (room.paused) {
                            Text(
                                text = strings.commonPaused,
                                style = MaterialTheme.typography.labelSmall,
                                color = dshColors.warning,
                            )
                        } else if (room.allFinished) {
                            Text(
                                text = strings.hiveAllDone,
                                style = MaterialTheme.typography.labelSmall,
                                color = dshColors.success,
                            )
                        }
                    }
                    if (!room.lastPreview.isNullOrBlank()) {
                        Text(
                            text = room.lastPreview,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = "${room.memberCount} · ${room.activeTaskCount}/${room.totalTaskCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = dshColors.textTertiary,
                    )
                }
            }
        }
    }
}

@Composable
private fun HiveTaskBoardContent(
    roomId: String?,
    roomView: HiveRoomView?,
    strings: L10n,
    onAnswerTask: ((String, String, String) -> Unit)?,
    onAssign: ((String, String) -> Unit)?,
    inactiveTasks: Set<String>,
) {
    val tasks = roomView?.tasks?.values?.toList().orEmpty()
    if (tasks.isEmpty()) {
        HiveEmptyState(message = strings.chatTimelineEmpty)
        return
    }
    val ordered = remember(tasks) {
        tasks.sortedBy { task ->
            when (task.state) {
                HiveRoomTaskState.Need -> 0
                HiveRoomTaskState.Doing -> 1
                HiveRoomTaskState.Open -> 2
                HiveRoomTaskState.Done -> 3
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val dshColors = DshThemeTokens.colors
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag(HiveRoomTags.Board),
        contentPadding = PaddingValues(horizontal = DshSpace.gutter, vertical = DshSpace.sm),
        verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        items(ordered, key = { it.id }) { task ->
            val stateLabel = when (task.state) {
                HiveRoomTaskState.Open -> strings.hiveNobodyYet
                HiveRoomTaskState.Doing -> strings.chatTimelineActive
                HiveRoomTaskState.Need -> strings.hiveWaitsForYou
                HiveRoomTaskState.Done -> strings.chatTimelineDone
            }
            val stateColor = when (task.state) {
                HiveRoomTaskState.Need -> colors.primary
                HiveRoomTaskState.Doing -> dshColors.warning
                HiveRoomTaskState.Done -> dshColors.success
                HiveRoomTaskState.Open -> colors.onSurfaceVariant
            }
            val assignee = task.who?.let { roomView?.seats?.get(it)?.displayName ?: it }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(HiveRoomTags.task(task.id)),
                shape = DshThemeTokens.style.cardShape(),
                color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled),
                border = BorderStroke(1.dp, DshThemeTokens.surfaces.card.hairline),
            ) {
                Column(
                    modifier = Modifier.padding(DshSpace.md),
                    verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = task.title.ifBlank { task.id },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(DshSpace.sm))
                        Text(
                            text = stateLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = stateColor,
                        )
                    }
                    if (task.state != HiveRoomTaskState.Done && roomId != null && onAssign != null) {
                        TextButton(onClick = { onAssign(roomId, task.id) },
                            modifier = Modifier.testTag("hive-assign-" + task.id)) { Text(strings.roomGiveTo) }
                    }
                    if (!assignee.isNullOrBlank()) {
                        Text(
                            text = assignee,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (task.steps.isNotEmpty() || task.state == HiveRoomTaskState.Done) {
                        LinearProgressIndicator(
                            progress = { task.progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = stateColor,
                        )
                    }
                    if (!task.question.isNullOrBlank()) {
                        Text(
                            text = task.question,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurface,
                        )
                    }
                    if (task.state == HiveRoomTaskState.Need && task.options.isNotEmpty() && roomId != null && onAnswerTask != null) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                        ) {
                            task.options.forEachIndexed { index, option ->
                                OutlinedButton(
                                    onClick = { onAnswerTask(roomId, task.id, option) },
                                    enabled = task.id !in inactiveTasks,
                                    modifier = Modifier.testTag(HiveRoomTags.taskOption(task.id, index)),
                                ) {
                                    Text(option, maxLines = 1)
                                }
                            }
                        }
                    }
                    if (task.state == HiveRoomTaskState.Need && roomId != null && onAnswerTask != null) {
                        var response by remember(roomId, task.rev) { mutableStateOf("") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                response, { if (it.length <= 100_000) response = it },
                                Modifier.weight(1f).testTag("hive-task-answer-${task.id}"),
                                enabled = task.id !in inactiveTasks,
                                placeholder = { Text(strings.roomOther) }, maxLines = 3,
                            )
                            TextButton(
                                { onAnswerTask(roomId, task.id, response.trim()) },
                                Modifier.testTag("hive-task-send-${task.id}"),
                                enabled = response.isNotBlank() && task.id !in inactiveTasks,
                            ) { Text(strings.commonSend) }
                        }
                    }
                    if (!task.result.isNullOrBlank()) {
                        Text(
                            text = task.result,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!task.why.isNullOrBlank()) {
                        Text(
                            text = task.why,
                            style = MaterialTheme.typography.bodySmall,
                            color = dshColors.warning,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HiveRoomTimelineContent(
    roomView: HiveRoomView?,
    strings: L10n,
) {
    val records = roomView?.records.orEmpty()
    if (records.isEmpty()) {
        HiveEmptyState(message = strings.chatTimelineEmpty)
        return
    }
    val colors = MaterialTheme.colorScheme
    val dshColors = DshThemeTokens.colors
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag(HiveRoomTags.Timeline),
        contentPadding = PaddingValues(horizontal = DshSpace.gutter, vertical = DshSpace.sm),
        verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        items(records, key = { it.id }) { record ->
            val author = when (record.by) {
                HIVE_ROOM_YOU -> strings.hiveYou
                else -> roomView?.seats?.get(record.by)?.displayName ?: record.by
            }
            val recipient = when {
                record.to.isEmpty() -> strings.hiveEverybody
                else -> record.to.joinToString(", ") { id ->
                    if (id == HIVE_ROOM_YOU) strings.hiveYou else roomView?.seats?.get(id)?.displayName ?: id
                }
            }
            val body = record.say
                ?: record.trouble
                ?: (if (record.afresh) strings.hiveAfresh else null)
                ?: record.change?.get("state")?.toString()
                ?: record.task
            if (body.isNullOrBlank()) return@items

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(HiveRoomTags.record(record.id)),
                shape = DshThemeTokens.style.cardShape(),
                color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled),
                border = BorderStroke(1.dp, DshThemeTokens.surfaces.card.hairline),
            ) {
                Column(
                    modifier = Modifier.padding(DshSpace.md),
                    verticalArrangement = Arrangement.spacedBy(DshSpace.xxs),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = author,
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.width(DshSpace.xs))
                        Text(
                            text = "→ $recipient",
                            style = MaterialTheme.typography.labelSmall,
                            color = dshColors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!record.kind.isNullOrBlank()) {
                            Text(
                                text = record.kind!!,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.primary,
                            )
                        }
                    }
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (record.trouble != null) colors.error else colors.onSurfaceVariant,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun HiveEmptyState(message: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(DshSpace.xl),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
