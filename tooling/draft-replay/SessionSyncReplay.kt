import io.flutter.plugin.common.StandardMethodCodec
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionFollow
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
            if (frame.getString("type") == "snapshot") epoch = follow.begin()
            val result = checkNotNull(epoch).accept(frame)
            check(result == SessionFollow.Result.APPLIED || result == SessionFollow.Result.DUPLICATE)
            val sync = checkNotNull(follow.sync.read(cursor, follow.transcript, follow.revision, follow.ready))
            cursor = sync.getValue("cursor") as Int
            val envelope = StandardMethodCodec.INSTANCE.encodeSuccessEnvelope(
                sync + mapOf("generation" to 1, "registration" to 1),
            )
            val bytes = ByteArray(envelope.position())
            envelope.flip()
            envelope.get(bytes)
            println(Base64.getEncoder().encodeToString(bytes))
        }
    }
}
