package io.github.kouzakiumi.dsh_pocket.nativeclient

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Only numeric, session-specific projection values leave the authenticated control stream. */
data class SessionUsage(
    val uncachedInput: Long = 0, val output: Long = 0, val cacheRead: Long = 0, val cacheWrite: Long = 0,
    val pressureTokens: Long? = null, val projectedTokens: Long? = null, val contextWindow: Long? = null,
    val systemTokens: Long? = null, val toolsTokens: Long? = null, val messageTokens: Long? = null,
    val turns: Long? = null, val llmMs: Long? = null, val toolMs: Long? = null,
) {
    val input get() = uncachedInput + cacheRead + cacheWrite
    val contextTokens get() = projectedTokens ?: pressureTokens
    val fraction get() = contextWindow?.takeIf { it > 0 }?.let { window ->
        contextTokens?.let { (it.toDouble() / window).coerceIn(0.0, 1.0) }
    }
    val hitRate get() = if (input > 0) cacheRead.toDouble() / input else null
}

data class UsageSnapshot(
    val usage: SessionUsage = SessionUsage(),
    val hasTokenUsage: Boolean = false,
    val seed: Long? = 0L,
    val failed: Boolean = false,
)

/** The four keys have independent cursors. The first resident cut can race a newer initial read,
 * but any replacement cut invalidates that read, even on the same connection. */
internal class UsageTracker {
    private val keys = listOf("tokenUsage", "contextPressure", "contextBreakdown", "sessionStats")
    private val positions = mutableMapOf<String, Int>()
    private val values = mutableMapOf<String, JSONObject?>()
    private var baseline = false
    private var ticket = 0L
    private var retired = false
    private val published = MutableStateFlow(UsageSnapshot())
    val state = published.asStateFlow()

    @Synchronized fun baseline(block: SessionProjections?) {
        if (retired) return
        if (baseline || block == null) ticket++
        baseline = true
        positions.clear()
        // The host baseline lists resident sessions only. A cold session retains its last numbers
        // until the new read arrives. An explicitly empty resident session really does clear them.
        if (block != null) replace(block)
        publish(if (block == null) ticket else null)
    }

    @Synchronized fun follow(block: SessionProjections) {
        if (retired || baseline || keys.none { block.has(it) }) return
        replace(block)
        publish(published.value.seed)
    }

    @Synchronized fun change(seq: Int, changes: List<Pair<String, Any?>>) {
        if (retired || !baseline) return
        var dirty = false
        for ((key, value) in changes) {
            if (key in keys && seq > positions.getOrDefault(key, -1)) {
                positions[key] = seq
                values[key] = value as? JSONObject
                dirty = true
            }
        }
        if (dirty) publish(published.value.seed)
    }

    @Synchronized fun seed(expected: Long, block: SessionProjections?) {
        if (retired || ticket != expected) return
        if (block != null) replace(block)
        publish(null)
    }

    @Synchronized fun failed(expected: Long) {
        if (!retired && published.value.seed == expected) {
            published.value = published.value.copy(seed = null, failed = true)
        }
    }

    @Synchronized fun retry() {
        if (!retired && published.value.failed) publish(++ticket)
    }

    @Synchronized fun retire() {
        retired = true
        values.clear()
        positions.clear()
        published.value = UsageSnapshot(seed = null)
    }

    private fun replace(block: SessionProjections) {
        for (key in keys) {
            if (key in positions && block.asOfSeq <= positions.getValue(key)) continue
            positions[key] = block.asOfSeq
            values[key] = block.values.optJSONObject(key)
        }
    }

    private fun publish(seed: Long?) {
        fun n(key: String, name: String) = (values[key]?.opt(name) as? Number)?.toLong()?.takeIf { it >= 0 }
        published.value = UsageSnapshot(SessionUsage(
            uncachedInput = n("tokenUsage", "uncachedInputTokens") ?: 0,
            output = n("tokenUsage", "outputTokens") ?: 0,
            cacheRead = n("tokenUsage", "cacheReadTokens") ?: 0,
            cacheWrite = n("tokenUsage", "cacheWriteTokens") ?: 0,
            pressureTokens = n("contextPressure", "pressureTokens"),
            projectedTokens = n("contextPressure", "projectedTokens"),
            contextWindow = n("contextPressure", "contextWindow"),
            systemTokens = n("contextBreakdown", "systemTokens"),
            toolsTokens = n("contextBreakdown", "toolsTokens"),
            messageTokens = n("contextBreakdown", "messageTokens"),
            turns = n("sessionStats", "turns"), llmMs = n("sessionStats", "llmMs"), toolMs = n("sessionStats", "toolMs"),
        ), hasTokenUsage = values["tokenUsage"] != null, seed = seed)
    }
}
