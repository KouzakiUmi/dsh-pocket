package io.github.kouzakiumi.dsh_pocket.settings.share

import kotlinx.serialization.json.*

/** Transfer only bounded UTF-8 text trees. The host, never a link, chooses the root. */
class ProfileSkill(val name: String, files: Map<String, String>) {
    val files = files.toMap()
    init {
        require(validSharedSkillName(name) && files.size in 1..12 && "SKILL.md" in files)
        files.forEach { (path, text) ->
            require(validSharedSkillPath(path) && files.keys.none { it.startsWith("$path/") })
            require('\u0000' !in text && text.length <= 65536 &&
                text.encodeToByteArray(throwOnInvalidSequence = true).size <= 65536)
        }
    }
    val shareable get() = files.values.none(::sensitivePreferences)
    internal fun encode() = buildJsonObject {
        put("name", name)
        put("files", JsonObject(files.mapValues { JsonPrimitive(it.value) }))
    }
}

internal fun JsonObject.skill(): ProfileSkill = ProfileSkill(requireNotNull(str("name")),
    getValue("files").jsonObject.mapValues { (_, value) -> value.jsonPrimitive.also { require(it.isString) }.content })

/** The comparison and the proposal stay bound to the original engine and login. */
interface ProfileSkillStore {
    fun skills(current: () -> Boolean): List<ProfileSkill>
    fun review(skill: ProfileSkill, current: () -> Boolean): SkillProposal
}

class SkillProposal(
    val same: Boolean, val replaces: Boolean, val commit: (current: () -> Boolean) -> SkillUndo,
)

fun interface SkillUndo {
    fun undo(current: () -> Boolean)
}

/**
 * Both install and explicit undo use the same verified move sequence. A failed second move
 * restores the first, even if the login expired mid-transaction. Every move is no-replace.
 */
fun profileSwap(
    guard: () -> Unit, archive: (() -> Unit)?, install: (() -> Unit)?,
    verify: () -> Unit, withdraw: () -> Unit, restore: () -> Unit,
) {
    var archived = false
    var installed = false
    try {
        guard()
        if (archive != null) {
            archive()
            archived = true
        }
        guard()
        if (install != null) {
            install()
            installed = true
        }
        guard()
        verify()
    } catch (failure: Exception) {
        if (installed) try { withdraw() } catch (error: Exception) { failure.addSuppressed(error) }
        if (archived) try { restore() } catch (error: Exception) { failure.addSuppressed(error) }
        throw failure
    }
}
