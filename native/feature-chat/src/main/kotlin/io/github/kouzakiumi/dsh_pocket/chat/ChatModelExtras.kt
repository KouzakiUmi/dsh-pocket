package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.staticCompositionLocalOf

data class WindowChoice(val id: String, val tokens: Int)

data class PersonalWindow(
    val tokens: Int? = null,
    val image: Boolean? = null,
    val choices: List<WindowChoice> = emptyList(),
    val current: String? = null,
    val revision: String? = null,
    val scope: String? = null,
    val inherited: Boolean = false,
) {
    // Prefer the restore command when the host advertises a tier of the same size.
    val capacities: List<WindowChoice> get() = choices.groupBy { it.tokens }.toSortedMap().values.map { group ->
        group.firstOrNull { it.id == "default" } ?: group.first()
    }

    fun selected(choice: WindowChoice) = tokens == choice.tokens &&
        (current == choice.tokens.toString() || choices.any { it.tokens == choice.tokens && it.id == current })
}

data class ModelTeamMode(val enabled: Boolean, val hasRequests: Boolean?)
data class TeamDefault(val enabled: Boolean, val revision: Long, val writable: Boolean)

interface ChatModelExtras {
    val local: Boolean
    suspend fun readWindow(provider: String, model: String): PersonalWindow
    suspend fun chooseWindow(provider: String, model: String, shown: PersonalWindow, id: String): PersonalWindow
    suspend fun readTeam(sessionId: String): ModelTeamMode?
    suspend fun setTeam(sessionId: String, shown: ModelTeamMode, enabled: Boolean): ModelTeamMode
    suspend fun readTeamDefault(sessionId: String): TeamDefault? = null
    suspend fun setTeamDefault(sessionId: String, shown: TeamDefault, enabled: Boolean): TeamDefault =
        error("Team default unavailable")
}

val LocalChatModelExtras = staticCompositionLocalOf<ChatModelExtras?> { null }
