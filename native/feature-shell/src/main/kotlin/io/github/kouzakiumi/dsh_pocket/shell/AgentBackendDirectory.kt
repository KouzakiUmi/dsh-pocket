package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.chat.AgentSessionCatalog
import io.github.kouzakiumi.dsh_pocket.chat.invalidatesAgentHistory
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendsSnapshot
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Main-thread owned by exactly one login. The drawer and the picker may both need the
 * same initial probe. A dismissed visitor stops waiting without cancelling the other.
 * The on-disk list has no way to populate this authenticated snapshot.
 */
internal class AgentBackendDirectory(
    private val scope: CoroutineScope,
    private val current: () -> Boolean,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val readLive: (suspend (String) -> AgentBackendsSnapshot)? = null,
    val sessionSnapshots: AgentSessionCatalog? = null,
    private val read: suspend (String, Boolean) -> AgentBackendsSnapshot,
) {
    private var retired = false
    private var language: String? = null
    private var completed = 0L
    private var latest by mutableStateOf<AgentBackendsSnapshot?>(null, referentialEqualityPolicy())
    private var pending: Deferred<AgentBackendsSnapshot>? = null
    private var waiters = 0

    fun active(): Boolean = !retired && current()

    fun snapshot(lang: String): AgentBackendsSnapshot? =
        latest?.takeIf { language == lang && active() }

    suspend fun list(lang: String, refresh: Boolean = false): AgentBackendsSnapshot {
        currentCoroutineContext().ensureActive()
        if (!active()) throw DshClosedException()
        if (language != lang) {
            clear()
            language = lang
        }
        if (!refresh && now() - completed in 0L until 3_000L) snapshot(lang)?.let { return it }
        val request = pending ?: run {
            if (refresh) latest = null
            lateinit var task: Deferred<AgentBackendsSnapshot>
            task = scope.async(start = CoroutineStart.LAZY) {
                val started = sessionSnapshots?.revision ?: 0L
                try {
                    val result = readWhenReady({ pending === task && active() }) { read(lang, refresh) }
                    sessionSnapshots?.confirm(result.backends, started, result.live)
                    completed = now()
                    latest = result
                    result
                } catch (error: Exception) {
                    if (pending === task && error.invalidatesAgentHistory()) sessionSnapshots?.rejectAll(started)
                    if (pending === task) latest = null
                    throw error
                } finally {
                    if (pending === task) pending = null
                }
            }
            pending = task
            waiters = 0
            task
        }
        waiters++
        try {
            val result = request.await()
            currentCoroutineContext().ensureActive()
            if (snapshot(lang) !== result) throw DshClosedException()
            return result
        } finally {
            if (pending === request && --waiters == 0) {
                pending = null
                request.cancel()
            }
        }
    }

    /** Fast live-session-only read (`only: []`), never triggering CLI detection. */
    suspend fun live(lang: String): List<AgentLiveSession> {
        currentCoroutineContext().ensureActive()
        if (!active()) throw DshClosedException()
        val fast = readLive ?: return list(lang).live
        val started = sessionSnapshots?.revision ?: 0L
        return try {
            val result = readWhenReady({ active() }) { fast(lang) }
            sessionSnapshots?.confirm(result.backends, started, result.live)
            result.live
        } catch (error: Exception) {
            if (error.invalidatesAgentHistory()) sessionSnapshots?.rejectAll(started)
            throw error
        }
    }

    fun retire() {
        retired = true
        sessionSnapshots?.retire()
        clear()
    }

    private fun clear() {
        val previous = pending
        pending = null
        latest = null
        previous?.cancel()
    }
}
