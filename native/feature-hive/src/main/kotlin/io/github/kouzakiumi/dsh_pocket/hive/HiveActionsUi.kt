package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.chat.ChatToolInput
import io.github.kouzakiumi.dsh_pocket.chat.formatAllowAlwaysLabel
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** A mesh advertisement can report waiting, but cannot supply an answer route. */
internal val LocalHiveAskOwners = compositionLocalOf<Map<String, HiveConnection>> { emptyMap() }

internal data class HivePendingAsk(val nodeId: String, val session: HiveHostSession, val ask: HiveHostAsk) {
    val key = HiveAskKey(nodeId, session.key, ask)
}

internal fun HiveHostView.pendingAsks(
    node: String, session: HiveHostSession?, owners: Map<String, HiveConnection>,
): List<HivePendingAsk> {
    if (session == null || session.asks.isEmpty() || node != id && owners[node]?.hostId != node) return emptyList()
    val source = place(node) ?: return emptyList()
    if (source.sessions.singleOrNull { it.key == session.key } != session) return emptyList()
    if (session.room != null && source.seatTarget(session.room, session.seat ?: return emptyList())?.key != session.key) {
        return emptyList()
    }
    return session.asks.filter { ask ->
        ask.id.isNotBlank() && session.asks.count { it.id == ask.id } == 1
    }.map { HivePendingAsk(node, session, it) }
}

internal fun HiveHostView.roomAsks(
    room: String, seat: HiveRoomSeat, owners: Map<String, HiveConnection>,
): List<HivePendingAsk> = pendingAsks(seat.node, observedSession(room, seat), owners)

@Composable
internal fun HivePendingAsks(
    pendingAsks: List<HivePendingAsk>,
    state: HiveRoomScreenState,
    strings: L10n,
    callbacks: HiveRoomCallbacks,
    shown: Int = 2,
    titled: Boolean = state.selectedRoomId == null,
) {
    if (pendingAsks.isEmpty()) return
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    var all by remember(state.host.id, state.selectedRoomId) { mutableStateOf(false) }
    val more = pendingAsks.size - shown
    val owners = LocalHiveAskOwners.current
    val once = pendingAsks.mapNotNull { item ->
        if (item.key in state.inactiveAsks) return@mapNotNull null
        item.ask.allowOnce?.let { HiveRoomAskAnswer(item.nodeId, item.session.key, item.ask.id, optionId = it.id) }
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = DshSpace.gutter, vertical = DshSpace.xs),
        verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
    ) {
        if (titled || once.size > 1) Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
        ) {
            if (titled) {
                val count = if (pendingAsks.size > 1) "  ${pendingAsks.size}" else ""
                Text(strings.hiveAsksTitle + count, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                    color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else Spacer(Modifier.weight(1f))
            if (once.size > 1) FilledTonalButton(
                onClick = { focus.clearFocus(); once.forEach(callbacks.onAnswerAsk) },
                enabled = state.answersEnabled, modifier = Modifier.testTag("hive-approve-once"),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) { Text(strings.hiveAsksApproveAllOnce(once.size.toLong())) }
        }
        val listed = if (all) pendingAsks else pendingAsks.take(shown)
        for (item in listed) {
            val (node, session, ask) = item
            val source = state.host.place(node) ?: continue
            key(item.key, item.session.room, item.session.seat, owners[item.nodeId]) {
                val local = node == state.host.id
                val room = session.room?.let { source.rooms[it]?.view() }
                val name = room?.seats?.get(session.seat)?.displayName ?: session.label
                val where = listOfNotNull(room?.title, source.name.ifBlank { node }).filter { it.isNotBlank() }.joinToString(" · ")
                val allow = callbacks.onAllowInRoom
                val canAllow = ask.kind == "permission" && session.agent != "acp:perch" &&
                    source.allowsAgent(session.agent, if (local) state.disabledLocally else emptySet()) &&
                    !skipsHiveApproval(session.mode)
                HiveAskCard(
                    nodeId = node, session = session, name = name, where = where, ask = ask, strings = strings,
                    enabled = state.answersEnabled && item.key !in state.inactiveAsks,
                    onAnswer = { answer -> focus.clearFocus(); callbacks.onAnswerAsk(answer) },
                    onAllowInRoom = if (allow != null && canAllow) ({ allow(node, session.key, ask) }) else null,
                    onOpen = if (local) callbacks.onOpenMemberChat?.let { open -> { open(session) } }
                        else callbacks.onPeerChat?.let { open -> { open(node, session) } },
                )
            }
        }
        if (more > 0) TextButton(
            { all = !all }, Modifier.align(Alignment.CenterHorizontally).testTag("hive-asks-more"),
        ) { Text(if (all) strings.roomLess else strings.hiveAsksMore(more.toLong())) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HiveAskCard(
    nodeId: String,
    session: HiveHostSession,
    name: String,
    where: String,
    ask: HiveHostAsk,
    strings: L10n,
    enabled: Boolean,
    onAnswer: (HiveRoomAskAnswer) -> Unit,
    onAllowInRoom: (() -> Unit)?,
    onOpen: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    var freeText by remember(session.key, ask) { mutableStateOf("") }
    var rejectWithReason by remember(session.key, ask) { mutableStateOf(false) }
    var allowInRoom by remember(session.key, ask, enabled) { mutableStateOf(false) }
    val permission = ask.kind == "permission"
    val reject = ask.options.firstOrNull { it.kind.startsWith("reject") }?.takeIf { permission }
    val once = ask.allowOnce
    val always = ask.options.firstOrNull { it.kind in setOf("allow-always", "allow_always") }?.takeIf { permission }
    val other = ask.options.filterNot { it == once || it == always || it == reject }
    fun choose(option: HiveAskOption) {
        if (enabled) onAnswer(HiveRoomAskAnswer(nodeId, session.key, ask.id, optionId = option.id, deny = option == reject))
    }
    fun answer() {
        if (enabled && freeText.isNotBlank()) onAnswer(HiveRoomAskAnswer(
            nodeId, session.key, ask.id, optionId = reject?.id, text = freeText.trim(), deny = permission,
        ))
    }
    if (allowInRoom && onAllowInRoom != null) {
        HiveRiskDialog(name, strings, { allowInRoom = false }) {
            if (allowInRoom && enabled) {
                allowInRoom = false
                onAllowInRoom()
            }
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag(HiveRoomTags.ask(ask.id)),
        shape = DshThemeTokens.style.cardShape(),
        color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled),
        border = BorderStroke(1.dp, DshThemeTokens.surfaces.card.hairline),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ChatAgentMark(session.agent, session.label, 22)
                Spacer(Modifier.width(8.dp))
                Text(name + "  " + if (permission) strings.hiveAskWantsLeave else strings.hiveAskAsksYou,
                    Modifier.weight(1f), color = colors.primary, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (where.isNotEmpty()) Text(where, Modifier.widthIn(max = 125.dp),
                    style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (onOpen != null) IconButton(onOpen, Modifier.minimumInteractiveComponentSize().testTag("hive-ask-open-${ask.id}")) {
                    Icon(DshIcons.ChevronRight, strings.hiveOpenChat, Modifier.size(16.dp))
                }
            }
            if (ask.title.isNotBlank() && (!permission || ask.title != ask.text)) {
                Text(ask.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = if (permission) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
            }
            if (!ask.text.isNullOrBlank()) {
                // The room protocol supplies an opaque permission detail, not typed command arguments.
                if (permission) ChatToolInput(ask.text, strings, command = false)
                else Text(ask.text, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            if (other.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (option in other) OutlinedButton(
                    { choose(option) }, Modifier.testTag(HiveRoomTags.askOption(ask.id, option.id)),
                    enabled = enabled, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) { Text(option.label) }
            }
            if (reject != null || once != null) FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
            ) {
                if (reject != null) {
                    TextButton({ choose(reject) }, Modifier.testTag(HiveRoomTags.askOption(ask.id, reject.id)),
                        enabled = enabled) { Text(strings.hiveAskDeny) }
                    TextButton({ rejectWithReason = !rejectWithReason },
                        Modifier.testTag("hive-reject-reason-${ask.id}"), enabled = enabled) {
                        Text(strings.hiveAskRejectWithReason)
                    }
                }
                if (once != null) Button({ choose(once) },
                    Modifier.testTag(HiveRoomTags.askOption(ask.id, once.id)), enabled = enabled) {
                    Text(strings.hiveAskAllow)
                }
            }
            if ((!permission && ask.free) || (reject != null && rejectWithReason)) {
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    OutlinedTextField(
                        value = freeText,
                        onValueChange = { if (it.length <= 100_000) freeText = it },
                        enabled = enabled, minLines = 1, maxLines = 5,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { answer() }),
                        placeholder = { Text(if (permission) strings.hiveAskRejectReasonHint else strings.hiveAskOwnWords,
                            maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.weight(1f).testTag(HiveRoomTags.askFreeText(ask.id)),
                    )
                    Button(::answer, Modifier.testTag(HiveRoomTags.askSubmit(ask.id)),
                        enabled = enabled && freeText.isNotBlank()) {
                        Text(if (permission) strings.hiveAskDeny else strings.commonSend)
                    }
                }
            }
            if (always != null || onAllowInRoom != null) FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
            ) {
                if (always != null) FilledTonalButton({ choose(always) },
                    Modifier.testTag(HiveRoomTags.askOption(ask.id, always.id)), enabled = enabled) {
                    Text(formatAllowAlwaysLabel(strings, always.label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (onAllowInRoom != null) TextButton(
                    { allowInRoom = true }, Modifier.testTag("hive-allow-room-${ask.id}"), enabled = enabled,
                ) { Text(strings.hiveAskAllowForRoom(name), color = DshThemeTokens.colors.warning) }
            }
        }
    }
}
