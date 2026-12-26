package io.github.kouzakiumi.dsh_pocket.core.platform.phone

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
 * Implemented by the Android app shell to connect both skills screens to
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
