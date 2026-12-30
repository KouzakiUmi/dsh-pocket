package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.AgentChatDefaults
import io.github.kouzakiumi.dsh_pocket.chat.AgentModelRoute
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSocketChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrierRefusedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest

private fun L10n.listSeparator() = if (locale == L10nLocale.Zh || locale == L10nLocale.Ja) "、" else ", "

/** Both Agent lists use the same host socket and directory format as the channel manager. */
@Composable
fun AgentChannelEntry(
    channel: AgentChannel, strings: L10n, open: () -> Unit, detection: Int = 0,
    inSection: Boolean = true, leading: (@Composable () -> Unit)? = null,
) {
    AgentChannelEntry(rememberAgentChannels(channel, detection), strings, open, inSection, leading)
}

@Composable
internal fun AgentChannelEntry(
    directory: AgentChannels, strings: L10n, open: () -> Unit,
    inSection: Boolean = true, leading: (@Composable () -> Unit)? = null,
) {
    val subtitle = when (directory) {
        is AgentChannels.Ready -> directory.caption(strings, directory.data.rows.joinToString(strings.listSeparator()) { it.name }
            .ifEmpty { strings.modelChannelsSubtitle })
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
    data class Ready(val data: ChannelDirectory, val check: ChannelCheck = ChannelCheck.Verified) : AgentChannels
}

internal enum class ChannelCheck { Verified, Checking, Failed }

private fun AgentChannels.Ready.caption(s: L10n, label: String): String {
    if (check == ChannelCheck.Verified) return label
    val previous = when (s.locale) {
        L10nLocale.Zh -> "上次"
        L10nLocale.En -> "Last known"
        L10nLocale.Ja -> "前回"
        L10nLocale.Ko -> "이전"
        L10nLocale.Ru -> "Ранее"
        L10nLocale.Es -> "Anterior"
    }
    return "$previous · $label"
}

internal suspend fun readAgentChannels(
    channel: AgentChannel, previous: AgentChannels.Ready? = null, current: () -> Boolean = { true },
): AgentChannels = try {
    AgentChannels.Ready(ModelRoutes(channel).loadWhenReady(current))
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    when {
        failure is DshRemoteException && failure.code in setOf("agent-backends/unknown-op", "agent-backends/unsupported") ->
            AgentChannels.Unsupported
        failure is DshCarrierRefusedException || failure is DshHttpException && failure.requiresSignIn ||
            failure is DshRemoteException && failure.code.substringAfterLast('/') in setOf(
                "forbidden", "owner-required", "unauthorized", "unauthenticated", "access-denied", "permission-denied",
            ) -> AgentChannels.Failed
        else -> previous?.copy(check = ChannelCheck.Failed) ?: AgentChannels.Failed
    }
}

private const val CHANNEL_CACHE_TTL_NS = 15_000_000_000L
private val channelCacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private val channelCacheLock = Any()

private class ChannelRead(
    val source: AgentChannel, val generation: Long, val detection: Int, val forced: Boolean,
    val response: Deferred<AgentChannels>,
) {
    var readers = 0
}

/** Display only. A settings controller can survive a trip through the manager, but not a replaced grant. */
internal class ChannelGrant {
    var preview: DefaultsPreview? = null
}

internal class DefaultsPreview(
    controller: AgentSettingsController, val backend: String, val route: AgentModelRoute, val value: AgentChatDefaults,
) {
    private val owner = WeakReference(controller)
    fun matches(controller: AgentSettingsController, id: String) = owner.get() === controller && backend == id
}

private class CachedChannelEntry(owner: Any) {
    val identity = WeakReference(owner)
    val directory = MutableStateFlow<AgentChannels>(AgentChannels.Loading)
    val invalidations = MutableStateFlow(0L)
    var atNanos = 0L
    var generation = 0L
    var lastDetection = 0
    var pending: ChannelRead? = null
    var grant = ChannelGrant()
    var confirmedBy: WeakReference<AgentChannel>? = null

    fun clearGrant() {
        grant.preview = null
        grant = ChannelGrant()
        directory.value = AgentChannels.Loading
    }

    fun cached() = directory.value.takeIf {
        it is AgentChannels.Ready && it.check == ChannelCheck.Verified || it is AgentChannels.Unsupported
    }

    fun checking() {
        confirmedBy = null
        val previous = directory.value as? AgentChannels.Ready
        directory.value = previous?.copy(check = ChannelCheck.Checking) ?: AgentChannels.Loading
    }

    fun invalidate(revoke: Boolean = false) {
        generation++
        pending = null
        lastDetection = 0
        if (revoke) clearGrant()
        checking()
        invalidations.value++
    }
}

// Equal host profiles, URLs and even equal carrier objects need not have the same grant.
// Keep no strong reference to a connection after its last reader has returned.
private val channelCache = mutableListOf<CachedChannelEntry>()
private val AgentChannel.directoryOwner: Any get() = (this as? AgentSocketChannel)?.connectionIdentity ?: this
private fun AgentChannel.canRead() = (this as? AgentSocketChannel)?.canCall != false

private fun channelEntry(channel: AgentChannel): CachedChannelEntry = synchronized(channelCacheLock) {
    channelCache.removeAll { it.identity.get() == null }
    channelCache.firstOrNull { it.identity.get() === channel.directoryOwner }
        ?: CachedChannelEntry(channel.directoryOwner).also { channelCache.add(it) }
}

internal fun peekAgentChannels(channel: AgentChannel): AgentChannels? =
    if (!channel.canRead()) null else synchronized(channelCacheLock) { channelEntry(channel).cached() }

internal fun displayedAgentChannels(channel: AgentChannel): AgentChannels =
    if (channel.canRead()) channelEntry(channel).directory.value else AgentChannels.Failed

internal fun agentChannelGrant(channel: AgentChannel): ChannelGrant? = synchronized(channelCacheLock) {
    if (channel.canRead()) channelEntry(channel).grant else null
}

internal fun invalidateAgentChannels(channel: AgentChannel) = synchronized(channelCacheLock) {
    channelEntry(channel).invalidate()
}

internal fun leaveChannelManager(
    channel: AgentChannel, grant: ChannelGrant? = agentChannelGrant(channel),
) = synchronized(channelCacheLock) {
    val entry = channelEntry(channel)
    if (grant !== entry.grant) return@synchronized
    // A successful edit has already read the host back. A visit with no edit may
    // still have changed elsewhere and needs one check when the previous page resumes.
    if (entry.confirmedBy?.get() !== channel || System.nanoTime() - entry.atNanos >= CHANNEL_CACHE_TTL_NS) {
        entry.invalidate()
    }
}

/** Acknowledgement invalidates older reads. Only a verified response on the same grant can replace them. */
internal class ChannelPublication(private val channel: AgentChannel) {
    private val entry = channelEntry(channel)
    private val grant = synchronized(channelCacheLock) { entry.grant }
    private var generation = -1L

    fun committed() = synchronized(channelCacheLock) {
        if (entry.grant === grant && channel.canRead()) {
            entry.invalidate()
            generation = entry.generation
        }
    }

    fun verified(directory: ChannelDirectory) = synchronized(channelCacheLock) {
        if (entry.generation == generation && channel.canRead()) {
            entry.atNanos = System.nanoTime()
            entry.confirmedBy = WeakReference(channel)
            entry.directory.value = AgentChannels.Ready(directory)
        }
    }
}

/** A new workspace grant or login can retain the same transport. Retire all its page sockets' reads. */
fun retireAgentChannels(carrier: DshCarrier) {
    synchronized(channelCacheLock) {
        channelCache.firstOrNull { it.identity.get() === carrier }?.invalidate(revoke = true)
    }
}

internal suspend fun loadAgentChannels(
    channel: AgentChannel,
    force: Boolean = false,
    detection: Int = 0,
    current: () -> Boolean = { true },
): AgentChannels {
    currentCoroutineContext().ensureActive()
    if (!channel.canRead() || !current()) return AgentChannels.Failed
    val entry = channelEntry(channel)
    val revision = entry.invalidations.value
    val flight = synchronized(channelCacheLock) {
        val previous = entry.pending
        val previousDetection = previous?.detection?.takeIf { it > 0 } ?: entry.lastDetection
        val refresh = force || detection > 0 && previousDetection > 0 && previousDetection != detection
        val shared = previous?.takeIf { !refresh || it.forced && it.detection == detection }
        if (shared == null && !refresh && System.nanoTime() - entry.atNanos < CHANNEL_CACHE_TTL_NS) {
            entry.cached()?.let {
                if (detection > 0) entry.lastDetection = detection
                return it
            }
        }
        val read = shared ?: run {
            // Register before start. A forced refresh supersedes earlier reads, including
            // transports that ignore cancellation and finish after the new response.
            val generation = ++entry.generation
            entry.checking()
            val shown = entry.directory.value as? AgentChannels.Ready
            val response = channelCacheScope.async(start = CoroutineStart.LAZY) {
                readAgentChannels(channel, shown) {
                    channel.canRead() && synchronized(channelCacheLock) { entry.generation == generation }
                }
            }
            ChannelRead(channel, generation, detection, refresh, response).also { entry.pending = it }
        }
        read.readers++
        read
    }
    try {
        val result = flight.response.await()
        currentCoroutineContext().ensureActive()
        if (!current() || !channel.canRead()) return AgentChannels.Failed
        // Only a still-authorized waiter can publish. A departing page must not cancel
        // another page's read or publish on its own after its login has been replaced.
        synchronized(channelCacheLock) {
            if (entry.generation != flight.generation) return AgentChannels.Failed
            if (flight.source === channel || flight.source.canRead()) {
                if (entry.pending === flight) {
                    entry.pending = null
                    entry.atNanos = System.nanoTime()
                    if (result == AgentChannels.Failed && entry.directory.value is AgentChannels.Ready) {
                        // A recoverable read failure retains a marked preview. Losing it means this
                        // connection no longer has permission to display the previous directory.
                        entry.clearGrant()
                    }
                    entry.directory.value = result
                }
                if (detection > 0) entry.lastDetection = detection
                // A transient failure can leave a useful label on screen. Never let
                // an automatic login, a picker or another caller act on that label.
                return if (result is AgentChannels.Ready && result.check != ChannelCheck.Verified) AgentChannels.Failed else result
            }
            if (entry.pending === flight) entry.pending = null
        }
    } finally {
        val last = synchronized(channelCacheLock) {
            if (--flight.readers == 0) {
                if (entry.pending === flight) entry.pending = null
                true
            } else false
        }
        if (last) flight.response.cancel()
    }
    // The first page closed its own socket during this shared request. Start a read
    // through the surviving socket, only if this is still the same directory revision.
    return loadAgentChannels(channel, force = true, detection = detection) {
        current() && entry.invalidations.value == revision
    }
}

@Composable
internal fun rememberAgentChannels(channel: AgentChannel, detection: Int): AgentChannels {
    val owner = LocalLifecycleOwner.current
    val entry = channelEntry(channel)
    return key(entry) {
        val snapshot by entry.directory.collectAsState()
        val allowed = channel.canRead()
        LaunchedEffect(channel, detection, owner, allowed) {
            if (allowed) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // Manager disposal can coincide with the login page's first composition.
                // Observe the current revision directly, without launching once under a
                // previous composition key and then restarting for the very same revision.
                entry.invalidations.collectLatest { revision ->
                    loadAgentChannels(channel, detection = detection) {
                        owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && entry.invalidations.value == revision
                    }
                }
            }
        }
        if (allowed) snapshot else AgentChannels.Failed
    }
}

internal data class AgentChannelStatus(
    val label: String, val assigned: Boolean = false, val route: AgentModelRoute = AgentModelRoute.Unknown,
    val check: ChannelCheck = ChannelCheck.Verified,
    val target: ChannelTarget? = null, val assignedName: String? = null,
)

/** The login and backend screens use the Host's targets. Only an absent target offers legacy keys. */
@Composable
fun rememberAgentChannelLabel(channel: AgentChannel, backend: String, s: L10n, detection: Int = 0): String? =
    rememberAgentChannelStatus(channel, backend, s, detection)?.label

@Composable
internal fun rememberAgentChannelStatus(
    channel: AgentChannel, backend: String, s: L10n, detection: Int,
): AgentChannelStatus? {
    if (backend in setOf("dsh", "acp:dsh", "acp:gemini")) return null
    return rememberAgentChannels(channel, detection).statusFor(backend, s)
}

internal fun AgentChannels.statusFor(backend: String, s: L10n): AgentChannelStatus? {
    if (backend in setOf("dsh", "acp:dsh", "acp:gemini")) return null
    return when (val snapshot = this) {
        AgentChannels.Loading -> AgentChannelStatus(s.modelChannelsSubtitle, check = ChannelCheck.Checking)
        AgentChannels.Failed -> AgentChannelStatus(s.modelChannelsLoadFailed, check = ChannelCheck.Failed)
        AgentChannels.Unsupported -> null
        is AgentChannels.Ready -> if (backend in snapshot.data.targets) {
            val target = snapshot.data.targets.getValue(backend)
            AgentChannelStatus(snapshot.caption(s, snapshot.data.agentRouteLabel(backend, s) ?: s.modelChannelsLoadFailed),
                assigned = snapshot.data.hasAgentRoute(backend), route = snapshot.data.modelRoute(backend), check = snapshot.check,
                target = target, assignedName = snapshot.data.rows.filter { target.uses(backend, it) }
                    .joinToString(s.listSeparator()) { it.name }.ifEmpty { null })
        } else if (snapshot.check == ChannelCheck.Verified) null
        else AgentChannelStatus(if (snapshot.check == ChannelCheck.Failed) s.modelChannelsLoadFailed else s.modelChannelsSubtitle,
            check = snapshot.check)
    }
}

internal fun ChannelDirectory.modelRoute(backend: String): AgentModelRoute {
    val target = targets[backend] ?: return AgentModelRoute.Unknown
    if (target.many) return if (backend == "acp:pi") AgentModelRoute.Official else AgentModelRoute.Unknown
    val used = rows.filter { target.uses(backend, it) }
    if (target.active == null && used.isEmpty()) return AgentModelRoute.Official
    return AgentModelRoute.channel(used.singleOrNull()?.id)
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
