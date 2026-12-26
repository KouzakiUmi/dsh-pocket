package io.github.kouzakiumi.dsh_pocket.ssh

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class TrustRequest(val host: SshHost, val key: HostPin) {
    val answer = CompletableDeferred<Boolean>()
}

internal enum class Confirm { RESET, DELETE, RESTART, DISCARD }

/** One user action at a time. The composition cancels the job if the user leaves this route. */
internal class SshPage(
    private val scope: CoroutineScope,
    private val book: SshBook,
    private val connector: SshConnector,
    private val onConnected: (SshForward) -> Boolean,
) {
    var hosts by mutableStateOf<List<SshHost>?>(null)
        private set
    var draft by mutableStateOf<SshDraft?>(null)
        private set
    private var task by mutableStateOf<Job?>(null)
    val busy get() = task != null
    var step by mutableStateOf<SshStep?>(null)
        private set
    var failure by mutableStateOf<SshFailure?>(null)
        private set
    var tested by mutableStateOf(false)
        private set
    var confirm by mutableStateOf<Confirm?>(null)
    var trust by mutableStateOf<TrustRequest?>(null)
        private set
    private var lastHost: SshHost? = null
    private var retry: (() -> Unit)? = null
    val canRetry get() = retry != null && failure != null && !busy

    fun retry() { if (canRetry) retry?.invoke() }

    private fun clearResult() {
        failure = null
        tested = false
        retry = null
    }

    private fun execute(
        fallback: Problem,
        repeat: (() -> Unit)? = null,
        block: suspend () -> Unit,
    ) {
        if (busy) return
        clearResult()
        retry = repeat
        // The shell adopts the tunnel and updates navigation in one main-thread callback.
        val next = scope.launch(Dispatchers.Main.immediate, start = CoroutineStart.LAZY) {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: SshFailure) {
                failure = error
                if (error.reason == Problem.KEY_CHANGED) retry = null
            } catch (_: Exception) {
                failure = SshFailure(fallback)
            } finally {
                trust?.answer?.cancel()
                trust = null
                step = null
                task = null
            }
        }
        task = next
        next.start()
    }

    fun load() {
        execute(Problem.HOSTS, ::load) { hosts = book.hosts() }
    }

    fun cancel() {
        if (step != null) {
            trust?.answer?.complete(false)
            task?.cancel()
        }
    }

    fun edit(host: SshHost?) {
        if (busy) return
        if (host == null) {
            clearResult()
            draft = SshDraft()
        } else execute(Problem.READ_KEY, { edit(host) }) {
            // Do not mount an editable form before every secret has been read successfully.
            draft = SshDraft(host, book.credentials(host))
        }
    }

    fun back(leave: () -> Unit) {
        when {
            busy -> cancel()
            draft == null -> leave()
            draft?.dirty == true -> confirm = Confirm.DISCARD
            else -> discard()
        }
    }

    private fun discard() {
        clearResult()
        draft = null
    }

    fun change(action: () -> Unit) {
        if (busy) return
        clearResult()
        action()
        draft?.dirty = true
    }

    fun importKey(target: SshDraft, stream: () -> InputStream?) {
        if (target !== draft || !target.useKey) return
        execute(Problem.KEY_FORMAT) {
            val text = withContext(Dispatchers.IO) { stream()?.use(::readKey) ?: failSsh(Problem.KEY_FORMAT) }
            target.key = text
            target.dirty = true
        }
    }

    fun save() {
        val editor = draft ?: return
        execute(Problem.SAVE) {
            val (host, secrets) = editor.snapshot()
            book.save(editor.original, host, secrets)
            discard()
            hosts = book.hosts()
        }
    }

    fun confirmed() {
        val action = confirm
        confirm = null
        when (action) {
            Confirm.RESET -> change { draft?.reset() }
            Confirm.DISCARD -> discard()
            Confirm.RESTART -> test(restart = true)
            Confirm.DELETE -> {
                val host = draft?.original ?: return
                execute(Problem.SAVE) {
                    book.remove(host)
                    discard()
                    hosts = book.hosts()
                }
            }
            null -> Unit
        }
    }

    fun connect(host: SshHost) {
        execute(Problem.CONNECTION, { hosts?.firstOrNull { it.id == host.id }?.let(::connect) }) {
            step = SshStep.CONNECT
            lastHost = host
            val source = book.origin(host)
            val credentials = source.credentials(host)
            val transferred = connector.open(
                host, credentials,
                trust = { key ->
                    confirmTrust(host, key) {
                        book.pin(host, key)
                        hosts = hosts?.map { if (it.id == host.id) host.copy(pin = key) else it }
                    }
                },
                origin = source,
                progress = { step = it },
                onConnected = onConnected,
            )
            if (!transferred) failSsh(Problem.STALE)
        }
    }

    fun test(restart: Boolean = false) {
        val editor = draft ?: return
        execute(Problem.CONNECTION, { test() }) {
            val (host, secrets) = editor.snapshot()
            lastHost = host
            connector.open(
                host, secrets,
                trust = { key -> confirmTrust(host, key) { editor.accept(host, key) } },
                restart = restart,
                progress = { step = it },
                onConnected = { false }, // A test never publishes the connection or retains a login.
            )
            tested = true
        }
    }

    private suspend fun confirmTrust(host: SshHost, key: HostPin, accepted: suspend () -> Unit) {
        withContext(Dispatchers.Main.immediate) {
            val request = TrustRequest(host, key)
            val owner = task ?: failSsh(Problem.TRUST_CANCELLED)
            owner.ensureActive()
            trust = request
            try {
                if (!request.answer.await()) failSsh(Problem.TRUST_CANCELLED)
                currentCoroutineContext().ensureActive()
                owner.ensureActive()
                accepted()
            } finally {
                if (trust === request) trust = null
            }
        }
    }

    fun failureText(strings: L10n): String? {
        val issue = failure ?: return null
        return with(strings) {
            when (issue.reason) {
                Problem.HOSTS -> remoteErrRefreshHosts
                Problem.READ_KEY -> remoteErrReadKey(commonFailedTryAgain)
                Problem.SAVE -> commonSaveFailedRetry
                Problem.STALE -> remoteErrConnectionReplaced
                Problem.ADDRESS -> remoteSshAddressRequired
                Problem.USER -> remoteSshUsernameRequired
                Problem.PORT -> "$remotePort · 1–65535"
                Problem.PASSWORD -> remoteSshPasswordRequired
                Problem.PRIVATE_KEY -> remoteSshKeyRequired
                Problem.ATTACH -> remoteErrAttachSettings
                Problem.TRUST_CANCELLED -> remoteHostTrustCancelled
                Problem.KEY_CHANGED -> {
                    val received = issue.received
                    val saved = lastHost?.pin
                    if (received == null || saved == null) remoteErrFingerprintChanged else {
                        remoteErrFingerprintChanged + "\n" +
                            remoteHostKeyMismatchDetail(saved.fingerprint, received.fingerprint, received.type)
                    }
                }
                Problem.KEY_FORMAT -> remoteErrKeyUnreadable
                Problem.PASSPHRASE -> remoteErrKeyPassword
                Problem.NEEDS_PASSPHRASE -> remoteErrKeyNeedsPassword
                Problem.AUTH_PASSWORD -> remoteErrUsernamePassword
                Problem.AUTH_KEY -> remoteErrPrivateKeyRejected
                Problem.CONNECTION -> remoteErrSshConnection
                Problem.HANDSHAKE -> remoteErrSshHandshakeTimeout
                Problem.NO_SHELL -> remoteErrNoShell
                Problem.START -> remoteErrDshStart
                Problem.START_TIMEOUT -> remoteErrDshStartTimeout
                Problem.MISSING_DSH -> remoteErrDshMissing
                Problem.DSH_EXITED -> remoteErrDshExited
                Problem.SHARED -> remoteErrSharedInstance
                Problem.TUNNEL -> remoteErrDshPort
                Problem.TOKEN -> remoteErrDshTokenRejected
                Problem.LOGIN -> remoteErrDshSignIn
            }
        }
    }
}
