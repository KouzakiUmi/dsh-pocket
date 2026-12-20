package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionOwner
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionPeer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

/** The real plugin handler and pending Result set, without an Android runtime. */
class NativeSessionPluginTest {
    private class Result : MethodChannel.Result {
        var successes = 0
        var errors = 0
        var notImplemented = 0
        var code: String? = null
        var value: Any? = null

        override fun success(result: Any?) { successes++; value = result }
        override fun error(errorCode: String, errorMessage: String?, errorDetails: Any?) {
            errors++; code = errorCode
        }
        override fun notImplemented() { notImplemented++ }
    }

    private fun handle(plugin: NativeSessionPlugin, owner: SessionOwner, method: String, args: Map<String, Any?>?, result: Result) {
        val handler = NativeSessionPlugin::class.java.getDeclaredMethod(
            "handle", SessionOwner::class.java, MethodCall::class.java, MethodChannel.Result::class.java,
        ).apply { isAccessible = true }
        handler.invoke(plugin, owner, MethodCall(method, args), result)
    }

    private fun scenario(retire: String) {
        MockWebServer().use { server ->
            val queue = LinkedBlockingQueue<() -> Unit>()
            val owner = SessionOwner(publishExecutor = { queue.add(it) })
            val plugin = NativeSessionPlugin()
            val attached = Result()
            handle(plugin, owner, "attach", null, attached)
            assertEquals(1, attached.successes)
            val lifetime = (attached.value as Map<*, *>)["lifetime"] as Int
            val opened = Result()
            handle(plugin, owner, "open", mapOf(
                "lifetime" to lifetime, "binding" to 1, "host" to server.url("/").toString(), "session" to "a",
            ), opened)
            assertEquals(1, opened.successes)
            val registration = (opened.value as Map<*, *>)["registration"] as Int
            val peer = SessionPeer(server)
            peer.ready()
            val id = peer.follow("a")
            peer.snapshot(id, 1)
            queue.poll(5, TimeUnit.SECONDS)!!.invoke()

            val sync = Result()
            handle(plugin, owner, "sync", mapOf(
                "lifetime" to lifetime, "session" to "a", "registration" to registration, "sinceSeq" to 1, "baseline" to true,
            ), sync)
            val pending = queue.poll(5, TimeUnit.SECONDS)!!
            when (retire) {
                "detach" -> handle(plugin, owner, "detach", mapOf("lifetime" to lifetime), Result())
                "attach" -> handle(plugin, owner, "attach", null, Result())
                "engine" -> {
                    NativeSessionPlugin::class.java.getDeclaredField("owner").apply { isAccessible = true }.set(plugin, owner)
                    plugin.onDetachedFromEngine(PluginBinding.create())
                }
            }
            assertEquals(1, sync.errors)
            assertEquals(if (retire == "attach") "stale_lifetime" else "detached", sync.code)
            assertEquals(0, sync.successes)
            assertEquals(0, sync.notImplemented)
            pending()
            assertEquals(1, sync.errors)
            assertEquals(0, sync.successes)
            assertEquals(0, sync.notImplemented)
            owner.close()
        }
    }

    @Test fun detachAnswersPendingSyncExactlyOnce() = scenario("detach")
    @Test fun attachAnswersPendingSyncExactlyOnce() = scenario("attach")
    @Test fun engineDetachAnswersPendingSyncExactlyOnce() = scenario("engine")

    @Test
    fun successfulSyncAlsoAnswersExactlyOnce() {
        MockWebServer().use { server ->
            val queue = LinkedBlockingQueue<() -> Unit>()
            val owner = SessionOwner(publishExecutor = { queue.add(it) })
            val plugin = NativeSessionPlugin()
            val attached = Result()
            handle(plugin, owner, "attach", null, attached)
            val lifetime = (attached.value as Map<*, *>)["lifetime"] as Int
            val opened = Result()
            handle(plugin, owner, "open", mapOf(
                "lifetime" to lifetime, "binding" to 1, "host" to server.url("/").toString(), "session" to "a",
            ), opened)
            val registration = (opened.value as Map<*, *>)["registration"] as Int
            val peer = SessionPeer(server)
            peer.ready()
            val id = peer.follow("a")
            peer.snapshot(id, 1)
            queue.poll(5, TimeUnit.SECONDS)!!.invoke()
            val sync = Result()
            handle(plugin, owner, "sync", mapOf(
                "lifetime" to lifetime, "session" to "a", "registration" to registration, "sinceSeq" to 1, "baseline" to true,
            ), sync)
            queue.poll(5, TimeUnit.SECONDS)!!.invoke()
            assertEquals(1, sync.successes)
            assertEquals(0, sync.errors)
            assertEquals(0, sync.notImplemented)
            owner.close()
        }
    }

    @Test fun openAndAbandonValidateAttemptAndNeverCancelAnotherHolder() {
        SessionOwner().use { owner ->
            val plugin = NativeSessionPlugin()
            fun call(method: String, args: Map<String, Any?>?) =
                Result().also { handle(plugin, owner, method, args, it) }
            val life = (call("attach", null).value as Map<*, *>)["lifetime"] as Int
            owner.background(life) // Exercise the real handler without opening sockets.
            val session = mapOf("lifetime" to life, "session" to "a")
            val open = session + mapOf("binding" to 1, "host" to "http://127.0.0.1/")
            val cancel = session + ("attempt" to 1)
            assertEquals(1, call("open", open).successes)
            assertEquals(false, call("abandon", cancel).value) // Legacy holder.
            assertEquals(1, call("open", open + ("attempt" to 1L)).successes)
            assertEquals(false, call("abandon", session + ("attempt" to 2)).value)

            for (bad in listOf(0, -1, "1", 1.5, true, Long.MAX_VALUE)) {
                assertEquals("bad_args", call("open", open + ("attempt" to bad)).code)
                assertEquals("bad_args", call("abandon", session + ("attempt" to bad)).code)
            }
            for (args in listOf(session, cancel - "session", cancel - "lifetime",
                    cancel + ("extra" to 1), cancel + ("session" to " "))) {
                assertEquals("bad_args", call("abandon", args).code)
            }

            assertEquals(true, call("abandon", cancel).value)
            assertEquals(false, call("abandon", cancel).value)
            call("attach", null)
            assertEquals("stale_lifetime", call("abandon", cancel).code)
        }
    }
}
