package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest

/** Owned by the live chat. Neither the overview nor the sheet owns a stream. */
class WorktreeSession internal constructor(
    internal val client: WorktreeClient,
    private val scope: CoroutineScope,
    private val available: suspend () -> Boolean = client::supported,
    private val follow: suspend ((WorktreeReading) -> Unit) -> Unit = client::follow,
) {
    internal var supported by mutableStateOf(false)
        private set
    internal var reading by mutableStateOf<WorktreeReading?>(null)
        private set
    internal var loading by mutableStateOf(true)
        private set
    internal var opened by mutableStateOf(false)
        private set
    private val generation = MutableStateFlow(0)
    private var refresh: Job? = null
    private var watching = false

    internal suspend fun watch() {
        generation.collectLatest {
            loading = true
            reading = null
            try {
                supported = available() && client.host.live()
                if (supported) {
                    watching = true
                    follow { snapshot ->
                        reading = snapshot
                        loading = false
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Leave the overview available for explicit retry after a stream failure.
            } finally {
                watching = false
                reading = null
                loading = false
            }
        }
    }

    internal fun retry() {
        if (client.host.live()) generation.value++
    }

    internal fun revisit() {
        if (!client.host.live() || refresh?.isActive == true) return
        if (!watching) {
            if (!loading) retry()
            return
        }
        val before = generation.value
        refresh = scope.launch {
            try {
                client.revisit()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (generation.value == before) retry()
            }
        }
    }

    internal fun open() {
        if (!supported || !client.host.live() || opened) return
        opened = true
        revisit()
    }

    internal fun close() { opened = false }
}

@Composable
fun rememberWorktreeSession(
    carrier: DshCarrier, session: String, strings: L10n, readOnly: Boolean, current: () -> Boolean,
): WorktreeSession? {
    if (readOnly || session.isBlank() || !current() || !carrier.allowsEndpoint("worktreeUi/follow")) return null
    val revision = pluginSurfaceRevision.longValue
    return key(PresetOwnerKey(carrier), session, revision) {
        val host = rememberPaneHost(carrier) { current() && revision == pluginSurfaceRevision.longValue }
        val scope = rememberCoroutineScope()
        val tree = remember { WorktreeSession(WorktreeClient(host, session), scope) }
        LaunchedEffect(tree) { tree.watch() }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(tree, lifecycle) {
            var first = true
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (!first) tree.revisit()
                first = false
                awaitCancellation()
            }
        }
        if (tree.opened) WorktreeSheet(tree, strings)
        tree
    }
}
