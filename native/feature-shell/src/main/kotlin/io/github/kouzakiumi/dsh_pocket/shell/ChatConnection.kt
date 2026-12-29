package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatSession
import io.github.kouzakiumi.dsh_pocket.settings.PluginWebHost
import io.github.kouzakiumi.dsh_pocket.settings.VoiceAccount
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/** The same immutable login supplies both the directory and the only main-session reader. */
internal class ChatConnection private constructor(
    val carrier: DshCarrier,
    private val http: HttpLogin?,
    val run: ManagedEngineRun?,
    val remote: RemoteProfile?,
    val lost: StateFlow<Boolean>?,
    private val owns: () -> Boolean,
    private val release: suspend () -> Unit,
    val agentCarrier: DshCarrier = carrier,
    val hasDsh: Boolean = true,
) {
    private val retired = AtomicBoolean(false)
    val defaultCwd: String? get() = if (remote == null) LOCAL_WORKSPACE else remote.workingDirectory

    fun current(): Boolean = !retired.get() && lost?.value != true && owns()
    /** A raw HTTP loopback login or forwarded socket does not confer execution-host privileges. */
    fun localExecCarrier(): HttpWsCarrier? {
        val engine = run ?: return null
        if (!current() || remote != null || http == null || http.remotePort != null || http.port != engine.port) return null
        return carrier as? HttpWsCarrier
    }

    fun voiceAccount(): VoiceAccount? {
        if (!current() || run == null || remote != null) return null
        return http?.takeIf { it.remotePort == null }?.let { VoiceAccount(it.port, it.cookie) }
    }

    fun pluginWeb(): PluginWebHost? {
        if (!current() || (run == null && remote?.kind != "ssh")) return null
        return http?.let { PluginWebHost(it.port, it.cookie, it.remotePort, it.webLogin) }
    }
    fun binding(registry: SessionBindings) = registry.of(this, http?.cookie)

    suspend fun loadView(store: PrefsStore, scope: CoroutineScope): ChatViewPersistence {
        check(current())
        val view = if (remote == null) ChatViewPersistence.load(store, carrier, scope, run)
            else ChatViewPersistence.remote(store, scope, remote)
        check(current())
        return view
    }

    fun reader(id: String, binding: Int, eligible: (String) -> Boolean): NativeChatSession {
        require(hasDsh && current()) { "No active DSH login" }
        val live: (String) -> Boolean = { current() && eligible(it) }
        return if (http == null) NativeChatSession(id, carrier, binding, live)
            else NativeChatSession(id, http.url, http.cookie, http.header, binding, live)
    }

    /** Close the readers before releasing a local forwarding port for reuse. */
    suspend fun close() {
        if (!retired.compareAndSet(false, true)) return
        try {
            if (agentCarrier !== carrier) runCatching { agentCarrier.close() }
            if (http != null || !hasDsh) carrier.close()
        } finally {
            // A relay session owns its carrier, the SSH and desktop owners own the forwarder.
            release()
        }
    }

    // No data-class logging of a cookie or forwarded endpoint.
    private class HttpLogin(
        val port: Int, val cookie: String, val remotePort: Int? = null, val webLogin: (suspend () -> String)? = null,
    ) {
        init {
            require(port in 1..65535 && (remotePort == null || remotePort in 1..65535))
            require(cookie.isNotBlank() && cookie.all { it in ' '..'~' })
        }
        val url = "http://127.0.0.1:$port/"
        val header = remotePort?.let { "127.0.0.1:$it" }
        fun connect() = HttpWsCarrier(url, cookie, header)
    }

    companion object {
        fun local(port: Int, cookie: String, run: ManagedEngineRun?): ChatConnection {
            require(run == null || run.port == port)
            val login = HttpLogin(port, cookie)
            return ChatConnection(login.connect(), login, run, null, null, { run?.current() != false }, {})
        }

        fun forwarded(
            profile: RemoteProfile, localPort: Int, remotePort: Int, cookie: String,
            lost: StateFlow<Boolean>, current: () -> Boolean, close: suspend () -> Unit,
            hasDsh: Boolean = true, agents: ((DshCarrier?) -> DshCarrier)? = null,
            webLogin: (suspend () -> String)? = null,
        ): ChatConnection {
            require(profile.kind == "ssh" || profile.kind == "computer")
            if (!hasDsh) {
                require(profile.kind == "computer" && agents != null)
                // The agent gateway has its own endpoints and credentials. Never point a DSH
                // reader at it, even when the desktop advertises only this single service.
                val agent = agents(null)
                return ChatConnection(agent, null, null, profile, lost, current, close, agent, false)
            }
            require(webLogin == null || profile.kind == "ssh")
            val login = HttpLogin(localPort, cookie, remotePort, webLogin)
            val host = login.connect()
            return ChatConnection(host, login, null, profile, lost, current, close, agents?.invoke(host) ?: host)
        }

        fun relay(
            id: String, carrier: DshCarrier, lost: StateFlow<Boolean>, current: () -> Boolean, close: suspend () -> Unit,
        ): ChatConnection = ChatConnection(carrier, null, null, RemoteProfile("relay", id), lost, current, close)
    }
}

internal class RemoteProfile(
    val kind: String, val id: String, val workingDirectory: String? = null,
    // Saved logins address the bookmark. Only per-target data uses this key.
    val viewId: String = id,
) {
    init {
        require(kind in setOf("ssh", "computer", "relay"))
        require(id.isNotBlank() && id.length <= 1024 && id == id.trim() && id.none(Char::isISOControl))
        require(viewId == id || kind == "ssh" && viewId.startsWith("$id@") &&
            viewId.substring(id.length + 1).matches(Regex("[a-f0-9]{64}")))
        require(kind != "computer" || id != "this")
        require(workingDirectory == null || (workingDirectory.isNotBlank() && workingDirectory.none(Char::isISOControl)))
    }
}
