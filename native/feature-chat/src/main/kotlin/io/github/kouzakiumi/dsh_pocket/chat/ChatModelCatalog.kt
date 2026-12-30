package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Retain only a recovery hint. The transport message can contain internal URLs or endpoint names. */
enum class ModelRequestFailure { SignIn, Refused, Unavailable, Network, Unsupported, Model }

internal fun modelRequestFailure(error: Exception): ModelRequestFailure? = when (error) {
    is DshHttpException -> when (error.statusCode) {
        401 -> ModelRequestFailure.SignIn
        403 -> ModelRequestFailure.Refused
        404 -> ModelRequestFailure.Unsupported
        408, 429, in 500..599 -> ModelRequestFailure.Unavailable
        else -> null
    }
    is DshTransportException, is DshClosedException -> ModelRequestFailure.Network
    is DshRemoteException -> when (error.code) {
        "session/model-unavailable" -> ModelRequestFailure.Model
        "gateway/not-ready", "gateway/unavailable" -> ModelRequestFailure.Unavailable
        else -> null
    }
    else -> null
}

/** One main-thread owner for the header and both pickers of a single DSH login.
 * Projections, model writes and their confirmations stay session-bound. */
class ChatModelCatalog(
    private val scope: CoroutineScope,
    private val current: () -> Boolean = { true },
    private val read: suspend () -> ModelCatalog,
) {
    // Identity matters even if two consecutive replies have exactly the same model rows.
    class Snapshot internal constructor(
        val catalog: ModelCatalog?, val loading: Boolean, internal val failure: ModelRequestFailure? = null,
    )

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
        !snapshot.loading && snapshot.failure == null && snapshot.catalog != null && ownsLogin()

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
            val completed = try {
                Snapshot(read(), false)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                val failure = modelRequestFailure(e)
                // A short outage mustn't replace the list somebody is browsing with an error page.
                // Auth failures, a closed owner and malformed replies all retire the old rows.
                val cached = pending.catalog?.takeIf {
                    e !is DshClosedException && (failure == ModelRequestFailure.Network ||
                        failure == ModelRequestFailure.Unavailable)
                }
                Snapshot(cached, false, failure)
            }
            if (isActive && !retired && pending === result.value && current()) {
                result.value = completed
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

/** Display-only snapshot shared by the current host's side panel, child sessions and team. */
val LocalHeaderCatalog = compositionLocalOf<ModelCatalog?> { null }
