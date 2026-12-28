package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import kotlin.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.json.JSONObject

/** An unselected drawer row has no main chat reader. Read only its durable log at a fixed
 * projection cursor. Never activate the session, register a second follow or use the selected chat. */
internal class ShareStoredSession(
    carrier: DshCarrier, private val id: String, private val current: () -> Boolean,
) {
    private val source = object : DshCarrier by carrier {
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            currentCoroutineContext().ensureActive()
            check(endpoint in setOf("session/list", "session/projections", "session/events", "session/page", "session/attachment"))
            check(current() && carrier.allowsEndpoint(endpoint))
            val result = carrier.call(endpoint, args, timeout)
            currentCoroutineContext().ensureActive()
            check(current())
            return result
        }
    }
    private val directory = SessionDirectory.from(source)
    private var references = emptySet<ImageAttachment>()

    suspend fun image(reference: ImageAttachment): ByteArray {
        require(reference in references)
        return directory.image(id, reference)
    }

    suspend fun read(s: L10n): Replay = withContext(Dispatchers.Default) {
        require(id.isNotBlank())
        val row = directory.listSessions().single { it.sessionId == id }
        require(!row.isSubagent && !row.blank && row.projections.values["subagent"] !is JsonObject)
        val cut = requireNotNull(directory.projections(id))
        require(cut.values["subagent"] !is JsonObject && cut.asOfSeq >= 0)
        val log = ChatTranscript()
        var before: Int? = null
        var pages = 0
        var size = 0
        while (true) {
            check(pages++ < 60)
            val args = buildJsonObject {
                putJsonObject("request") {
                    putJsonObject("address") { put("kind", "session"); put("sessionId", id) }
                    put("throughSeq", cut.asOfSeq)
                    before?.let { put("beforeSeq", it) }
                    put("maxMessages", 500)
                }
            }
            val page = when (val result = source.sessionEvents(args, current = current)) {
                is DshRpcResult.Error -> throw result.error
                is DshRpcResult.Ok -> result.value as? JsonObject ?: error("Missing page")
            }
            val records = page.getValue("records").jsonArray
            val more = page.getValue("hasMore").jsonPrimitive.also { require(!it.isString) }.boolean
            val expected = before?.toLong() ?: (cut.asOfSeq + 1L)
            require(records.isNotEmpty() && records.size <= expected)
            val first = (expected - records.size).toInt()
            val events = records.mapIndexed { index, record ->
                val event = record.jsonObject.getValue("event").jsonObject
                val seq = event.getValue("seq").jsonPrimitive
                require(!seq.isString && seq.int == first + index && !event.str("type").isNullOrBlank())
                val text = event.toString()
                if (text.length > 32 * 1024 * 1024 - size) throw TooLarge()
                size += text.length
                SessionLogEvent.fromJson(JSONObject(text))
            }
            require(!more || first > 0)
            log.prependHistory(HistoryPage(events, more))
            if (!more) break
            before = first
        }
        ensureActive()
        check(current())
        val replay = shareSource(log.items, log.title ?: cut.title ?: row.title.orEmpty(), s,
            log.events.mapNotNull { it.traceInput() })
        references = replay.entries.flatMapTo(hashSetOf()) { it.references }
        replay
    }
}
