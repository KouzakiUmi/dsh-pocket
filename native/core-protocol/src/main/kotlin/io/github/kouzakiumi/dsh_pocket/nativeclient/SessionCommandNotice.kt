package io.github.kouzakiumi.dsh_pocket.nativeclient

/** Only a local, connection-bound operation can offer an action. Wire commands never create one. */
class SessionCommandAction(val label: String, val invoke: () -> Unit)

/** Commands are a separate projection. They do not become user prompts, sharing or context input. */
data class SessionCommandNotice(
    val id: String,
    val name: String,
    val args: String? = null,
    val seq: Int? = null,
    val done: Boolean = false,
    val success: Boolean = true,
    val text: String? = null,
    val tracked: Boolean = false,
    val neutral: Boolean = false,
    val action: SessionCommandAction? = null,
) {
    val line: String get() = "/" + name + args?.trim()?.takeIf { it.isNotEmpty() }?.let { " $it" }.orEmpty()
}

internal fun SessionLogEvent.isCommandEvent() = type == "command/run" || type == "command/done"

/** DurableFold visits events in seq order. Prepending an older page rebuilds it, so an unmatched
 * result at the beginning of a page needs no placeholder until its run is actually loaded. */
internal class SessionCommandFold {
    private val rows = linkedMapOf<String, SessionCommandNotice>()
    private var cached: List<SessionCommandNotice>? = emptyList()

    fun append(event: SessionLogEvent) {
        val id = jStr(event.data, "commandId")?.takeIf { it.isNotBlank() } ?: return
        val previous = rows[id]
        when (event.type) {
            "command/run" -> {
                val name = jStr(event.data, "name") ?: previous?.name ?: return
                rows.remove(id)
                rows[id] = SessionCommandNotice(id, name, jStr(event.data, "args"), event.seq)
            }
            "command/done" -> {
                val run = previous ?: return
                rows[id] = run.copy(done = true, success = jStr(event.data, "kind") == "success",
                    text = jStr(event.data, "text") ?: run.text)
            }
            else -> return
        }
        cached = null
    }

    fun snapshot(): List<SessionCommandNotice> = cached ?: rows.values.toList().also { cached = it }
}
