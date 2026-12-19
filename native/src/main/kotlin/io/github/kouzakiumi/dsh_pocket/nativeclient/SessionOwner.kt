package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.io.Closeable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Engine-scoped lifecycle for passive read-only sessions.
 * The monitor protects registrations, not the transcript: only the transport
 * queue reads that, copying the cursor before posting to the UI queue. */
class SessionOwner(
    private val publishExecutor: ((() -> Unit) -> Unit)? = null,
    private val onPublish: (Int, String, Int) -> Unit = { _, _, _ -> },
    private val onAuthRequired: (Int) -> Unit = {},
    private val onStopped: (Int, String, SessionWatch.Reason) -> Unit = { _, _, _ -> },
    private val loopbackOnly: Boolean = true,
) : Closeable {
    private val sessions = mutableMapOf<String, SessionWatch>()
    private var host: HttpUrl? = null
    private var transport: SessionTransport? = null
    private var generation = 0
    private var foreground = true
    private var disposed = false
    private var paused = false
    private var epoch = 0L
    private var connectionEpoch = -1L
    private var connections = 0
    private var pages = 0
    private var pagesCanceled = 0
    private var publishes = 0
    private var staleDrops = 0
    private var authPauses = 0

    @Synchronized
    fun open(host: String, cookie: String?, session: String): Int {
        val url = host.toHttpUrl()
        if (loopbackOnly) require(url.host in setOf("127.0.0.1", "::1", "localhost"))
        require(url.isHttps || url.host in setOf("127.0.0.1", "::1", "localhost"))
        require(url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null)
        require(session.isNotBlank())
        require(cookie == null || (cookie.isNotBlank() && cookie.all { it in ' '..'~' }))
        if (disposed) return generation
        if (url != this.host) {
            // SessionTransport validates HTTPS/loopback in its constructor.
            // Build first: a rejected candidate must not retire the live one.
            val candidate = createTransport(url, cookie, generation + 1)
            // Never move a watch between transport queues, even for identical IDs.
            transport?.close()
            sessions.clear()
            paused = false
            this.host = url
            generation++
            transport = candidate
        }
        if (session !in sessions) {
            val watch = SessionWatch(session)
            sessions[session] = watch
            if (foreground) transport!!.subscribe(watch)
        }
        return generation
    }

    @Synchronized
    fun close(session: String) {
        val watch = sessions.remove(session) ?: return
        transport!!.cancel(watch)
    }

    @Synchronized
    fun background() {
        if (disposed || !foreground) return
        foreground = false
        epoch++
        // cancel and subsequent subscribe run FIFO on the same transport.
        sessions.values.forEach { transport!!.cancel(it) }
    }

    @Synchronized
    fun foreground() {
        if (disposed || foreground) return
        foreground = true
        sessions.values.forEach { transport!!.subscribe(it) }
    }

    @Synchronized
    fun resume(cookie: String) {
        require(cookie.isNotBlank() && cookie.all { it in ' '..'~' })
        if (disposed || !paused) return
        transport!!.resume(cookie)
        paused = false
    }

    @Synchronized
    override fun close() {
        if (disposed) return
        disposed = true
        foreground = false
        sessions.clear()
        transport?.close()
        transport = null
        host = null
    }

    @Synchronized
    fun stats(): Map<String, Any> = mapOf(
        "generation" to generation, "foreground" to foreground, "sessions" to sessions.keys.toList(),
        "subscriptions" to if (foreground && !paused) sessions.size else 0,
        "connections" to connections, "pages" to pages, "pagesCanceled" to pagesCanceled,
        "publishes" to publishes, "staleDrops" to staleDrops, "authPauses" to authPauses,
    )

    /** Copies rows on the transport queue, then applies the same generation and
     * subscription fence as published events before delivering to the caller. */
    fun rows(session: String, onRows: (Map<String, Any>?) -> Unit) {
        var rejected = false
        // Enqueue while holding the monitor so readRows and close stay ordered.
        synchronized(this) {
            val watch = sessions[session]
            val source = generation
            val subscription = connectionEpoch
            if (disposed || watch == null || !foreground || paused || transport == null) {
                rejected = true
            } else {
                transport!!.readRows(watch) { readable ->
                    val snapshot = readable?.let {
                        SessionRows.snapshot(source, session, it.transcript, it.revision, it.ready)
                    }
                    deliver {
                        val allowed = synchronized(this) {
                            !disposed && source == generation && foreground && !paused &&
                                subscription == epoch && sessions[session] === watch
                        }
                        // Callback encoding can be large; never run it under the owner monitor.
                        onRows(if (allowed) snapshot else null)
                    }
                }
            }
        }
        if (rejected) deliver { onRows(null) }
    }

    private fun createTransport(url: HttpUrl, cookie: String?, source: Int) = SessionTransport(
        url.toString(), cookie,
        onConnectionStarted = {
            synchronized(this) {
                if (!disposed && source == generation) {
                    connections++
                    connectionEpoch = epoch
                }
            }
        },
        onPageStarted = { synchronized(this) { pages++ } },
        onPageCanceled = { synchronized(this) { pagesCanceled++ } },
        onPublish = { watch -> publish(source, watch, watch.transcript.cursor) },
        onAuthRequired = { authRequired(source) },
        onStopped = { watch, reason -> stopped(source, watch, reason) },
    )

    private fun deliver(action: () -> Unit) {
        val task = { action() }
        if (publishExecutor == null) task() else publishExecutor.invoke(task)
    }

    @Synchronized
    private fun publish(source: Int, watch: SessionWatch, cursor: Int) {
        val session = sessions.entries.firstOrNull { it.value === watch }?.key
        // A quick background/foreground pair can complete before the old
        // transport queue has reached cancel. Only a fresh socket may publish.
        val subscription = connectionEpoch
        if (session == null || !foreground || subscription != epoch) {
            staleDrops++
            return
        }
        deliver {
            val allowed = synchronized(this) {
                if (source != generation || subscription != epoch || sessions[session] !== watch) {
                    staleDrops++
                    false
                } else {
                    publishes++
                    true
                }
            }
            if (allowed) {
                onPublish(source, session, cursor)
            }
        }
    }

    @Synchronized
    private fun authRequired(source: Int) {
        if (disposed || source != generation) return
        paused = true
        val pause = ++authPauses
        deliver {
            val allowed = synchronized(this) {
                !disposed && source == generation && paused && pause == authPauses
            }
            if (allowed) onAuthRequired(source)
        }
    }

    @Synchronized
    private fun stopped(source: Int, watch: SessionWatch, reason: SessionWatch.Reason) {
        if (!foreground || connectionEpoch != epoch) return
        val session = sessions.entries.firstOrNull { it.value === watch }?.key ?: return
        sessions.remove(session)
        deliver {
            val allowed = synchronized(this) {
                !disposed && source == generation && session !in sessions
            }
            if (allowed) onStopped(source, session, reason)
        }
    }
}
