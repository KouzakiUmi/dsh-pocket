package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class PeerLine(val mine: Boolean, val entry: PeerEntry)
internal class PeerTalk(
    val lines: List<PeerLine>, val awaited: Set<String>, val live: Boolean,
)

private val sent = Regex("""^(?:(a\d+) is with|Left for|a\d+ is answered, back to) (.+?)(?:\.\s|\.$|;)""")

internal fun ToolChatItem.canJoinPeerTalk(): Boolean =
    (name == "peers" || name.startsWith("peers_")) && name != "peers_work" &&
        pendingApproval == null && status in setOf(ToolStatus.RUNNING, ToolStatus.STREAMING, ToolStatus.SUCCEEDED) &&
        resultParts.all { it is TextPart } && meta == null

/** Keep prior asks across separate runs in this turn, never across session/turn boundaries.
 * No outbound operation is performed here. Permission requests and non-text cards stay separate. */
internal class PeerTurn {
    private val incoming = mutableMapOf<String, PeerEntry>()
    private val waiting = linkedMapOf<String, String>()

    fun talk(tools: List<ToolChatItem>, live: Boolean): PeerTalk? {
        if (tools.none { it.name == "peers_send" || it.name == "peers_wait" }) return null
        val lines = mutableListOf<PeerLine>()
        val seen = mutableSetOf<Pair<PeerKind, String>>()
        val next = mutableMapOf<String, PeerEntry>()
        for (tool in tools) {
            if (tool.name == "peers_wait") {
                val result = tool.resultText
                val messages = parsePeerDelivery("peer-wait", result)?.entries.orEmpty()
                if (messages.any { it.kind !in setOf(PeerKind.Ask, PeerKind.Answer, PeerKind.Note, PeerKind.NoAnswer) }) {
                    return null
                }
                for (entry in messages) {
                    if (entry.ask.isNotEmpty() && !seen.add(entry.kind to entry.ask)) continue
                    if (entry.kind == PeerKind.Ask) next[entry.ask] = entry
                    lines += PeerLine(false, entry)
                }
            }
            if (tool.name != "peers_send") continue
            val args = runCatching { Json.parseToJsonElement(tool.arguments) as? JsonObject }.getOrNull() ?: return null
            fun arg(name: String) = (args[name] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            val text = arg("message")
            if (text.isBlank()) return null
            val answer = arg("reply_to")
            val ask = next[answer] ?: incoming[answer]
            val receipt = sent.find(tool.resultText)
            val target = receipt?.groupValues?.get(2).orEmpty().trim()
            val split = if (target.endsWith(')')) target.lastIndexOf(" (") else -1
            val address = ask?.address ?: when {
                split > 0 -> target.substring(split + 2, target.lastIndex)
                target.isNotEmpty() -> target
                else -> arg("to")
            }
            val label = ask?.label ?: if (split > 0) target.take(split) else ""
            val kind = when {
                answer.isNotEmpty() -> PeerKind.Answer
                args["expect_reply"] == JsonPrimitive(false) -> PeerKind.Note
                else -> PeerKind.Ask
            }
            val id = answer.ifEmpty { receipt?.groupValues?.get(1).orEmpty() }
            lines += PeerLine(true, PeerEntry(kind, address, withoutAppNotes(text), label = label, ask = id))
        }
        val last = tools.last()
        val active = last.status == ToolStatus.RUNNING || last.status == ToolStatus.STREAMING
        if (lines.isEmpty() && !active) return null
        incoming.putAll(next)
        for ((index, line) in lines.withIndex()) {
            val entry = line.entry
            if (line.mine && entry.kind == PeerKind.Ask && entry.address.isNotEmpty()) {
                waiting[entry.ask.ifEmpty { last.callId + ":$index" }] = entry.address
            } else if (!line.mine && entry.kind != PeerKind.Ask) waiting.remove(entry.ask)
        }
        val awaited = if (last.name == "peers_wait" && active) waiting.values.toSet() else emptySet()
        return PeerTalk(lines, awaited, live || active)
    }
}

@Composable
internal fun PeerTalkRow(
    talk: PeerTalk, self: String, labels: ChatTimelineLabels, onLink: (String) -> Unit, onImage: (String) -> Unit,
    onExpand: () -> Unit,
) {
    val strings = labels.visualStrings ?: labels.markdown.strings ?: L10n.forTag("en")
    fun identity(address: String, label: String = "") = peerIdentity(address, label, null, strings)
    val own = identity(self)
    val others = remember(talk, strings) {
        talk.lines.mapNotNull { line ->
            line.entry.takeIf { it.address.isNotEmpty() }?.let { identity(it.address, it.label) }
        }.ifEmpty { talk.awaited.map { identity(it) } }.distinctBy { it.agent }
    }
    val title = when {
        talk.awaited.isNotEmpty() -> strings.peersWaiting(talk.awaited.map { identity(it).name }
            .distinct().joinToString(strings.botsNameSeparator))
        others.isNotEmpty() -> strings.peersTalk(others.map { it.name }.distinct().joinToString(strings.botsNameSeparator))
        else -> strings.peersToolWait
    }
    val muted = DshThemeTokens.colors.textTertiary
    var chosen by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val open = chosen ?: talk.live
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("peer-talk")) {
        Row(Modifier.fillMaxWidth().testTag("peer-talk-toggle").clickable {
            if (!open) onExpand()
            chosen = !open
        }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy((-3).dp)) {
                for (who in (listOf(own) + others).take(4)) ChatAgentMark(who.agent, who.name, 18)
            }
            Spacer(Modifier.width(8.dp))
            ChatShimmerText(title, active = talk.live, modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.labelLarge,
                color = if (talk.live) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val last = talk.lines.lastOrNull()
            if (!open && last != null) {
                val speaker = if (last.mine) own else identity(last.entry.address, last.entry.label)
                Text(" · " + strings.peersSays(speaker.name, peerHeadline(last.entry.text)), Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else Spacer(Modifier.weight(1f))
            ChatGlyph(if (open) 0xe007 else 0xe006, size = 14, color = muted)
        }
        if (open) Column(Modifier.padding(top = 8.dp, bottom = 10.dp)) {
            fun speaker(line: PeerLine) = if (line.mine) "" else line.entry.address
            talk.lines.forEachIndexed { index, line ->
                val same = index > 0 && speaker(line) == speaker(talk.lines[index - 1])
                if (index > 0) Spacer(Modifier.height(if (same) 6.dp else 12.dp))
                val target = identity(line.entry.address, line.entry.label)
                val role = if (line.mine) when (line.entry.kind) {
                    PeerKind.Ask -> strings.peersAsk(target.name)
                    PeerKind.Note -> strings.peersTell(target.name)
                    else -> strings.peersReplyTo(target.name)
                } else line.entry.kind.role(strings, "")
                PeerBubble(line.entry, if (line.mine) own else target, role, "", same,
                    labels, strings, onLink, onImage, line.mine)
            }
            for (address in talk.awaited) {
                val who = identity(address)
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChatAgentMark(who.agent, who.name, 28)
                    Text(who.name + "  …", Modifier.padding(start = 10.dp), color = muted,
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
