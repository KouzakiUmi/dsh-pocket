package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import java.util.Calendar
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

internal enum class ActivityPhase { Waiting, Thinking, Writing, Retry, RateLimit, Compaction }
internal data class ActivityCopy(
    val phase: ActivityPhase,
    val narration: String?,
    val first: Boolean,
    val tools: Int,
    val after: ToolChatItem?,
)

private val sentenceEnd = Regex("""[。．!?！？;；]|\.(?=\s|$|[A-Z][a-z])""")
private val controls = Regex("""[\x00-\x1F\x7F]""")
private val trailing = Regex("""[。．.!！,，、;；]+$""")

internal fun activityNarration(text: String): String? {
    val last = text.lastIndexOf("\n⏵")
    if (last < 0 && !text.startsWith('⏵')) return null
    val start = last + 2
    val end = text.indexOfAny(charArrayOf('\n', '⏵'), start).takeIf { it >= 0 } ?: text.length
    var line = controls.replace(text.substring(start, end), "").trim()
    sentenceEnd.find(line)?.let { line = line.take(it.range.last + 1) }
    var width = 0
    var offset = 0
    while (offset < line.length) {
        val code = line.codePointAt(offset)
        width += when (code) {
            in 0x1100..0x115F, in 0x2E80..0xA4CF, in 0xAC00..0xD7A3, in 0xF900..0xFAFF,
            in 0xFE30..0xFE4F, in 0xFF00..0xFF60, in 0xFFE0..0xFFE6,
            in 0x1F000..0x1FAFF, in 0x20000..0x3FFFD -> 2
            else -> 1
        }
        if (width > 80) {
            val head = line.take(offset)
            val soft = head.lastIndexOfAny(" ，、,;；".toCharArray())
            line = if (soft > 0) head.take(soft) else head
            break
        }
        offset += Character.charCount(code)
    }
    return trailing.replace(line, "").trim().ifEmpty { null }
}

internal fun activityCopy(items: List<ChatItem>, phase: ActivityPhase): ActivityCopy {
    var tools = 0
    var models = 0
    var latest: String? = null
    var after: ToolChatItem? = null
    var lastFinished = false
    for (index in items.lastIndex downTo 0) {
        when (val item = items[index]) {
            is UserChatItem -> break
            is AssistantChatItem -> {
                if (latest == null && item.text.isNotBlank()) latest = item.text
                models++
                if (!item.streaming) lastFinished = true
            }
            is ToolChatItem -> if (item.status == ToolStatus.SUCCEEDED || item.status == ToolStatus.FAILED) {
                if (!lastFinished) after = item
                lastFinished = true
                tools++
            }
            else -> Unit
        }
    }
    return ActivityCopy(phase, latest?.let(::activityNarration), models <= 1 && tools == 0, tools, after)
}

// Same 32-bit overflow and unsigned shifts as activity_copy.dart, including on 64-bit Android.
internal fun mixActivitySlot(seed: Long, slot: Long): Long {
    var h = (seed.toInt() * 0x9E3779B1.toInt()) xor (slot.toInt() * 0x85EBCA6B.toInt())
    h = (h xor (h ushr 15)) * 0x2545F491
    h = (h xor (h ushr 13)) * 0x9E3779B1.toInt()
    return (h xor (h ushr 16)).toLong() and 0xFFFFFFFFL
}

internal fun rotateActivity(seed: Long, slot: Long, pool: (Long) -> List<String>): String {
    fun plain(k: Long, lines: List<String> = pool(k).distinct()): String {
        val hash = if (lines.size <= 2) mixActivitySlot(seed, 0) + k else mixActivitySlot(seed, k)
        return lines[(hash % lines.size).toInt()]
    }
    val lines = pool(slot).distinct()
    if (slot % 2 == 0L || lines.size <= 2) return plain(slot, lines)
    val previous = plain(slot - 1)
    val next = plain(slot + 1)
    val start = (mixActivitySlot(seed, slot) % lines.size).toInt()
    for (i in lines.indices) {
        val candidate = lines[(start + i) % lines.size]
        if (candidate != previous && candidate != next) return candidate
    }
    return lines[start]
}

private val testCommand = Regex("""\b(flutter test|dart test|npm (run )?test|pnpm (run )?test|yarn test|pytest|go test|cargo test|jest|vitest|gradlew? test|mvn test)\b""")
private val installCommand = Regex("""\b(npm (i|install|ci)|pnpm (i|install|add)|yarn (install|add)|pip3? install|flutter pub get|dart pub get|cargo fetch|apt(-get)? install)\b""")
private val gitCommit = Regex("""\bgit\s+commit\b""")
private val gitPush = Regex("""\bgit\s+push\b""")

private fun ActivityPhrases.afterTool(copy: ActivityCopy): List<String>? {
    val tool = copy.after ?: return null
    val command = if (tool.name in setOf("bash", "shell", "exec_command")) {
        val params = try { Json.parseToJsonElement(tool.arguments) as? JsonObject }
        catch (_: IllegalArgumentException) { null }
        (params?.get("command") ?: params?.get("cmd")).presetString().orEmpty()
    } else ""
    val test = testCommand.containsMatchIn(command)
    return when {
        tool.status == ToolStatus.FAILED -> if (test) testFailPhrases else failPhrases
        test -> testPassPhrases
        gitPush.containsMatchIn(command) -> gitPushPhrases
        gitCommit.containsMatchIn(command) -> gitCommitPhrases
        installCommand.containsMatchIn(command) -> installPhrases
        copy.tools == 5 -> listOf(s.activityMilestoneFive)
        copy.tools == 10 -> listOf(s.activityMilestoneTen)
        copy.tools == 20 -> listOf(s.activityMilestoneTwenty)
        copy.tools == 50 -> listOf(s.activityMilestoneFifty)
        else -> null
    }
}

internal const val ActivityWindow = 4000L

internal fun ActivityPhrases.line(copy: ActivityCopy, turn: Long?, step: Long?, now: Long, skew: Long = 0): String {
    copy.narration?.let { return it }
    val start = step ?: turn
    val elapsed = start?.let { (now - it).coerceAtLeast(0) } ?: 0L
    val slot = elapsed / ActivityWindow
    // Elapsed and calendar dates use the device clock. The deterministic seed uses host epochs.
    val hostTurn = turn?.minus(skew)
    val seed = (start?.minus(skew) ?: 0L) xor (hostTurn ?: 0L)
    val fixed = when (copy.phase) {
        ActivityPhase.Retry -> listOf(s.activityRetryWait, s.activityRetryBackoff, s.activityRetryKnock)
        ActivityPhase.RateLimit -> listOf(s.activityRateLimited, s.activityRate429, s.activityRateQueue)
        ActivityPhase.Compaction -> listOf(s.activityCompactContext, s.activityCompactBag, s.activityCompactSpace,
            s.activityCompactMemory, s.activityCompactChats)
        else -> null
    }
    if (fixed != null) return rotateActivity(seed, slot) { fixed }
    val rare = copy.first && hostTurn != null && mixActivitySlot(hostTurn, 0x5EED) % 150 == 0L
    fun local(k: Long) = Calendar.getInstance().apply { timeInMillis = now - elapsed + k * ActivityWindow }
    fun opening(): List<String>? {
        afterTool(copy)?.let { return it }
        if (!copy.first) return null
        val date = local(0)
        holiday(date)?.let { return it }
        if (rare) return rarePhrases
        val weekday = date.get(Calendar.DAY_OF_WEEK)
        return if (weekday == Calendar.SUNDAY || weekday == Calendar.SATURDAY) weekendPhrases else null
    }
    val intro = if (slot <= 1) opening() else null
    if (turn != null && !(slot == 0L && intro != null)) {
        val age = (now - turn).coerceAtLeast(0)
        if (age >= 3600000 && age % 3600000 < 8000) return s.activityReminderHours(age / 3600000)
        if (age in 1800000L..1807999L) return s.activityReminderWater
        if (age in 600000L..607999L) return s.activityReminderTenMinutes
    }
    fun tip(k: Long) = k % 3 == 1L
    val tips by lazy { universalTipPhrases + androidTipPhrases }
    if (!rare && tip(slot)) return rotateActivity(seed xor 0x71B5L, (slot - 1) / 3) { tips }
    return rotateActivity(seed, slot) { k ->
        when {
            k == 0L && intro != null -> intro
            rare -> rarePhrases
            tip(k) -> tips
            copy.phase == ActivityPhase.Waiting -> waitingPhrases
            copy.phase == ActivityPhase.Writing -> writingPhrases
            k * ActivityWindow >= 300000 -> tier5
            k * ActivityWindow >= 60000 -> tier1
            k * ActivityWindow >= 30000 -> tier30
            local(k).get(Calendar.HOUR_OF_DAY) < 6 -> thinkingPhrases + nightPhrases
            else -> thinkingPhrases
        }
    }
}
