import io.flutter.plugin.common.StandardMethodCodec
import io.github.kouzakiumi.dsh_pocket.nativeclient.HistoryPage
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionFollow
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionLogEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionRows
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionSync
import java.nio.ByteBuffer
import java.util.Base64
import org.json.JSONObject

/** A single offline fixture, one sync or page response followed by a rows response per frame. */
object SessionSyncReplay {
    @JvmStatic
    fun main(args: Array<String>) {
        val follow = SessionFollow(args.single())
        var epoch: SessionFollow.Epoch? = null
        var cursor = -1
        System.`in`.bufferedReader(Charsets.UTF_8).forEachLine { line ->
            val frame = JSONObject(line)
            if (frame.getString("type") == "scrollback") {
                val before = checkNotNull(follow.transcript.oldestSeq)
                val page = history(frame)
                check(page.events.withIndex().all { (i, e) -> e.seq == before - page.events.size + i })
                follow.transcript.prependHistory(page)
                check(follow.transcript.cursor == cursor)
                publish(StandardMethodCodec.INSTANCE.encodeSuccessEnvelope(
                    SessionSync.history(page) + mapOf(
                        "generation" to 1, "registration" to 1, "session" to args.single(), "beforeSeq" to before,
                    ),
                ))
                publishRows(follow, args.single())
                return@forEachLine
            }
            val result = when (frame.getString("type")) {
                "snapshot" -> follow.begin().also { epoch = it }.accept(frame)
                "history" -> {
                    val request = checkNotNull(epoch?.history) { "history without a gap" }
                    checkNotNull(epoch).repair(request, history(frame))
                }
                else -> checkNotNull(epoch).accept(frame)
            }
            if (result == SessionFollow.Result.HISTORY) {
                publish(StandardMethodCodec.INSTANCE.encodeErrorEnvelope("awaiting_snapshot", null, null))
            } else {
                check(result == SessionFollow.Result.APPLIED || result == SessionFollow.Result.DUPLICATE) {
                    "unexpected follow result: $result"
                }
                val sync = checkNotNull(follow.sync.read(cursor, follow.transcript, follow.revision, follow.ready))
                cursor = sync.getValue("cursor") as Int
                publish(StandardMethodCodec.INSTANCE.encodeSuccessEnvelope(
                    sync + mapOf("generation" to 1, "registration" to 1),
                ))
            }
            publishRows(follow, args.single())
        }
    }

    private fun history(frame: JSONObject): HistoryPage {
        val records = frame.getJSONArray("records")
        val events = (0 until records.length()).map { index ->
            SessionLogEvent.fromJson(records.getJSONObject(index).getJSONObject("event"))
        }
        return HistoryPage(events, frame.optBoolean("hasMore"))
    }

    private fun publishRows(follow: SessionFollow, session: String) {
        val rows = checkNotNull(
            SessionRows.snapshot(1, session, follow.transcript, follow.revision ?: 0, follow.ready),
        ) { "row projection failed" }
        publish(StandardMethodCodec.INSTANCE.encodeSuccessEnvelope(rows + ("registration" to 1)))
    }

    private fun publish(envelope: ByteBuffer) {
        val bytes = ByteArray(envelope.position())
        envelope.flip()
        envelope.get(bytes)
        println(Base64.getEncoder().encodeToString(bytes))
    }
}
