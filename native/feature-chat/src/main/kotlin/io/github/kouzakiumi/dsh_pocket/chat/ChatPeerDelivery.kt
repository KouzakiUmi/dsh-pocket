package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal enum class PeerKind {
    Ask, Answer, Note, NoAnswer, Direct, Broadcast, Open, Each, Assign, Clarification, Done, Taken,
    Reminder, AutoAssign, Offer, Synthesize, Review, Notice,
}

internal class PeerEntry(
    val kind: PeerKind,
    val address: String,
    val text: String,
    val room: String = "",
    val label: String = "",
    val ask: String = "",
    val fullLength: Long? = null,
    val emptyReply: Boolean = false,
    val title: String = "",
    val quote: String = "",
    val refused: Boolean = false,
    val files: List<PeerFile> = emptyList(),
)

internal class PeerFile(val name: String, val image: Boolean)
internal class PeerTask(val id: String, val title: String, val status: String, val detail: String)
internal class PeerNews(val speaker: String, val body: String, val files: List<String>, val omitted: Long? = null)
internal class PeerRoom(
    val id: String, val title: String = "", val seats: Map<String, String> = emptyMap(),
    val tasks: List<PeerTask> = emptyList(), val news: List<PeerNews> = emptyList(),
) {
    val active get() = tasks.isNotEmpty() || news.isNotEmpty()
}

internal class PeerDelivery(
    val entries: List<PeerEntry>, val rooms: Map<String, PeerRoom>, val reset: Boolean,
)

private fun MatchResult.field(name: String) = groups[name]?.value.orEmpty()
private fun MatchResult.firstOf(vararg names: String) = names.firstNotNullOfOrNull { groups[it]?.value }.orEmpty()

internal fun peerQuestions(tools: List<ToolChatItem>): Map<String, String> = buildMap {
    for (tool in tools) {
        if (tool.name != "peers_send") continue
        val id = tool.resultText.substringBefore(" is with ", "")
        if (id.length < 2 || id.first() != 'a' || !id.drop(1).all(Char::isDigit)) continue
        val args = runCatching { Json.parseToJsonElement(tool.arguments) as? JsonObject }.getOrNull() ?: continue
        val question = (args["message"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
        if (question.isNotBlank()) put(id, question)
    }
}

private fun String.stripMeta(): String {
    var body = trimEnd()
    while (true) {
        val match = PeerGrammar.trailingNews.find(body) ?: break
        body = body.take(match.range.first).trimEnd()
    }
    return body.replaceFirst(PeerGrammar.stillOpen, "").trimEnd()
}

private fun String.stripLeads(): String {
    val lines = stripMeta().lines()
    fun glue(line: String) = line.isBlank() || PeerGrammar.peerLeadLine.matches(line.trim())
    return lines.dropWhile(::glue).dropLastWhile(::glue).joinToString("\n")
}

private class PeerStart(val match: MatchResult, val label: String, val address: String, val known: Boolean)

private fun peerStart(match: MatchResult): PeerStart? {
    val raw = match.firstOf("asker", "noter", "answerer").trim()
    val split = if (raw.endsWith(')')) raw.lastIndexOf(" (") else -1
    val label = if (split > 0) raw.take(split).trim() else ""
    val address = if (split > 0) raw.substring(split + 2, raw.lastIndex) else raw
    val known = PeerGrammar.knownAddress.matches(address)
    if (label.isEmpty() && !known) return null
    if (label.isNotEmpty() && (address.any(Char::isWhitespace) || '/' !in address && '@' !in address)) return null
    return PeerStart(match, label, address, known)
}

/** Restored agent rows may have a different request id. Without the original peer id a note
 * alone, an unrecognized address or an incomplete question must remain a human prompt. */
internal fun peerSegment(text: String, trusted: Boolean): List<PeerEntry> {
    val starts = PeerGrammar.peerStart.findAll(text).mapNotNull(::peerStart).toList()
    val result = ArrayList<PeerEntry>(starts.size)
    for ((i, start) in starts.withIndex()) {
        val match = start.match
        val kind = when {
            match.field("ask").isNotEmpty() -> PeerKind.Ask
            match.field("answered").isNotEmpty() -> PeerKind.Answer
            match.field("noter").isNotEmpty() -> PeerKind.Note
            else -> PeerKind.NoAnswer
        }
        val end = starts.getOrNull(i + 1)?.match?.range?.first ?: text.length
        var body = text.substring(match.range.last + 1, end).stripLeads()
        val trailer = if (kind == PeerKind.Ask) PeerGrammar.peerAskTrailer.find(body) else null
        if (!trusted && (!start.known || kind == PeerKind.Ask && trailer == null)) return emptyList()
        if (trailer != null) body = body.take(trailer.range.first).trimEnd()
        val cut = PeerGrammar.peerCut.find(body)
        if (cut != null) body = body.take(cut.range.first).trimEnd()
        val empty = kind == PeerKind.Answer && body == "(it finished without saying anything)"
        val seat = start.address.substringBefore('@').split('/')
        result += PeerEntry(
            kind, start.address, if (empty) "" else body,
            room = if (seat.first() == "room") seat.getOrNull(1).orEmpty() else "",
            label = start.label, ask = match.firstOf("ask", "answered", "failed", "missed"),
            fullLength = cut?.groupValues?.get(1)?.toLongOrNull(), emptyReply = empty,
        )
    }
    return if (trusted || result.any { it.kind != PeerKind.Note }) result else emptyList()
}

private fun peerNews(line: String): PeerNews? {
    if (!line.startsWith("- ")) return null
    var body = line.drop(2).trim()
    val omitted = PeerGrammar.omittedNews.matchEntire(body)?.groupValues?.get(1)?.toLongOrNull()
    if (omitted != null) return PeerNews("", "", emptyList(), omitted)
    val attached = PeerGrammar.newsWithFiles.find(body)
    val files = attached?.groupValues?.get(1)?.split(", ")?.mapNotNull {
        it.substringBefore(':').trim().ifEmpty { null }
    }.orEmpty()
    if (attached != null) body = body.take(attached.range.first)
    body = body.replaceFirst(PeerGrammar.readAllHint, "").trim()
    if (body.isEmpty()) return null
    val item = PeerGrammar.newsItem.matchEntire(body) ?: return PeerNews("", body, files)
    val who = item.field("who")
    return PeerNews(if (who == "the person") "you" else who, item.field("body").trim(), files)
}

private fun parsePeerView(text: String, header: MatchResult): Pair<Int, PeerRoom> {
    val seats = PeerGrammar.seatName.findAll(header.field("me") + " " + header.field("others"))
        .associate { it.groupValues[1] to it.groupValues[2] }
    val tasks = mutableListOf<PeerTask>()
    val news = mutableListOf<PeerNews>()
    var pos = header.range.last + 1
    fun line() = text.substring(pos, text.indexOf('\n', pos).let { if (it < 0) text.length else it })
    fun advance(value: String) { pos = (pos + value.length + 1).coerceAtMost(text.length) }
    when (val title = line()) {
        "No tasks yet." -> advance(title)
        "Tasks:" -> {
            advance(title)
            while (pos < text.length) {
                val row = line()
                val task = PeerGrammar.taskLine.matchEntire(row) ?: break
                advance(row)
                val detail = buildList {
                    while (text.startsWith("  ", pos)) {
                        val part = line()
                        add(part.drop(2))
                        advance(part)
                    }
                }
                tasks += PeerTask(task.field("id"), task.field("title"),
                    task.field("status").replaceFirst(PeerGrammar.readAllHint, "").trim(), detail.joinToString("\n").trim())
            }
        }
    }
    if (line() == "New:") {
        advance("New:")
        while (text.startsWith("- ", pos)) {
            val row = line()
            peerNews(row)?.let { news += it }
            advance(row)
        }
    }
    return pos to PeerRoom(header.field("roomId"), header.field("title"), seats, tasks, news)
}

private fun roomWake(text: String, room: PeerRoom?): PeerEntry? = with(PeerGrammar) {
    val directed = roomSayToYou.find(text) ?: roomPeerSayToYou.find(text) ?: roomSayToAll.find(text)
    if (directed != null) {
        val id = directed.field("roomId")
        val speaker = if (text.startsWith("The person says to ")) "" else directed.field("who")
        val all = text.startsWith("The person says to everybody")
        val tail = when {
            speaker.isNotEmpty() -> roomPeerSayTail
            all -> roomSayAllTail
            else -> roomSayYouTail
        }
        val body = text.drop(directed.range.last + 1).replaceFirst(tail, "")
        val attached = roomFilesNote.find(body)
        val files = attached?.field("lines")?.lineSequence()?.mapNotNull { line ->
            val file = roomFileLine.matchEntire(line.trim()) ?: return@mapNotNull null
            PeerFile(file.field("name").trim(), file.field("type").trim().startsWith("image/"))
        }?.toList().orEmpty()
        return PeerEntry(if (all) PeerKind.Broadcast else PeerKind.Direct,
            if (speaker.isEmpty()) "you" else "room/$id/$speaker",
            body.take(attached?.range?.first ?: body.length).trimEnd(), id, files = files)
    }
    val id = room?.id.orEmpty()
    roomOpenHead.find(text)?.let {
        return PeerEntry(PeerKind.Open, "you", text.drop(it.range.last + 1).replaceFirst(roomOpenTail, "").trimEnd(), id)
    }
    roomEach.matchEntire(text)?.let {
        val task = room?.tasks?.firstOrNull { t -> t.status.startsWith("yours") }
        return PeerEntry(PeerKind.Each, "you", task?.detail?.takeIf(String::isNotBlank) ?: room?.title.orEmpty(), it.field("roomId"))
    }
    roomAnswer.matchEntire(text)?.let {
        return PeerEntry(PeerKind.Clarification, "you", it.field("answer").trim(), id,
            title = it.field("title"), quote = it.field("question").trim())
    }
    roomOtherTask.matchEntire(text)?.let {
        val rid = it.field("roomId")
        return PeerEntry(if (it.field("verb") == "done, by") PeerKind.Done else PeerKind.Taken,
            "room/" + rid + "/" + it.field("who"), "", rid, title = it.field("title"))
    }
    fun task(kind: PeerKind, match: MatchResult): PeerEntry {
        val rid = match.field("roomId")
        val details = room?.tasks?.firstOrNull { it.id == match.field("taskId") }?.detail.orEmpty()
        return PeerEntry(kind, if (kind == PeerKind.Assign) "you" else "room/$rid", details, rid,
            title = match.field("title"), refused = kind == PeerKind.Reminder && match.field("refused").isNotEmpty())
    }
    roomAssign.matchEntire(text)?.let { return task(PeerKind.Assign, it) }
    roomReminder.matchEntire(text)?.let { return task(PeerKind.Reminder, it) }
    roomAutoAssign.matchEntire(text)?.let { return task(PeerKind.AutoAssign, it) }
    roomOffer.matchEntire(text)?.let { return task(PeerKind.Offer, it) }
    roomSynthHead.find(text)?.let {
        val rid = it.field("roomId")
        return PeerEntry(PeerKind.Synthesize, "room/$rid", text.drop(it.range.last + 1).replaceFirst(roomSynthTail, "").trimEnd(), rid)
    }
    roomFinalReview.matchEntire(text)?.let {
        val rid = it.field("roomId")
        return PeerEntry(PeerKind.Review, "room/$rid", "", rid)
    }
    null
}

/** A display projection only. Never grants room membership, file access or message-sending rights. */
internal fun parsePeerDelivery(requestId: String?, input: String): PeerDelivery? {
    val trusted = requestId?.startsWith("peer-") == true
    if (!trusted && !("another agent working for the same person" in input || " answered a" in input ||
        "without answering a" in input || " answer a" in input || ". Also here: " in input)) return null
    val normalized = withoutAppNotes(input.replace("\r\n", "\n")).trimEnd()
    if (normalized.isEmpty()) return null
    val entries = mutableListOf<PeerEntry>()
    val rooms = linkedMapOf<String, PeerRoom>()
    var reset = false
    fun merge(room: PeerRoom) {
        val old = rooms[room.id]
        rooms[room.id] = if (old == null) room else PeerRoom(room.id, room.title.ifEmpty { old.title },
            old.seats + room.seats, room.tasks.ifEmpty { old.tasks }, old.news + room.news)
    }
    var core = normalized
    val trailing = mutableListOf<PeerRoom>()
    while (true) {
        val tail = PeerGrammar.trailingNews.find(core) ?: break
        val news = tail.field("lines").lineSequence().mapNotNull(::peerNews).toList()
        if (news.isNotEmpty()) trailing += PeerRoom(tail.firstOf("roomA", "roomB"), news = news)
        core = core.take(tail.range.first).trimEnd()
    }
    core = core.replaceFirst(PeerGrammar.stillOpen, "").trimEnd()
    fun stripReset(text: String): String {
        val lost = PeerGrammar.sessionLostPrefix.find(text) ?: return text
        reset = true
        return text.drop(lost.range.last + 1).trimStart()
    }
    var cursor = 0
    for (header in PeerGrammar.viewHeader.findAll(core)) {
        if (header.range.first < cursor) continue
        val (end, room) = parsePeerView(core, header)
        val body = stripReset(core.substring(cursor, header.range.first).trim())
        cursor = end
        merge(room)
        if (body.isEmpty()) continue
        val wake = PeerGrammar.roomWakeTrigger.find(body)
        val start = wake?.range?.first ?: 0
        if (start > 0) entries += peerSegment(body.take(start).trim(), trusted = true)
        val message = stripReset(body.drop(start).trim())
        entries += roomWake(message, room) ?: PeerEntry(PeerKind.Notice, "room/" + room.id, message, room.id)
    }
    val rest = stripReset(core.substring(cursor).trim())
    if (rest.isNotEmpty()) {
        val segment = peerSegment(rest, trusted)
        if (segment.isNotEmpty()) entries += segment
        else if (trusted) entries += roomWake(rest, null) ?: PeerEntry(PeerKind.Notice, "", rest)
    }
    trailing.asReversed().forEach(::merge)
    if (entries.isEmpty()) {
        if (!trusted) return null
        entries += PeerEntry(PeerKind.Notice, "", core.ifEmpty { normalized })
    }
    return PeerDelivery(entries, rooms, reset)
}
