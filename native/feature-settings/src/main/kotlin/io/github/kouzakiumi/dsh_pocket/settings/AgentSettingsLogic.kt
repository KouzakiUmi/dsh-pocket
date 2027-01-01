package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import io.github.kouzakiumi.dsh_pocket.chat.AgentChatDefaultsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentHostSettings
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgyModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgySettings
import io.github.kouzakiumi.dsh_pocket.core.protocol.CodexLaunchPatch
import io.github.kouzakiumi.dsh_pocket.core.protocol.CodexLaunchSettings
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * The Host this screen belongs to, so the per-Host "enabled" switch is saved under the key Dart
 * reads (`agent_disabled.<kind>.<id>`). [hostKind] is Dart's `HostKind` name: `local`, `ssh`,
 * `relay` or `computer`.
 */
class AgentAvailability(private val prefs: PrefsStore, hostKind: String, hostId: String) {
    internal val key = "agent_disabled.$hostKind.$hostId"
    internal val defaultsStore: AgentChatDefaultsStore by lazy {
        AgentChatDefaultsStore(prefs, "$hostKind.$hostId")
    }

    /** Null when the saved list cannot be read, so it is never overwritten blindly. */
    fun disabledBackends(): Set<String> = read().orEmpty() - setOf("dsh", "acp:dsh")

    internal fun read(): Set<String>? = runCatching { prefs.stringList(key).orEmpty().toSet() }.getOrNull()

    /** The list as stored after the change; null when it could not be saved. */
    internal fun set(backendId: String, enabled: Boolean): Set<String>? = runCatching {
        val saved = prefs.stringList(key).orEmpty().toSortedSet()
        if (enabled) saved.remove(backendId) else saved.add(backendId)
        if (prefs.putStringList(key, saved.toList())) prefs.stringList(key).orEmpty().toSet() else null
    }.getOrNull()
}

internal val AGENT_IDLE_CHOICES = listOf(0, 5, 10, 30, 60)
internal val AGENT_MAX_LIVE_CHOICES = (1..8).toList()

internal enum class AgentSettingsPhase { Loading, Ready, Unsupported, Failed }

internal enum class AgentAuthPage { Login, Keys, Choose }

/** Owned by one settings binding, even while the channel manager replaces the composition. */
internal class AgentAuthVisit(val page: AgentAuthPage, val direct: Boolean = false, val awaitingChannel: Boolean = false)

internal enum class AgentLimit { Idle, MaxLive, CodexLaunch, PiTransport }

internal sealed interface AgentNotice {
    /** The Host did not take the value; [detail] is its reason when it gave one. */
    data class LimitFailed(val detail: String) : AgentNotice
    data class EndFailed(val detail: String) : AgentNotice
    data object SaveFailed : AgentNotice
    /** A write was sent but what the Host holds now could not be read back. */
    data object Unconfirmed : AgentNotice
}

internal data class AgentSettingsState(
    val phase: AgentSettingsPhase = AgentSettingsPhase.Loading,
    val refreshing: Boolean = false,
    val backends: List<AgentBackendInfo> = emptyList(),
    val live: List<AgentLiveSession> = emptyList(),
    /** Set when the latest list read failed; an already shown list may be old. */
    val loadError: String? = null,
    /** Null for Hosts with nothing to set, or while unread. */
    val limits: AgentHostSettings? = null,
    val saving: AgentLimit? = null,
    /** Session keys being checked or ended. */
    val ending: Set<String> = emptySet(),
    /** Sessions awaiting the person's confirmation because one of them is mid-turn. */
    val confirmEnd: List<AgentLiveSession>? = null,
    /** Null when there is no [AgentAvailability] or it cannot be read. */
    val disabled: Set<String>? = null,
    val toggling: String? = null,
    val notice: AgentNotice? = null,
    val detection: Int = 0,
    val detail: String? = null,
    val authentication: AgentAuthVisit? = null,
    val maintenance: AgentMaintenance? = null,
    val outcome: AgentMaintenanceResult? = null,
    val agySettings: AgySettings? = null,
    val agySettingsLoading: Boolean = false,
    val agySettingsFailed: Boolean = false,
    val agySettingsUnsupported: Boolean = false,
    val agySettingsSaving: Boolean = false,
    val agyCatalog: AgyModelCatalog? = null,
    val agyCatalogLoading: Boolean = false,
    val agyCatalogFailed: Boolean = false,
    val agyLoadedDetection: Int? = null,
)

internal enum class AgentMaintenance { Install, Repair, Update, Uninstall, VerifyInstall }
internal enum class AgentMaintenanceResult {
    Installed, Uninstalled, InstallFailed, UninstallFailed, InUse, Unmanaged, Verified, VerifyFailed,
}

internal val updateableAgents = setOf("claude", "codex", "acp:pi", "acp:agy")

/** Unchecked and timed-out agents may still be available on the host. */
internal fun List<AgentBackendInfo>.partitionByAvailability() = partition {
    !it.acp || it.installed || it.unchecked || it.detectionTimedOut
}

internal fun AgentBackendInfo.supports(action: AgentMaintenance): Boolean = when (action) {
    AgentMaintenance.Install -> !installed && !unchecked && !detectionTimedOut && !installVersion.isNullOrBlank() &&
        !(id == "acp:pi" && canUninstall)
    AgentMaintenance.Repair -> id == "acp:pi" && canUninstall && !stale && !unchecked
    AgentMaintenance.Update -> installed && !unchecked && stale && (id in updateableAgents || !installVersion.isNullOrBlank())
    AgentMaintenance.Uninstall -> canUninstall
    AgentMaintenance.VerifyInstall -> id == "acp:agy" && installed && !unchecked && canVerifyInstall && !canUninstall
}

internal fun AgentSettingsState.owns(item: AgentBackendInfo, revision: Int): Boolean =
    phase == AgentSettingsPhase.Ready && !refreshing && loadError == null && revision == detection &&
        backends.singleOrNull { it.id == item.id } === item

val AgentBackendInfo.detectionTimedOut: Boolean
    get() = !installed && hint?.trim() == "detection timed out"

/** Still in a turn: working, or waiting for an answer before it can finish. */
internal val AgentLiveSession.working: Boolean
    get() = status == "running" || status == "requires-action"

/** The ACP DSH wrapper may be the only DSH on a computer, so it cannot be switched off. */
internal fun AgentSettingsState.canToggle(backend: AgentBackendInfo): Boolean =
    disabled != null && loadError == null && !refreshing && backend.installed && !backend.unchecked &&
        !backend.detectionTimedOut && backend.id != "acp:dsh" && backend.id != "dsh"

/**
 * State of the Agent settings screen. Confined to the thread of [scope]. A write is sent once,
 * never retried, and followed by a read of what the Host holds.
 */
internal class AgentSettingsController(
    val channel: AgentChannel,
    private val lang: String,
    private val availability: AgentAvailability?,
    private val scope: CoroutineScope,
    private val io: CoroutineContext = Dispatchers.IO,
) {
    private val operations = AgentOperations(channel)
    internal var pageCurrent: () -> Boolean = { true }
    private fun live() = scope.isActive && pageCurrent()
    private var retriedChoice = false

    internal fun leavePage() {
        pageCurrent = { false }
        listGeneration++
        limitsGeneration++
    }

    private val mutableState = MutableStateFlow(AgentSettingsState())
    val state: StateFlow<AgentSettingsState> = mutableState.asStateFlow()

    private var listGeneration = 0
    private var detailGeneration = 0
    private var liveVersion = 0
    private var limitsGeneration = 0
    private var agySettingsGeneration = 0
    private var agyRequestedDetection: Int? = null
    private var agyReadInterrupted = false
    private var agyCatalogGeneration = 0

    internal val defaultsStore: AgentChatDefaultsStore? get() = availability?.defaultsStore
    internal var channelVisit: ChannelGrant? = null

    /** Seeds known backends for instant display while the live probe runs in background. */
    fun seedBackends(rows: List<AgentBackendInfo>) {
        if (rows.isEmpty()) return
        mutableState.update {
            if (it.backends.isEmpty() && it.detection == 0) it.copy(backends = rows) else it
        }
    }

    /** [refresh] asks the Host to detect its agents again instead of using its cache. */
    fun load(refresh: Boolean = false) {
        if (state.value.maintenance != null) return
        if (refresh) mutableState.update { it.copy(outcome = null) }
        loadBackends(refresh)
        loadLimits()
        loadDisabled()
    }

    /** The host picker requests one live detection. Never choose from a cache, retry or later visit. */
    suspend fun detectInitialChoice(id: String): AgentBackendInfo? {
        if (listGeneration != 0 || state.value.detail != id) return null
        loadBackends(refresh = true, checkAvailability = true, only = listOf(id))
        loadLimits()
        val detected = state.first { !it.refreshing }
        val item = detected.backends.singleOrNull { it.id == id } ?: return null
        if (!live() || retriedChoice || listGeneration != 1 || !detected.owns(item, 1) || detected.detail != id ||
            detected.authentication != null || detected.maintenance != null || detected.toggling != null ||
            detected.saving != null || !item.installed || item.unchecked || item.detectionTimedOut ||
            availability != null && detected.disabled == null || detected.disabled?.contains(id) == true) return null
        return item
    }

    fun select(id: String?) {
        detailGeneration++
        mutableState.update { it.copy(detail = id, authentication = null, outcome = null, notice = null) }
    }

    /** Preserve only the visible subpage while channel management covers this host's settings. */
    fun authentication(page: AgentAuthPage?, direct: Boolean = false) {
        mutableState.update {
            if (page != null && it.authentication != null) it
            else it.copy(authentication = page?.let { mode -> AgentAuthVisit(mode, direct) })
        }
    }

    fun checkingChannel(visit: AgentAuthVisit, pending: Boolean) {
        mutableState.update {
            if (it.authentication !== visit || visit.page != AgentAuthPage.Choose || visit.awaitingChannel == pending) it
            else it.copy(authentication = AgentAuthVisit(visit.page, visit.direct, awaitingChannel = pending))
        }
    }

    /** One explicit action against the displayed host snapshot. A lost acknowledgement only triggers a read. */
    fun maintain(
        item: AgentBackendInfo, revision: Int, action: AgentMaintenance, confirmed: Boolean, current: () -> Boolean,
    ) {
        val removing = action == AgentMaintenance.Uninstall
        val verifying = action == AgentMaintenance.VerifyInstall
        val visit = detailGeneration
        fun owns() = scope.isActive && visit == detailGeneration && current() && state.value.let {
            it.detail == item.id && it.owns(item, revision) && it.toggling == null && it.saving == null
        }
        if ((removing || verifying) && !confirmed) return
        if (!owns() || state.value.maintenance != null || !item.supports(action)) return
        mutableState.update { it.copy(maintenance = action, outcome = null) }
        scope.launch {
            if (!owns()) {
                mutableState.update { it.copy(maintenance = null) }
                return@launch
            }
            val failure = when {
                removing -> AgentMaintenanceResult.UninstallFailed
                verifying -> AgentMaintenanceResult.VerifyFailed
                else -> AgentMaintenanceResult.InstallFailed
            }
            val result = try {
                val args = buildJsonObject {
                    put("backend", item.id)
                    if (removing || verifying) put("confirm", true)
                }
                val reply = when {
                    removing -> channel.request("uninstall", args)
                    verifying -> channel.request("verify-install", args)
                    else -> channel.request("install", args, 10.minutes)
                }
                when {
                    reply !is JsonObject -> failure
                    removing && ("ok" !in reply || reply["ok"] == JsonPrimitive(true)) -> AgentMaintenanceResult.Uninstalled
                    reply["ok"] != JsonPrimitive(true) -> failure
                    verifying -> AgentMaintenanceResult.Verified
                    else -> AgentMaintenanceResult.Installed
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: DshRemoteException) {
                when (error.code) {
                    "agent-backends/agent-in-use" -> AgentMaintenanceResult.InUse
                    "agent-backends/unmanaged-installation" -> if (removing) AgentMaintenanceResult.Unmanaged else failure
                    else -> failure
                }
            } catch (_: Exception) {
                failure
            }
            val management = if (verifying && owns()) readManagement(item.id) else null
            if (!isActive) return@launch
            val visible = owns()
            mutableState.update { page ->
                val outcome = when {
                    !visible -> null
                    result == AgentMaintenanceResult.Verified && management?.canUninstall != true ->
                        AgentMaintenanceResult.VerifyFailed
                    else -> result
                }
                val rows = if (!visible || management == null) page.backends else page.backends.map {
                    if (it !== item) it else item.copy(
                        canUninstall = management.canUninstall,
                        canVerifyInstall = management.canVerifyInstall,
                    )
                }
                page.copy(maintenance = null, outcome = outcome, backends = rows)
            }
            if (visible && !verifying) loadBackends(refresh = true)
        }
    }

    // An empty selection rechecks management capabilities without executing any CLI. Keep
    // the detection revision stable so the detail page does not query AGY models again.
    private suspend fun readManagement(id: String): AgentBackendInfo? = try {
        operations.list(lang, only = emptyList()).backends.singleOrNull { it.id == id }
            ?.takeIf { it.installed && !it.unchecked }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun loadBackends(refresh: Boolean, checkAvailability: Boolean = false, only: List<String>? = null) {
        val generation = ++listGeneration
        val liveAt = liveVersion
        mutableState.update {
            it.copy(
                phase = if (it.phase == AgentSettingsPhase.Ready) it.phase else AgentSettingsPhase.Loading,
                refreshing = true,
            )
        }
        scope.launch {
            try {
                var attempted = false
                val snapshot = readWhenReady({ live() && generation == listGeneration }) {
                    // A recovered list may populate the page, but must never auto-select a backend.
                    if (attempted && checkAvailability) retriedChoice = true
                    attempted = true
                    try {
                        Result.success(operations.list(lang, refresh, only = only))
                    } catch (failure: DshTransportException) {
                        // AgentSocketChannel also reports a full CLI probe timeout without a cause.
                        // Do not launch another full probe for that ambiguous failure.
                        if (failure.cause != null) throw failure
                        Result.failure(failure)
                    }
                }.getOrThrow()
                val disabled = if (checkAvailability && availability != null) withContext(io) { availability.read() } else null
                if (!live() || generation != listGeneration) return@launch
                mutableState.update {
                    it.copy(
                        phase = AgentSettingsPhase.Ready,
                        refreshing = false,
                        backends = snapshot.backends,
                        detection = generation,
                        disabled = if (checkAvailability) disabled else it.disabled,
                        authentication = null,
                        // A read-back made while this list was in flight is newer.
                        live = if (liveAt == liveVersion) snapshot.live.alive() else it.live,
                        loadError = null,
                    )
                }
            } catch (error: Exception) {
                if (error !is DshException && error !is java.io.IOException) throw error
                if (!live() || generation != listGeneration) return@launch
                mutableState.update {
                    val unsupported = error is DshRemoteException && error.code == "agent-backends/unsupported"
                    it.copy(
                        phase = when {
                            unsupported -> AgentSettingsPhase.Unsupported
                            it.phase == AgentSettingsPhase.Ready -> AgentSettingsPhase.Ready
                            else -> AgentSettingsPhase.Failed
                        },
                        refreshing = false,
                        loadError = error.message.orEmpty(),
                    )
                }
            }
        }
    }

    private fun loadLimits() {
        // The save in flight reads the limits back itself.
        if (mutableState.value.saving != null) return
        val generation = ++limitsGeneration
        scope.launch {
            val limits = try {
                readWhenReady({ live() && generation == limitsGeneration }) { operations.settings() }
            } catch (_: java.io.IOException) {
                null
            } catch (_: DshException) {
                null
            }
            if (live() && generation == limitsGeneration) mutableState.update { it.copy(limits = limits) }
        }
    }

    private suspend fun readLimits(): AgentHostSettings? =
        try {
            operations.settings()
        } catch (_: DshException) {
            null
        }

    private fun loadDisabled() {
        val store = availability ?: return
        val owner = pageCurrent
        if (mutableState.value.toggling != null) return
        scope.launch {
            val disabled = withContext(io) { store.read() }
            if (live() && owner === pageCurrent && mutableState.value.toggling == null) {
                mutableState.update { it.copy(disabled = disabled) }
            }
        }
    }

    fun setIdleMinutes(minutes: Int) {
        require(minutes in AGENT_IDLE_CHOICES)
        save(AgentLimit.Idle, { it.idleMinutes == minutes }) { operations.settings(idleMinutes = minutes) }
    }

    fun setMaxLive(count: Int) {
        require(count in AGENT_MAX_LIVE_CHOICES)
        save(AgentLimit.MaxLive, { it.maxLive == count }) { operations.settings(maxLive = count) }
    }

    fun setPiTransport(value: String) {
        require(value == "acp" || value == "rpc")
        val page = mutableState.value
        val pi = page.backends.singleOrNull { it.id == "acp:pi" } ?: return
        if (!page.owns(pi, page.detection) || !pi.installed || pi.unchecked || pi.piTransport == null ||
            page.maintenance != null || page.toggling != null || page.disabled?.contains(pi.id) == true ||
            page.limits?.piTransportReported != true) return
        save(AgentLimit.PiTransport, { it.piTransportReported && it.piTransport == value }) {
            operations.settings(piTransport = value)
        }
    }

    fun setCodexLaunch(shown: CodexLaunchSettings, patch: CodexLaunchPatch) {
        val page = mutableState.value
        if (page.limits?.codexLaunch !== shown || page.refreshing || page.loadError != null || page.maintenance != null) return
        save(AgentLimit.CodexLaunch, { latest ->
            latest.codexLaunch?.let { it[patch.field] == patch.value } == true
        }) { operations.settings(codexLaunch = patch) }
    }

    private fun save(limit: AgentLimit, holds: (AgentHostSettings) -> Boolean, write: suspend () -> Unit) {
        val current = mutableState.value
        val limits = current.limits ?: return
        if (current.saving != null || holds(limits)) return
        limitsGeneration++
        mutableState.update { it.copy(saving = limit, notice = null) }
        scope.launch {
            var failure = ""
            try {
                write()
            } catch (error: DshException) {
                failure = error.message.orEmpty()
            }
            val read = readLimits()?.takeIf { limit != AgentLimit.PiTransport || it.piTransportReported }
            mutableState.update {
                it.copy(
                    saving = null,
                    limits = read ?: it.limits,
                    backends = if (limit == AgentLimit.PiTransport && read != null) {
                        it.backends.map { backend ->
                            if (backend.id == "acp:pi" && backend.piTransport != null) {
                                backend.copy(piTransport = read.piTransport)
                            } else backend
                        }
                    } else it.backends,
                    notice = when {
                        read == null -> AgentNotice.Unconfirmed
                        holds(read) -> null
                        else -> AgentNotice.LimitFailed(failure)
                    },
                )
            }
        }
    }

    /**
     * Ends the sessions [shown] the person saw. Their status is read again first, and one still
     * mid-turn needs [confirmEnd]. Sessions started meanwhile are left alone.
     */
    fun requestEnd(shown: List<AgentLiveSession>) {
        val keys = shown.mapTo(mutableSetOf()) { it.key }
        if (keys.size != shown.size) return
        val current = mutableState.value
        if (keys.isEmpty() || current.ending.isNotEmpty() || current.confirmEnd != null) return
        mutableState.update { it.copy(ending = keys, notice = null) }
        scope.launch {
            val live = try {
                readLive()
            } catch (error: DshException) {
                mutableState.update {
                    it.copy(ending = emptySet(), notice = AgentNotice.EndFailed(error.message.orEmpty()))
                }
                return@launch
            }
            val targets = live.filter { it.key in keys }
            if (targets.any { row -> shown.singleOrNull { it.key == row.key }?.let { prior ->
                    row.instanceId != prior.instanceId || row.startedAt != prior.startedAt || row.cwd != prior.cwd
                } != false }) {
                mutableState.update { it.copy(ending = emptySet(), notice = AgentNotice.Unconfirmed) }
                return@launch
            }
            if (targets.any { it.working }) {
                mutableState.update { it.copy(ending = emptySet(), confirmEnd = targets) }
            } else {
                end(targets)
            }
        }
    }

    fun confirmEnd() {
        val targets = mutableState.value.confirmEnd ?: return
        val keys = targets.mapTo(mutableSetOf()) { it.key }
        mutableState.update { it.copy(confirmEnd = null, ending = keys) }
        scope.launch { end(targets) }
    }

    fun cancelEnd() {
        mutableState.update { it.copy(confirmEnd = null) }
    }

    private suspend fun end(targets: List<AgentLiveSession>) {
        val keys = targets.mapTo(mutableSetOf()) { it.key }
        var failure = ""
        for (target in targets) {
            try {
                operations.close(target.key, target.instanceId)
            } catch (error: DshException) {
                // A session already gone is what was asked for.
                val gone = error is DshRemoteException && error.code == "agent-backends/not-live"
                if (!gone && failure.isEmpty()) failure = error.message.orEmpty()
            }
        }
        val live = try {
            readLive()
        } catch (_: DshException) {
            null
        }
        mutableState.update {
            it.copy(
                ending = emptySet(),
                notice = when {
                    keys.isEmpty() -> null
                    live == null -> AgentNotice.Unconfirmed
                    live.any { session -> session.key in keys } -> AgentNotice.EndFailed(failure)
                    else -> null
                },
            )
        }
    }

    private suspend fun readLive(): List<AgentLiveSession> {
        val live = operations.list(lang, only = emptyList()).live.alive()
        liveVersion++
        mutableState.update { it.copy(live = live) }
        return live
    }

    internal fun leaveAgyDetail() {
        if (state.value.agySettingsLoading || state.value.agyCatalogLoading) {
            agyReadInterrupted = true
            agySettingsGeneration++
            agyCatalogGeneration++
        }
    }

    internal fun needsAgyLoad(detection: Int): Boolean {
        val current = state.value
        return !current.agySettingsSaving && (agyReadInterrupted || current.agyLoadedDetection != detection &&
            (agyRequestedDetection != detection || (!current.agySettingsLoading && !current.agyCatalogLoading)))
    }

    /** Loads AGY CLI settings and available model catalog without blocking the detail screen. */
    fun loadAgyConfig(
        reloadCatalog: Boolean = false, detection: Int? = null, current: () -> Boolean = { true },
    ) {
        if (mutableState.value.agySettingsSaving) return
        val target = detection ?: mutableState.value.detection
        val superseding = agyReadInterrupted || agyRequestedDetection != null && agyRequestedDetection != target
        agyReadInterrupted = false
        agyRequestedDetection = target
        val settingsGen = ++agySettingsGeneration
        fun settingsCurrent() = live() && current() && settingsGen == agySettingsGeneration
        mutableState.update { it.copy(agySettingsLoading = true, agySettingsFailed = false,
            agySettingsUnsupported = false) }
        scope.launch {
            try {
                val loaded = readWhenReady(::settingsCurrent) { operations.agySettings() }
                if (settingsCurrent()) {
                    mutableState.update { it.copy(agySettings = loaded, agySettingsLoading = false,
                        agySettingsFailed = false, agyLoadedDetection = target) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: DshRemoteException) {
                if (settingsCurrent()) {
                    val unsupported = error.code in setOf("agent-backends/unknown-op", "agent-backends/unsupported")
                    if (unsupported) agyCatalogGeneration++
                    mutableState.update { it.copy(
                        agySettings = if (unsupported) null else it.agySettings,
                        agyCatalog = if (unsupported) null else it.agyCatalog,
                        agyCatalogLoading = if (unsupported) false else it.agyCatalogLoading,
                        agySettingsLoading = false,
                        agySettingsFailed = !unsupported,
                        agySettingsUnsupported = unsupported,
                        agyLoadedDetection = if (unsupported) target else it.agyLoadedDetection,
                    ) }
                }
            } catch (_: Exception) {
                if (settingsCurrent()) {
                    mutableState.update { it.copy(agySettingsLoading = false, agySettingsFailed = true) }
                }
            }
        }
        if (mutableState.value.agySettingsUnsupported) return
        val refresh = reloadCatalog || superseding
        if (refresh || (mutableState.value.agyCatalog == null && !mutableState.value.agyCatalogLoading)) {
            val catalogGen = ++agyCatalogGeneration
            fun catalogCurrent() = live() && current() && catalogGen == agyCatalogGeneration
            mutableState.update { it.copy(agyCatalogLoading = true, agyCatalogFailed = false) }
            scope.launch {
                try {
                    val catalog = readWhenReady(::catalogCurrent) {
                        operations.agyModels(refresh = refresh)
                    }
                    if (catalogCurrent()) {
                        mutableState.update {
                            if (it.agySettingsUnsupported) it.copy(agyCatalog = null, agyCatalogLoading = false)
                            else it.copy(agyCatalog = catalog, agyCatalogLoading = false,
                                agyCatalogFailed = catalog.models.isEmpty())
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (catalogCurrent()) {
                        mutableState.update { it.copy(agyCatalogLoading = false, agyCatalogFailed = true) }
                    }
                }
            }
        }
    }

    /** Writes AGY Orchestrator / G1 credit settings once, then reads back the host state. */
    fun saveAgySettings(
        planner: String? = null,
        executor: String? = null,
        useG1Credits: Boolean? = null,
    ) {
        val current = mutableState.value
        if (current.agySettingsSaving || current.agySettingsLoading || current.agySettings == null) return
        if (planner == null && executor == null && useG1Credits == null) return
        agySettingsGeneration++
        mutableState.update { it.copy(agySettingsSaving = true, agySettingsFailed = false, notice = null) }
        scope.launch {
            val accepted = try {
                operations.agySettings(planner = planner, executor = executor, useG1Credits = useG1Credits)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            // A patch acknowledgement can echo the request. Only a separate
            // read confirms what is now stored in the CLI's settings file.
            val read = try {
                operations.agySettings()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            mutableState.update {
                it.copy(
                    agySettingsSaving = false,
                    agySettings = read,
                    agySettingsFailed = read == null,
                    notice = when {
                        read == null -> AgentNotice.Unconfirmed
                        !accepted -> AgentNotice.SaveFailed
                        planner != null && read.planner != planner -> AgentNotice.Unconfirmed
                        executor != null && read.executor != executor -> AgentNotice.Unconfirmed
                        useG1Credits != null && read.useG1Credits != useG1Credits -> AgentNotice.Unconfirmed
                        else -> null
                    },
                )
            }
        }
    }

    private fun List<AgentLiveSession>.alive() = filter { it.status != "disposed" }

    /** Saves the switch on this phone, then tells the Host so Hive dispatch honours it too. */
    fun setEnabled(backendId: String, enabled: Boolean) {
        val store = availability ?: return
        val current = mutableState.value
        val backend = current.backends.firstOrNull { it.id == backendId } ?: return
        if (current.toggling != null || !current.canToggle(backend)) return
        mutableState.update { it.copy(toggling = backendId, notice = null) }
        scope.launch {
            val saved = withContext(io) { store.set(backendId, enabled) }
            if (saved == null) {
                mutableState.update { it.copy(toggling = null, notice = AgentNotice.SaveFailed) }
                return@launch
            }
            mutableState.update { it.copy(disabled = saved) }
            try {
                channel.request(
                    "hive-availability",
                    buildJsonObject {
                        put("backend", backendId)
                        put("disabled", !enabled)
                        putJsonArray("initial") { saved.sorted().forEach { add(it) } }
                    },
                    15.seconds,
                )
            } catch (_: DshException) {
                // As in Dart: older Hosts lack it, and Hive sends the saved list when it follows.
            }
            mutableState.update { it.copy(toggling = null) }
        }
    }

    fun dismissNotice() {
        mutableState.update { it.copy(notice = null) }
    }
}
