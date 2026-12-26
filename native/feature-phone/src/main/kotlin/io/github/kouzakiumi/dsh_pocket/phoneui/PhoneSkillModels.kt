package io.github.kouzakiumi.dsh_pocket.phoneui

import io.github.kouzakiumi.dsh_pocket.core.platform.phone.*
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** Read models for the existing, local-only PhoneSkillService. No execution API. */
@Serializable
data class SkillSections(
    val entry: String,
    val steps: String,
    val pitfalls: String,
    val success: String,
    val handoff: String,
) {
    fun fields() = linkedMapOf(
        "entry" to entry, "steps" to steps, "pitfalls" to pitfalls, "success" to success, "handoff" to handoff,
    )

    fun normalized() = SkillSections(
        entry.cleanSection(), steps.cleanSection(), pitfalls.cleanSection(), success.cleanSection(), handoff.cleanSection(),
    )

    private fun String.cleanSection() = trim().let { raw ->
        raw.replace("\r\n", "\n").takeUnless { '\r' in it } ?: raw
    }
}

@Serializable
data class SkillParameter(val name: String, val label: String)

@Serializable
data class SkillApp(@SerialName("package") val packageName: String)

@Serializable
data class SkillScript(
    val revision: Int,
    val screen: String = "main",
    val parameters: List<SkillParameter>,
    val apps: List<SkillApp>,
    // The service owns the plan grammar. Preserve the original JSON for its rename-target check.
    val steps: List<JsonObject>,
)

@Serializable
data class SkillDiffLine(val op: String, val text: String)

@Serializable
data class SkillOrigin(val sessionId: String, val taskId: Long)

@Serializable
data class SkillRecord(
    val name: String,
    val display: String,
    val description: String,
    val whenToUse: String,
    val apps: List<String>,
    val source: String = "learned",
    val state: String = "trial",
    val uses: Long = 0,
    val recent: List<String> = emptyList(),
    val updatedAt: Long = 0,
    val suspensionReason: String? = null,
    val needsRelearn: Boolean = false,
    val hasScript: Boolean = false,
    val script: SkillScript? = null,
    val learnedFrom: SkillOrigin? = null,
    val sections: SkillSections? = null,
    val history: List<Long> = emptyList(),
    // Drafts have an immutable identity. An update still targets the original skill name.
    val id: String? = null,
    val kind: String? = null,
    val target: String? = null,
    val from: SkillOrigin? = null,
    val diff: List<SkillDiffLine> = emptyList(),
) {
    fun summary() = LocalSkillSummary(
        name, display, description, whenToUse, apps,
        source = if (source == "written") LocalSkillSource.Written else LocalSkillSource.Learned,
        state = when (state) {
            "trial" -> LocalSkillState.Trial
            "active" -> LocalSkillState.Active
            else -> LocalSkillState.Suspended
        },
        suspensionReason = when (suspensionReason) {
            "misses" -> LocalSkillSuspensionReason.Misses
            "manual" -> LocalSkillSuspensionReason.Manual
            else -> null
        },
        uses = uses, updatedAt = updatedAt, hasScript = hasScript, needsRelearn = needsRelearn,
        recent = recent.map {
            when (it) {
                "ok" -> LocalSkillOutcome.Ok
                "miss" -> LocalSkillOutcome.Miss
                else -> LocalSkillOutcome.Unscored
            }
        },
    )

    fun detail() = with(requireNotNull(sections)) {
        LocalSkillDetail(summary(), LocalSkillSections(entry, steps, pitfalls, success, handoff), history)
    }

    fun draft() = LocalSkillDraft(
        requireNotNull(id), name, display, description, whenToUse, apps, kind == "update", target,
    )
}

@Serializable
data class LegacySkill(val name: String, val path: String)

@Serializable
data class SkillCatalog(
    val learn: Boolean,
    val skills: List<SkillRecord>,
    val drafts: List<SkillRecord>,
    val legacy: List<LegacySkill>,
    val archived: List<String>,
) {
    fun listing() = LocalSkillListing(
        learn = learn, skills = skills.map { it.summary() }, drafts = drafts.map { it.draft() }, archived = archived,
    )
}

/** Never send untouched fields back. The runtime merges these into the latest stored version. */
data class SkillEdit(val display: String, val description: String, val whenToUse: String, val sections: SkillSections) {
    constructor(skill: SkillRecord) : this(
        skill.display, skill.description, skill.whenToUse, requireNotNull(skill.sections),
    )

    fun normalized() = SkillEdit(display.trim(), description.trim(), whenToUse.trim(), sections.normalized())

    fun delta(baseline: SkillEdit): SkillDelta {
        val before = baseline.normalized()
        val now = normalized()
        val previous = before.sections.fields()
        return SkillDelta(
            now.display.takeIf { it != before.display },
            now.description.takeIf { it != before.description },
            now.whenToUse.takeIf { it != before.whenToUse },
            now.sections.fields().filter { (key, value) -> previous[key] != value },
        )
    }
}

data class SkillDelta(
    val display: String?,
    val description: String?,
    val whenToUse: String?,
    val sectionEdits: Map<String, String>,
)

class SkillProblem(val code: String, val acceptedFingerprint: String? = null) : Exception(code)

class SkillImport(val text: String, val preview: SkillRecord)

/** Decode the same bounded bytes once for preview and confirmation. Never trust provider metadata alone. */
fun readSkillMarkdown(filename: String, size: Long?, open: () -> InputStream?): String {
    if (!filename.endsWith(".md", ignoreCase = true)) throw SkillProblem("extension")
    val maxBytes = 96 * 1024
    if (size != null && size > maxBytes) throw SkillProblem("bytes")
    val input = open() ?: throw SkillProblem("unreadable")
    val data = ByteArray(maxBytes + 1)
    var count = 0
    input.use {
        while (count < data.size) {
            val read = it.read(data, count, data.size - count)
            if (read < 0) break
            if (read == 0) throw SkillProblem("unreadable")
            count += read
        }
    }
    if (count > maxBytes) throw SkillProblem("bytes")
    val text = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data, 0, count)).toString().removePrefix("\uFEFF")
    } catch (_: CharacterCodingException) {
        throw SkillProblem("encoding")
    }
    if (text.length > 32 * 1024) throw SkillProblem("codeUnits")
    return text
}

interface PhoneSkillsHost : LocalSkillGateway {
    suspend fun catalog(): SkillCatalog
    suspend fun read(name: String): SkillRecord
    suspend fun save(name: String, edit: SkillDelta): SkillRecord
    suspend fun accept(id: String, edited: SkillSections?, acceptedFingerprint: String?): SkillRecord
    suspend fun preview(uri: String): SkillImport
    suspend fun importMarkdown(text: String): SkillRecord
    suspend fun removeScript(name: String): SkillRecord
    suspend fun rename(name: String, script: SkillScript, parameter: SkillParameter, newName: String): SkillRecord

    override suspend fun list() = catalog().listing()
    override suspend fun get(name: String) = read(name).detail()
    override suspend fun acceptDraft(draftId: String) = accept(draftId, null, null).detail()
}
