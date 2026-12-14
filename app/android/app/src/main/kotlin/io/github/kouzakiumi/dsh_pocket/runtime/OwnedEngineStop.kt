package io.github.kouzakiumi.dsh_pocket.runtime

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Process
import android.system.Os
import android.system.OsConstants
import java.util.UUID
import kotlin.concurrent.thread

/** One private connection per launch. The engine connects OUT to the App, so it has no public stop endpoint.
 * Only a peer with the App UID is eligible. The connected fd never retargets a recycled port or PID. */
internal class OwnedEngineStop private constructor(val address: String, private val server: LocalServerSocket) : AutoCloseable {
    private var socket: LocalSocket? = null
    private var closed = false
    private var requested = false

    private fun listen() = thread(name="dsh-stop-owner",isDaemon=true) {
        try {
            while (true) {
                val peer = server.accept()
                val owned = runCatching { peer.peerCredentials.uid == Process.myUid() }.getOrDefault(false)
                val bound = synchronized(this) { if (!closed && owned && socket == null) { socket = peer; true } else false }
                if (bound) break
                runCatching { peer.close() }
                if (synchronized(this) { closed }) break
            }
        } catch (_: Exception) { /* Pipe fallback remains available. */ }
        finally { runCatching { server.close() } }
    }

    /** Does not wait for a peer to appear, and never writes twice. Called outside RuntimeController's monitor. */
    fun request(): Boolean {
        val peer = synchronized(this) {
            if (closed || requested || socket == null) return false
            requested = true; socket
        } ?: return false
        return runCatching {
            peer.soTimeout = 450
            peer.outputStream.write(byteArrayOf(115,116,111,112,10)); peer.outputStream.flush()
            val expected = byteArrayOf(111,107,10)
            expected.all { peer.inputStream.read() == it.toInt() }
        }.getOrDefault(false)
    }

    override fun close() {
        val peer = synchronized(this) { if (closed) return; closed=true; socket.also { socket=null } }
        runCatching { Os.shutdown(server.fileDescriptor, OsConstants.SHUT_RDWR) }
        runCatching { server.close() }
        if (peer != null) {
            runCatching { Os.shutdown(peer.fileDescriptor,OsConstants.SHUT_RDWR) }
            runCatching { peer.close() }
        }
    }

    companion object {
        const val ENV = "DSH_GO_STOP_ADDRESS"
        fun open(): OwnedEngineStop? = runCatching {
            val address="dsh-go-stop-" + UUID.randomUUID().toString().replace("-","")
            OwnedEngineStop(address,LocalServerSocket(address)).also { it.listen() }
        }.getOrNull()
    }
}
