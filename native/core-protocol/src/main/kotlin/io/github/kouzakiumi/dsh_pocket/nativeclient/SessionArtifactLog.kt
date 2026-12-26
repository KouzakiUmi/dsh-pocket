package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONObject

/** Only the typed fields used by the files page cross the transcript boundary. */
sealed interface SessionArtifactInput {
    val turn: Int
    data class Start(override val turn: Int) : SessionArtifactInput
    data class End(override val turn: Int, val seq: Int) : SessionArtifactInput
    class Call(
        override val turn: Int, val seq: Int, val id: String, val name: String, val arguments: String,
    ) : SessionArtifactInput
    class Result(
        override val turn: Int, val id: String, val callSeq: Int?, val operation: String?,
        val path: String?, val text: String,
    ) : SessionArtifactInput
    class Reply(override val turn: Int, val text: String) : SessionArtifactInput
    data class File(val path: String, val description: String?)
    class Presented(override val turn: Int, val files: List<File>) : SessionArtifactInput
}

internal fun UnknownEvent.declaredFiles(): SessionArtifactInput.Presented? {
    if (type != "deliverables/presented") return null
    val turn = jInt(data, "turn")?.takeIf { it > 0 } ?: return null
    if (jStr(data, "callId").isNullOrBlank()) return null
    val files = jArr(data, "files") ?: return null
    val rows = buildList {
        for (i in 0 until minOf(64, files.length())) {
            val file = files.optJSONObject(i) ?: continue
            val description = jStr(file, "description")
            if (!file.isNull("description") && description == null) continue
            val path = jStr(file, "path") ?: continue
            if (path.length <= 4096 && path.isNotBlank()) add(SessionArtifactInput.File(path, description))
        }
    }
    return SessionArtifactInput.Presented(turn, rows)
}

/**
 * Persistent tail of the already loaded event stream. Publishing a frame only copies one
 * reference. History replacement builds a new tail and never mutates a paused reader's view.
 * Resolve tool output and assistant text on demand, outside the transport queue.
 */
class SessionArtifactLog internal constructor(
    private val previous: SessionArtifactLog?,
    private val event: SessionLogEvent,
) {
    fun inputs(): List<SessionArtifactInput> {
        val collected = ArrayList<SessionArtifactInput>()
        var node: SessionArtifactLog? = this
        while (node != null) {
            val item = when (val e = node.event) {
                is TurnStartedEvent -> SessionArtifactInput.Start(e.turn)
                is TurnEndedEvent -> SessionArtifactInput.End(e.turn, e.seq)
                is AssistantMessageEvent -> SessionArtifactInput.Reply(e.turn, e.message.text)
                is ToolCallEvent -> SessionArtifactInput.Call(e.turn, e.seq, e.callId, e.name, e.arguments)
                is ToolResultEvent -> if (e.isError || e.isSurfaceReplacement) null else {
                    val meta = e.meta as? JSONObject
                    SessionArtifactInput.Result(e.turn, e.callId, e.callSeq, meta?.opt("operation") as? String,
                        meta?.opt("path") as? String, e.message.text)
                }
                is UnknownEvent -> e.declaredFiles()
                else -> null
            }
            if (item != null) collected.add(item)
            node = node.previous
        }
        collected.reverse()
        return collected
    }
}
