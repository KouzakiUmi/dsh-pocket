package io.github.kouzakiumi.dsh_pocket.runtime

import java.io.InputStream
import java.io.OutputStream

internal typealias PocketGithubRequest = (uid: Int, input: InputStream, output: OutputStream) -> Unit

/** The tools account may be restored before startup. Only a ready, normal run can use it. */
internal class PocketGithubBridge(
    private val appUid: Int,
    private val listen: (PocketGithubRequest) -> AutoCloseable,
) {
    private var line: ByteArray? = null
    private var run: Int? = null
    private var listener: AutoCloseable? = null

    @Synchronized fun setAccount(argument: Any?): Boolean {
        val token = if (argument is Map<*, *> && "token" in argument) argument["token"] else argument
        disconnect()
        line?.fill(0)
        line = null
        if (token == null) return true
        // Match the guest's maximum 4096-byte, LF-terminated ASCII response.
        if (token !is String || token.length !in 1..4095 || token.any { it.code !in 33..126 }) return false
        line = ByteArray(token.length + 1) { if (it == token.length) 10 else token[it].code.toByte() }
        return connect()
    }

    @Synchronized fun setRun(normalGeneration: Int?) {
        if (run != normalGeneration) disconnect()
        run = normalGeneration
        connect()
    }

    private fun disconnect() {
        listener?.close()
        listener = null
    }

    private fun connect(): Boolean {
        val generation = run ?: return true
        val grant = line ?: return true
        if (listener != null) return true
        return try {
            listener = listen { uid, input, output ->
                // Never wait for client input under the lock. Logout can interrupt a partial request.
                if (uid == appUid && "gh-v1\n".all { input.read() == it.code }) {
                    synchronized(this) {
                        if (run == generation && line === grant && listener != null) output.write(grant)
                    }
                }
            }
            true
        } catch (_: Exception) {
            // A failed bind cannot fall back to a TCP listener or expose details to Dart.
            false
        }
    }
}
