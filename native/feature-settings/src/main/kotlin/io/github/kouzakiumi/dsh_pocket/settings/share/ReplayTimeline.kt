package io.github.kouzakiumi.dsh_pocket.settings.share

/** Same milliseconds and overlap rules as 2.3.25 replay_timeline.dart and viewer.js.
 * Keep fractional milliseconds between entries so long transcripts don't accumulate drift. */
internal data class ReplayBeat(val start: Double, val think: Double, val end: Double)

internal class ReplayTimeline(rows: List<ReplayEntry>) {
    val beats: List<ReplayBeat>
    val turnEnds = mutableMapOf<Int, Double>()
    val duration: Double

    init {
        var previous = 0.0
        var priorStart = 0.0
        var priorEnd = 0.0
        var elapsed = 0.0
        beats = rows.mapIndexed { index, row ->
            val at = row.time.toDouble()
            val gap = (at - priorEnd).coerceAtLeast(0.0)
            val cap = if (row.type == "user" || row.type == "turn") 900.0 else 1600.0
            val start = maxOf(priorStart, when {
                index == 0 -> 0.0
                at < priorEnd -> priorStart + (at - previous).coerceIn(120.0, 400.0)
                else -> elapsed + minOf(cap, minOf(500.0, gap) + maxOf(0.0, gap - 500.0) * .2)
            })
            var think = 0.0
            var run = 0.0
            val original = row.duration?.toDouble()
            when (row.type) {
                "reply" -> {
                    val n = row.text.codePointCount(0, row.text.length).toDouble()
                    val m = row.thinking?.let { it.codePointCount(0, it.length).toDouble() } ?: 0.0
                    if (n + m > 0) {
                        val total = original ?: (n + m) / 80.0 * 1000
                        val thought = total * m / (n + m)
                        if (m > 0) think = thought.coerceIn(600.0, 2400.0)
                        if (n > 0) run = (total - thought).coerceIn(n * 2.0, n / 30.0 * 1000)
                            .coerceIn(300.0, 6000.0)
                    }
                }
                "tool" -> run = original?.let {
                    (minOf(it, 300.0) + maxOf(0.0, it - 300.0) * .15).coerceIn(250.0, 2500.0)
                } ?: 400.0
            }
            val beat = ReplayBeat(start, start + think, start + think + run)
            previous = at
            priorStart = start
            if (row.type != "turn") {
                priorEnd = maxOf(priorEnd, at + if (row.type == "tool" || row.type == "reply") original ?: 0.0 else 0.0)
                elapsed = maxOf(elapsed, beat.end)
            }
            beat
        }
        for ((i, row) in rows.withIndex()) {
            if (row.type != "turn" || row.duration == null) continue
            val close = row.time.toDouble() + row.duration
            var finish = beats[i].start
            for (j in i + 1 until rows.size) {
                if (rows[j].type == "turn" || rows[j].time > close) break
                finish = maxOf(finish, beats[j].end)
            }
            turnEnds[i] = finish + 150.0
        }
        duration = maxOf(beats.maxOfOrNull { it.end } ?: 0.0, turnEnds.values.maxOrNull() ?: 0.0)
    }

    fun visible(time: Double): Int {
        var first = 0
        var last = beats.size
        while (first < last) {
            val mid = (first + last) ushr 1
            if (beats[mid].start <= time) first = mid + 1 else last = mid
        }
        return first
    }
}

/** UTF-16 prefix by Unicode scalar count. Never render a dangling surrogate while scrubbing. */
internal fun String.replayPrefix(time: Double, start: Double, end: Double): String {
    if (time >= end) return this
    if (time <= start) return ""
    val count = (codePointCount(0, length) * ((time - start) / (end - start))).toInt()
    return substring(0, offsetByCodePoints(0, count))
}
