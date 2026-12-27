package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdown
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdownLabels
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val heading = Regex("""^(?:#{1,6}|[-*>]|\d+[.)])\s+""")
private val marks = Regex("""\*\*|__|\x60""")
internal fun hiveHeadline(text: String) = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() }
    .orEmpty().replaceFirst(heading, "").replace(marks, "")

internal data class HiveLine(
    val id: String,
    val time: Long,
    val sender: String,
    val text: String,
    val to: List<String> = emptyList(),
    val event: String? = null,
    val quote: String? = null,
    val task: HiveRoomTask? = null,
    val files: List<HiveRoomFile> = emptyList(),
    val memberChat: Boolean = false,
    val privateChat: Boolean = false,
)

/** A private exchange is display-only. Never infer its participants by backend or display name. */
internal fun HiveRoomView.lines(host: HiveHostView, room: String): List<HiveLine> {
    val lines = mutableListOf<HiveLine>()
    val questions = mutableMapOf<String, String>()
    val branches = mutableMapOf<String, String>()
    for (record in records) {
        val state = record.change
        val taskId = record.task ?: branches[record.on]
        if (taskId != null) branches[record.id] = taskId
        val task = tasks[taskId]
        val message = record.say
        val trouble = record.trouble
        when {
            !message.isNullOrEmpty() || record.files.isNotEmpty() -> {
                val quote = if (record.kind == "ask") null else questions[record.ask]
                if (record.kind == "ask" && record.ask != null) questions[checkNotNull(record.ask)] = message.orEmpty()
                lines.add(HiveLine(record.id, record.time, record.by, message.orEmpty(), record.to,
                    quote = quote, files = record.files))
            }
            trouble != null -> lines.add(HiveLine(record.id, record.time, record.by, trouble, event = "trouble"))
            record.afresh -> lines.add(HiveLine(record.id, record.time, record.by, "", event = "afresh"))
            state != null && task != null -> {
                val kind = (state["state"] as? JsonPrimitive)?.contentOrNull ?: continue
                val who = (state["who"] as? JsonPrimitive)?.contentOrNull
                if (kind == "doing" && (each || who == null)) continue
                if (kind == "done" && each) {
                    lines.add(HiveLine(record.id, record.time, record.by, task.result.orEmpty(), listOf(HIVE_ROOM_YOU),
                        task = task))
                } else if (kind in setOf("doing", "done", "need", "open")) {
                    val text = (state["question"] as? JsonPrimitive)?.contentOrNull ?: task.title
                    lines.add(HiveLine(record.id, record.time, if (kind == "doing") who ?: record.by else record.by,
                        text, event = kind, task = task))
                }
            }
        }
    }
    val created = records.firstOrNull()?.time ?: return emptyList()
    for (source in listOf(host) + host.neighbours) {
        val seatsByKey = source.sessions.mapNotNull { session ->
            val seat = seats[session.seat] ?: return@mapNotNull null
            if (session.room != room || seat.node != source.id || seat.agent != session.agent) return@mapNotNull null
            session.key to seat.id
        }.toMap()
        for ((index, talk) in source.talk.distinct().withIndex()) {
            if (talk.time < created || talk.text.isBlank()) continue
            val from = seatsByKey[talk.from] ?: continue
            val to = seatsByKey[talk.to] ?: continue
            lines.add(HiveLine("member:" + source.id + ":" + index, talk.time, from, talk.text, listOf(to),
                memberChat = true))
        }
    }
    val done = lines.filter { it.event == "done" }.mapTo(hashSetOf()) { it.sender to it.task?.id }
    return lines.filterNot { it.event == "doing" && (it.sender to it.task?.id) in done }.sortedBy { it.time }
}

@Composable
internal fun HiveRoomTimelineContent(
    roomId: String, host: HiveHostView, roomView: HiveRoomView?, strings: L10n, onManage: ((String, String) -> Unit)?,
) {
    val local = if (roomView == null) null else LocalHivePrivateLog.current?.lines(host, roomId, roomView)
    val rows = remember(host, roomId, roomView, local) {
        val timeline = roomView?.lines(host, roomId).orEmpty()
        val merged = if (local.isNullOrEmpty()) timeline else (timeline + local).sortedBy { it.time }
        merged.asReversed()
    }
    val scroll = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.isScrollInProgress to (scroll.firstVisibleItemIndex == 0 && scroll.firstVisibleItemScrollOffset == 0) }
            .collect { (scrolling, bottom) -> if (scrolling || bottom) follow = bottom }
    }
    LaunchedEffect(rows.firstOrNull()?.id) {
        if (follow && rows.isNotEmpty() && !scroll.isScrollInProgress) scroll.scrollToItem(0)
    }
    LazyColumn(Modifier.fillMaxSize().testTag(HiveRoomTags.Timeline),
        state = scroll, reverseLayout = true, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        if (rows.isEmpty()) item { Text(strings.chatTimelineEmpty) }
        itemsIndexed(rows, key = { _, line -> when {
            line.privateChat -> "local:" + line.id
            line.memberChat -> "direct:" + line.id
            else -> "event:" + line.id
        } }) { index, line ->
            val before = rows.getOrNull(index + 1)
            val continues = before != null && before.sender == line.sender && before.event == null &&
                line.event == null && !line.memberChat && !before.memberChat && !line.privateChat &&
                !before.privateChat && line.time - before.time < 180_000L
            val seats = roomView?.seats.orEmpty()
            val name = if (line.sender == HIVE_ROOM_YOU) strings.hiveYou else seats[line.sender]?.displayName ?: line.sender
            val to = line.to.filterNot { it == HIVE_ROOM_YOU }.joinToString(", ") { seats[it]?.displayName ?: it }
            val open = if (line.sender in seats && onManage != null) ({ onManage(roomId, line.sender) }) else null
            Column(Modifier.fillMaxWidth().padding(top = if (continues) 4.dp else 11.dp)
                .testTag(HiveRoomTags.record(line.id)),
                horizontalAlignment = when {
                    line.event != null -> Alignment.CenterHorizontally
                    line.sender == HIVE_ROOM_YOU -> Alignment.End
                    else -> Alignment.Start
                }) {
                if (line.event == null) {
                    if (!continues && (line.sender != HIVE_ROOM_YOU || line.privateChat)) {
                        val heading = when {
                            line.privateChat -> strings.roomPrivateChat + " · " + name
                            line.memberChat -> strings.roomMemberChat + " · " + name
                            else -> name
                        }
                        Text(heading,
                            Modifier.clickable(enabled = open != null) { open?.invoke() }.padding(bottom = 4.dp),
                            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    }
                    HiveWords(line, to, strings)
                    line.files.forEach { HiveDocumentChip(HiveDocument.Said(line.id, it), strings) }
                } else {
                    val label = when (line.event) {
                        "trouble" -> strings.hiveTrouble(line.text)
                        "afresh" -> strings.hiveAfresh
                        "need" -> strings.hiveAsksYou(line.text)
                        "done" -> strings.hiveFinished(line.text)
                        "doing" -> strings.hiveClaimed(line.text)
                        else -> strings.hiveGaveBack(line.text)
                    }
                    Text("$name · $label", style = MaterialTheme.typography.bodySmall,
                        color = if (line.event == "trouble") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val task = line.task
                if (task != null && (line.event == "done" || line.event == null)) task.made.forEach {
                    HiveDocumentChip(HiveDocument.Made(task.id, task.rev, it), strings)
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HiveWords(line: HiveLine, to: String, strings: L10n) {
    val clipboard = LocalClipboardManager.current
    val headline = remember(line.text) { hiveHeadline(line.text) }
    val long = line.text.trim().length > headline.length + 80
    var expanded by rememberSaveable(line.id) { mutableStateOf(false) }
    val own = line.sender == HIVE_ROOM_YOU
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.widthIn(max = 480.dp).combinedClickable(
        onLongClick = { clipboard.setText(AnnotatedString(line.text)) }, onLongClickLabel = strings.commonCopy,
        onClick = { if (long) expanded = !expanded }),
        color = if (own) colors.primaryContainer else colors.surfaceContainer,
        shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (to.isNotEmpty()) Text("→ $to", color = colors.primary, style = MaterialTheme.typography.labelMedium)
            line.quote?.let { Text(hiveHeadline(it), style = MaterialTheme.typography.labelMedium, maxLines = 2,
                overflow = TextOverflow.Ellipsis) }
            if (long && !expanded) Text(headline, maxLines = 3, overflow = TextOverflow.Ellipsis)
            else ChatMarkdown(line.text, labels = ChatMarkdownLabels.fromL10n(strings), selectable = false)
            if (long) TextButton({ expanded = !expanded }, Modifier.testTag("hive-expand-" + line.id)) {
                Text(if (expanded) strings.roomLess else strings.roomWhole(line.text.length.toLong()))
            }
        }
    }
}
