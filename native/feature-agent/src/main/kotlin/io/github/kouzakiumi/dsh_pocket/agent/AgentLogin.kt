package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.net.URI
import java.util.Locale
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal class AgentProvider(val id: String, val name: String, data: JsonObject) {
    val ready = data.text("state") == "ready"
    val source = data.text("source")
    val via = data.text("via")
    val oauth = data.text("signIn") != null
    val key = data.text("apiKey") != null
    val removable = ready && source == "stored"
    fun supports(type: String) = !(ready && via == type) && when (type) {
        "oauth" -> oauth
        "api_key" -> key
        else -> false
    }
}

internal fun knownAccountAuth(backend: AgentBackendInfo): String? {
    if (backend.id in setOf("acp:qwen", "acp:kiro", "acp:perch", "acp:devin", "acp:opencode") && backend.oauth == "ok") return "ok"
    if ((backend.id == "acp:agy" || backend.id == "acp:kiro") && backend.oauth != null) return backend.oauth
    return backend.auth
}

internal fun agentKnownAccountAuth(
    backend: AgentBackendInfo,
    checked: String? = null,
    keyActive: Boolean = false,
    justSignedIn: Boolean = false,
): String? {
    if (backend.id == "acp:agy" || backend.id == "acp:kiro") {
        if (backend.id == "acp:kiro" && backend.cliConfigured && backend.oauth != "ok" && checked != "ok") return checked
        if (justSignedIn) return "unknown"
        // AGY's generic status may still say missing after its OAuth probe succeeded.
        // Kiro's explicit whoami result, including unknown, takes precedence instead.
        if (backend.id == "acp:agy" && backend.oauth == "ok" && checked == "missing") return "ok"
        if (checked != null) return checked
        if (backend.oauth == "ok") return "ok"
        if (backend.oauth != null) return backend.oauth
    }
    if (checked == "ok" || checked == "missing") return checked
    return if (keyActive) null else knownAccountAuth(backend)
}

/** Login jobs never live in a transcript, saved state, a route, or a log message. */
internal class AgentLogin(val data: JsonObject) {
    val backend = data.text("backend")
    val id = data.text("loginId")?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
    val state = data.text("state")
    val code = data.text("code")?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
    val paste get() = data.text("input") == "code"
    val prompt = (data["prompt"] as? JsonObject)?.takeIf { backend == "acp:pi" }
    val options = (prompt?.get("options") as? JsonArray).orEmpty().mapNotNull {
        val row = it as? JsonObject ?: return@mapNotNull null
        val id = row.text("id")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        id to (row.text("label") ?: id)
    }
    val providers = (data["providers"] as? JsonArray).orEmpty().mapNotNull {
        val row = it as? JsonObject ?: return@mapNotNull null
        val id = row.text("id")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        AgentProvider(id, row.text("name") ?: id, row)
    }.groupBy { it.id }.values.mapNotNull { it.singleOrNull() }
    val account get() = data.text("auth")
    val canLogin get() = data.flag("login") == true
    val running get() = state == "starting" || state == "waiting"
    val page: String? get() = backend?.let { agentLoginPage(it, this) }
}

/** Same backend-specific browser origins as agentLoginPageUri. Never follow terminal output. */
internal fun agentLoginPage(backend: String, job: AgentLogin): String? {
    if (job.backend != backend || job.state != "waiting" || job.id == null) return null
    val value = job.data.text("url") ?: return null
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if (!uri.scheme.equals("https", true) || !uri.rawAuthority.equals(host, true) ||
        host.split('.').any { it.isEmpty() || it.startsWith("xn--") }) return null
    val method = job.data.text("method")
    val path = uri.rawPath
    // pi supplies service-specific HTTPS origins with its provider-scoped login job.
    if (backend == "acp:pi" && method == "providers" && !job.data.text("provider").isNullOrBlank()) return value
    if (method == "device-code" && job.data.text("input") == null && job.code != null) {
        return when (backend) {
            "codex" -> value.takeIf { it == "https://auth.openai.com/codex/device" }
            "acp:kiro" -> value.takeIf {
                (host.matches(Regex("[a-z0-9-]+[.]awsapps[.]com")) && (path == "/start" || path.startsWith("/start/"))) ||
                    host.matches(Regex("device[.]sso[.][a-z0-9-]+[.]amazonaws[.]com"))
            }
            else -> null
        }
    }
    if (method != "paste-code" || !job.paste) return null
    return value.takeIf {
        when (backend) {
            "acp:kiro" -> host == "app.kiro.dev" && path == "/signin"
            "acp:perch" -> host == "app.perchai.app" && path == "/api/perch-terminal/cli-auth/start"
            "acp:devin" -> host == "app.devin.ai" && path == "/auth/cli/continue"
            "claude" -> host in setOf("claude.com", "claude.ai", "platform.claude.com")
            "acp:agy" -> host == "accounts.google.com"
            else -> false
        }
    }
}

/** Only the fixed setup commands may reach a terminal. The user presses Enter there. */
internal fun loginCommand(id: String, local: Boolean): String? = when (id) {
    "claude" -> "claude login"
    "acp:opencode" -> "opencode auth login"
    "acp:qwen" -> if (local) "qwen --auth-type qwen-subscription" else "qwen"
    "acp:kiro" -> if (local) "kiro-cli login" else "kiro-cli login --use-device-flow --license free"
    "acp:devin" -> if (local) "devin auth login" else "devin auth login --force-manual-token-flow"
    "acp:perch" -> "perch login"
    else -> null
}

/** Confined to the page thread. A late login receipt can only be cancelled on its original channel. */
internal class AgentLoginClient(
    private val channel: AgentChannel, private val backend: String, private val current: () -> Boolean,
) {
    private var opening: CompletableDeferred<Unit>? = null
    private var released = false
    private var ticket: String? = null
    private var listed: AgentLogin? = null
    private var providerId: String? = null

    private suspend fun auth(
        action: String, id: String? = null, force: Boolean = false, code: String? = null,
        provider: String? = null, type: String? = null,
    ): AgentLogin {
        val payload = buildJsonObject {
            put("backend", backend)
            put("action", action)
            if (force) put("force", true)
            if (id != null) put("loginId", id)
            if (code != null) put("code", code)
            if (provider != null) put("provider", provider)
            if (type != null) put("type", type)
        }
        val result = channel.request("auth", payload, 90.seconds) as? JsonObject
            ?: throw DshProtocolException("Invalid Agent sign-in response")
        return AgentLogin(result).also {
            if (it.backend != backend) throw DshProtocolException("Agent sign-in backend changed")
        }
    }

    fun active() = !released && current()

    suspend fun status(): AgentLogin {
        check(active() && ticket == null && opening == null)
        return auth("status").also { check(active()); listed = it }
    }

    /** Re-attaches to an active Host login job reported by [status]. */
    fun adopt(job: AgentLogin): Boolean {
        if (!active() || ticket != null || opening != null || !job.running) return false
        val id = job.id ?: return false
        ticket = id
        return true
    }

    suspend fun disconnect(provider: AgentProvider): AgentLogin {
        check(active() && opening == null && ticket == null && backend == "acp:pi")
        check(provider.removable && listed?.providers?.any { it === provider } == true)
        listed = null
        return auth("logout", provider = provider.id).also { check(active()); listed = it }
    }

    suspend fun start(force: Boolean, provider: AgentProvider? = null, type: String = "oauth"): AgentLogin {
        currentCoroutineContext().ensureActive()
        check(active() && ticket == null && opening == null)
        if (backend == "acp:pi") check(provider != null && !force)
        if (provider != null) check(listed?.providers?.any { it === provider } == true && provider.supports(type))
        providerId = provider?.id
        val pending = CompletableDeferred<Unit>()
        opening = pending
        try {
            // Disposing the UI must not abandon a just-issued Host login whose id is still on the wire.
            return withContext(NonCancellable) {
                val job = auth("login", force = force, provider = providerId, type = type.takeIf { backend == "acp:pi" })
                if (job.running && (providerId == null || job.data.text("provider") == providerId)) ticket = job.id
                apply(job)
            }
        } finally {
            opening = null
            pending.complete(Unit)
        }
    }

    suspend fun update(job: AgentLogin, code: String? = null): AgentLogin {
        val id = checkNotNull(ticket)
        check(active() && job.id == id && job.running)
        if (code != null) {
            check(code.isNotBlank() && (job.paste || job.prompt != null))
            if (job.prompt?.text("type") == "select") check(job.options.singleOrNull { it.first == code } != null)
        }
        val next = auth(if (code == null) "status" else "submit", id, code = code)
        if (next.id != id || ticket != id) throw DshProtocolException("Agent sign-in job changed")
        return apply(next)
    }

    private suspend fun apply(job: AgentLogin): AgentLogin {
        val pi = backend == "acp:pi"
        val invalidPage = job.state == "waiting" && job.page == null && (!pi || job.data.text("url") != null)
        if (!active() || job.running && job.id == null || invalidPage ||
            providerId != null && job.data.text("provider") != providerId) {
            cancel()
            throw DshProtocolException("Invalid or retired Agent sign-in challenge")
        }
        if (!job.running) ticket = null
        if (pi && job.state == "done") listed = job
        return job
    }

    suspend fun cancel() {
        val id = ticket ?: return
        ticket = null
        try {
            auth("cancel", id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Retire even if the Host has already finished or disconnected. Never retry a write.
        }
    }

    suspend fun release() {
        released = true
        opening?.await()
        cancel()
    }
}
