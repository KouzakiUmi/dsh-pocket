package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionOwner
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionPeer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test

/** The real plugin handler and pending Result set, without an Android runtime. */
class NativeSessionPluginTest {
    private class Result : MethodChannel.Result {
        var successes = 0
        var errors = 0
        var notImplemented = 0
        var code: String? = null
        var details: Any? = null
        var value: Any? = null

        override fun success(result: Any?) { successes++; value = result }
        override fun error(errorCode: String, errorMessage: String?, errorDetails: Any?) {
            errors++; code = errorCode; details = errorDetails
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
            // Dart may already be connected when the native follow is still
            // waiting for the Host snapshot. The same registration recovers.
            val waiting = Result()
            handle(plugin, owner, "sync", mapOf(
                "lifetime" to lifetime, "session" to "a", "registration" to registration, "sinceSeq" to -1, "baseline" to true,
            ), waiting)
            queue.poll(5, TimeUnit.SECONDS)!!.invoke()
            assertEquals("awaiting_snapshot", waiting.code)
            assertEquals(1, waiting.errors)
            assertEquals(0, waiting.successes)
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

    @Test fun authPauseRejectsSameBindingOpenAndValidSyncWithGeneration() {
        val allow401 = CountDownLatch(1)
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    allow401.await(5, TimeUnit.SECONDS)
                    return MockResponse().setResponseCode(401)
                }
            }
            val queue = LinkedBlockingQueue<() -> Unit>()
            val auth = LinkedBlockingQueue<Pair<Int, Int>>()
            val owner = SessionOwner(
                publishExecutor = { queue.add(it) },
                onAuthRequired = { life, gen -> auth.add(life to gen) },
            )
            val plugin = NativeSessionPlugin()
            fun call(method: String, args: Map<String, Any?>?) =
                Result().also { handle(plugin, owner, method, args, it) }
            fun settle(res: Result): Result {
                if (res.errors == 0 && res.successes == 0) queue.poll(5, TimeUnit.SECONDS)!!.invoke()
                return res
            }
            try {
                val host = server.url("/").toString()
                val life = (call("attach", null).value as Map<*, *>)["lifetime"] as Int
                val base = mapOf("lifetime" to life, "binding" to 1, "host" to host, "cookie" to "dsh-auth-test=expired")
                val openedA = call("open", base + ("session" to "a"))
                assertEquals(1, openedA.successes)
                val openValue = openedA.value as Map<*, *>
                val generation = openValue["generation"] as Int
                val regA = openValue["registration"] as Int

                // Release the 401 only after session "a" is registered and open returned.
                allow401.countDown()
                queue.poll(5, TimeUnit.SECONDS)!!.invoke()
                assertEquals(life to generation, auth.poll(5, TimeUnit.SECONDS))
                assertEquals(1, owner.stats(life)["authPauses"])

                val openedB = call("open", base + ("session" to "b"))
                assertEquals(0, openedB.successes)
                assertEquals(1, openedB.errors)
                assertEquals(0, openedB.notImplemented)
                assertEquals("auth_required", openedB.code)
                assertTrue(openedB.details is Int)
                assertEquals(generation, openedB.details)
                assertEquals(listOf("a"), owner.stats(life)["sessions"])

                val validSync = settle(call("sync", mapOf(
                    "lifetime" to life, "session" to "a", "registration" to regA, "sinceSeq" to -1, "baseline" to true,
                )))
                assertEquals(0, validSync.successes)
                assertEquals(1, validSync.errors)
                assertEquals(0, validSync.notImplemented)
                assertEquals("auth_required", validSync.code)
                assertTrue(validSync.details is Int)
                assertEquals(generation, validSync.details)

                val staleSync = settle(call("sync", mapOf(
                    "lifetime" to life, "session" to "a", "registration" to regA + 1, "sinceSeq" to -1, "baseline" to true,
                )))
                assertEquals(0, staleSync.successes)
                assertEquals(1, staleSync.errors)
                assertEquals(0, staleSync.notImplemented)
                assertEquals("no_session", staleSync.code)
                assertNull(staleSync.details)
            } finally {
                allow401.countDown()
                owner.close()
            }
        }
    }
}
