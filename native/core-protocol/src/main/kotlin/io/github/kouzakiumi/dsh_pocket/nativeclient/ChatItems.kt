package io.github.kouzakiumi.dsh_pocket.nativeclient

// Presentation-neutral chat items produced from the DSH session log. Mirrors
// the ChatItem subset in packages/dsh_client/lib/src/transcript.dart.

sealed interface ChatItem {
    /// Stable key for list diffing.
    val key: String
}

class UserChatItem(
    val seq: Int,
    val time: Long,
    val text: String,
    val images: List<ImageAttachment>,
    val files: List<FileAttachment>,
    val requestId: String? = null,
    val sourceKind: String = "user",
    val messageId: String? = null,
    /** Explicitly verified text prompt. An empty rendered image list can also mean missing bytes. */
    val canRestoreText: Boolean = false,
) : ChatItem {
    override val key: String = "u$seq"
}

class AssistantChatItem(
    val id: String,
    val text: String,
    val reasoning: String,
    val seq: Int? = null,
    val time: Long? = null,
    val turn: Int? = null,
    val step: Int? = null,
    val streaming: Boolean = false,
    val interrupted: Boolean = false,
    val isFinalAnswer: Boolean = false,
    val screenLine: Boolean = false,
    val usage: TokenUsage? = null,
    val model: String? = null,
    val rowKey: String? = null,
    val images: List<ImageAttachment> = emptyList(),
    val messageId: String? = null,
) : ChatItem {
    /// `a<seq>` for durable messages, `d<attemptId>` for live drafts.
    override val key: String get() = rowKey ?: id
}

enum class ToolStatus {
    /// Arguments are still streaming from the model.
    STREAMING,

    /// Dispatched, no result yet.
    RUNNING,

    /// An `approval/request` for this call is waiting for an answer.
    AWAITING_APPROVAL,
    SUCCEEDED,
    FAILED,

    /// The approval was rejected/cancelled/unavailable.
    DENIED,

    /// The turn ended before a result arrived.
    CANCELLED,
}

class ToolChatItem(
    val callId: String,
    val name: String,
    val arguments: String,
    val status: ToolStatus,
    val seq: Int? = null,
    val callSeq: Int? = null,
    val phoneRunId: String? = null,
    val resultParts: List<Part> = emptyList(),
    val failure: ToolFailure? = null,
    val approvalOutcome: ApprovalOutcome? = null,
    val pendingApproval: ApprovalRequest? = null,
    val meta: Any? = null,
) : ChatItem {
    val resultText: String
        get() = resultParts.filterIsInstance<TextPart>().joinToString("") { it.text }

    override val key: String = when {
        name == "mcp__phone__task" && seq != null -> "phone-call:$seq:$callId"
        callSeq == null -> "t$callId"
        else -> "tool-call:$callSeq:$callId"
    }
}

class NoticeChatItem(
    val seq: Int,
    val kind: String,
    val text: String,
    val failure: LlmFailure? = null,
    val details: String? = null,
    val senderSessionId: String? = null,
    val command: SessionCommandNotice? = null,
) : ChatItem {
    override val key: String = command?.let { if (it.tracked) "remote-${it.id}" else "cmd${it.id}" } ?: "n$seq"
}
