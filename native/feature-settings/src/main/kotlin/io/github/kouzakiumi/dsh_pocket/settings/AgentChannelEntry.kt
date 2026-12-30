package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive

private fun L10n.listSeparator() = if (locale == L10nLocale.Zh || locale == L10nLocale.Ja) "、" else ", "

/** Both Agent lists use the same host socket and directory format as the channel manager. */
@Composable
fun AgentChannelEntry(
    channel: AgentChannel, strings: L10n, open: () -> Unit, detection: Int = 0,
    inSection: Boolean = true, leading: (@Composable () -> Unit)? = null,
) {
    val directory = rememberAgentChannels(channel, detection)
    val subtitle = when (directory) {
        is AgentChannels.Ready -> directory.data.rows.joinToString(strings.listSeparator()) { it.name }
            .ifEmpty { strings.modelChannelsSubtitle }
        AgentChannels.Failed -> strings.modelChannelsLoadFailed
        AgentChannels.Unsupported -> strings.modelChannelsUnsupported
        AgentChannels.Loading -> strings.modelChannelsSubtitle
    }
    val row: @Composable () -> Unit = {
        DshSettingsRow(strings.modelChannelsTitle, Modifier.testTag("agents-channels"),
            subtitle = subtitle, leading = leading, onClick = open)
    }
    if (inSection) DshSettingsSection { row() } else row()
}

internal sealed interface AgentChannels {
    data object Loading : AgentChannels
    data object Failed : AgentChannels
    data object Unsupported : AgentChannels
    data class Ready(val data: ChannelDirectory) : AgentChannels
}

internal suspend fun readAgentChannels(channel: AgentChannel, current: () -> Boolean = { true }): AgentChannels = try {
    AgentChannels.Ready(ModelRoutes(channel).loadWhenReady(current))
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: DshRemoteException) {
    if (failure.code in setOf("agent-backends/unknown-op", "agent-backends/unsupported"))
        AgentChannels.Unsupported else AgentChannels.Failed
} catch (_: Exception) {
    AgentChannels.Failed
}

private const val CHANNEL_CACHE_TTL_MS = 15_000L
private val channelCacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private val channelCacheLock = Any()

private class CachedChannelEntry(
    var value: AgentChannels? = null,
    var atMs: Long = 0L,
    var revision: Long = 0L,
    var lastDetection: Int = 0,
    var pendingDetection: Int = 0,
    var pending: Deferred<AgentChannels>? = null,
)

private val channelCache = WeakHashMap<AgentChannel, CachedChannelEntry>()

private fun channelEntry(channel: AgentChannel): CachedChannelEntry =
    synchronized(channelCacheLock) { channelCache.getOrPut(channel) { CachedChannelEntry() } }

internal fun peekAgentChannels(channel: AgentChannel): AgentChannels? =
    synchronized(channelCacheLock) { channelCache[channel]?.value }

internal fun invalidateAgentChannels(channel: AgentChannel) {
    synchronized(channelCacheLock) {
        val entry = channelCache[channel] ?: return
        entry.value = null
        entry.atMs = 0L
        entry.revision++
        entry.pending = null
    }
}

internal suspend fun loadAgentChannels(
    channel: AgentChannel,
    force: Boolean = false,
    detection: Int = 0,
    current: () -> Boolean = { true },
): AgentChannels {
    val entry = channelEntry(channel)
    val now = System.currentTimeMillis()
    val cached = synchronized(channelCacheLock) {
        if (!force && (entry.value is AgentChannels.Ready || entry.value is AgentChannels.Unsupported) &&
            now - entry.atMs < CHANNEL_CACHE_TTL_MS
        ) {
            entry.value
        } else null
    }
    if (cached != null) return cached
    val flight = synchronized(channelCacheLock) {
        val existing = entry.pending
        if (existing != null && existing.isActive && (!force || entry.pendingDetection == detection)) {
            existing
        } else {
            val rev = entry.revision
            entry.pendingDetection = detection
            val created = channelCacheScope.async {
                val result = readAgentChannels(channel) {
                    synchronized(channelCacheLock) { entry.revision == rev }
                }
                synchronized(channelCacheLock) {
                    if (entry.revision == rev) {
                        if (result is AgentChannels.Ready || result is AgentChannels.Unsupported) {
                            entry.value = result
                            entry.atMs = System.currentTimeMillis()
                            entry.lastDetection = detection
                        }
                        if (entry.pending?.isCompleted != false) entry.pending = null
                    }
                }
                result
            }
            entry.pending = created
            created.invokeOnCompletion {
                synchronized(channelCacheLock) {
                    if (entry.pending === created) entry.pending = null
                }
            }
            created
        }
    }
    return flight.await()
}

/** Re-read when navigating back from edits. Share cache and single-flight across rows/pages. */
@Composable
private fun rememberAgentChannels(channel: AgentChannel, detection: Int): AgentChannels {
    val owner = LocalLifecycleOwner.current
    var value by remember(channel) { mutableStateOf(peekAgentChannels(channel) ?: AgentChannels.Loading) }
    LaunchedEffect(channel, detection, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val force = synchronized(channelCacheLock) {
                val entry = channelEntry(channel)
                detection > 0 && entry.lastDetection != detection
            }
            val result = loadAgentChannels(channel, force = force, detection = detection) {
                owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            }
            ensureActive()
            if (result is AgentChannels.Ready || result is AgentChannels.Unsupported || value !is AgentChannels.Ready) {
                value = result
            }
        }
    }
    return value
}

internal data class AgentChannelStatus(val label: String, val assigned: Boolean = false)

/** The login and backend screens use the Host's targets. Only an absent target offers legacy keys. */
@Composable
fun rememberAgentChannelLabel(channel: AgentChannel, backend: String, s: L10n, detection: Int = 0): String? =
    rememberAgentChannelStatus(channel, backend, s, detection)?.label

@Composable
internal fun rememberAgentChannelStatus(
    channel: AgentChannel, backend: String, s: L10n, detection: Int,
): AgentChannelStatus? {
    if (backend in setOf("dsh", "acp:dsh", "acp:gemini")) return null
    return when (val snapshot = rememberAgentChannels(channel, detection)) {
        AgentChannels.Loading -> AgentChannelStatus(s.modelChannelsSubtitle)
        AgentChannels.Failed -> AgentChannelStatus(s.modelChannelsLoadFailed)
        AgentChannels.Unsupported -> null
        is AgentChannels.Ready -> if (backend in snapshot.data.targets) {
            AgentChannelStatus(snapshot.data.agentRouteLabel(backend, s) ?: s.modelChannelsLoadFailed,
                assigned = snapshot.data.hasAgentRoute(backend))
        } else null
    }
}

/** A stale active id alone cannot authorize a choice. */
internal fun ChannelDirectory.hasAgentRoute(backend: String): Boolean {
    val target = targets[backend] ?: return false
    val used = rows.filter { target.uses(backend, it) }
    return if (target.many) used.isNotEmpty() else used.size == 1
}

internal fun ChannelDirectory.agentRouteLabel(backend: String, s: L10n): String? {
    val target = targets[backend] ?: return null
    val used = rows.filter { target.uses(backend, it) }
    if (target.many) return used.joinToString(s.listSeparator()) { it.name }.ifEmpty { s.agentProvidersCustomHint }
    val row = used.singleOrNull() ?: return if (target.active == null && used.isEmpty()) s.channelOfficial else null
    val transport = if (row.transport == "gateway") s.channelTransportGateway else s.channelTransportDirect
    return "${row.name} · $transport"
}
