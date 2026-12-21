import io.flutter.plugin.common.StandardMethodCodec
import io.github.kouzakiumi.dsh_pocket.nativeui.NativeDiffPayload
import io.github.kouzakiumi.dsh_pocket.nativeui.NativeDiffRows
import java.nio.ByteBuffer
import java.util.Base64

/** Decode the synthetic change card exactly as the Android view receives it. */
object NativeDiffReplay {
    @JvmStatic
    fun main(args: Array<String>) {
        fun decode(value: String) =
            StandardMethodCodec.INSTANCE.decodeMethodCall(ByteBuffer.wrap(Base64.getDecoder().decode(value)))
        val call = decode(args.first())
        check(call.method == "render")
        val page = checkNotNull(NativeDiffPayload.parse(call.arguments))
        val selected = page.files[page.index]
        val stream = NativeDiffRows(page.index, 0)
        args.drop(1).forEach { encoded ->
            val batch = decode(encoded)
            check(batch.method == "rows" && stream.append(batch.arguments))
        }
        check(stream.complete)
        val rows = stream.rows.map { listOf(it.kind, it.text, it.oldNo, it.newNo) }
        val reply = StandardMethodCodec.INSTANCE.encodeSuccessEnvelope(
            listOf(selected.name, selected.complete, page.wrap, page.colors.getValue("surface"), rows),
        )
        val output = ByteArray(reply.position())
        reply.flip()
        reply.get(output)
        println(Base64.getEncoder().encodeToString(output))
    }
}
