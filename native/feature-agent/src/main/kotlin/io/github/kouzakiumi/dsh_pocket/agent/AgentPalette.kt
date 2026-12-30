package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.KeyEvent
import io.github.kouzakiumi.dsh_pocket.chat.SlashCompletion
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo

/** Unlisted text may be a prompt or a path. A known but unavailable action must never become a prompt. */
enum class AgentCommandKind { App, Vendor, Argument, OptionalArgument, Unsupported, Unknown }

internal enum class SlashDisposition { Ignore, Prompt, Insert, Execute, Reject }

/** A row pick completes the token. A submitted argument belongs to the CLI, never the first matching row. */
internal fun slashDisposition(
    query: String, kind: AgentCommandKind, picked: Boolean, hasSuffix: Boolean = false,
): SlashDisposition {
    val token = query.takeWhile { !it.isWhitespace() }
    val suffix = query.drop(token.length)
    if (token.isEmpty() && !picked) return SlashDisposition.Ignore
    if (picked && (hasSuffix || suffix.isNotEmpty()) && kind != AgentCommandKind.Unsupported && kind != AgentCommandKind.Unknown) {
        return SlashDisposition.Insert
    }
    return when (kind) {
        AgentCommandKind.Unsupported -> SlashDisposition.Reject
        AgentCommandKind.Unknown -> if (picked) SlashDisposition.Reject else SlashDisposition.Prompt
        AgentCommandKind.App -> if (suffix.isBlank()) SlashDisposition.Execute else SlashDisposition.Reject
        AgentCommandKind.Argument -> if (picked || suffix.isBlank()) SlashDisposition.Insert else SlashDisposition.Prompt
        AgentCommandKind.OptionalArgument -> when {
            picked -> SlashDisposition.Insert
            suffix.isBlank() -> SlashDisposition.Execute
            else -> SlashDisposition.Prompt
        }
        AgentCommandKind.Vendor -> if (picked) SlashDisposition.Execute else SlashDisposition.Prompt
    }
}

/** A known token is replaced as a unit. Otherwise text beyond the caret may be an existing draft. */
internal fun agentCompletion(text: String, caret: Int, name: String, knownToken: Boolean): SlashCompletion {
    val start = text.indexOf('/').coerceAtLeast(0)
    val prefix = text.take(start) + "/" + name
    val end = if (knownToken) text.indexOfFirstFrom(start + 1) else caret.coerceIn(start + 1, text.length)
    val suffix = text.drop(end)
    return SlashCompletion(prefix + (if (suffix.firstOrNull()?.isWhitespace() == true) "" else " ") + suffix,
        prefix.length + 1)
}

private fun String.indexOfFirstFrom(start: Int) = (start until length).firstOrNull { this[it].isWhitespace() } ?: length

/** The shell supplies its shared keyboard/touch picker. Commands belong to this Agent visit only. */
interface AgentPalette {
    fun resolve(chat: AgentChat, backend: AgentBackendInfo?, name: String): AgentCommandKind = AgentCommandKind.Unknown
    fun key(event: KeyEvent): Boolean
    fun pick(): Boolean
    fun destination(chat: AgentChat, name: String, current: () -> Boolean)

    @Composable
    fun Candidates(
        chat: AgentChat, backend: AgentBackendInfo?, field: TextFieldState, query: String,
        allowDefault: Boolean, current: () -> Boolean, run: (name: String, app: Boolean) -> Unit,
    )
}
