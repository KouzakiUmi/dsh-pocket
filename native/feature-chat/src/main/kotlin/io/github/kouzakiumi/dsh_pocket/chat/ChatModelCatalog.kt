package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One main-thread owner for the header and both pickers of a single DSH login.
 * Projections, model writes and their confirmations stay session-bound. */
class ChatModelCatalog(
    private val scope: CoroutineScope,
    private val current: () -> Boolean = { true },
    private val read: suspend () -> ModelCatalog,
) {
    // Identity matters even if two consecutive replies have exactly the same model rows.
    class Snapshot internal constructor(val catalog: ModelCatalog?, val loading: Boolean)

    private val result = MutableStateFlow(Snapshot(null, true))
    val state = result.asStateFlow()
    private var job: Job? = null
    private var retired = false

    fun start() {
        if (job == null) refresh()
    }

    /** A second tap joins the in-flight read. Reconnect and settings events still supersede it. */
    internal fun retry() {
        if (!result.value.loading) refresh()
    }

    internal fun ownsLogin(): Boolean = !retired && current()

    fun accepts(snapshot: Snapshot) = snapshot === result.value &&
        !snapshot.loading && snapshot.catalog != null && ownsLogin()

    /** A new session's first ready joins the login read. Later ready events mean reconnect. */
    fun hostChanged(revision: Long) {
        // SessionDirectory already owns the one interrupted-read retry. A late first ready
        // must not replay an exhausted read or an authentication failure.
        if (revision > 1L) refresh()
    }

    fun refresh() {
        if (retired || !current()) return
        job?.cancel()
        val pending = Snapshot(result.value.catalog, true)
        result.value = pending
        job = scope.launch {
            if (!current()) return@launch
            val catalog = try {
                read()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null // Offer explicit retry without exposing transport details.
            }
            if (isActive && !retired && pending === result.value && current()) {
                result.value = Snapshot(catalog, false)
            }
        }
    }

    fun invalidate() {
        job?.cancel()
        job = null
        result.value = Snapshot(null, true)
    }

    fun retire() {
        retired = true
        invalidate()
    }
}

val LocalChatModelCatalog = staticCompositionLocalOf<ChatModelCatalog?> { null }
