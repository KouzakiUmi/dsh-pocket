package io.github.kouzakiumi.dsh_pocket.hive

import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.chat.ChatJumpToBottomButton
import io.github.kouzakiumi.dsh_pocket.chat.AssistantSurface
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatPreferences
import io.github.kouzakiumi.dsh_pocket.chat.ThemeRoleTag
import io.github.kouzakiumi.dsh_pocket.chat.UserBubbleSurface
import io.github.kouzakiumi.dsh_pocket.chat.systemMotionAllowed
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdown
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdownParser
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.intOrNull
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdownLabels
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.coroutines.launch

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
    val quoteSender: String? = null,
    val task: HiveRoomTask? = null,
    val files: List<HiveRoomFile> = emptyList(),
    val memberChat: Boolean = false,
    val privateChat: Boolean = false,
)

/** The side chronicle includes progress and claims. Direct messages never enter this projection. */
internal fun HiveRoomView.roomHistory(): List<HiveLine> {
    val lines = mutableListOf<HiveLine>()
    val questions = mutableMapOf<String, HiveLine>()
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
                val line = HiveLine(record.id, record.time, record.by, message.orEmpty(), record.to,
                    quote = quote?.text, quoteSender = quote?.sender, files = record.files)
                if (record.kind == "ask") record.ask?.let { questions[it] = line }
                lines.add(line)
            }
            trouble != null -> lines.add(HiveLine(record.id, record.time, record.by, trouble, event = "trouble"))
            record.afresh -> lines.add(HiveLine(record.id, record.time, record.by, "", event = "afresh"))
            state != null && task != null -> {
                val kind = (state["state"] as? JsonPrimitive)?.contentOrNull
                val who = (state["who"] as? JsonPrimitive)?.contentOrNull
                val step = (state["step"] as? JsonPrimitive)?.intOrNull
                if (kind == null && step != null) {
                    lines.add(HiveLine(record.id, record.time, record.by, task.steps.getOrNull(step) ?: task.title,
                        event = "step", task = task))
                    continue
                }
                if (kind == "doing" && (each || who == null)) continue
                if (kind == "done" && each) {
                    val result = (state["result"] as? JsonPrimitive)?.contentOrNull ?: task.result.orEmpty()
                    lines.add(HiveLine(record.id, record.time, record.by, result, listOf(HIVE_ROOM_YOU)))
                } else if (kind in setOf("doing", "done", "need", "open")) {
                    val text = (state["question"] as? JsonPrimitive)?.contentOrNull ?: task.title
                    lines.add(HiveLine(record.id, record.time, if (kind == "doing") who ?: record.by else record.by,
                        text, event = kind, task = task))
                }
            }
        }
    }
    return lines.sortedBy { it.time }
}

internal fun List<HiveLine>.listed(): List<HiveLine> {
    val done = filter { it.event == "done" }.mapTo(hashSetOf()) { it.sender to it.task?.id }
    return filterNot { it.event == "step" || it.event == "doing" && (it.sender to it.task?.id) in done }
}

/** A private exchange is display-only. Resolve both local and key@host addresses to exact room seats. */
internal fun HiveRoomView.lines(
    host: HiveHostView, room: String, history: List<HiveLine> = roomHistory().listed(),
): List<HiveLine> {
    val created = records.firstOrNull()?.time ?: Long.MIN_VALUE
    val lines = history.toMutableList()
    val sources = (listOf(host) + host.neighbours).groupBy { it.id }.mapNotNull { (id, peers) ->
        peers.singleOrNull()?.let { id to it }
    }.toMap()
    val seatsByKey = sources.mapValues { (node, source) ->
        source.sessions.groupBy { it.key }.mapNotNull { (key, sessions) ->
            val session = sessions.singleOrNull() ?: return@mapNotNull null
            val seat = seats[session.seat] ?: return@mapNotNull null
            if (session.room != room || seat.node != node || seat.agent != session.agent ||
                !key.startsWith(seat.agent + "/") || key.substringAfter('/').isBlank()) return@mapNotNull null
            key to seat.id
        }.toMap()
    }
    fun member(node: String, address: String): String? {
        if (address == HIVE_ROOM_YOU && node == host.id) return HIVE_ROOM_YOU
        return seatsByKey[address.substringAfter('@', node)]?.get(address.substringBefore('@'))
    }

    val questions = mutableMapOf<String, HiveLine>()
    val talks = sources.values.flatMap { source -> source.talk.distinct().map { source.id to it } }
    val seen = mutableSetOf<List<Any?>>()
    val occurrences = mutableMapOf<String, Int>()
    for ((node, talk) in talks.sortedBy { it.second.time }) {
        if (talk.time < created || talk.text.isBlank()) continue
        val from = member(node, talk.from) ?: continue
        val to = member(node, talk.to) ?: continue
        if (from == HIVE_ROOM_YOU && to == HIVE_ROOM_YOU) continue
        val about = talk.ask?.let { if ('@' in it) it else "$node:$it" }
        if (!seen.add(listOf(talk.time, from, to, talk.kind, about, talk.text))) continue
        val quote = if (talk.kind == "ask") null else questions[about]
        val key = "member:" + talk.time + ":" + from + ":" + to
        val n = occurrences.getOrDefault(key, 0)
        occurrences[key] = n + 1
        val line = HiveLine("$key:$n", talk.time, from, talk.text, listOf(to),
            quote = quote?.text, quoteSender = quote?.sender, memberChat = true)
        if (about != null && talk.kind == "ask") questions[about] = line
        lines.add(line)
    }
    return lines.sortedBy { it.time }
}

internal fun HiveLine.eventLabel(s: L10n): String = when (event) {
    "trouble" -> s.hiveTrouble(hiveHeadline(text))
    "afresh" -> s.hiveAfresh
    "need" -> s.hiveAsksYou(hiveHeadline(text))
    "done" -> s.hiveFinished(text)
    "doing" -> s.hiveClaimed(text)
    "open" -> s.hiveGaveBack(text)
    else -> hiveHeadline(text)
}

internal fun L10n.roomSpan(from: Long, to: Long): String {
    val minutes = ((to - from) / 60_000).coerceAtLeast(0)
    return if (minutes < 60) roomSpanMinutes(minutes) else roomSpanHours(minutes / 60, minutes % 60)
}

internal fun hiveClock(time: Long, now: Long? = null): String {
    val at = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
    val day = now?.let { Instant.ofEpochMilli(it).atZone(at.zone).toLocalDate() }
    return at.format(DateTimeFormatter.ofPattern(if (day == null || day == at.toLocalDate()) "HH:mm" else "M/d HH:mm"))
}

private val HiveLine.identity get() = when {
    privateChat -> "local:" + id
    memberChat -> "direct:" + id
    else -> "event:" + id
}

@Composable
internal fun BoxScope.HiveRoomTimelineContent(
    roomId: String, host: HiveHostView, roomView: HiveRoomView?, strings: L10n, callbacks: HiveRoomCallbacks,
) {
    val profiles = LocalHiveProfiles.current
    val local = if (roomView == null) null else LocalHivePrivateLog.current?.lines(
        host, roomId, roomView, LocalHiveAskOwners.current.keys,
    )
    val history = remember(roomView) { roomView?.roomHistory()?.listed().orEmpty() }
    val timeline = remember(host, roomId, roomView) {
        if (host.talk.isEmpty() && host.neighbours.none { it.talk.isNotEmpty() }) history
        else roomView?.lines(host, roomId, history).orEmpty()
    }
    val rows = remember(timeline, local) {
        val merged = if (local.isNullOrEmpty()) timeline else (timeline + local).sortedBy { it.time }
        merged.asReversed()
    }
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val motion = LocalChatPreferences.current.animations && systemMotionAllowed()
    val threshold = with(LocalDensity.current) { 160.dp.roundToPx() }
    val away by remember(scroll, threshold) {
        derivedStateOf { scroll.firstVisibleItemIndex > 0 || scroll.firstVisibleItemScrollOffset > threshold }
    }
    val latest = rows.firstOrNull()?.identity
    var lastRead by remember(roomId) { mutableStateOf(latest) }
    val arrived = remember(roomId) { rows.mapTo(hashSetOf()) { it.identity } }
    val now = LocalHiveRoomTime.current
    var follow by rememberSaveable(roomId) {
        mutableStateOf(scroll.firstVisibleItemIndex == 0 && scroll.firstVisibleItemScrollOffset == 0)
    }
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.isScrollInProgress to (scroll.firstVisibleItemIndex == 0 && scroll.firstVisibleItemScrollOffset == 0) }
            .collect { (scrolling, bottom) -> if (scrolling || bottom) follow = bottom }
    }
    LaunchedEffect(latest, follow) {
        if (follow) {
            lastRead = latest
            if (rows.isNotEmpty() && !scroll.isScrollInProgress) scroll.scrollToItem(0)
        }
    }
    LazyColumn(Modifier.fillMaxSize().testTag(HiveRoomTags.Timeline),
        state = scroll, reverseLayout = true, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        if (rows.isEmpty()) item { Text(strings.chatTimelineEmpty) }
        itemsIndexed(rows, key = { _, line -> line.identity }) { index, line ->
            val arrival = remember(motion) { Animatable(if (arrived.add(line.identity) && motion) 0f else 1f) }
            LaunchedEffect(arrival) { if (arrival.value < 1f) arrival.animateTo(1f, tween(320)) }
            val before = rows.getOrNull(index + 1)
            val continues = before != null && before.sender == line.sender && before.event == null &&
                line.event == null && !line.memberChat && !before.memberChat && !line.privateChat &&
                !before.privateChat && line.time - before.time < 180_000L
            val seats = roomView?.seats.orEmpty()
            fun name(id: String) = if (id == HIVE_ROOM_YOU) strings.hiveYou else seats[id]?.displayName ?: id
            val special = line.privateChat || line.memberChat
            val own = line.sender == HIVE_ROOM_YOU
            val peer = seats[if (own) line.to.firstOrNull() else line.sender]
            Column(Modifier.fillMaxWidth().padding(top = if (continues) 4.dp else 11.dp)
                .graphicsLayer { alpha = arrival.value; translationY = 12.dp.toPx() * (1f - arrival.value) }
                .testTag(HiveRoomTags.record(line.id)),
                horizontalAlignment = when {
                    line.event != null -> Alignment.CenterHorizontally
                    own -> Alignment.End
                    else -> Alignment.Start
                }) {
                if (line.event == null) {
                    if (!continues && (!own || special)) {
                        val heading = if (special) {
                            val tag = if (line.privateChat) strings.roomPrivateChat else strings.roomMemberChat
                            val pair = (listOf(name(line.sender)) + line.to.map(::name)).joinToString(" → ")
                            "$tag  $pair  " + hiveClock(line.time)
                        } else {
                            listOfNotNull(name(line.sender), peer?.let { host.place(it.node)?.name }?.takeIf { it.isNotBlank() },
                                strings.ago(line.time, now)).joinToString(" · ")
                        }
                        val open = peer?.let { host.memberAction(roomId, it, profiles, callbacks) }
                        val action = if (peer == null || open == null) Modifier else Modifier
                            .testTag("hive-line-member-" + line.id)
                            .semantics { contentDescription = strings.hiveOpenChatOf(peer.displayName) }
                            .clickable(onClick = open)
                        Row(action.padding(bottom = 5.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (peer != null) ChatAgentMark(peer.agent, peer.label, if (special) 18 else 22)
                            Text(heading, color = MaterialTheme.colorScheme.primary, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    // An agent has its own actionable identity above. Preserve the theme identity for the user.
                    if (own && !continues && !special) ThemeRoleTag(true, strings.locale.tag)
                    val width = if (own) DshThemeTokens.style.shapes.bubbleMaxWidth.toFloat() else 1f
                    Column(Modifier.fillMaxWidth(width),
                        horizontalAlignment = if (own) Alignment.End else Alignment.Start) {
                        val to = if (special) null else seats[line.to.firstOrNull()]
                        if (line.text.isNotEmpty()) HiveWords(line, to, line.quoteSender?.let(::name), strings)
                        line.files.forEach { HiveDocumentChip(HiveDocument.Said(line.id, it), strings) }
                    }
                } else {
                    val task = line.task?.takeIf { line.event == "done" }
                    val duration = task?.since?.takeIf { line.time - it >= 60_000 }?.let { strings.roomSpan(it, line.time) }
                    val progress = roomView?.tasks?.values?.takeIf { task != null && it.size > 1 }?.let { tasks ->
                        val n = tasks.count { it.state == HiveRoomTaskState.Done && it.time <= line.time }
                        if (n > 0) (n - 1).toString() + "→" + n + "/" + tasks.size else null
                    }
                    Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        seats[line.sender]?.let { ChatAgentMark(it.agent, it.label, 18) }
                        Text(listOfNotNull(name(line.sender) + " " + line.eventLabel(strings), duration, progress)
                            .joinToString(" · "), style = MaterialTheme.typography.bodySmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = if (line.event == "trouble") MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (task != null && task.made.isNotEmpty()) HiveMadeChips(task, strings, most = 3)
                }
            }
        }
    }
    if (away && !follow) {
        val unread = remember(rows, lastRead) { rows.indexOfFirst { it.identity == lastRead }.coerceAtLeast(0) }
        ChatJumpToBottomButton(strings, Modifier.align(Alignment.BottomEnd),
            hasNewContent = unread > 0, unreadRows = unread) {
            scope.launch {
                if (motion && scroll.firstVisibleItemIndex < 16) scroll.animateScrollToItem(0)
                else scroll.scrollToItem(0)
            }
        }
    }
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HiveWords(line: HiveLine, to: HiveRoomSeat?, quoted: String?, strings: L10n) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val uris = LocalUriHandler.current
    fun openWebPage(url: String) {
        if ((url.startsWith("https://") || url.startsWith("http://")) && ChatMarkdownParser.isSafeLinkUrl(url)) {
            runCatching { uris.openUri(url) }.onFailure {
                Toast.makeText(context, strings.stateLinkOpenFailed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val headline = remember(line.text) { hiveHeadline(line.text) }
    val long = line.text.trim().length > headline.length + 80
    var expanded by rememberSaveable(line.id) { mutableStateOf(false) }
    val own = line.sender == HIVE_ROOM_YOU
    val colors = MaterialTheme.colorScheme
    val style = DshThemeTokens.style
    val useReadingFont = !own && style.components.useReadingFontForReply
    val textStyle = if (useReadingFont) style.readingTextStyle(MaterialTheme.typography.bodyLarge)
        else MaterialTheme.typography.bodyLarge
    val size = if (LocalChatPreferences.current.animations && systemMotionAllowed()) Modifier.animateContentSize() else Modifier
    val action = size.combinedClickable(
        onLongClick = {
            val label = try {
                clipboard.setText(AnnotatedString(line.text))
                strings.commonCopied
            } catch (_: RuntimeException) { strings.commonFailedTryAgain }
            Toast.makeText(context, label, Toast.LENGTH_SHORT).show()
        },
        onLongClickLabel = strings.commonCopy,
        onClick = { if (long) expanded = !expanded },
    )
    val words: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            line.quote?.let { Text(listOfNotNull(quoted, hiveHeadline(it)).joinToString("："),
                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            val inline = to != null && !long && line.text.trim().none { it in "\n`*_#[|>" }
            if (to != null && !inline) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val tint = if (own) LocalContentColor.current else colors.primary
                    Text("@", color = tint)
                    ChatAgentMark(to.agent, to.label, 17)
                    Text(to.displayName, color = tint, style = MaterialTheme.typography.labelMedium)
                }
            }
            if (long && !expanded) Text(headline, style = textStyle, maxLines = 4, overflow = TextOverflow.Ellipsis)
            else if (inline) Text("@" + to.displayName + "  " + line.text.trim(), style = textStyle)
            else ChatMarkdown(
                line.text,
                labels = ChatMarkdownLabels.fromL10n(strings),
                onLink = ::openWebPage,
                onImage = ::openWebPage,
                selectable = true,
                useReadingFont = useReadingFont,
            )
            if (long) TextButton({ expanded = !expanded }, Modifier.testTag("hive-expand-" + line.id)) {
                Text(if (expanded) strings.roomLess else strings.roomWhole(line.text.length.toLong()))
            }
        }
    }
    if (own) UserBubbleSurface(action) { words() }
    else AssistantSurface(action, words)
}
