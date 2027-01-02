package io.github.kouzakiumi.dsh_pocket.hive

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatPreferences
import io.github.kouzakiumi.dsh_pocket.chat.chatBackdrop
import io.github.kouzakiumi.dsh_pocket.chat.ChatMotionLabel
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerActionKey
import io.github.kouzakiumi.dsh_pocket.chat.ComposerKeyMode
import io.github.kouzakiumi.dsh_pocket.chat.chatComposerGlass
import io.github.kouzakiumi.dsh_pocket.chat.ChatTextScale
import io.github.kouzakiumi.dsh_pocket.chat.preferHorizontalChild
import io.github.kouzakiumi.dsh_pocket.core.design.dshGlassSurface
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshBackdropOverlay
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClose
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveRecipientKey
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveEverybody
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveSayTo
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveSend
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveNewRoom
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.roomMembers
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.roomSideOpen
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateLoading

enum class HiveRoomTab {
    Board,
    Timeline,
}

/** Explicit answer emitted when the person resolves a pending [HiveHostAsk]. */
data class HiveRoomAskAnswer(
    val nodeId: String,
    val sessionKey: String,
    val askId: String,
    val optionId: String? = null,
    val text: String? = null,
    val deny: Boolean = false,
)

/** Session keys and request IDs are only unique within their issuing Host. */
data class HiveAskKey(val nodeId: String, val sessionKey: String, val ask: HiveHostAsk) {
    internal val action get() = listOf("ask", nodeId, sessionKey, ask.id)
}

/** Immutable UI state for [HiveRoomScreen]. */
@Immutable
data class HiveRoomScreenState(
    val host: HiveHostView = HiveHostView.empty,
    val selectedRoomId: String? = null,
    val activeTab: HiveRoomTab = HiveRoomTab.Timeline,
    val selectedCellId: String? = null,
    val selectedDeviceIndex: Int? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val messageDraft: String = "",
    val sending: Boolean = false,
    val canSend: Boolean = true,
    val recipient: String? = null,
    val inactiveAsks: Set<HiveAskKey> = emptySet(),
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
    val onDismissError: (() -> Unit)? = null,
    val onBack: (() -> Unit)? = null,
    val onManageMember: ((roomId: String, seatId: String) -> Unit)? = null,
    val onClearRecipient: ((roomId: String) -> Unit)? = null,
    val onAllowInRoom: ((nodeId: String, sessionKey: String, ask: HiveHostAsk) -> Unit)? = null,
    val onSelectRecipient: ((roomId: String, seatId: String) -> Unit)? = null,
    val onTaskAction: (suspend (HiveTaskAction) -> Unit)? = null,
    val onManageSeat: ((String, String, HiveSeatPanel) -> Unit)? = null,
    val onPeerChat: ((nodeId: String, session: HiveHostSession) -> Unit)? = null,
    val onNewSeatChat: ((roomId: String, seat: HiveRoomSeat) -> Unit)? = null,
)

/** A duplicate or malformed live key must never look like an unused seat. */
internal fun HiveHostView.dormantSeat(room: String, seat: String, agent: String): Boolean {
    val target = seatTarget(room, seat) ?: return false
    return target.node == id && target.agent == agent && sessions.none { it.room == room && it.seat == seat }
}

/**
 * A mesh snapshot can describe a member without granting a direct route to its chat. Resolve the
 * seat on its own Host and never substitute a same-named session on the currently displayed Host.
 */
internal fun HiveHostView.memberAction(
    room: String, seat: HiveRoomSeat, profiles: Map<String, String>, callbacks: HiveRoomCallbacks,
): (() -> Unit)? {
    if (seat.id == HIVE_ROOM_YOU) return null
    val source = place(seat.node) ?: return null
    val session = source.seatTarget(room, seat.id)?.takeIf {
        it.node == seat.node && it.agent == seat.agent && it.host == seat.node
    }?.let(source::directSession)
    if (session != null) {
        if (seat.node == id && callbacks.onOpenMemberChat != null) return { callbacks.onOpenMemberChat.invoke(session) }
        if (!profiles[seat.node].isNullOrBlank() && callbacks.onPeerChat != null) {
            return { callbacks.onPeerChat.invoke(seat.node, session) }
        }
    }
    if (session == null && callbacks.onNewSeatChat != null &&
        (seat.node == id || !profiles[seat.node].isNullOrBlank()) &&
        source.dormantSeat(room, seat.id, seat.agent) && source.roomCandidates(emptySet()).any { it.id == seat.agent }) {
        return { callbacks.onNewSeatChat.invoke(room, seat) }
    }
    return null
}

/** Flutter HiveModel.of names each-mode jobs by seat before passing the room to any widget. */
internal fun HiveRoomView.forDisplay(strings: L10n): HiveRoomView =
    if (!each) this else copy(tasks = tasks.mapValues { (_, task) -> task.copy(title = taskLabel(task, strings)) })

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
 * Room selection lives on [HiveHome]. Within a room, the live and task cards expand above the draft.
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
    var live by remember(state.host.id, effectiveRoomId) { mutableStateOf(false) }
    val homeScroll = rememberScrollState()
    // Live tool ticks change the Host but the room log only changes when room records arrive.
    val log = effectiveRoomId?.let { state.host.rooms[it] }
    val roomView = remember(log, log?.size, state.host.id, strings) {
        log?.view(hostId = { state.host.id })?.forDisplay(strings)
    }
    val owners = LocalHiveAskOwners.current
    val pendingAsks = remember(state.host, effectiveRoomId, owners) {
        if (effectiveRoomId == null) emptyList() else roomView?.seats.orEmpty().values.flatMap { seat ->
            state.host.roomAsks(effectiveRoomId, seat, owners)
        }
    }

    val colors = MaterialTheme.colorScheme
    val surfaces = DshThemeTokens.surfaces
    Box(modifier.fillMaxSize().chatBackdrop()) {
        if (!surfaces.hasWallpaper && !LocalChatPreferences.current.wallpaper) LocalDshBackdropOverlay.current?.invoke()
        HiveRoomFrame(state, roomView, strings, callbacks,
            Modifier.fillMaxSize().imePadding().testTag(HiveRoomTags.Root)) { wide, showDetails ->
        val board = !wide && state.activeTab == HiveRoomTab.Board && !roomView?.tasks.isNullOrEmpty()
        val expanded = roomView != null && (live || board)
        fun leave() {
            when {
                live -> live = false
                board -> currentCallbacks.onSelectTab(HiveRoomTab.Timeline)
                else -> currentCallbacks.onBack?.invoke()
            }
        }
        BackHandler(enabled = expanded) { leave() }
        HiveRoomTopBar(
            title = roomView?.title?.takeIf { it.isNotBlank() } ?: strings.hiveTitle,
            home = effectiveRoomId == null,
            subtitle = roomView?.let { room ->
                val places = room.seats.values.mapNotNull { state.host.place(it.node)?.name }
                    .filter { it.isNotBlank() }.distinct().joinToString("、").ifBlank { state.host.name }
                strings.roomMembers(room.seats.size.toLong()) + " · " + places
            },
            showDetails = showDetails,
            members = {
                if (effectiveRoomId != null && roomView != null && roomView.seats.isNotEmpty()) {
                    HiveMembersKey(effectiveRoomId, roomView, state, strings, callbacks)
                }
            },
            strings = strings,
            onBack = if (expanded || callbacks.onBack != null) ::leave else null,
            onCreateRoom = callbacks.onCreateRoom,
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
                    if (callbacks.onDismissError != null) {
                        IconButton(onClick = { currentCallbacks.onDismissError?.invoke() }) {
                            Icon(DshIcons.Close, strings.commonClose, tint = colors.error)
                        }
                    }
                }
            }
        }

        if (effectiveRoomId == null) {
            HiveHome(state, strings, callbacks, homeScroll)
        } else androidx.compose.runtime.key(effectiveRoomId) {
            val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            val height = LocalConfiguration.current.screenHeightDp
            Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = if (wide) 16.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    val maxDetail = (height * if (keyboard) .20f else .44f).dp
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val roomForDetails = (maxHeight - 96.dp).coerceIn(0.dp, maxDetail)
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                ChatTextScale {
                                    HiveRoomTimelineContent(
                                        roomId = effectiveRoomId, host = state.host, roomView = roomView, strings = strings,
                                        callbacks = callbacks,
                                    )
                                }
                            }
                        if (roomView != null) HiveRoomDock(effectiveRoomId, roomView, state, strings, callbacks,
                            maxDetail = roomForDetails, wide = wide, live = live, showLive = { live = it })
                        }
                    }

                    // Keep the chat and draft mounted when a panel opens, including with the IME visible.
                    val approvals = if (state.activeTab == HiveRoomTab.Board) minOf(maxDetail, (height * .24f).dp) else maxDetail
                    Column(Modifier.fillMaxWidth().heightIn(max = approvals).verticalScroll(rememberScrollState())) {
                        HivePendingAsks(pendingAsks, state, strings, callbacks)
                        if (roomView != null) HiveWaitingRoom(effectiveRoomId, roomView, state, callbacks, strings)
                    }

                    if (callbacks.onSendMessage != null) HiveRoomComposer(effectiveRoomId, roomView, state, callbacks, strings)
                }
                if (wide && roomView != null && roomView.tasks.isNotEmpty()) {
                    Box(Modifier.width(360.dp).fillMaxHeight().navigationBarsPadding()) {
                        HiveTaskBoardContent(effectiveRoomId, roomView, strings, callbacks.onAnswerTask, callbacks.onAssign,
                            state.inactiveTasks, onAddTask = callbacks.onAddTask, state = state, onAction = callbacks.onTaskAction)
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun HiveRoomComposer(
    room: String, view: HiveRoomView?, state: HiveRoomScreenState, callbacks: HiveRoomCallbacks, s: L10n,
) {
    val files = LocalHiveFiles.current
    val ready = state.canSend && !state.sending && (state.messageDraft.isNotBlank() || !files?.files.isNullOrEmpty())
    // A local function reference compares equal across edits. The shared key remembers
    // its callback, so give both IME and touch a lambda bound to the current draft.
    val send: () -> Unit = { if (ready) callbacks.onSendMessage?.invoke(room, state.messageDraft) }
    val draftFocus = remember { FocusRequester() }
    var priorRecipient by remember { mutableStateOf(state.recipient) }
    val name = state.recipient?.let { view?.seats?.get(it)?.displayName ?: it }
    val label = name ?: s.hiveEverybody
    val spaced = if (s.locale == L10nLocale.Zh && label.all { it in ' '..'~' }) " $label " else label
    val colors = MaterialTheme.colorScheme
    val attach = files?.limits != null
    val typed = MaterialTheme.typography.bodyLarge
    @Composable fun recipient(separate: Boolean) {
        if (name == null) return
        val shape = DshThemeTokens.style.pillShape(28f)
        Box(
            Modifier.padding(
                start = if (separate) 10.dp else 6.dp,
                top = 6.dp,
                bottom = if (separate) 0.dp else 6.dp,
            )
                .widthIn(max = 112.dp)
                .height(28.dp)
                .background(colors.primary.copy(alpha = 0.12f), shape)
                .border(0.5.dp, colors.primary.copy(alpha = 0.24f), shape)
                .clip(shape)
                .testTag("hive-recipient-clear")
                .semantics { contentDescription = s.hiveRecipientKey(name) }
                .clickable(role = Role.Button) { callbacks.onClearRecipient?.invoke(room) }
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "@$name",
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary,
                )
                Spacer(Modifier.width(4.dp))
                Box(
                    Modifier.size(14.dp).background(colors.primary.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    ChatGlyph(0xe002, size = 10, color = colors.primary)
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().navigationBarsPadding()
        .padding(start = DshSpace.floatInset, end = DshSpace.floatInset, top = 6.dp, bottom = 10.dp)
        .testTag(HiveRoomTags.Composer)
        .chatComposerGlass(if (name != null || !files?.files.isNullOrEmpty()) 1f else 0f)) {
        val separate = name != null && maxWidth < (if (attach) 344.dp else 296.dp)
        LaunchedEffect(state.recipient) {
            if (priorRecipient != state.recipient) {
                priorRecipient = state.recipient
                draftFocus.requestFocus()
            }
        }
        Column {
            HiveFileTray(s, enabled = !state.sending)
            if (separate) recipient(true)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                HiveAttachKey(s, enabled = !state.sending)
                if (!separate) recipient(false)
                BasicTextField(
                    value = state.messageDraft,
                    onValueChange = { text -> callbacks.onMessageDraftChange(room, text) },
                    minLines = 1, maxLines = 5,
                    textStyle = typed.copy(color = colors.onSurface),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    cursorBrush = SolidColor(colors.primary),
                    modifier = Modifier.weight(1f).preferHorizontalChild()
                        .focusRequester(draftFocus).testTag(HiveRoomTags.ComposerInput),
                    decorationBox = { content ->
                        val inset = if (attach || name != null && !separate) 4.dp else 16.dp
                        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .padding(start = inset, end = 4.dp, top = 10.dp, bottom = 10.dp),
                            contentAlignment = Alignment.CenterStart) {
                            if (state.messageDraft.isEmpty()) Text(s.hiveSayTo(spaced),
                                style = typed, color = colors.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            content()
                        }
                    },
                )
                ChatComposerActionKey(s.hiveSend, HiveRoomTags.ComposerSend, ComposerKeyMode.Send,
                    enabled = ready, busy = state.sending, onTap = send)
            }
        }
    }
}

@Composable
private fun HiveRoomTopBar(
    home: Boolean,
    title: String,
    subtitle: String?,
    showDetails: (() -> Unit)?,
    members: @Composable () -> Unit,
    strings: L10n,
    onBack: (() -> Unit)?,
    onCreateRoom: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val chrome = style.headerGlass(colors, surfaces) ?: surfaces.chrome
    val pill = style.pillShape(44f)
    Box(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = DshSpace.floatInset, vertical = 6.dp)
        .testTag(HiveRoomTags.TopBar), contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(max = DshSpace.floatingWidth).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = Modifier.testTag(HiveRoomTags.Back)) {
                    Icon(DshIcons.ArrowBack, strings.commonBack)
                }
            }
            Box(Modifier.weight(1f)) {
                val panel = if (showDetails == null) Modifier else Modifier.testTag("hive-side-show")
                    .clickable(role = Role.Button, onClickLabel = strings.roomSideOpen, onClick = showDetails)
                Surface(modifier = Modifier.dshGlassSurface(pill, chrome, surfaces.blurEnabled),
                    color = Color.Transparent, shape = pill) {
                    Column(Modifier.heightIn(min = 44.dp).then(panel).padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.Center) {
                        ChatMotionLabel(AnnotatedString(title), fluidSwap = false,
                            style = style.headerTitleTextStyle(MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)))
                        if (subtitle != null) {
                            ChatMotionLabel(AnnotatedString(subtitle), color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            if (home && onCreateRoom != null) {
                Surface(onClick = onCreateRoom, shape = pill, color = Color.Transparent,
                    modifier = Modifier.size(44.dp).dshGlassSurface(pill, chrome, surfaces.blurEnabled).testTag("hive-create-room")) {
                    Box(contentAlignment = Alignment.Center) { ChatGlyph(0xe03f, strings.hiveNewRoom) }
                }
            }
            members()
        }
    }
}
