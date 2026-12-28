package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.loginLocalEngine

/** Only the application which owns the engine service can supply this interface. */
interface ManagedEngineHost : EngineSettingsHost {
    /** First observation only, off main. Allow the activity's startup policy to settle before
     * interpreting an idle engine as a request for manual controls. Never issue a second start. */
    fun readAtLaunch(): EngineReport = read()

    /** Called off the main thread. Never derive a run from launch extras or a host's self-report. */
    fun currentRun(): ManagedEngineRun?
}

/**
 * Not a data class. Neither credentials nor the endpoint should appear in saved state,
 * logs or an engine report. A restart can reuse both the port and the launch token.
 */
class ManagedEngineRun(
    baseUrl: String,
    private val token: String,
    val safeMode: Boolean = false,
    private val readNetworkBlock: (() -> Long?)? = null,
    val direct: Boolean = false,
    private val ownsProcess: () -> Boolean,
) {
    internal val port = parseManagedPort(baseUrl)

    init { require(token.isNotBlank()) { "Missing engine credential" } }

    fun current(): Boolean = ownsProcess()

    /** Only a verified, non-exempt local run can attribute a system block. Called off main. */
    internal fun networkBlockedAt(): Long? {
        if (!current()) return null
        return runCatching { readNetworkBlock?.invoke() }.getOrNull()?.takeIf { current() }
    }

    internal suspend fun signIn(exchange: suspend (Int, String) -> String = ::loginLocalEngine): String {
        check(current()) { "Engine run changed" }
        val cookie = exchange(port, token)
        check(current()) { "Engine run changed" }
        return cookie
    }

    override fun toString(): String = "ManagedEngineRun"
}

private fun parseManagedPort(baseUrl: String): Int {
    val prefix = "http://127.0.0.1:"
    val port = baseUrl.removePrefix(prefix).removeSuffix("/").toIntOrNull()
    require(port != null && port in 1..65535 && (baseUrl == "$prefix$port" || baseUrl == "$prefix$port/")) {
        "Invalid managed engine endpoint"
    }
    return port
}
