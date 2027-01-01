package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*

internal data class WorktreeCleanup(val revision: Int, val status: String)

internal suspend fun cleanupFailed(
    current: () -> Boolean,
    read: suspend (Int?) -> WorktreeCleanup?,
): Boolean {
    return try {
        if (!current()) return false
        val first = read(null)
        val result = if (first?.status == "scheduled" && current()) read(first.revision) else first
        current() && result?.status == "failed"
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        // Optional Host capability. An unavailable result says nothing about archive success.
        false
    }
}

/** Read only the receipts for the newly archived IDs, never the full archived inventory. */
suspend fun trackWorktreeCleanup(carrier: DshCarrier?, ids: Set<String>, current: () -> Boolean): Boolean {
    if (carrier == null || ids.isEmpty() || !current()) return false
    val revision = pluginSurfaceRevision.longValue
    val host = PresetHost(carrier) { current() && pluginSurfaceRevision.longValue == revision }
    val client = WorktreeClient(host, ids.first())
    try {
        if (!host.allows("worktreeUi/worktreeCleanup") || !client.supported() || !host.live()) return false
        val results = coroutineScope {
            ids.map { id ->
                async { cleanupFailed(host::live) { version -> client.worktreeCleanup(id, version) } }
            }.awaitAll()
        }
        return host.live() && results.any { it }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        return false
    }
}
