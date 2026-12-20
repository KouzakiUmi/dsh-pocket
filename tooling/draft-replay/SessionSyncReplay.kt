import io.flutter.plugin.common.StandardMethodCodec
import io.github.kouzakiumi.dsh_pocket.nativeclient.HistoryPage
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionFollow
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionLogEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionRows
import java.util.Base64
import org.json.JSONObject

/** A single offline fixture, one native sync envelope per input frame. */
object SessionSyncReplay {
    @JvmStatic
    fun main(args: Array<String>) {
        val follow = SessionFollow(args.single())
        var epoch: SessionFollow.Epoch? = null
        var cursor = -1
        System.`in`.bufferedReader(Charsets.UTF_8).forEachLine { line ->
            val frame = JSONObject(line)
            val result = when (frame.getString("type")) {
                "snapshot" -> follow.begin().also { epoch = it }.accept(frame)
                "history" -> {
                    val request = checkNotNull(epoch?.history) { "history without a gap" }
                    val records = frame.getJSONArray("records")
                    val events = (0 until records.length()).map { index ->
                        SessionLogEvent.fromJson(records.getJSONObject(index).getJSONObject("event"))
                    }
                    checkNotNull(epoch).repair(request, HistoryPage(events, frame.optBoolean("hasMore")))
                }
                else -> checkNotNull(epoch).accept(frame)
            }
            if (result == SessionFollow.Result.HISTORY) {
                publishError("awaiting_snapshot")
            } else {
                check(result == SessionFollow.Result.APPLIED || result == SessionFollow.Result.DUPLICATE) {
                    "unexpected follow result: $result"
                }
                val sync = checkNotNull(follow.sync.read(cursor, follow.transcript, follow.revision, follow.ready))
                cursor = sync.getValue("cursor") as Int
                publish(sync + mapOf("generation" to 1, "registration" to 1))
            }
            publish(checkNotNull(SessionRows.snapshot(1, args.single(), follow.transcript, follow.revision ?: 0, follow.ready)) {
                "row projection failed"
            } + mapOf("generation" to 1, "registration" to 1))
        }
    }

    private fun publishError(code: String) {
        val envelope = StandardMethodCodec.INSTANCE.encodeErrorEnvelope(code, null, null)
        val bytes = ByteArray(envelope.position())
        envelope.flip()
        envelope.get(bytes)
        println(Base64.getEncoder().encodeToString(bytes))
    }

    private fun publish(value: Map<String, Any?>) {
        val envelope = StandardMethodCodec.INSTANCE.encodeSuccessEnvelope(value)
        val bytes = ByteArray(envelope.position())
        envelope.flip()
        envelope.get(bytes)
        println(Base64.getEncoder().encodeToString(bytes))
    }
}
