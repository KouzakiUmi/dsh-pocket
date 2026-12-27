package io.github.kouzakiumi.dsh_pocket.ssh

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Logger
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UserInfo
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val LOOPBACK = "127.0.0.1"

internal interface SshLogin {
    val connected: Boolean
    suspend fun authenticate(
        host: SshHost,
        secrets: SshSecrets,
        verify: suspend (HostPin) -> Unit,
    )
    fun close()
}

internal interface SshTransport : SshLogin {
    suspend fun managed(host: SshHost, action: ManagedAction): DshEndpoint
    suspend fun probe(port: Int)
    fun forward(socket: Socket, port: Int, released: () -> Unit)
}

private val quiet = object : Logger {
    override fun isEnabled(level: Int) = false
    override fun log(level: Int, message: String?) = Unit
}

internal fun sshFingerprint(blob: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(blob)
    return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest)
}

/** JSch calls check synchronously after authenticating the host key and before sending credentials. */
private class CheckHost(verify: suspend (HostPin) -> Unit) : HostKeyRepository {
    private var firstCheck: (suspend (HostPin) -> Unit)? = verify
    private var trusted: HostPin? = null
    var refused: SshFailure? = null
        private set
    val verified get() = trusted != null

    override fun check(host: String, key: ByteArray): Int {
        val presented = HostPin(HostKey(host, key).type, sshFingerprint(key))
        trusted?.let { return if (it == presented) HostKeyRepository.OK else HostKeyRepository.CHANGED }
        val verify = firstCheck ?: return HostKeyRepository.CHANGED
        // A live SSH session must not retain the form, credential holder, or Activity callback.
        firstCheck = null
        return try {
            runBlocking { verify(presented) }
            trusted = presented
            HostKeyRepository.OK
        } catch (error: SshFailure) {
            refused = error
            HostKeyRepository.CHANGED
        } catch (_: Exception) {
            refused = SshFailure(Problem.TRUST_CANCELLED)
            HostKeyRepository.CHANGED
        }
    }

    override fun getKnownHostsRepositoryID() = "Pocket"
    override fun getHostKey() = emptyArray<HostKey>()
    override fun getHostKey(host: String?, type: String?) = emptyArray<HostKey>()
    override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
    override fun remove(host: String?, type: String?) = Unit
    override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
}

/** One connection attempt. No global JSch configuration, agent identities or platform provider changes. */
internal class JschTransport : SshTransport, SshExecTransport {
    private val socket = Socket(Proxy.NO_PROXY)
    private var session: Session? = null
    override val connected get() = session?.isConnected == true && !socket.isClosed

    // A read in SocketInputStream is not interrupted by Thread.interrupt. Cancel the socket too.
    private suspend fun <T : Any> bounded(limit: Long, timeout: Problem, block: suspend () -> T): T {
        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(limit) {
                val finished = AtomicBoolean()
                val guard = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        if (!finished.get()) runCatching { socket.close() }
                    }
                }
                try {
                    block()
                } finally {
                    finished.set(true)
                    guard.cancel()
                }
            } ?: failSsh(timeout)
        }
    }

    override suspend fun authenticate(host: SshHost, secrets: SshSecrets, verify: suspend (HostPin) -> Unit) {
        val check = CheckHost(verify)
        try {
            bounded(120_000, Problem.HANDSHAKE) {
                val jsch = JSch().apply { setInstanceLogger(quiet) }
                val connection = jsch.getSession(host.user, host.host, host.port)
                session = connection
                try {
                    connection.setDaemonThread(true)
                    connection.setSocketFactory(object : SocketFactory {
                        override fun createSocket(address: String, port: Int): Socket {
                            require(address == host.host && port == host.port)
                            socket.connect(InetSocketAddress(address, port), 12_000)
                            return socket
                        }

                        override fun getInputStream(socket: Socket) = socket.getInputStream()
                        override fun getOutputStream(socket: Socket) = socket.getOutputStream()
                    })
                    connection.setHostKeyRepository(check)
                    connection.setConfig("StrictHostKeyChecking", "yes")
                    connection.setConfig("server_host_key", hostKeyTypes(host.pin))
                    // The optional ML-KEM adapter in JSch 2.28 targets newer BC packages.
                    // Use the same BC-backed Curve25519 / Ed25519 classes on ART and in JVM fixtures.
                    connection.setConfig("xdh", "com.jcraft.jsch.bc.XDH")
                    connection.setConfig("ssh-ed25519", "com.jcraft.jsch.bc.SignatureEd25519")
                    connection.setConfig("kex", KEX)
                    connection.setConfig("CheckKexes", "curve25519-sha256,curve25519-sha256@libssh.org")
                    connection.setConfig("MaxAuthTries", "1")
                    if (host.compression) {
                        connection.setConfig("compression.c2s", "zlib@openssh.com,none")
                        connection.setConfig("compression.s2c", "zlib@openssh.com,none")
                    }
                    connection.setServerAliveInterval(15_000)
                    connection.setServerAliveCountMax(2)
                    if (host.privateKey) {
                        connection.setConfig("PreferredAuthentications", "publickey")
                        addIdentity(jsch, secrets)
                    } else {
                        connection.setConfig("PreferredAuthentications", "password,keyboard-interactive")
                        val password = secrets.password.toByteArray()
                        try {
                            connection.setPassword(password)
                        } finally {
                            password.fill(0)
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    runInterruptible { connection.connect(20_000) }
                    if (!check.verified || !connected) failSsh(Problem.CONNECTION)
                } finally {
                    jsch.removeAllIdentity()
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: SshFailure) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            check.refused?.let { throw it }
            if (error.cause is SocketTimeoutException) failSsh(Problem.HANDSHAKE)
            if (error is JSchException && error.message?.startsWith("Auth ") == true) {
                failSsh(if (host.privateKey) Problem.AUTH_KEY else Problem.AUTH_PASSWORD)
            }
            failSsh(Problem.CONNECTION)
        }
    }

    override suspend fun execute(command: String): SshCommand =
        openCommand(session ?: failSsh(Problem.CONNECTION), command)

    override suspend fun managed(host: SshHost, action: ManagedAction): DshEndpoint {
        val ssh = session ?: failSsh(Problem.CONNECTION)
        return bounded(90_000, Problem.START_TIMEOUT) {
            val launch = ManagedDsh(host, action, ssh.serverVersion.contains("OpenSSH_for_Windows", true))
            val reply = LaunchReply(launch.marker)
            val channel = ssh.openChannel("exec") as ChannelExec
            try {
                channel.setCommand(launch.command)
                channel.setInputStream(ByteArrayInputStream(launch.input))
                channel.setOutputStream(reply)
                channel.setErrStream(object : OutputStream() {
                    override fun write(b: Int) = Unit
                    override fun write(b: ByteArray, off: Int, len: Int) = Unit
                })
                runInterruptible { channel.connect(10_000) }
                reply.result.await()
            } finally {
                channel.disconnect()
            }
        }
    }

    private fun direct(port: Int): ChannelDirectTCPIP {
        val ssh = session ?: failSsh(Problem.CONNECTION)
        return (ssh.openChannel("direct-tcpip") as ChannelDirectTCPIP).apply {
            setHost(LOOPBACK)
            setPort(port)
            setOrgIPAddress(LOOPBACK)
        }
    }

    override suspend fun probe(port: Int) {
        bounded(11_000, Problem.TUNNEL) {
            val channel = direct(port)
            try {
                // With no input stream JSch synchronously waits for SSH_MSG_CHANNEL_OPEN_CONFIRMATION.
                runInterruptible { channel.connect(10_000) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failSsh(Problem.TUNNEL)
            } finally {
                channel.disconnect()
            }
        }
    }

    override fun forward(socket: Socket, port: Int, released: () -> Unit) {
        val channel = direct(port)
        try {
            channel.setOrgPort(socket.port)
            channel.setInputStream(object : FilterInputStream(socket.getInputStream()) {
                override fun close() {
                    released()
                }
            })
            channel.setOutputStream(socket.getOutputStream())
            // With input attached JSch owns the stream pump and closes both ends on open failure.
            channel.connect(10_000)
        } catch (error: Exception) {
            channel.disconnect()
            throw error
        }
    }

    override fun close() {
        runCatching { socket.close() }
        runCatching { session?.disconnect() }
    }

    companion object {
        private const val KEX = "curve25519-sha256,curve25519-sha256@libssh.org," +
            "ecdh-sha2-nistp256,ecdh-sha2-nistp384,ecdh-sha2-nistp521," +
            "diffie-hellman-group16-sha512,diffie-hellman-group14-sha256"

        private fun hostKeyTypes(pin: HostPin?): String {
            val algorithms = listOf(
                "ssh-ed25519", "ecdsa-sha2-nistp256", "ecdsa-sha2-nistp384", "ecdsa-sha2-nistp521",
                "rsa-sha2-512", "rsa-sha2-256",
            )
            // In particular, a server that also advertises Ed25519 may already be pinned by RSA.
            val type = pin?.type.orEmpty()
            return algorithms.sortedByDescending { it == type || "rsa" in type && it.startsWith("rsa-") }
                .joinToString(",")
        }

        private fun addIdentity(jsch: JSch, secrets: SshSecrets) {
            val pem = (secrets.privateKey.trim() + "\n").toByteArray()
            val pass = secrets.passphrase.takeUnless { it.isEmpty() }?.toByteArray()
            try {
                jsch.addIdentity("Pocket", pem, null, pass)
                if (jsch.identityRepository.identities.any { it.isEncrypted }) failSsh(Problem.NEEDS_PASSPHRASE)
            } catch (error: SshFailure) {
                throw error
            } catch (error: Exception) {
                if (pass != null && error.message?.contains("passphrase", true) == true) {
                    failSsh(Problem.PASSPHRASE)
                }
                failSsh(Problem.KEY_FORMAT)
            } finally {
                pem.fill(0)
                pass?.fill(0)
            }
        }
    }
}
