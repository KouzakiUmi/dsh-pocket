package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.time.Instant
import kotlinx.serialization.json.JsonElement

/** Subscription windows are separate from token counts and per-session money. */
data class AgentAccountQuota(val status: Status, val buckets: List<Bucket> = emptyList()) {
    enum class Status { Reported, Api, SignedOut, Auth, Denied, Limited, Unsupported, Unavailable }
    data class Window(val name: String, val utilization: Double, val resetsAt: Instant?)
    data class Bucket(val label: String, val windows: List<Window>, val balance: String?, val unlimited: Boolean)

    companion object {
        private val label = Regex("""(?:codex|codex[_-]spark|gpt-\d+(?:\.\d+)?(?:-codex)?(?:-spark)?|#[1-8])""", RegexOption.IGNORE_CASE)
        private val duration = Regex("""five_hour|seven_day|[1-9]\d{0,6}[dhm]""")
        private val amount = Regex("""\d{1,12}(?:\.\d{1,8})?""")

        fun fromJson(json: JsonElement?): AgentAccountQuota {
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
                    val fraction = window.agentNumber("utilization")?.takeIf { it in 0.0..1.0 } ?: return@mapNotNull null
                    Window(window.agentString("name")?.takeIf(duration::matches).orEmpty(), fraction, window.agentInstant("resetsAt"))
                }
                val balance = bucket.agentString("balance")?.takeIf(amount::matches)
                val unlimited = bucket.agentBoolean("unlimited") == true
                if (windows.isEmpty() && balance == null && !unlimited) return@mapIndexedNotNull null
                Bucket(bucket.agentString("label")?.takeIf(label::matches) ?: "#${index + 1}", windows, balance, unlimited)
            }
            return if (buckets.isEmpty()) AgentAccountQuota(Status.Unavailable) else AgentAccountQuota(status, buckets)
        }
    }
}
