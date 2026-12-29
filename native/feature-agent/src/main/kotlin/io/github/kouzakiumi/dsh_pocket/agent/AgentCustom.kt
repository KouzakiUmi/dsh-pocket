package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

internal val copilotPreset = "GitHub Copilot" to "copilot --acp --stdio"

internal val customAgentPresets = listOf(
    "TRAE CLI" to "traecli acp serve",
    "WorkBuddy Code CLI" to "codebuddy --acp",
    "WorkBuddy Code IDE 5+" to "buddy --acp",
    "Qoder CLI" to "qodercli --acp",
    "MiniMax Code" to "mcode acp",
    "Kiro CLI" to "kiro-cli acp",
    "Devin" to "devin acp",
    "Perch" to "perch acp",
    "Kimi" to "kimi acp",
    copilotPreset,
    "Cursor" to "cursor-agent acp",
    "Cline" to "cline --acp",
    "Kilo Code" to "kilo acp",
    "Mistral Vibe" to "vibe-acp",
    "Goose" to "goose acp",
)

private val copilotWords = agentWords(copilotPreset.second)

// Hosts keep their original argv. Older Pocket builds omitted the default stdio transport.
internal fun isCopilotPreset(words: List<String>) =
    words == copilotWords || words == listOf("copilot", "--acp")

/** ACP passes an executable and an argument vector directly to the Host. Backslashes
 * in Windows paths are literal and adjacent quoted fragments are one argument. */
internal fun agentWords(line: String): List<String> = buildList {
    val word = StringBuilder()
    var quote: Char? = null
    var started = false
    for (c in line) when {
        quote != null -> if (quote == c) quote = null else word.append(c)
        c == '"' || c == '\'' -> { quote = c; started = true }
        c.isWhitespace() -> if (started) {
            add(word.toString())
            word.clear()
            started = false
        }
        else -> { word.append(c); started = true }
    }
    if (started) add(word.toString())
}

internal fun agentCommand(words: List<String>) = words.joinToString(" ") { word ->
    when {
        word.isNotEmpty() && word.none { it.isWhitespace() || it == '"' || it == '\'' } -> word
        '"' !in word -> "\"$word\""
        else -> "'" + word.replace("'", "'\"'\"'") + "'"
    }
}

/** Rows and snapshots deliberately have identity equality. An old action cannot bind to
 * an identical command recovered after a refresh or a replacement login. */
internal class CustomAgent(val id: String, val label: String, val command: String, val args: List<String>) {
    companion object {
        fun read(raw: JsonElement?): CustomAgent {
            val obj = checkNotNull(raw as? JsonObject)
            fun text(item: JsonElement?) = checkNotNull((item as? JsonPrimitive)?.takeIf { it.isString }?.content)
                .also { check('\u0000' !in it) }
            val id = text(obj["id"])
            check(id.startsWith("acp:custom-") && id.length in 12..128)
            val label = text(obj["label"])
            val command = text(obj["command"])
            check(label.isNotBlank() && command.isNotBlank())
            return CustomAgent(id, label, command, checkNotNull(obj["args"] as? JsonArray).map(::text))
        }
    }
}

internal class CustomAgentList(val entries: List<CustomAgent>) {
    fun owns(row: CustomAgent) = entries.singleOrNull { it.id == row.id } === row
}

internal class CustomAgentStore(private val channel: AgentChannel, private val active: () -> Boolean) {
    private var shown: CustomAgentList? = null
    private var revision = 0

    fun owns(list: CustomAgentList) = active() && list === shown

    suspend fun list(): CustomAgentList {
        currentCoroutineContext().ensureActive()
        check(active())
        val read = ++revision
        shown = null
        val raw = channel.request("custom-agents", JsonObject(emptyMap())) as? JsonObject
        currentCoroutineContext().ensureActive()
        check(active() && read == revision)
        val rows = checkNotNull(raw?.get("agents") as? JsonArray).map { CustomAgent.read(it) }
        check(rows.map { it.id }.distinct().size == rows.size)
        return CustomAgentList(rows).also { shown = it }
    }

    suspend fun add(list: CustomAgentList, name: String, words: List<String>) {
        val title = name.trim()
        require(title.isNotBlank() && !words.firstOrNull().isNullOrBlank())
        require('\u0000' !in title && words.none { '\u0000' in it })
        val payload = buildJsonObject {
            putJsonObject("agent") {
                put("label", title)
                put("command", words.first())
                put("args", JsonArray(words.drop(1).map { JsonPrimitive(it) }))
            }
        }
        currentCoroutineContext().ensureActive()
        check(owns(list))
        val response = channel.request("custom-agent-add", payload)
        currentCoroutineContext().ensureActive()
        check(owns(list))
        val saved = CustomAgent.read(response)
        check(saved.command == words.first() && saved.args == words.drop(1) && saved.label == title.take(128))
        shown = null
    }

    suspend fun remove(list: CustomAgentList, row: CustomAgent) {
        currentCoroutineContext().ensureActive()
        check(owns(list) && list.owns(row))
        val response = channel.request("custom-agent-remove", buildJsonObject { put("backend", row.id) })
        currentCoroutineContext().ensureActive()
        check(owns(list) && response is JsonObject)
        shown = null
    }
}
