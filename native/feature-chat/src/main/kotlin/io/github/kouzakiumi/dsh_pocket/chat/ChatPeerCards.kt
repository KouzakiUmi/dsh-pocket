package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

private val seatSuffix = Regex("""-\d+$""")
private val acpSeats = setOf("agy", "gemini", "qwen", "opencode", "pi", "kiro", "perch", "devin")
private val canonical = mapOf("dsh" to "DSH", "acp:dsh" to "DSH", "codex" to "Codex", "claude" to "Claude",
    "acp:agy" to "Antigravity", "acp:kiro" to "Kiro CLI", "acp:perch" to "Perch", "acp:devin" to "Devin",
    "acp:qwen" to "Qwen", "acp:opencode" to "OpenCode", "acp:pi" to "Pi")

internal class PeerIdentity(val agent: String, val name: String)

internal fun peerIdentity(address: String, label: String, room: PeerRoom?, strings: L10n): PeerIdentity {
    val parts = address.substringBefore('@').split('/')
    if (address.isEmpty() || parts.first() == "room" && parts.size == 2) {
        return PeerIdentity("", room?.title?.takeIf { it.isNotEmpty() } ?: strings.peerRoomTitle)
    }
    if (address == "you") return PeerIdentity("you", strings.hiveYou)
    val seat = when {
        parts.first() == "room" && parts.size >= 3 -> parts[2]
        parts.size == 1 && room != null -> parts.first()
        else -> null
    }
    val backend = seat?.replaceFirst(seatSuffix, "") ?: parts.first()
    val agent = if (seat != null && backend in acpSeats) "acp:$backend" else backend
    val custom = seat?.let { room?.seats?.get(it) }
    val name = if (label.isEmpty() || agent in setOf("dsh", "acp:dsh", "codex", "claude", "acp:agy"))
        canonical[agent] ?: agent.removePrefix("acp:") else label
    return PeerIdentity(agent, custom ?: name)
}

private val roomHeaders = setOf(PeerKind.Direct, PeerKind.Broadcast, PeerKind.Open, PeerKind.Each, PeerKind.Assign,
    PeerKind.Clarification, PeerKind.Reminder, PeerKind.AutoAssign, PeerKind.Offer, PeerKind.Synthesize, PeerKind.Review)

internal fun PeerKind.role(s: L10n, room: String): String {
    val title = room.ifEmpty { s.peerRoomTitle }
    val suffix = if (room.isEmpty()) "" else " · $room"
    return when (this) {
        PeerKind.Ask -> s.peersAsks
        PeerKind.Answer -> s.peersAnswers
        PeerKind.Note -> s.peersNotes
        PeerKind.NoAnswer -> s.peersSilent
        PeerKind.Direct -> s.peerMsgInRoomToYou(title)
        PeerKind.Broadcast -> s.peerMsgInRoomToAll(title)
        PeerKind.Open -> s.peerMsgOpenedRoom(title)
        PeerKind.Each -> s.peerMsgEachAlone(title)
        PeerKind.Assign -> s.peerMsgAssignedInRoom(title)
        PeerKind.Clarification -> s.peerMsgAnsweredInRoom(title)
        PeerKind.Done -> s.peerMsgCompletedTask + suffix
        PeerKind.Taken -> s.peerMsgTookOver + suffix
        PeerKind.Reminder -> s.peerMsgTaskReminder
        PeerKind.AutoAssign -> s.peerMsgTaskAssigned
        PeerKind.Offer -> s.peerMsgTaskOffer
        PeerKind.Synthesize -> s.peerMsgSynthesize
        PeerKind.Review -> s.peerMsgFinalReview
        PeerKind.Notice -> s.peerMsgNotice
    }
}

@Composable
internal fun PeerDeliveryCard(
    delivery: PeerDelivery, questions: Map<String, String>, labels: ChatTimelineLabels, s: L10n,
    onLink: (String) -> Unit, onImage: (String) -> Unit, attachments: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag("peer-delivery").padding(bottom = 8.dp)) {
        delivery.entries.forEachIndexed { index, entry ->
            val prior = delivery.entries.getOrNull(index - 1)
            val same = prior != null && prior.address == entry.address && prior.room == entry.room
            if (index != 0) Spacer(Modifier.height(if (same) 6.dp else 14.dp))
            val room = delivery.rooms[entry.room]
            val who = peerIdentity(entry.address, entry.label, room, s)
            val role = entry.kind.role(s, room?.title.orEmpty())
            val quote = if (entry.kind == PeerKind.Answer || entry.kind == PeerKind.NoAnswer)
                questions[entry.ask].orEmpty() else entry.quote
            PeerBubble(entry, who, role, quote, same, labels, s, onLink, onImage)
        }
        Box(Modifier.padding(start = 38.dp, end = 16.dp)) { attachments() }
        PeerContext(delivery, s)
    }
}

private val leadMarks = Regex("""^(?:#{1,6}|[-*>]|\d+[.)])\s+""")
private val inlineMarks = Regex("""\*\*|__|`""")

internal fun peerHeadline(text: String) = text.lineSequence().map(String::trim).firstOrNull(String::isNotEmpty)
    .orEmpty().replaceFirst(leadMarks, "").replace(inlineMarks, "")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PeerBubble(
    entry: PeerEntry, who: PeerIdentity, role: String, quote: String, same: Boolean, labels: ChatTimelineLabels,
    s: L10n, onLink: (String) -> Unit, onImage: (String) -> Unit, own: Boolean = false,
) {
    val quiet = entry.kind == PeerKind.NoAnswer || entry.emptyReply
    val muted = DshThemeTokens.colors.textTertiary
    val typography = MaterialTheme.typography
    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.size(28.dp).alpha(if (quiet) .55f else 1f), contentAlignment = Alignment.Center) {
            if (!same) {
                if (who.agent.isEmpty()) ChatGlyph(0xe09c, color = muted)
                else ChatAgentMark(who.agent, who.name, 28)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(Modifier.height(if (same) 22.dp else 28.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!same) Text(who.name, style = typography.labelLarge, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 6.dp))
                Text(role, style = typography.labelMedium, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (quiet) {
                if (quote.isNotBlank()) PeerQuote(quote)
                if (entry.emptyReply || entry.text.isNotEmpty()) Text(if (entry.emptyReply) s.peerMsgEmptyReply else entry.text,
                    style = typography.labelMedium, color = muted)
            } else {
                val text = if (entry.kind == PeerKind.Review && entry.text.isEmpty()) s.peerMsgFinalReviewBody else entry.text
                val long = remember(text) { text.length > 420 || text.count { it == '\n' } > 10 }
                var expanded by rememberSaveable(entry.text) { mutableStateOf(false) }
                val folded = long && !expanded
                val style = DshThemeTokens.style
                val inside: @Composable () -> Unit = {
                    val body = Modifier.fillMaxWidth().animateContentSize().then(
                        if (long) Modifier.testTag("peer-fold").clickable { expanded = !expanded } else Modifier,
                    )
                    Column(if (style.pack == null) body.padding(14.dp, 10.dp, 14.dp, 11.dp) else body.padding(vertical = 3.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (quote.isNotBlank()) PeerQuote(if (entry.title.isBlank()) quote else s.peerRoomAbout(entry.title, quote))
                        if (entry.title.isNotEmpty() && entry.kind != PeerKind.Clarification) {
                            Text(entry.title, style = typography.bodyLarge, fontWeight = FontWeight.Medium)
                        }
                        if (entry.refused) Text(s.peerMsgTaskRefusedNote, style = typography.bodySmall, color = muted)
                        if (folded) {
                            Text(peerHeadline(text), maxLines = 4, overflow = TextOverflow.Ellipsis, style = typography.bodyLarge)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(s.peersWhole(entry.fullLength ?: text.length.toLong()), style = typography.bodySmall, color = muted)
                                ChatGlyph(0xe007, size = 14, color = muted)
                            }
                        } else if (text.isNotEmpty()) {
                            BoundedMessage(text, labels) {
                                ChatMarkdown(text, labels = labels.markdown, selectable = false, useReadingFont = true,
                                    onLink = onLink, onImage = onImage)
                            }
                        }
                        if (entry.files.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (file in entry.files) Row(verticalAlignment = Alignment.CenterVertically) {
                                ChatGlyph(if (file.image) 0xe01d else 0xe08f, size = 14, color = muted)
                                Text(file.name, Modifier.padding(start = 4.dp), style = typography.bodySmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (!folded && entry.fullLength != null) Text(s.peersCut(
                            (entry.fullLength - text.length).coerceAtLeast(0L), who.name), style = typography.bodySmall, color = muted)
                    }
                }
                val wrapper = Modifier.padding(top = 2.dp, end = 16.dp)
                if (style.pack != null || DshThemeTokens.surfaces.hasWallpaper) AssistantSurface(wrapper, inside)
                else {
                    val colors = MaterialTheme.colorScheme
                    val alpha = if (colors.surface.luminance() < .5f) { if (own) .035f else .08f }
                        else if (own) .34f else .78f
                    Surface(wrapper, shape = RoundedCornerShape(6.dp, 18.dp, 18.dp, 18.dp),
                        border = BorderStroke(.5.dp, colors.outlineVariant.copy(alpha = .55f)),
                        contentColor = colors.onSurface, color = Color.White.copy(alpha = alpha), content = inside)
                }
            }
        }
    }
}

@Composable
private fun PeerQuote(text: String) {
    val muted = DshThemeTokens.colors.textTertiary
    Text(text, Modifier.rail(muted).padding(start = 9.dp), style = MaterialTheme.typography.bodySmall,
        color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

private fun Modifier.rail(color: Color) = drawBehind {
    drawLine(color.copy(alpha = .38f), androidx.compose.ui.geometry.Offset.Zero,
        androidx.compose.ui.geometry.Offset(0f, size.height), 1.dp.toPx())
}

@Composable
private fun PeerContext(delivery: PeerDelivery, s: L10n) {
    val active = delivery.rooms.values.filter { it.active }
    if (active.isEmpty() && !delivery.reset) return
    val label = buildList {
        val room = active.singleOrNull()
        if (room != null && delivery.entries.none { it.room == room.id && it.kind in roomHeaders }) {
            add(if (room.title.isEmpty()) s.peerRoomTitle else s.peerMsgContextRoom(room.title))
        }
        val tasks = active.sumOf { it.tasks.size.toLong() }
        val news = active.sumOf { it.news.size.toLong() }
        if (tasks > 0) add(s.peerMsgContextTasks(tasks))
        if (news > 0) add(s.peerMsgContextNews(news))
        if (isEmpty() && delivery.reset) add(s.peerMsgSessionReset)
    }.joinToString(" · ")
    val muted = DshThemeTokens.colors.textTertiary
    val style = MaterialTheme.typography.bodySmall
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(start = 38.dp, top = 6.dp, end = 16.dp).animateContentSize()) {
        Row(Modifier.testTag("peer-context").clickable { open = !open }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f, fill = false), style = style, color = muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            ChatGlyph(if (open) 0xe007 else 0xe006, size = 14, color = muted)
        }
        if (open) Column(Modifier.rail(muted).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (delivery.reset) Text(s.peerMsgSessionReset, style = style, color = muted)
            for (room in active) {
                if (active.size > 1) Text(room.title.ifEmpty { s.peerRoomTitle }, style = style, color = muted)
                for (task in room.tasks) PeerTaskRow(task, room, s)
                for (news in room.news) {
                    val speaker = if (news.speaker.isEmpty()) "" else peerIdentity(news.speaker, "", room, s).name +
                        if (s.locale.tag.startsWith("zh")) "：" else ": "
                    val files = if (news.files.isEmpty()) "" else news.files.joinToString(", ", " (", ")")
                    Text(news.omitted?.let { s.peerRoomChronicleMore(it) } ?: (speaker + news.body + files),
                        style = style, maxLines = 2, overflow = TextOverflow.Ellipsis, color = muted)
                }
            }
        }
    }
}

private val taskProgress = Regex("""(\d+) of (\d+) steps""")

@Composable
private fun PeerTaskRow(task: PeerTask, room: PeerRoom, s: L10n) {
    val status = task.status
    val done = status.startsWith("done by ") || status.startsWith("done;")
    val yours = status.startsWith("yours")
    val doing = " is at it" in status
    val waiting = " waits for the person" in status
    val progress = taskProgress.find(status)?.let { " · " + it.groupValues[1] + "/" + it.groupValues[2] }.orEmpty()
    val owner = status.removePrefix("done by ").substringBefore(':').substringBefore(' ')
    val name = peerIdentity(owner, "", room, s).name
    val (mark, detail) = when {
        done -> 0xe042 to if (status.startsWith("done by ")) s.peerMsgTaskDoneBy(name) else s.peerAllDone
        yours -> 0xe054 to s.peerMsgTaskYours + progress
        doing -> 0xe0b7 to s.peerMsgTaskDoingBy(name) + progress
        waiting -> 0xe018 to s.peerRoomYourCall
        else -> 0xe054 to s.peerRoomNobody
    }
    val muted = DshThemeTokens.colors.textTertiary
    Row {
        Box(Modifier.padding(top = 3.dp, end = 6.dp)) {
            ChatGlyph(mark, size = 12, color = if (done || yours) MaterialTheme.colorScheme.primary else muted)
        }
        Text(task.title + " · " + detail, style = MaterialTheme.typography.bodySmall,
            fontWeight = if (yours) FontWeight.Medium else FontWeight.Normal,
            color = if (yours) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
