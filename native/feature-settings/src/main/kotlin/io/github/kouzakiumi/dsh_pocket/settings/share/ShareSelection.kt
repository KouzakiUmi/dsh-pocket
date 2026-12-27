package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.chat.chatReplyPlainText
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import java.time.Instant
import kotlinx.serialization.json.*

internal data class SharePrivacy(val thinking: Boolean = true, val tools: Boolean = true, val images: Boolean = true)

private fun String.cutForShare(limit: Int): Pair<String, Int> {
    if (length <= limit) return this to 0
    val head = this.limit(limit * 3 / 5)
    val tail = takeLast(limit * 2 / 5).let { if (it.first().isLowSurrogate()) it.drop(1) else it }
    return "$head\n…\n$tail" to length - head.length - tail.length
}

private val hiddenKey = Regex("(?i)(auth|cookie|password|passwd|credential|token|secret|api[_-]?key|private[_-]?key)")
private fun scrubArgument(value: JsonElement, depth: Int = 0): JsonElement {
    if (depth > 8) return JsonNull
    return when (value) {
        is JsonPrimitive -> if (value.isString) JsonPrimitive(redactShare(value.content).cutForShare(2000).first) else value
        is JsonArray -> JsonArray(value.take(200).map { scrubArgument(it, depth + 1) })
        is JsonObject -> buildJsonObject {
            for ((key, child) in value.entries.take(200)) {
                put(redactShare(key).limit(200), if (hiddenKey.containsMatchIn(key)) JsonPrimitive("••••••")
                    else scrubArgument(child, depth + 1))
            }
        }
    }
}

/** Project the same frozen rows used by the picker. Keep only display fields of a tool,
 * never its raw arguments, authentication headers, approval ticket or session identity. */
internal fun shareSource(
    items: List<ChatItem>, title: String, s: L10n, trace: List<SessionTraceEvent> = emptyList(),
): Replay {
    val times = trace.associateBy { it.seq }
    val ends = trace.filter { it.kind == SessionTraceEvent.Kind.Result && it.callSeq != null }.associateBy { it.callSeq }
    var round = 0
    var start: Long? = null
    var elapsed = 0L
    fun time(at: Long?): Long {
        if (at != null && at > 0) {
            if (start == null) start = at
            elapsed = maxOf(elapsed, at - checkNotNull(start))
        }
        return elapsed
    }
    val rows = items.mapNotNull { item ->
        when (item) {
            is UserChatItem -> {
                val files = item.files.take(20).map {
                    redactShare((it.name ?: s.pluginsFile).substringAfterLast('/').substringAfterLast('\\')).limit(200)
                }
                val text = redactShare(item.text).limit(400_000)
                if (text.isBlank() && item.images.isEmpty() && files.isEmpty()) return@mapNotNull null
                round++
                val refs = item.images.take(20)
                ReplayEntry("user", time(item.time), text, files, round = round, messageKey = item.key,
                    references = refs, imageCount = refs.size)
            }
            is AssistantChatItem -> {
                val seq = item.seq ?: return@mapNotNull null
                if (item.streaming) return@mapNotNull null
                val source = item.text.trimEnd()
                val text = redactShare(source).limit(400_000)
                val summary = chatReplyPlainText(source, s)
                val plain = if (summary == source) null else redactShare(summary).limit(400_000).takeIf { it != text }
                val thought = redactShare(item.reasoning.trim()).limit(400_000).ifEmpty { null }
                if (text.isBlank() && thought == null && !item.interrupted) return@mapNotNull null
                val span = times[seq]
                val end = item.time ?: span?.time
                val begin = span?.firstToken?.takeIf { end != null && it in 1..end } ?: end
                ReplayEntry("reply", time(begin), text, duration = if (begin != null && end != null) end - begin else null,
                    thinking = thought, interrupted = item.interrupted, plain = plain,
                    model = (item.model ?: span?.model)?.let { redactShare(it).limit(80) },
                    messageKey = item.key.takeIf { text.isNotBlank() }, round = round, step = item.step ?: span?.step,
                    turn = (item.turn ?: span?.turn)?.takeIf { it > 0 } ?: -round)
            }
            is ToolChatItem -> {
                val seq = item.callSeq ?: item.seq ?: return@mapNotNull null
                if (item.status == ToolStatus.STREAMING) return@mapNotNull null
                val span = times[seq]
                val end = ends[seq]?.takeIf { it.callId == item.callId }
                val status = when (item.status) {
                    ToolStatus.SUCCEEDED -> "ok"
                    ToolStatus.FAILED -> "failed"
                    ToolStatus.DENIED -> "denied"
                    else -> "cancelled"
                }
                val args = if (item.arguments.length <= 128 * 1024) runCatching {
                    scrubArgument(Json.parseToJsonElement(item.arguments)) as? JsonObject
                }.getOrNull() else null
                val summary = listOf("command", "path", "file_path", "query", "pattern", "description")
                    .firstNotNullOfOrNull { args?.str(it) }?.let { redactShare(it).limit(2000) }.orEmpty()
                val name = redactShare(item.name).limit(200)
                val (content, omitted) = redactShare(item.resultText).cutForShare(2400)
                val output = content.ifEmpty { null }
                ReplayEntry("tool", time(span?.time), listOfNotNull(name, summary, status, output).joinToString("\n"),
                    duration = if (span != null && end != null) (end.time - span.time).coerceAtLeast(0) else null,
                    name = name, summary = summary, status = status, result = output, omitted = omitted, arguments = args,
                    round = round, turn = span?.turn?.takeIf { it > 0 } ?: -round)
            }
            is NoticeChatItem -> {
                if (item.kind !in setOf("error", "aborted")) return@mapNotNull null
                ReplayEntry("notice", time(times[item.seq]?.time), redactShare(item.text).limit(400_000),
                    noticeKind = item.kind, round = round)
            }
            else -> null
        }
    }
    return Replay(redactShare(title).lineSequence().first().limit(120).ifBlank { s.pluginsChat },
        start?.let(Instant::ofEpochMilli) ?: Instant.now(), rows, include = SharePrivacy())
}

internal fun Replay.initialMessages(replyKey: String?): Set<String> {
    val answer = entries.indexOfLast { it.type == "reply" && it.messageKey != null &&
        (replyKey == null || it.messageKey == replyKey) }
    if (answer == -1) return emptySet()
    val prompt = entries.subList(0, answer).lastOrNull { it.type == "user" && it.messageKey != null }
    return setOfNotNull(prompt?.messageKey, entries[answer].messageKey)
}

/** Null means whole. A selected prompt alone never discloses its tools, reply or thinking.
 * The same projection drives the counts, preview, local file, image, text and hosted bytes. */
internal fun Replay.selectMessages(keys: Set<String>?, privacy: SharePrivacy): Replay {
    val selected = entries.filter { it.messageKey != null && (keys == null || it.messageKey in keys) }
    val turns = selected.filter { it.type == "reply" }.mapTo(hashSetOf()) { it.turn }
    val rounds = selected.mapTo(hashSetOf()) { it.round }
    val total = entries.lastOrNull()?.round ?: 0
    val rows = entries.mapNotNull { row ->
        when (row.type) {
            "user" -> if (keys != null && row.messageKey !in keys) null
                else if (privacy.images) row else row.copy(pictures = emptyList(), references = emptyList(), imageCount = 0)
            "reply" -> if (keys != null && row.messageKey !in keys) null
                else if (privacy.thinking) row else if (row.text.isBlank() && !row.interrupted) null else row.copy(thinking = null)
            "tool" -> row.takeIf { privacy.tools && (keys == null || row.turn in turns) }
            "notice" -> row.takeIf { keys == null || row.round in rounds }
            else -> null
        }
    }
    val range = if (keys == null || total == 0 || rounds.isEmpty() || 0 in rounds) null else
        ReplayRange(rounds.min().toLong(), rounds.max().toLong(), total.toLong())
    val offset = rows.firstOrNull()?.time ?: 0
    return Replay(title, start.plusMillis(offset), if (offset == 0L) rows else rows.map { it.copy(time = it.time - offset) },
        model = rows.lastOrNull { it.model != null }?.model, range = range, include = privacy)
}
