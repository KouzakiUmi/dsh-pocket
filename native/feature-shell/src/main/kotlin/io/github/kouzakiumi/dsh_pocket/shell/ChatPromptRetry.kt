package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerAttachment
import io.github.kouzakiumi.dsh_pocket.chat.ChatDraftSubmission
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.PromptMode
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionModelSnapshot
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import io.github.kouzakiumi.dsh_pocket.settings.MediaGeneration

/** The text can repeat for unrelated operations. Only the particular rejection owns a write. */
internal class ChatIssue(val message: String, val rejected: RejectedPrompt? = null)

// An error from a gateway, a file upload or an interrupted turn is not a prompt admission refusal.
internal fun Exception.promptRefused() = this is DshRemoteException && !imagesRefused() && when (code) {
    "session/agent-busy", "session/writer-held", "session/model-unavailable" -> true
    else -> false
}

/** Capture the actual destination of a write, without holding a frame or an editor open. */
internal data class PromptDestination(
    val registration: Any, val modelRevision: Int, val model: SessionModelDisplay,
    val live: SessionModelSnapshot?, val chosen: ModelSelection?, val media: MediaGeneration?,
    val running: Boolean, val started: Long?, val ended: Int?, val lastUser: Int?,
    val editorRevision: Int, val draftVersion: Int,
)

internal fun ChatHostModel.promptDestination(chat: Conversation, actions: SessionActions): PromptDestination {
    val frame = chat.session.state.value
    val source = actions.currentModel
    val live = source.value
    val listed = sessions.firstOrNull { it.sessionId == chat.id }?.projections?.nextModel
    return PromptDestination(
        source, modelRevision, chat.models.display(source, live, listed), live, chat.chosenModel, chat.generation,
        frame.running, frame.progress.turnStartedAt, frame.turnEnd?.seq,
        (frame.items.lastOrNull { it is UserChatItem } as? UserChatItem)?.seq, chat.editorRevision, chat.draftVersion,
    )
}

/** Only ids are retained here. Previews and bytes stay with the original, ordered attachment tray. */
internal class RejectedPrompt(
    val attempt: Attempt, val mode: PromptMode, val destination: PromptDestination,
    private val text: String, private val quote: String?,
) {
    fun draft(
        active: Attempt?, current: PromptDestination, savedText: String, editorText: String?, currentQuote: String?,
        attachments: List<ChatComposerAttachment>,
    ): ChatDraftSubmission? {
        if (active !== attempt || current != destination || savedText != text || editorText != text ||
            currentQuote != quote || attachments.map { it.id } != attempt.attachments) return null
        return ChatDraftSubmission(text, quote, attachments)
    }
}
