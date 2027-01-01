// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import androidx.compose.runtime.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.*
import kotlinx.coroutines.*

internal sealed interface RelayPrompt {
    class Password(val email: String) : RelayPrompt
    class Pin(val host: AuthorizedHost) : RelayPrompt
    class Reset(val id: String) : RelayPrompt
    class Scan(val code: PairingScan) : RelayPrompt
    class Offer(val offer: PairingOffer) : RelayPrompt
    data object Paste : RelayPrompt
    data object SignOut : RelayPrompt
}

internal enum class Operation { Load, Connect, Browser, Account, Resolve, Pair, Save }

private fun storedOrigin(value: String?) = serverOrigin(value?.takeIf { it.isNotEmpty() } ?: DEFAULT_SERVER)

// A relay id is scoped to a server. A late logout must not forget the next server's host.
internal fun PrefsStore.forgetSignedOutRelay(origin: String): Boolean = synchronized(ChatViewPrefs) {
    storedOrigin(string(SERVER_PREF)) != origin || ChatViewPrefs.forgetRemote(this, "relay")
}

internal fun PrefsStore.saveRelayServer(url: String): Unit = synchronized(ChatViewPrefs) {
    val previous = string(SERVER_PREF)
    if (runCatching { storedOrigin(previous) }.getOrNull() == url) return@synchronized
    val saved = if (url == DEFAULT_SERVER) remove(SERVER_PREF) else putString(SERVER_PREF, url)
    if (!saved || !runCatching { ChatViewPrefs.forgetRemote(this, "relay") }.getOrDefault(false)) {
        if (previous == null) remove(SERVER_PREF) else putString(SERVER_PREF, previous)
        throw RelayFailure("SAVE_FAILED")
    }
}

/** UI lifetime owns in-progress operations. A successful shell handoff is the only place
 * where the page relinquishes its obligation to close a newly opened session. */
internal class RelayPresenter(
    private val scope: CoroutineScope,
    private val preferences: PrefsStore,
    private val secrets: SecretStore,
    private val version: String,
    val local: PairingAccount,
    private val openBrowser: (String) -> Unit,
    private val dial: suspend (RelayAccount, AuthorizedHost, Boolean) -> RelaySession,
    private val connected: (RelaySession) -> Boolean,
) {
    var server by mutableStateOf(DEFAULT_SERVER)
    var origin by mutableStateOf<String?>(null)
        private set
    var user by mutableStateOf<AccountSnapshot?>(null)
        private set
    var hosts by mutableStateOf<List<RelayHost>>(emptyList())
        private set
    var providers by mutableStateOf<List<OAuthProvider>>(emptyList())
        private set
    var compact by mutableStateOf(false)
        private set
    var profile by mutableStateOf<String?>(null)
        private set
    var prompt by mutableStateOf<RelayPrompt?>(null)
    var progress by mutableStateOf<PairingProgress?>(null)
        private set
    var operation by mutableStateOf<Operation?>(null)
        private set
    var error by mutableStateOf<String?>(null)
    var retryableError by mutableStateOf(false)
        private set
    val busy get() = operation != null
    val selected get() = origin != null && origin == server.trim()
    private var job: Job? = null
    private var account: RelayAccount? = null
    private var disposed = false

    fun dismissError() {
        error = null
        retryableError = false
    }

    fun reportError(code: String) {
        retryableError = false
        error = code
    }

    private fun perform(type: Operation, retryable: Boolean = false, action: suspend () -> Unit) {
        if (busy || disposed) return
        error = null
        retryableError = false
        operation = type
        prompt = null
        job = scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                retryableError = retryable
                error = when (e) {
                    is RelayFailure -> e.code
                    is SecretStoreException -> "SECRETS_UNREADABLE"
                    else -> "CONNECTION_FAILED"
                }
            } finally {
                progress = null
                operation = null
            }
        }
    }

    fun cancel() {
        prompt = null
        job?.cancel()
    }

    fun dispose() {
        disposed = true
        cancel()
    }

    fun restore() = restoreHost(null)

    fun restoreHost(id: String?, directory: Boolean = false) = perform(Operation.Load, retryable = true) {
        val saved = withContext(Dispatchers.IO) {
            storedOrigin(preferences.string(SERVER_PREF)) to (preferences.boolean(COMPACT_PREF) ?: false)
        }
        compact = saved.second
        select(saved.first, persist = false)
        refresh()
        if (directory && user == null) {
            // The legacy server can omit discovery. Keep the generic browser
            // action in that case and retry discovery on an explicit tap.
            providers = try { active().api.providers() }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { emptyList() }
        }
        if (id != null && hosts.singleOrNull { it.id == id } != null) {
            val account = active()
            val peer = withContext(Dispatchers.IO) { account.inspect(id) }
            // Never infer trust from the saved active-host preference.
            if (peer.pinnedKey == null || peer.changed) prompt = RelayPrompt.Pin(peer)
            else publish(peer)
        }
    }

    private suspend fun select(value: String, persist: Boolean) {
        val url = serverOrigin(value)
        if (persist) withContext(Dispatchers.IO) { preferences.saveRelayServer(url) }
        server = url
        origin = url
        user = null
        hosts = emptyList()
        providers = emptyList()
        account = RelayAccount(RelayServer(url), secrets, version)
    }

    private fun active(): RelayAccount =
        account?.takeIf { selected && it.current } ?: throw RelayFailure("ACCOUNT_AUTH_REQUIRED")

    private suspend fun refresh() {
        val active = active()
        val snapshot = withContext(Dispatchers.IO) { active.restore() }
        user = snapshot
        hosts = emptyList()
        providers = emptyList()
        if (snapshot != null) hosts = withContext(Dispatchers.IO) { active.listHosts() }
    }

    fun selectServer(value: String) = perform(Operation.Load) {
        select(value, persist = true)
        refresh()
        if (user == null) providers = try { active().api.providers() }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { emptyList() }
    }

    fun toggleCompact(value: Boolean) = perform(Operation.Save) {
        if (!withContext(Dispatchers.IO) { preferences.putBoolean(COMPACT_PREF, value) }) throw RelayFailure("SAVE_FAILED")
        compact = value
    }

    fun login(email: String, password: String) = perform(Operation.Account) {
        val account = active()
        try {
            withContext(Dispatchers.IO) { account.login(email, password) }
        } catch (e: RelayFailure) {
            if (e.authFailure) throw RelayFailure("EMAIL_PASSWORD")
            throw e
        }
        refresh()
    }

    fun discover() = perform(Operation.Load) {
        providers = active().api.providers()
        if (providers.isEmpty()) throw RelayFailure("OAUTH_PROVIDER_UNAVAILABLE")
    }

    fun browser(provider: OAuthProvider?) = perform(Operation.Browser) {
        if (provider != null && provider !in providers) throw RelayFailure("LOGIN_CANCELLED")
        val account = active()
        val choice = account.api.providers().firstOrNull { provider == null || it.id == provider.id }
            ?: throw RelayFailure("OAUTH_PROVIDER_UNAVAILABLE")
        withContext(Dispatchers.IO) {
            account.signIn(choice) { url -> withContext(Dispatchers.Main.immediate) { openBrowser(url) } }
        }
        refresh()
    }

    fun logout() = perform(Operation.Save) {
        val account = active()
        var saved = true
        withContext(Dispatchers.IO) {
            account.logout {
                saved = runCatching { preferences.forgetSignedOutRelay(account.api.origin) }.getOrDefault(false)
            }
        }
        refresh()
        if (!saved) throw RelayFailure("SAVE_FAILED")
    }

    fun reset(id: String) = perform(Operation.Save) {
        val account = active()
        withContext(Dispatchers.IO) { account.forget(id) }
        refresh()
    }

    fun inspect(host: RelayHost) = perform(Operation.Connect) {
        val account = active()
        val shown = withContext(Dispatchers.IO) { account.inspect(host.id) }
        prompt = RelayPrompt.Pin(shown)
    }

    fun connect(shown: AuthorizedHost) = perform(Operation.Connect) { publish(shown) }

    private suspend fun publish(host: AuthorizedHost) {
        val account = active()
        val requestedCompact = compact
        var pending: RelaySession? = null
        try {
            // Capture ownership inside the dispatcher boundary so cancellation during
            // dispatch back to Main cannot leak a fully negotiated connection.
            withContext(Dispatchers.IO) { pending = dial(account, host, requestedCompact) }
            val session = pending ?: throw RelayFailure("CONNECTION_FAILED")
            currentCoroutineContext().ensureActive()
            if (disposed || !session.current() || !connected(session)) throw RelayFailure("CONNECTION_FAILED")
            pending = null
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { pending?.close() }
        }
    }

    fun authorizeLocal() = perform(Operation.Browser) {
        profile = local.signIn { url -> openBrowser(url) }
    }

    fun scan(raw: String) {
        if (profile == null || busy || disposed) return
        prompt = null
        try {
            prompt = RelayPrompt.Scan(PairingScan.parse(raw))
            dismissError()
        } catch (e: RelayFailure) {
            reportError(e.code)
        }
    }

    fun resolve(code: PairingScan) = perform(Operation.Resolve) {
        if (origin != code.server) {
            select(code.server, persist = true)
            user = withContext(Dispatchers.IO) { active().restore() }
        }
        val account = active()
        val result = withContext(Dispatchers.IO) { code.resolve(account.api) }
        prompt = RelayPrompt.Offer(result)
    }

    fun pair(offer: PairingOffer) = perform(Operation.Pair) {
        val original = profile ?: throw RelayFailure("LOCAL_REQUIRED")
        val active = active()
        try {
            withContext(Dispatchers.IO) {
                active.pair(offer, profile = {
                    if (original != local.profile()) throw RelayFailure("LOCAL_REQUIRED")
                    original
                }, onProgress = { state -> withContext(Dispatchers.Main.immediate) { progress = state } })
            }
        } catch (e: RelayFailure) {
            if (e.code == "LOCAL_REQUIRED") profile = null
            if (e.code == "PAIRING_PIN_SAVE_FAILED") user = withContext(Dispatchers.IO) { active.restore() }
            throw e
        }
        progress = null
        operation = Operation.Connect
        user = withContext(Dispatchers.IO) { active.restore() }
        val host = withContext(Dispatchers.IO) { active.inspect(offer.host.id) }
        if (!host.device.matches(offer.host) || host.pinnedKey != offer.host.key) throw RelayFailure("PEER_IDENTITY_MISMATCH")
        publish(host)
    }
}
