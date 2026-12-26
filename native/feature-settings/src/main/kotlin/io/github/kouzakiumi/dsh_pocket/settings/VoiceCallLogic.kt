package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import kotlinx.serialization.json.*

internal enum class CallPhase { Starting, Listening, Hearing, Thinking, Speaking, Ended }
internal enum class CallEnd { HungUp, Permission, Microphone, NoRecognizer, Background, Failed }
internal enum class OverWords { Agreement, Stop, Speech }

internal data class CallChoices(
    val bargeIn: Boolean = true, val spoken: Boolean = true, val speaker: Boolean = true,
    val cue: Boolean = true, val background: Boolean = true, val pause: String = "normal",
    val visual: String = "glass", val backdrop: String = "sea", val image: String = "",
    val showInChatHeader: Boolean = false,
) {
    val confirmMs get() = 1600L + when (pause) { "quick" -> 0L; "patient" -> 1000L; else -> 400L }

    companion object {
        fun parse(raw: String?): CallChoices {
            val json = raw?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                ?: return CallChoices()
            fun enabled(key: String) = json[key] != JsonPrimitive(false)
            val pause = json["pause"].presetString()
            val visual = json["visual"].presetString()
            return CallChoices(enabled("bargeIn"), enabled("spoken"), enabled("speaker"), enabled("cue"),
                enabled("background"), if (pause == "quick" || pause == "patient") pause else "normal",
                if (visual == "ring" || visual == "mono") visual else "glass",
                if (json["backdrop"].presetString() == "image") "image" else "sea",
                json["image"].presetString().orEmpty(), json["showInChatHeader"] == JsonPrimitive(true))
        }
    }
}

internal data class CallTurn(val you: String, val answer: String = "", val cut: Boolean = false)

private val agreement = listOf("嗯哼", "嗯", "哦", "噢", "喔", "啊", "呃", "对", "是的", "是", "好的", "好", "行",
    "明白", "了解", "可以", "没错", "mhm", "mmhmm", "uhhuh", "okay", "ok", "yeah", "yes", "yep", "right", "sure", "gotit", "isee")
private val stopWords = setOf("停", "停下", "停一下", "先停", "先停一下", "等一下", "等等", "等会", "等会儿",
    "别说了", "不用说了", "打住", "好了好了", "stop", "wait", "holdon")
private val noise = Regex("""[^\p{L}\p{N}]""")

internal fun overWords(text: String): OverWords {
    val words = noise.replace(text.lowercase(), "")
    if (words in stopWords) return OverWords.Stop
    var index = 0
    while (index < words.length) {
        val match = agreement.firstOrNull { words.startsWith(it, index) } ?: return OverWords.Speech
        index += match.length
    }
    return OverWords.Agreement
}

internal fun callPrompt(s: L10n, heard: String, spokenHint: Boolean, cut: String?): String {
    fun note(text: String) = "<dsh-note>" + text.replace("</dsh-note>", "<\\/dsh-note>") + "</dsh-note>"
    return buildList {
        if (spokenHint) add(note(s.speechCallHint))
        if (cut != null) {
            val last = if (cut.length <= 30) cut else "…" + cut.takeLast(30).trimStart { it.isLowSurrogate() }
            add(note(if (last.isBlank()) s.speechCallCutEarly else s.speechCallCutNote(last)))
        }
        add(heard)
    }.joinToString("\n")
}

/** Each send follows only assistant steps that were absent at dispatch. A replacement can be
 * shorter, including an authoritative empty final answer. A skipped turn cannot restart playback. */
internal class CallReplyTracker(items: List<ChatItem>, running: Boolean) {
    private val before = items.filterIsInstance<AssistantChatItem>().mapTo(hashSetOf()) { it.key }
    var sawRunning = running
        private set
    var done = false
        private set

    fun update(items: List<ChatItem>, running: Boolean): String {
        check(!done)
        sawRunning = sawRunning || running
        val steps = items.filterIsInstance<AssistantChatItem>().filter { it.key !in before }
        done = !running && (sawRunning || steps.any { !it.streaming })
        return steps.map { it.text.trim() }.filter { it.isNotBlank() }.joinToString("\n")
    }
}

/** Never upload an unfinished Markdown construct or a partial secret. Re-filter the entire
 * answer on each completed sentence so fenced text stays excluded across incremental frames. */
internal fun speakableReply(text: String, done: Boolean): String {
    if (done) return spokenText(text)
    val end = text.indexOfLast { it in "。！？\n" }.coerceAtLeast(
        Regex("""[.!?](?=\s)""").findAll(text).lastOrNull()?.range?.last ?: -1)
    return if (end < 0) "" else spokenText(text.substring(0, end + 1))
}

internal fun callRecognizerOrder(mode: String) = when (mode) {
    "engine" -> listOf("engine", "deepseek")
    "cloud" -> listOf("cloud", "deepseek", "engine")
    "deepseek", "system", "auto" -> listOf("deepseek", "engine")
    else -> emptyList()
}
