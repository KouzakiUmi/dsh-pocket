package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.ChatFileDraft
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.Base64
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive

private const val STAGE = "fileUploads/upload"

internal class StagedPromptFile(val value: String, val workspace: Boolean = false) {
    init { require(value.isNotBlank()) }
}

internal class PromptStageFailure(cause: Exception) : Exception(cause)

internal fun Exception.imagesRefused() = this is DshRemoteException &&
    details?.get("reason") == JsonPrimitive("MODEL_DOES_NOT_SUPPORT_IMAGES")

private fun DshRemoteException.stagingUnavailable(carrier: DshCarrier) =
    details?.get("endpoint") == JsonPrimitive(STAGE) && (code == "gateway/invocation-unavailable" ||
        carrier.kind == "remote-relay" && code == "METHOD_NOT_ALLOWED" && details?.get("remote") == JsonPrimitive(true))

/** One captured session and live tunnel for the entire send, including a text-only admission refusal. */
internal class ChatPromptDelivery(
    private val carrier: DshCarrier, private val session: String, private val attempt: Attempt,
    private val files: List<ChatFileDraft>, private val images: List<PromptImage>, private val strings: L10n,
    private val current: () -> Boolean, private val observed: () -> Boolean,
    private val stageFile: suspend (String, ByteArray) -> String,
    private val send: suspend (String, List<PromptImage>, List<String>, String, PromptMode) -> Unit,
) {
    constructor(
        carrier: DshCarrier, actions: SessionActions, attempt: Attempt, files: List<ChatFileDraft>,
        images: List<PromptImage>, strings: L10n, current: () -> Boolean, observed: () -> Boolean,
    ) : this(carrier, actions.sessionId, attempt, files, images, strings, current, observed,
        actions.commands::stageFile, { text, pictures, receipts, id, mode ->
            actions.commands.prompt(text, pictures, receipts, id, mode, TimeZone.getDefault().id)
        })

    private val workspace = WorkspaceFileUpload.capture(carrier, session, current)
    private val receipts = carrier.allowsEndpoint(STAGE)
    private var staged = emptyList<StagedPromptFile>()

    private fun requireCurrent() {
        if (!current()) throw RetiredSessionOperation()
    }

    private suspend fun upload(file: ChatFileDraft): StagedPromptFile = withContext(Dispatchers.Default) {
        requireCurrent()
        val fits = (carrier as? WorkspaceFileUploadCarrier)?.canStagePromptFile(session, file.name, file.bytes.size)
        if (receipts && fits != false) {
            try {
                val receipt = stageFile(file.name, file.bytes)
                requireCurrent()
                return@withContext StagedPromptFile(receipt)
            } catch (e: DshRemoteException) {
                // Never turn a permission error, lost response or business refusal into a second upload.
                if (workspace == null || !e.stagingUnavailable(carrier)) throw e
            }
        }
        requireCurrent()
        val destination = workspace ?: throw DshProtocolException("No negotiated file upload")
        val name = destination.upload(file.name, file.bytes.size.toLong(), file.bytes.inputStream())
        StagedPromptFile("./$name", workspace = true)
    }

    suspend fun prepare() {
        staged = attempt.stage(files, ::upload)
        if (attempt.imagesAsFiles) stageImages()
    }

    private suspend fun stageImages() {
        val ids = attempt.attachments.filterNot { id -> files.any { it.id == id } }
        require(ids.size == images.size)
        staged = staged + images.mapIndexed { index, image ->
            val id = ids[index]
            attempt.stage(id) {
                requireCurrent()
                val name = image.name ?: "image-${index + 1}.${image.mediaType.substringAfter('/')}"
                val bytes = withContext(Dispatchers.Default) { Base64.getDecoder().decode(image.base64Data) }
                upload(ChatFileDraft(id, name, bytes))
            }
        }
    }

    private suspend fun prompt(mode: PromptMode, workspaceText: (String, Int) -> Unit) {
        val paths = staged.filter { it.workspace }.joinToString("\n") { "- ${JsonPrimitive(it.value)}" }
        val text = if (paths.isEmpty()) attempt.text else {
            val hint = attempt.workspaceHint ?: strings.stateWorkspaceFilesHint.also { attempt.workspaceHint = it }
            listOfNotNull(attempt.text.takeIf { it.isNotEmpty() }, "$hint\n$paths").joinToString("\n\n")
        }
        val ids = staged.filterNot { it.workspace }.map { it.value }
        val pictures = if (attempt.imagesAsFiles) emptyList() else images
        requireCurrent()
        if (paths.isNotEmpty()) workspaceText(text, ids.size + pictures.size)
        withContext(Dispatchers.Default) {
            requireCurrent()
            if (!observed()) send(text, pictures, ids, attempt.requestId, mode)
        }
    }

    suspend fun deliver(
        mode: PromptMode, retrying: Boolean, workspaceText: (String, Int) -> Unit = { _, _ -> },
    ): Boolean {
        try {
            prompt(mode, workspaceText)
        } catch (e: DshRemoteException) {
            requireCurrent()
            if (observed()) return attempt.imagesAsFiles
            // A refusal cannot resolve an earlier lost response. Never change the payload of an uncertain send.
            if (retrying || attempt.imagesAsFiles || images.isEmpty() || !e.imagesRefused() ||
                !receipts && workspace == null) throw e
            attempt.imagesAsFiles = true
            try {
                stageImages()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                throw PromptStageFailure(failure)
            }
            prompt(mode, workspaceText)
        }
        return attempt.imagesAsFiles
    }
}
