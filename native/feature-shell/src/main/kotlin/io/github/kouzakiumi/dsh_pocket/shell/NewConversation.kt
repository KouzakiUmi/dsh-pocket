package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionDirectory
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import io.github.kouzakiumi.dsh_pocket.settings.MediaGeneration
import io.github.kouzakiumi.dsh_pocket.settings.NewChatChoice
import java.util.UUID

// Flutter uses "new" for an unallocated chat. Only the authenticated preference owner reads it.
internal const val NEW_DRAFT = "new"

/** A draft belongs to one login, even before the host has allocated a session id. */
internal class NewConversation(initial: String = "") {
    val key = UUID.randomUUID().toString()
    val field = TextFieldState(initialText = initial)
    var question by mutableStateOf<ShellEntry.Guide?>(null)
    var repair by mutableStateOf<ShellEntry.Repair?>(null)
    var guideNote by mutableStateOf<String?>(null)
    var generation by mutableStateOf<MediaGeneration?>(null)
    var model by mutableStateOf<ModelSelection?>(null)
    var preset by mutableStateOf<NewChatChoice?>(null)
    var permission by mutableStateOf<NewChatChoice?>(null)
    var busy by mutableStateOf(false)
    var presets by mutableStateOf<List<NewChatChoice>?>(null)
    var permissions by mutableStateOf<List<NewChatChoice>?>(null)

    // Creating a chat and applying its picks are separate RPCs. If a later RPC fails, a manual
    // retry for the same destination reuses the confirmed create, never another host or folder.
    private var allocated: Allocation? = null
    private data class Allocation(val workspace: String?, val preset: String?, val id: String)

    fun effectivePreset(): String? {
        val offered = presets ?: return preset?.id
        val available = offered.filter { it.enabled }
        val chosen = preset?.id ?: return if (available.any { it.isDefault }) null else available.firstOrNull()?.id
        return available.singleOrNull { it.id == chosen }?.id
            ?: if (available.any { it.isDefault }) null else available.firstOrNull()?.id
    }

    suspend fun allocate(
        workspace: String?, preset: String?, resolvedWorkspace: () -> String? = { workspace },
        create: suspend () -> String,
    ): String {
        allocated?.takeIf { it.workspace == workspace && it.preset == preset }?.let { return it.id }
        val id = create()
        check(id.isNotBlank())
        // A removed workspace may have caused the server to use the default folder.
        allocated = Allocation(resolvedWorkspace(), preset, id)
        return id
    }
}

internal fun matchesFirstModel(requested: ModelSelection, actual: ModelSelection?): Boolean =
    actual?.provider == requested.provider && actual.model == requested.model &&
        (requested.reasoningEffort == null || actual.reasoningEffort == requested.reasoningEffort)

internal suspend fun SessionDirectory.applyFirstModel(id: String, choice: ModelSelection, current: () -> Boolean) {
    check(current())
    val applied = setModelResult(id, choice.provider, choice.model, choice.reasoningEffort).selected
    check(current() && matchesFirstModel(choice, applied))
    val readback = readModelSelection(id)
    check(current() && matchesFirstModel(applied, readback))
}
