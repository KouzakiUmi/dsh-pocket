package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** Subscription windows are separate from token counts and per-session money. */
data class AgentAccountQuota(val status: Status, val buckets: List<Bucket> = emptyList()) {
    enum class Status { Reported, Api, SignedOut, Auth, Denied, Limited, Unsupported, Unavailable }
    /** AGY can report a count without a denominator. Never treat that as a percentage. */
    data class Window(val name: String, val utilization: Double?, val resetsAt: Instant?, val remainingAmount: Long? = null)
    data class Bucket(val label: String, val windows: List<Window>, val balance: String?, val unlimited: Boolean)

    companion object {
        private val codexLabel = Regex("""(?:codex|codex[_-]spark|gpt-\d+(?:\.\d+)?(?:-codex)?(?:-spark)?)""", RegexOption.IGNORE_CASE)
        private val claudeLabels = setOf("Claude", "Claude Opus", "Claude Sonnet", "Claude OAuth")
        private val agyLabels = setOf("Gemini", "Claude / GPT")
        private val numbered = Regex("#[1-8]")
        private val duration = Regex("""five_hour|seven_day|[1-9]\d{0,6}[dhm]""")
        private val amount = Regex("""\d{1,12}(?:\.\d{1,8})?""")

        fun supports(backendId: String) = backendId == "codex" || backendId == "claude" || backendId == "acp:agy"

        fun isDuration(value: String) = duration.matches(value)

        private fun allowedLabel(backendId: String, value: String) = numbered.matches(value) || when (backendId) {
            "codex" -> value.length <= 64 && codexLabel.matches(value)
            "claude" -> value in claudeLabels
            "acp:agy" -> value in agyLabels
            else -> false
        }

        fun fromJson(json: JsonElement?, backendId: String = "codex"): AgentAccountQuota {
            if (!supports(backendId)) return AgentAccountQuota(Status.Unsupported)
            val row = json.agentObjectOrEmpty()
            val status = when (row.agentString("kind")) {
                "api" -> Status.Api
                "signed-out" -> Status.SignedOut
                "auth" -> Status.Auth
                "denied" -> Status.Denied
                "limited" -> Status.Limited
                "unsupported" -> Status.Unsupported
                "ok" -> Status.Reported
                else -> Status.Unavailable
            }
            if (status != Status.Reported) return AgentAccountQuota(status)
            val buckets = row.agentArray("buckets").take(8).mapIndexedNotNull { index, raw ->
                val bucket = raw.agentObjectOrEmpty()
                val windows = bucket.agentArray("windows").take(2).mapNotNull { entry ->
                    val window = entry.agentObjectOrEmpty()
                    val name = window.agentString("name")?.takeIf(::isDuration).orEmpty()
                    if (backendId != "codex" && name != "five_hour" && name != "seven_day") return@mapNotNull null
                    val reset = window.agentInstant("resetsAt")
                    if ("remainingAmount" in window) {
                        if (backendId != "acp:agy" || "utilization" in window) return@mapNotNull null
                        val count = (window["remainingAmount"] as? JsonPrimitive)?.takeUnless { it.isString }
                            ?.content?.toLongOrNull()?.takeIf { it in 0L..9_007_199_254_740_991L } ?: return@mapNotNull null
                        Window(name, null, reset, remainingAmount = count)
                    } else {
                        val fraction = window.agentNumber("utilization")?.takeIf { it in 0.0..1.0 } ?: return@mapNotNull null
                        Window(name, fraction, reset)
                    }
                }
                val balance = if (backendId == "codex") bucket.agentString("balance")?.takeIf(amount::matches) else null
                val unlimited = backendId == "codex" && bucket.agentBoolean("unlimited") == true
                if (windows.isEmpty() && balance == null && !unlimited) return@mapIndexedNotNull null
                val label = bucket.agentString("label")?.takeIf { allowedLabel(backendId, it) } ?: "#${index + 1}"
                Bucket(label, windows, balance, unlimited)
            }
            return if (buckets.isEmpty()) AgentAccountQuota(Status.Unavailable) else AgentAccountQuota(status, buckets)
        }
    }
}
