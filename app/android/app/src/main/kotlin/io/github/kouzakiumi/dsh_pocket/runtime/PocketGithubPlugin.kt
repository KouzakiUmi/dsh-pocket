package io.github.kouzakiumi.dsh_pocket.runtime

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Process
import android.system.Os
import android.system.OsConstants
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import java.io.IOException
import kotlin.concurrent.thread

internal class PocketGithubPlugin : FlutterPlugin {
    private lateinit var bridge: PocketGithubBridge
    private lateinit var channel: MethodChannel

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        bridge = RuntimeController.get(binding.applicationContext).pocketGithub
        channel = MethodChannel(binding.binaryMessenger, "dsh/pocket_github")
        channel.setMethodCallHandler { call, result ->
            if (call.method == "setAccount") result.success(bridge.setAccount(call.arguments))
            else result.notImplemented()
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel.setMethodCallHandler(null)
        bridge.setAccount(null)
    }
}

/** Abstract AF_UNIX only. The reciprocal UID check is in the guest gh launcher. */
internal class PocketGithubSocket(private val request: PocketGithubRequest) : AutoCloseable {
    private val server = LocalServerSocket("dsh-pocket-gh-" + Process.myUid())
    private var client: LocalSocket? = null
    private var closed = false

    init {
        thread(name = "pocket-gh", isDaemon = true) {
            try {
                while (true) {
                    val peer = server.accept()
                    try {
                        synchronized(this) {
                            if (closed) return@thread
                            client = peer
                        }
                        peer.soTimeout = 500
                        request(peer.peerCredentials.uid, peer.inputStream, peer.outputStream)
                    } catch (_: IOException) {
                        // Timed out, disconnected or retired during a request.
                    } finally {
                        synchronized(this) { client = null }
                        runCatching { peer.close() }
                    }
                }
            } catch (_: IOException) {
                // Listener shutdown unblocks accept().
            } finally {
                close()
            }
        }
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        runCatching { Os.shutdown(server.fileDescriptor, OsConstants.SHUT_RDWR) }
        runCatching { server.close() }
        client?.let { runCatching { Os.shutdown(it.fileDescriptor, OsConstants.SHUT_RDWR) } }
    }
}
