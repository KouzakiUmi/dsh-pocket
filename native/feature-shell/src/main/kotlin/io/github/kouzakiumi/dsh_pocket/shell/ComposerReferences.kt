package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private const val stops = "，。；：！？、…（）【】《》「」『』“”‘’,;!?"
private val quoted = Regex("""(?:^|[\s($stops])(@"([^"]*))$""")
private val plain = Regex("""(?:^|[\s($stops])(@([^\s"$stops]*))$""")
private val sessionRef = Regex("""@\[((?:\\.|[^\\\]\n])*)\]\(dsh-session:[A-Za-z0-9_-]+\)""")

internal data class ReferenceQuery(val start: Int, val end: Int, val text: String, val quoted: Boolean) {
    val pathOnly get() = quoted || '/' in text
}

internal fun referenceQuery(text: String, caret: Int): ReferenceQuery? {
    if (caret !in 1..text.length) return null
    val line = text.substring(text.lastIndexOf('\n', caret - 1) + 1, caret)
    if ('@' !in line) return null
    val match = quoted.find(line) ?: plain.find(line) ?: return null
    val raw = match.groupValues[1]
    if (sessionRef.matches(raw)) return null
    return ReferenceQuery(caret - raw.length, caret, match.groupValues[2], raw.startsWith("@\""))
}

internal fun fileReference(path: String, folder: Boolean, quote: Boolean): String? {
    if (path.isBlank() || path.any { it == '"' || it.isISOControl() }) return null
    val value = if (folder) path.trimEnd('/') + "/" else path
    if (!quote && value.none { it.isWhitespace() || it in stops }) return "@$value"
    return "@\"" + value + if (folder) "" else "\""
}

internal fun conversationReference(id: String, title: String): String {
    val code = Base64.getUrlEncoder().withoutPadding().encodeToString(JsonPrimitive(id).toString().toByteArray())
    val label = title.replace("\\", "\\\\").replace("]", "\\]")
    return "@[$label](dsh-session:$code)"
}

internal fun referenceScore(title: String, query: String): Double? {
    if (query.isEmpty()) return 0.0
    val t = title.lowercase()
    val q = query.lowercase()
    val at = t.indexOf(q)
    if (at == 0) return 1000.0 - t.length
    if (at > 0) return (if (t[at - 1].isWhitespace() || t[at - 1] in "/_-.") 800 else 600) - at - t.length / 100.0
    var pos = 0
    for (ch in q) {
        pos = t.indexOf(ch, pos) + 1
        if (pos == 0) return null
    }
    return 300 - (pos - q.length) - t.length / 100.0
}

internal enum class ReferenceKind(val glyph: Int) {
    File(0xe08f), Folder(0xe089), Conversation(0xe0ca), Child(0xe0a3), Command(0xe04d)
}

internal data class Candidate(
    val key: String, val kind: ReferenceKind, val label: String, val wire: String,
    val detail: String? = null, val score: Double = 0.0, val time: Long = 0,
)

internal data class CandidateSection(val heading: String?, val items: List<Candidate>)
private const val recentKey = "mention_recents_v1"
private const val sessionEndpoint = "sessionReferenceResolver/candidates"
private const val fileEndpoint = "fileReferences/list"
private fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.referenceFlag(key: String) = (get(key) as? JsonPrimitive)?.booleanOrNull == true

private fun PrefsStore.recentEntries() = runCatching {
    (Json.parseToJsonElement(string(recentKey) ?: "[]") as? JsonArray).orEmpty()
        .filterIsInstance<JsonObject>().filter { it.str("key") != null && it.str("mention") != null }.take(12)
}.getOrDefault(emptyList())

internal fun PrefsStore.rememberReference(item: Candidate, session: String?, cwd: String?) {
    val row = buildJsonObject {
        put("key", item.key)
        put("mention", item.wire)
        if (item.key.startsWith("f:") && cwd != null) put("cwd", cwd)
        val id = if (item.key.startsWith("s:")) item.key.drop(2) else session
        if (id != null) put("sessionId", id)
    }
    val rows = listOf(row) + recentEntries().filterNot { it.str("key") == item.key }.take(11)
    putString(recentKey, JsonArray(rows).toString())
}

internal fun DshCarrier.supportsReferences() = allowsEndpoint(fileEndpoint) && allowsEndpoint(sessionEndpoint)

private suspend fun DshCarrier.lookup(endpoint: String, id: String, query: String): List<JsonObject> {
    return try {
        val result = call(endpoint, buildJsonObject { put("agentId", id); put("query", query) })
        ((result as? DshRpcResult.Ok)?.value as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    } catch (cancel: CancellationException) { throw cancel }
    catch (_: Exception) { emptyList() }
}

internal class ReferenceSource(private val host: DshCarrier, private val session: String?, private val prefs: PrefsStore) {
    private var base: List<JsonObject>? = null

    suspend fun query(q: ReferenceQuery, sessions: List<SessionSummary>, visible: Set<String>, s: L10n): List<CandidateSection> =
        coroutineScope {
            if (!host.supportsReferences()) return@coroutineScope emptyList()
            val byId = sessions.associateBy { it.sessionId }
            val cwd = byId[session]?.cwd
            val recent = withContext(Dispatchers.IO) { prefs.recentEntries() }
            val keys = recent.mapNotNull { it.str("key") }
            fun rank(item: Candidate) = keys.indexOf(item.key).takeIf { it >= 0 } ?: Int.MAX_VALUE
            val order = compareBy<Candidate> { rank(it) }.thenByDescending { it.score }.thenByDescending { it.time }
            val fileRows = async { if (session == null) emptyList() else host.lookup(fileEndpoint, session, q.text) }
            val typed = async {
                if (session == null || q.pathOnly || q.text.isBlank()) emptyList()
                else host.lookup(sessionEndpoint, session, q.text)
            }
            if (session != null && !q.pathOnly && base == null) base = host.lookup(sessionEndpoint, session, "")
            val files = fileRows.await().mapNotNull { row ->
                val path = row.str("path") ?: return@mapNotNull null
                val folder = row.str("kind") == "directory"
                val wire = fileReference(path, folder, q.quoted) ?: return@mapNotNull null
                val name = path.trimEnd('/').substringAfterLast('/')
                Candidate("f:$path", if (folder) ReferenceKind.Folder else ReferenceKind.File,
                    if (folder) "$name/" else name, wire,
                    path.substringBeforeLast('/', "").takeIf { it.isNotBlank() && '/' !in q.text })
            }.sortedBy(::rank)
            val now = Instant.now().toEpochMilli()
            fun age(time: Long): String {
                val minutes = (now - time) / 60000
                val days = minutes / 1440
                return when {
                    minutes < 1 -> s.chatJustNow
                    minutes < 60 -> s.chatMentionAgeMinutes(minutes)
                    days == 0L -> s.chatMentionAgeHours(minutes / 60)
                    days < 30 -> s.chatMentionAgeDays(days)
                    days < 365 -> s.chatMentionAgeMonths(days / 30)
                    else -> s.chatMentionAgeYears(days / 365)
                }
            }
            val candidates = if (q.pathOnly) emptyList() else if (session == null) {
                sessions.filter { it.sessionId in visible && !it.isSubagent && !it.blank }.mapNotNull {
                    val title = it.title?.takeIf(String::isNotBlank) ?: it.sessionId
                    val time = it.updatedAt.toEpochMilli()
                    Candidate("s:" + it.sessionId, ReferenceKind.Conversation, title,
                        conversationReference(it.sessionId, title), age(time), referenceScore(title, q.text) ?: return@mapNotNull null, time)
                }
            } else {
                val hits = typed.await()
                val matched = hits.mapNotNull { it.str("sessionId") }.toSet()
                (base.orEmpty() + hits).distinctBy { it.str("sessionId") }.mapNotNull { row ->
                    val id = row.str("sessionId")?.takeIf { it.isNotBlank() && it != session } ?: return@mapNotNull null
                    val summary = byId[id]
                    val child = summary?.isSubagent == true && summary.parentSessionId == session
                    if (!child && (summary?.isSubagent == true || id !in visible)) return@mapNotNull null
                    val title = row.str("displayTitle") ?: row.str("label") ?: id
                    val wire = row.str("mention")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                    val score = referenceScore(title, q.text) ?: if (id in matched) 100.0 else return@mapNotNull null
                    val time = summary?.updatedAt?.toEpochMilli() ?: (row["createdAt"] as? JsonPrimitive)?.longOrNull ?: 0L
                    val place = row.str("cwd")?.substringAfterLast('/')?.takeUnless { row.referenceFlag("sameWorkspace") || it.isBlank() }
                    Candidate("s:$id", if (child) ReferenceKind.Child else ReferenceKind.Conversation, title, wire,
                        listOfNotNull(place, age(time)).joinToString(" · "), score, time)
                }
            }.sortedWith(order)
            val (children, chats) = candidates.partition { it.kind == ReferenceKind.Child }
            val bare = q.text.isEmpty() && !q.pathOnly
            val all = (files + candidates).associateBy { it.key }
            val first = if (bare) recent.mapNotNull {
                val id = it.str("key") ?: return@mapNotNull null
                if (id.startsWith("f:") && it.str("cwd") != cwd) null else all[id]
            }.take(3) else emptyList()
            fun rest(rows: List<Candidate>, max: Int) = if (bare) rows.filterNot { it in first }.take(max) else rows
            listOf(CandidateSection(s.chatRecent, first), CandidateSection(s.chatFile, rest(files, 5)),
                CandidateSection(s.chatSubagent, rest(children, 4)), CandidateSection(s.chatChat, rest(chats, 8).take(20)))
                .filter { it.items.isNotEmpty() }
        }
}
