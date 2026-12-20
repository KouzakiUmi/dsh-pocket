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

    @Test
    fun abandonClosesOnlyMatchingAttemptAndKeepsLegacyOpenCompatible() {
        MockWebServer().use { server ->
            val owner = SessionOwner(publishExecutor = { it() })
            val plugin = NativeSessionPlugin()
            try {
                val attached = Result()
                handle(plugin, owner, "attach", null, attached)
                assertEquals(1, attached.successes)
                val lifetime = (attached.value as Map<*, *>)["lifetime"] as Int
                val host = server.url("/").toString()

                // Legacy open without attempt stays valid and cannot be abandoned by attempt.
                val legacy = Result()
                handle(plugin, owner, "open", mapOf(
                    "lifetime" to lifetime, "binding" to 1, "host" to host, "session" to "a",
                ), legacy)
                assertEquals(1, legacy.successes)
                val legacyReg = (legacy.value as Map<*, *>)["registration"] as Int
                val abandonLegacy = Result()
                handle(plugin, owner, "abandon", mapOf(
                    "lifetime" to lifetime, "session" to "a", "attempt" to 1,
                ), abandonLegacy)
                assertEquals(1, abandonLegacy.successes)
                assertEquals(false, abandonLegacy.value)
                val closeLegacy = Result()
                handle(plugin, owner, "close", mapOf(
                    "lifetime" to lifetime, "session" to "a", "registration" to legacyReg,
                ), closeLegacy)
                assertEquals(1, closeLegacy.successes)
                assertEquals(true, closeLegacy.value)

                // Open with attempt replaces the prior holder attempt and isolates neighbor sessions.
                val first = Result()
                handle(plugin, owner, "open", mapOf(
                    "lifetime" to lifetime, "binding" to 1, "host" to host, "session" to "a", "attempt" to 1,
                ), first)
                assertEquals(1, first.successes)
                val neighbor = Result()
                handle(plugin, owner, "open", mapOf(
                    "lifetime" to lifetime, "binding" to 1, "host" to host, "session" to "b", "attempt" to 3L,
                ), neighbor)
                assertEquals(1, neighbor.successes)
                val neighborReg = (neighbor.value as Map<*, *>)["registration"] as Int

                val wrongAttempt = Result()
                handle(plugin, owner, "abandon", mapOf(
                    "lifetime" to lifetime, "session" to "a", "attempt" to 2,
                ), wrongAttempt)
                assertEquals(1, wrongAttempt.successes)
                assertEquals(false, wrongAttempt.value)

                val second = Result()
                handle(plugin, owner, "open", mapOf(
                    "lifetime" to lifetime, "binding" to 1, "host" to host, "session" to "a", "attempt" to 2,
                ), second)
                assertEquals(1, second.successes)

                val staleAttempt = Result()
                handle(plugin, owner, "abandon", mapOf(
                    "lifetime" to lifetime, "session" to "a", "attempt" to 1,
                ), staleAttempt)
                assertEquals(1, staleAttempt.successes)
                assertEquals(false, staleAttempt.value)

                val matched = Result()
                handle(plugin, owner, "abandon", mapOf(
                    "lifetime" to lifetime, "session" to "a", "attempt" to 2,
                ), matched)
                assertEquals(1, matched.successes)
                assertEquals(true, matched.value)

                val repeated = Result()
                handle(plugin, owner, "abandon", mapOf(
                    "lifetime" to lifetime, "session" to "a", "attempt" to 2,
                ), repeated)
                assertEquals(1, repeated.successes)
                assertEquals(false, repeated.value)

                val missing = Result()
                handle(plugin, owner, "abandon", mapOf(
                    "lifetime" to lifetime, "session" to "missing", "attempt" to 1,
                ), missing)
                assertEquals(1, missing.successes)
                assertEquals(false, missing.value)

                val closeNeighbor = Result()
                handle(plugin, owner, "close", mapOf(
                    "lifetime" to lifetime, "session" to "b", "registration" to neighborReg,
                ), closeNeighbor)
                assertEquals(1, closeNeighbor.successes)
                assertEquals(true, closeNeighbor.value)
            } finally {
                owner.close()
            }
        }
    }

    @Test
    fun openAndAbandonRejectInvalidAttemptArguments() {
        MockWebServer().use { server ->
            val owner = SessionOwner(publishExecutor = { it() })
            val plugin = NativeSessionPlugin()
            try {
                val attached = Result()
                handle(plugin, owner, "attach", null, attached)
                assertEquals(1, attached.successes)
                val lifetime = (attached.value as Map<*, *>)["lifetime"] as Int
                val host = server.url("/").toString()

                val invalidOpenAttempts = listOf<Any?>(0, -2, "1", 1.5, true, Long.MAX_VALUE)
                for (attempt in invalidOpenAttempts) {
                    val bad = Result()
                    handle(plugin, owner, "open", mapOf(
                        "lifetime" to lifetime, "binding" to 1, "host" to host, "session" to "a", "attempt" to attempt,
                    ), bad)
                    assertEquals("attempt=$attempt", 1, bad.errors)
                    assertEquals("attempt=$attempt", "bad_args", bad.code)
                    assertEquals("attempt=$attempt", 0, bad.successes)
                    assertEquals("attempt=$attempt", 0, bad.notImplemented)
                }

                val invalidAbandons = listOf<Map<String, Any?>>(
                    mapOf("lifetime" to lifetime, "session" to "a"),
                    mapOf("lifetime" to lifetime, "attempt" to 1),
                    mapOf("session" to "a", "attempt" to 1),
                    mapOf("lifetime" to lifetime, "session" to "a", "attempt" to 1, "extra" to 1),
                    mapOf("lifetime" to lifetime, "session" to "  ", "attempt" to 1),
                    mapOf("lifetime" to lifetime, "session" to "a", "attempt" to 0),
                    mapOf("lifetime" to lifetime, "session" to "a", "attempt" to -1),
                    mapOf("lifetime" to lifetime, "session" to "a", "attempt" to "1"),
                    mapOf("lifetime" to lifetime, "session" to "a", "attempt" to 1.5),
                    mapOf("lifetime" to lifetime, "session" to "a", "attempt" to true),
                    mapOf("lifetime" to lifetime, "session" to "a", "attempt" to Long.MAX_VALUE),
                )
                for (args in invalidAbandons) {
                    val bad = Result()
                    handle(plugin, owner, "abandon", args, bad)
                    assertEquals("args=$args", 1, bad.errors)
                    assertEquals("args=$args", "bad_args", bad.code)
                    assertEquals("args=$args", 0, bad.successes)
                    assertEquals("args=$args", 0, bad.notImplemented)
                }
            } finally {
                owner.close()
            }
        }
    }

    @Test
    fun abandonRejectsStaleLifetime() {
        MockWebServer().use { server ->
            val owner = SessionOwner(publishExecutor = { it() })
            val plugin = NativeSessionPlugin()
            try {
                val attached = Result()
                handle(plugin, owner, "attach", null, attached)
                assertEquals(1, attached.successes)
                val lifetime = (attached.value as Map<*, *>)["lifetime"] as Int
                val opened = Result()
                handle(plugin, owner, "open", mapOf(
                    "lifetime" to lifetime, "binding" to 1, "host" to server.url("/").toString(), "session" to "a",
                    "attempt" to 7,
                ), opened)
                assertEquals(1, opened.successes)

                handle(plugin, owner, "attach", null, Result())

                val stale = Result()
                handle(plugin, owner, "abandon", mapOf(
                    "lifetime" to lifetime, "session" to "a", "attempt" to 7,
                ), stale)
                assertEquals(1, stale.errors)
                assertEquals("stale_lifetime", stale.code)
                assertEquals(0, stale.successes)
                assertEquals(0, stale.notImplemented)
            } finally {
                owner.close()
            }
        }
    }
}
