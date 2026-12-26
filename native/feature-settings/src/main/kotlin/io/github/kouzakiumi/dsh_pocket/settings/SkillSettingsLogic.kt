package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionDirectory
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

// -----------------------------------------------------------------------------
// Host skills (`skills/list` in Dart `features_api.dart`).
// Host skills are read-only on the wire: no remote enable/edit/delete RPC exists.
// Pure Kotlin (no android.* / androidx.*) for direct JVM unit testing.
// -----------------------------------------------------------------------------

data class HostSkillInfo(
    val name: String,
    val description: String = "",
    val whenToUse: String? = null,
    val path: String? = null,
    val modelInvocable: Boolean = true,
)

/** Parses the `skills/list` RPC value, keeping only named entries. */
fun parseHostSkills(element: JsonElement?): List<HostSkillInfo> {
    val root = element as? JsonObject ?: return emptyList()
    val rows = root["skills"] as? JsonArray ?: return emptyList()
    return rows.mapNotNull { entry ->
        val map = entry as? JsonObject ?: return@mapNotNull null
        val name = map.skillStr("name")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        HostSkillInfo(
            name = name,
            description = map.skillStr("description").orEmpty(),
            whenToUse = map.skillStr("whenToUse"),
            path = map.skillStr("path"),
            modelInvocable = map.skillBool("modelInvocable") != false,
        )
    }
}

fun filterHostSkills(skills: List<HostSkillInfo>, query: String): List<HostSkillInfo> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return skills
    return skills.filter { skill ->
        skill.name.lowercase().contains(q) ||
            skill.description.lowercase().contains(q) ||
            skill.whenToUse?.lowercase()?.contains(q) == true
    }
}

internal interface HostSkillsGateway {
    suspend fun listSessions(): List<SessionSummary>
    suspend fun listSkills(sessionId: String): List<HostSkillInfo>
}

internal class CarrierHostSkillsGateway(
    private val carrier: DshCarrier,
) : HostSkillsGateway {
    private val directory = SessionDirectory.from(carrier)

    override suspend fun listSessions(): List<SessionSummary> = directory.listSessions()

    override suspend fun listSkills(sessionId: String): List<HostSkillInfo> {
        val args = buildJsonObject {
            putJsonObject("request") {
                put("sessionId", sessionId)
            }
        }
        return when (val result = carrier.call("skills/list", args)) {
            is DshRpcResult.Ok -> parseHostSkills(result.value)
            is DshRpcResult.Error -> throw result.error
        }
    }
}

// -----------------------------------------------------------------------------
// Local (phone) skills contract aligned with `app/lib/phone/phone_skill.dart`
// and `app/android/.../phone/skills/PhoneSkillService.kt`.
// -----------------------------------------------------------------------------

enum class LocalSkillState {
    Trial,
    Active,
    Suspended,
}

enum class LocalSkillSuspensionReason {
    Manual,
    Misses,
}

enum class LocalSkillSource {
    Learned,
    Written,
}

enum class LocalSkillOutcome {
    Ok,
    Miss,
    Unscored,
}

data class LocalSkillSections(
    val entry: String = "",
    val steps: String = "",
    val pitfalls: String = "",
    val success: String = "",
    val handoff: String = "",
)

data class LocalSkillSummary(
    val name: String,
    val display: String,
    val description: String = "",
    val whenToUse: String = "",
    val apps: List<String> = emptyList(),
    val source: LocalSkillSource = LocalSkillSource.Learned,
    val state: LocalSkillState = LocalSkillState.Trial,
    val suspensionReason: LocalSkillSuspensionReason? = null,
    val uses: Long = 0L,
    val updatedAt: Long = 0L,
    val recent: List<LocalSkillOutcome> = emptyList(),
    val hasScript: Boolean = false,
    val needsRelearn: Boolean = false,
) {
    val enabled: Boolean get() = state != LocalSkillState.Suspended
}

data class LocalSkillDetail(
    val summary: LocalSkillSummary,
    val sections: LocalSkillSections = LocalSkillSections(),
    val history: List<Long> = emptyList(),
)

data class LocalSkillDraft(
    val id: String,
    val name: String,
    val display: String,
    val description: String = "",
    val whenToUse: String = "",
    val apps: List<String> = emptyList(),
    val isUpdate: Boolean = false,
    val target: String? = null,
)

data class LocalSkillListing(
    val available: Boolean = true,
    val learn: Boolean = false,
    val skills: List<LocalSkillSummary> = emptyList(),
    val drafts: List<LocalSkillDraft> = emptyList(),
    val archived: List<String> = emptyList(),
)

fun filterLocalSkills(skills: List<LocalSkillSummary>, query: String): List<LocalSkillSummary> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return skills
    return skills.filter { skill ->
        skill.display.lowercase().contains(q) ||
            skill.name.lowercase().contains(q) ||
            skill.description.lowercase().contains(q) ||
            skill.whenToUse.lowercase().contains(q)
    }
}

/**
 * Bridge implemented by the Android app shell to connect [SkillSettings] to
 * `PhoneSkillService`. Feature module stays decoupled from `:app`.
 */
interface LocalSkillGateway {
    val available: Boolean get() = true

    suspend fun list(): LocalSkillListing
    suspend fun get(name: String): LocalSkillDetail
    suspend fun setLearn(enabled: Boolean)
    suspend fun setEnabled(name: String, enabled: Boolean): LocalSkillDetail
    suspend fun restore(name: String, expectedVersion: Long? = null): LocalSkillDetail
    suspend fun delete(name: String)
    suspend fun acceptDraft(draftId: String): LocalSkillDetail
    suspend fun discardDraft(draftId: String)
}

/**
 * Honest default used when no native phone-skill bridge is attached.
 * Never fabricates or mutates local skills.
 */
object UnavailableLocalSkillGateway : LocalSkillGateway {
    override val available: Boolean = false

    override suspend fun list(): LocalSkillListing = LocalSkillListing(available = false)
    override suspend fun get(name: String): LocalSkillDetail =
        throw UnsupportedOperationException("local_skills_unavailable")
    override suspend fun setLearn(enabled: Boolean) =
        throw UnsupportedOperationException("local_skills_unavailable")
    override suspend fun setEnabled(name: String, enabled: Boolean): LocalSkillDetail =
        throw UnsupportedOperationException("local_skills_unavailable")
    override suspend fun restore(name: String, expectedVersion: Long?): LocalSkillDetail =
        throw UnsupportedOperationException("local_skills_unavailable")
    override suspend fun delete(name: String) =
        throw UnsupportedOperationException("local_skills_unavailable")
    override suspend fun acceptDraft(draftId: String): LocalSkillDetail =
        throw UnsupportedOperationException("local_skills_unavailable")
    override suspend fun discardDraft(draftId: String) =
        throw UnsupportedOperationException("local_skills_unavailable")
}

// -----------------------------------------------------------------------------
// State & controller with host-switch epoch guard and explicit confirmations
// -----------------------------------------------------------------------------

enum class SkillSettingsTab {
    Host,
    Local,
}

enum class SkillPageMode {
    List,
    HostDetail,
    LocalDetail,
}

sealed class SkillConfirmAction {
    data class SetLearn(val enable: Boolean) : SkillConfirmAction()
    data class ToggleLocalSkill(val skill: LocalSkillSummary, val enable: Boolean) : SkillConfirmAction()
    data class RestoreLocalSkill(val skill: LocalSkillSummary, val expectedVersion: Long?) : SkillConfirmAction()
    data class DeleteLocalSkill(val skill: LocalSkillSummary) : SkillConfirmAction()
    data class AcceptDraft(val draft: LocalSkillDraft) : SkillConfirmAction()
    data class DiscardDraft(val draft: LocalSkillDraft) : SkillConfirmAction()
}

data class SkillSettingsState(
    val tab: SkillSettingsTab = SkillSettingsTab.Host,
    val mode: SkillPageMode = SkillPageMode.List,
    // Host slice
    val hostEpoch: Long = 0L,
    val sessions: List<SessionSummary> = emptyList(),
    val sessionsLoading: Boolean = false,
    val sessionsError: String? = null,
    val selectedSessionId: String? = null,
    val hostSkills: List<HostSkillInfo> = emptyList(),
    val hostLoading: Boolean = false,
    val hostError: String? = null,
    val hostQuery: String = "",
    val selectedHostSkill: HostSkillInfo? = null,
    // Local slice
    val localAvailable: Boolean = true,
    val localLearn: Boolean = false,
    val localSkills: List<LocalSkillSummary> = emptyList(),
    val localDrafts: List<LocalSkillDraft> = emptyList(),
    val localLoading: Boolean = false,
    val localError: String? = null,
    val localQuery: String = "",
    val selectedLocalSkill: LocalSkillSummary? = null,
    val selectedLocalDetail: LocalSkillDetail? = null,
    val localDetailLoading: Boolean = false,
    val localDetailError: String? = null,
    // Shared
    val busy: Boolean = false,
    val actionError: String? = null,
    val notice: String? = null,
    val pendingConfirm: SkillConfirmAction? = null,
) {
    val filteredHostSkills: List<HostSkillInfo>
        get() = filterHostSkills(hostSkills, hostQuery)

    val filteredLocalSkills: List<LocalSkillSummary>
        get() = filterLocalSkills(localSkills, localQuery)
}

internal class SkillSettingsController(
    private val hostGateway: HostSkillsGateway,
    private val localGateway: LocalSkillGateway,
    private val scope: CoroutineScope,
    initialSessionId: String? = null,
) {
    private val _state = MutableStateFlow(
        SkillSettingsState(
            selectedSessionId = initialSessionId,
            localAvailable = localGateway.available,
        ),
    )
    val state: StateFlow<SkillSettingsState> = _state.asStateFlow()

    private var active = true
    private var sessionsJob: Job? = null
    private var hostSkillsJob: Job? = null
    private var localJob: Job? = null
    private var detailJob: Job? = null
    private var actionJob: Job? = null

    fun start() {
        if (!active) return
        loadSessions()
        if (localGateway.available) {
            loadLocalSkills()
        } else {
            _state.update { it.copy(localAvailable = false, localLoading = false) }
        }
    }

    fun selectTab(tab: SkillSettingsTab) {
        if (!active) return
        _state.update {
            it.copy(
                tab = tab,
                mode = SkillPageMode.List,
                actionError = null,
                notice = null,
                pendingConfirm = null,
            )
        }
        if (tab == SkillSettingsTab.Local && localGateway.available && _state.value.localSkills.isEmpty() && !_state.value.localLoading) {
            loadLocalSkills()
        }
    }

    /** Called when the active host/carrier changes: drops all stale host results and confirmations. */
    fun resetForHostSwitch() {
        if (!active) return
        sessionsJob?.cancel()
        hostSkillsJob?.cancel()
        _state.update { cur ->
            cur.copy(
                hostEpoch = cur.hostEpoch + 1L,
                sessions = emptyList(),
                sessionsLoading = false,
                sessionsError = null,
                selectedSessionId = null,
                hostSkills = emptyList(),
                hostLoading = false,
                hostError = null,
                selectedHostSkill = null,
                mode = if (cur.mode == SkillPageMode.HostDetail) SkillPageMode.List else cur.mode,
                pendingConfirm = null,
            )
        }
    }

    fun loadSessions() {
        if (!active) return
        sessionsJob?.cancel()
        val epoch = _state.value.hostEpoch
        _state.update { it.copy(sessionsLoading = true, sessionsError = null) }
        sessionsJob = scope.launch {
            try {
                val all = hostGateway.listSessions().filter { !it.isSubagent }
                if (!active || _state.value.hostEpoch != epoch) return@launch
                val chosen = _state.value.selectedSessionId?.takeIf { id ->
                    all.any { it.sessionId == id }
                } ?: all.firstOrNull()?.sessionId
                _state.update {
                    it.copy(
                        sessions = all,
                        sessionsLoading = false,
                        sessionsError = null,
                        selectedSessionId = chosen,
                    )
                }
                if (chosen != null) {
                    loadHostSkills(chosen)
                } else {
                    _state.update { it.copy(hostSkills = emptyList(), hostLoading = false) }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (!active || _state.value.hostEpoch != epoch) return@launch
                _state.update {
                    it.copy(
                        sessionsLoading = false,
                        sessionsError = t.message ?: t::class.simpleName ?: "error",
                    )
                }
            }
        }
    }

    fun selectSession(sessionId: String) {
        if (!active) return
        hostSkillsJob?.cancel()
        _state.update { cur ->
            cur.copy(
                hostEpoch = cur.hostEpoch + 1L,
                selectedSessionId = sessionId,
                hostSkills = emptyList(),
                hostError = null,
                selectedHostSkill = null,
                mode = if (cur.mode == SkillPageMode.HostDetail) SkillPageMode.List else cur.mode,
            )
        }
        loadHostSkills(sessionId)
    }

    fun retryHost() {
        val sid = _state.value.selectedSessionId
        if (sid.isNullOrBlank()) loadSessions() else loadHostSkills(sid)
    }

    private fun loadHostSkills(sessionId: String) {
        if (!active) return
        hostSkillsJob?.cancel()
        val epoch = _state.value.hostEpoch
        _state.update { it.copy(hostLoading = true, hostError = null) }
        hostSkillsJob = scope.launch {
            try {
                val skills = hostGateway.listSkills(sessionId)
                if (!active || _state.value.hostEpoch != epoch || _state.value.selectedSessionId != sessionId) {
                    return@launch
                }
                _state.update {
                    it.copy(
                        hostSkills = skills,
                        hostLoading = false,
                        hostError = null,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (!active || _state.value.hostEpoch != epoch || _state.value.selectedSessionId != sessionId) {
                    return@launch
                }
                _state.update {
                    it.copy(
                        hostLoading = false,
                        hostError = t.message ?: t::class.simpleName ?: "error",
                    )
                }
            }
        }
    }

    fun setHostQuery(query: String) {
        _state.update { it.copy(hostQuery = query) }
    }

    fun setLocalQuery(query: String) {
        _state.update { it.copy(localQuery = query) }
    }

    fun openHostDetail(skill: HostSkillInfo) {
        if (!active) return
        _state.update {
            it.copy(
                mode = SkillPageMode.HostDetail,
                selectedHostSkill = skill,
                actionError = null,
                notice = null,
            )
        }
    }

    fun loadLocalSkills() {
        if (!active) return
        if (!localGateway.available) {
            _state.update { it.copy(localAvailable = false, localLoading = false, localError = null) }
            return
        }
        localJob?.cancel()
        _state.update { it.copy(localAvailable = true, localLoading = true, localError = null) }
        localJob = scope.launch {
            try {
                val listing = localGateway.list()
                if (!active) return@launch
                _state.update { cur ->
                    val updatedSelected = cur.selectedLocalSkill?.let { sel ->
                        listing.skills.firstOrNull { it.name == sel.name } ?: sel
                    }
                    cur.copy(
                        localAvailable = listing.available,
                        localLearn = listing.learn,
                        localSkills = listing.skills,
                        localDrafts = listing.drafts,
                        selectedLocalSkill = updatedSelected,
                        localLoading = false,
                        localError = null,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (!active) return@launch
                _state.update {
                    it.copy(
                        localLoading = false,
                        localError = t.message ?: t::class.simpleName ?: "error",
                    )
                }
            }
        }
    }

    fun openLocalDetail(skill: LocalSkillSummary) {
        if (!active) return
        detailJob?.cancel()
        _state.update {
            it.copy(
                mode = SkillPageMode.LocalDetail,
                selectedLocalSkill = skill,
                selectedLocalDetail = null,
                localDetailLoading = true,
                localDetailError = null,
                actionError = null,
                notice = null,
                pendingConfirm = null,
            )
        }
        loadLocalDetail(skill.name)
    }

    fun retryLocalDetail() {
        val name = _state.value.selectedLocalSkill?.name ?: return
        _state.update { it.copy(localDetailLoading = true, localDetailError = null) }
        loadLocalDetail(name)
    }

    private fun loadLocalDetail(name: String) {
        if (!active || !localGateway.available) return
        detailJob?.cancel()
        detailJob = scope.launch {
            try {
                val detail = localGateway.get(name)
                if (!active || _state.value.selectedLocalSkill?.name != name) return@launch
                _state.update {
                    it.copy(
                        selectedLocalSkill = detail.summary,
                        selectedLocalDetail = detail,
                        localDetailLoading = false,
                        localDetailError = null,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (!active || _state.value.selectedLocalSkill?.name != name) return@launch
                _state.update {
                    it.copy(
                        localDetailLoading = false,
                        localDetailError = t.message ?: t::class.simpleName ?: "error",
                    )
                }
            }
        }
    }

    /** Returns true when the caller should exit [SkillSettings]. */
    fun navigateBack(): Boolean {
        val cur = _state.value
        if (cur.pendingConfirm != null) {
            _state.update { it.copy(pendingConfirm = null) }
            return false
        }
        return when (cur.mode) {
            SkillPageMode.HostDetail -> {
                _state.update { it.copy(mode = SkillPageMode.List, selectedHostSkill = null) }
                false
            }
            SkillPageMode.LocalDetail -> {
                detailJob?.cancel()
                _state.update {
                    it.copy(
                        mode = SkillPageMode.List,
                        selectedLocalSkill = null,
                        selectedLocalDetail = null,
                        localDetailLoading = false,
                        localDetailError = null,
                    )
                }
                false
            }
            SkillPageMode.List -> true
        }
    }

    // ── Explicit confirmation requests for all local mutations ──────────────

    fun requestSetLearn(enable: Boolean) {
        if (!active || _state.value.busy || !localGateway.available) return
        _state.update { it.copy(pendingConfirm = SkillConfirmAction.SetLearn(enable)) }
    }

    fun requestToggleLocalSkill(skill: LocalSkillSummary, enable: Boolean) {
        if (!active || _state.value.busy || !localGateway.available) return
        _state.update { it.copy(pendingConfirm = SkillConfirmAction.ToggleLocalSkill(skill, enable)) }
    }

    fun requestRestoreLocalSkill(skill: LocalSkillSummary, expectedVersion: Long?) {
        if (!active || _state.value.busy || !localGateway.available) return
        _state.update { it.copy(pendingConfirm = SkillConfirmAction.RestoreLocalSkill(skill, expectedVersion)) }
    }

    fun requestDeleteLocalSkill(skill: LocalSkillSummary) {
        if (!active || _state.value.busy || !localGateway.available) return
        _state.update { it.copy(pendingConfirm = SkillConfirmAction.DeleteLocalSkill(skill)) }
    }

    fun requestAcceptDraft(draft: LocalSkillDraft) {
        if (!active || _state.value.busy || !localGateway.available) return
        _state.update { it.copy(pendingConfirm = SkillConfirmAction.AcceptDraft(draft)) }
    }

    fun requestDiscardDraft(draft: LocalSkillDraft) {
        if (!active || _state.value.busy || !localGateway.available) return
        _state.update { it.copy(pendingConfirm = SkillConfirmAction.DiscardDraft(draft)) }
    }

    fun dismissConfirm() {
        _state.update { it.copy(pendingConfirm = null) }
    }

    fun confirmPending() {
        val action = _state.value.pendingConfirm ?: return
        if (!active || _state.value.busy || !localGateway.available) return
        _state.update { it.copy(pendingConfirm = null, busy = true, actionError = null, notice = null) }
        actionJob?.cancel()
        actionJob = scope.launch {
            try {
                when (action) {
                    is SkillConfirmAction.SetLearn -> {
                        localGateway.setLearn(action.enable)
                        if (!active) return@launch
                        _state.update { it.copy(busy = false, localLearn = action.enable, notice = "saved") }
                    }
                    is SkillConfirmAction.ToggleLocalSkill -> {
                        val updated = localGateway.setEnabled(action.skill.name, action.enable)
                        if (!active) return@launch
                        applyLocalDetail(updated, notice = "saved")
                    }
                    is SkillConfirmAction.RestoreLocalSkill -> {
                        val updated = localGateway.restore(action.skill.name, action.expectedVersion)
                        if (!active) return@launch
                        applyLocalDetail(updated, notice = "restored")
                    }
                    is SkillConfirmAction.DeleteLocalSkill -> {
                        localGateway.delete(action.skill.name)
                        if (!active) return@launch
                        _state.update { cur ->
                            val remaining = cur.localSkills.filterNot { it.name == action.skill.name }
                            val leavingDetail = cur.selectedLocalSkill?.name == action.skill.name
                            cur.copy(
                                busy = false,
                                localSkills = remaining,
                                selectedLocalSkill = if (leavingDetail) null else cur.selectedLocalSkill,
                                selectedLocalDetail = if (leavingDetail) null else cur.selectedLocalDetail,
                                mode = if (leavingDetail) SkillPageMode.List else cur.mode,
                                notice = "deleted",
                            )
                        }
                    }
                    is SkillConfirmAction.AcceptDraft -> {
                        val added = localGateway.acceptDraft(action.draft.id)
                        if (!active) return@launch
                        _state.update { cur ->
                            val remainingDrafts = cur.localDrafts.filterNot { it.id == action.draft.id }
                            val replaced = cur.localSkills.any { it.name == added.summary.name }
                            val nextSkills = if (replaced) {
                                cur.localSkills.map { if (it.name == added.summary.name) added.summary else it }
                            } else {
                                cur.localSkills + added.summary
                            }
                            cur.copy(
                                busy = false,
                                localDrafts = remainingDrafts,
                                localSkills = nextSkills,
                                notice = "accepted",
                            )
                        }
                    }
                    is SkillConfirmAction.DiscardDraft -> {
                        localGateway.discardDraft(action.draft.id)
                        if (!active) return@launch
                        _state.update { cur ->
                            cur.copy(
                                busy = false,
                                localDrafts = cur.localDrafts.filterNot { it.id == action.draft.id },
                                notice = "discarded",
                            )
                        }
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (!active) return@launch
                _state.update { it.copy(busy = false, actionError = t.message ?: t::class.simpleName ?: "error") }
            }
        }
    }

    private fun applyLocalDetail(updated: LocalSkillDetail, notice: String) {
        _state.update { cur ->
            val nextSkills = cur.localSkills.map {
                if (it.name == updated.summary.name) updated.summary else it
            }
            val sameDetail = cur.selectedLocalSkill?.name == updated.summary.name
            cur.copy(
                busy = false,
                localSkills = nextSkills,
                selectedLocalSkill = if (sameDetail) updated.summary else cur.selectedLocalSkill,
                selectedLocalDetail = if (sameDetail) updated else cur.selectedLocalDetail,
                notice = notice,
            )
        }
    }

    fun cancel() {
        active = false
        sessionsJob?.cancel()
        hostSkillsJob?.cancel()
        localJob?.cancel()
        detailJob?.cancel()
        actionJob?.cancel()
    }
}

private fun JsonObject.skillStr(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonObject.skillBool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
