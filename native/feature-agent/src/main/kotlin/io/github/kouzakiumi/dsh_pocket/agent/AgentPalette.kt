package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.KeyEvent
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo

/** Unlisted text may be a prompt or a path. A known but unavailable action must never become a prompt. */
enum class AgentCommandKind { App, Vendor, Argument, Unsupported, Unknown }

/** The shell supplies its shared keyboard/touch picker. Commands belong to this Agent visit only. */
interface AgentPalette {
    fun resolve(chat: AgentChat, backend: AgentBackendInfo?, name: String): AgentCommandKind = AgentCommandKind.Unknown
    fun key(event: KeyEvent): Boolean
    fun pick(): Boolean
    fun destination(chat: AgentChat, name: String, current: () -> Boolean)

    @Composable
    fun Candidates(
        chat: AgentChat, backend: AgentBackendInfo?, field: TextFieldState, query: String,
        current: () -> Boolean, run: (name: String, app: Boolean) -> Unit,
    )
}
