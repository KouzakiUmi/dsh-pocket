package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.net.URI
import kotlinx.serialization.json.*

/** Only subscriptions explicitly listed by the current appAuth bridge are actionable. */
data class ProviderSubscription internal constructor(
    internal val owner: Any,
    val id: String,
    val signedIn: Boolean,
    val account: String?,
    val planEnabled: Boolean?,
    val reconnect: Boolean,
    val signOutPending: Boolean,
    val contexts: Map<String, Int>? = null,
) {
    val official get() = id == "openai-siwc"
    override fun toString() = "ProviderSubscription(id=$id, signedIn=$signedIn)"
}

enum class ProviderLoginPhase { Starting, Open, Device, Prompt, Done, Failed, Cancelled }

data class ProviderLoginStep(
    val phase: ProviderLoginPhase,
    val url: String? = null,
    val userCode: String? = null,
    val requestRedirect: Boolean = false,
) {
    override fun toString() = "ProviderLoginStep(phase=$phase)"
}

class ProviderSubscriptions internal constructor(
    private val api: ProviderApi, private val local: Boolean, private val workOnly: Boolean,
) {
    internal suspend fun list(): List<ProviderSubscription> {
        if (workOnly) return emptyList()
        val data = api.rpc("appAuth/list") as? JsonObject ?: failProvider(ProviderIssue.Malformed)
        return (data["providers"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { row ->
            val id = row.text("id") ?: return@mapNotNull null
            if (id !in subscriptionRoutes || (!local && id == "openai-siwc")) return@mapNotNull null
            ProviderSubscription(
                api.owner, id, row["signedIn"] == JsonPrimitive(true), row.text("account")?.trim()?.takeIf { it.isNotEmpty() },
                (row["planEnabled"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull,
                row["reconnectAvailable"] == JsonPrimitive(true), row["signOutPending"] == JsonPrimitive(true),
            )
        }.distinctBy { it.id }
    }

    internal suspend fun requireCurrent(account: ProviderSubscription) {
        if (account.owner !== api.owner || list().singleOrNull { it.id == account.id } != account.copy(contexts = null)) {
            failProvider(ProviderIssue.Conflict)
        }
    }

    suspend fun signOut(account: ProviderSubscription) {
        if (!account.signedIn && !account.signOutPending) failProvider(ProviderIssue.Conflict)
        requireCurrent(account)
        api.rpc("appAuth/signOut", buildJsonObject { put("provider", account.id) })
        val after = list().singleOrNull { it.id == account.id }
        if (after == null || after.signedIn || after.signOutPending) failProvider(ProviderIssue.ConfirmFailed)
    }

    suspend fun login(account: ProviderSubscription, newAccount: Boolean = false): ProviderLogin {
        if (account.signOutPending || (newAccount && !account.official)) failProvider(ProviderIssue.Conflict)
        requireCurrent(account)
        return ProviderLogin(api, account.id, newAccount)
    }
}

/** An attempt stays bound to the originating carrier. Only its cancellation may outlive the page. */
class ProviderLogin internal constructor(
    private val api: ProviderApi, private val provider: String, private val newAccount: Boolean,
) {
    private var attempt: String? = null
    private var started = false
    private var awaitingAnswer = false

    suspend fun begin() {
        if (started) failProvider(ProviderIssue.Conflict)
        started = true
        val data = api.rpc("appAuth/begin", buildJsonObject {
            put("provider", provider)
            if (newAccount) put("newAccount", true)
        }) as? JsonObject
        attempt = data?.text("attemptId")?.takeIf { it.isNotBlank() } ?: failProvider(ProviderIssue.Malformed)
    }

    private fun request() = buildJsonObject {
        put("attemptId", attempt ?: failProvider(ProviderIssue.Conflict))
    }

    suspend fun poll(): ProviderLoginStep {
        val data = api.rpc("appAuth/poll", request()) as? JsonObject ?: failProvider(ProviderIssue.Malformed)
        val phase = when (data.text("phase")) {
            "starting" -> ProviderLoginPhase.Starting
            "open" -> ProviderLoginPhase.Open
            "device" -> ProviderLoginPhase.Device
            "prompt" -> ProviderLoginPhase.Prompt
            "done" -> ProviderLoginPhase.Done
            "cancelled" -> ProviderLoginPhase.Cancelled
            "failed" -> ProviderLoginPhase.Failed
            else -> failProvider(ProviderIssue.Malformed)
        }
        awaitingAnswer = phase == ProviderLoginPhase.Prompt
        if (phase == ProviderLoginPhase.Done || phase == ProviderLoginPhase.Cancelled || phase == ProviderLoginPhase.Failed) {
            attempt = null
            return ProviderLoginStep(phase)
        }
        val url = data.text("url")?.takeIf { address ->
            val uri = runCatching { URI(address) }.getOrNull() ?: return@takeIf false
            val hosts = if (provider == "anthropic") setOf("claude.ai", "claude.com", "platform.claude.com", "console.anthropic.com")
                else setOf("auth.openai.com", "chatgpt.com")
            uri.scheme == "https" && uri.port in setOf(-1, 443) && uri.host?.lowercase() in hosts && uri.rawUserInfo == null
        }
        val code = data.text("userCode")?.takeIf { it.matches(Regex("[A-Za-z0-9 -]{1,64}")) }
        val prompt = data.text("message").orEmpty().lowercase()
        return ProviderLoginStep(phase, url, code, listOf("url", "redirect", "链接", "网址").any { it in prompt })
    }

    suspend fun answer(value: String) {
        if (!awaitingAnswer || value.isBlank()) failProvider(ProviderIssue.Conflict)
        awaitingAnswer = false
        api.rpc("appAuth/answer", buildJsonObject {
            put("attemptId", attempt ?: failProvider(ProviderIssue.Conflict))
            put("value", value.trim())
        })
    }

    suspend fun cancel() {
        if (attempt == null) return
        val args = request()
        attempt = null
        api.rpc("appAuth/cancel", args)
    }
}
