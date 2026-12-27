package io.github.kouzakiumi.dsh_pocket.hive

import java.util.Base64
import kotlinx.serialization.json.*

/** Upper bounds from agent-host/lib/agents/room-files.js, also when a newer Host advertises more. */
private const val HIVE_MAX_FILE = 2L * 1024 * 1024

internal fun HiveAttachmentLimits?.bounded(): HiveAttachmentLimits? =
    this?.takeIf { it.maxFiles > 0 && it.maxFileBytes > 0 && it.maxMessageBytes > 0 }?.let {
        HiveAttachmentLimits(it.maxFiles.coerceAtMost(6), it.maxFileBytes.coerceAtMost(HIVE_MAX_FILE),
            it.maxMessageBytes.coerceAtMost(2560L * 1024))
    }

private val mediaType = Regex("""[\w.+-]+/[\w.+-]+""")
private fun safeMime(value: String?) = value?.takeIf { it.length <= 127 && it.matches(mediaType) }
    ?: "application/octet-stream"

private fun leaf(name: String): String = name.substringAfterLast('/').substringAfterLast('\\')
    .filter { it.code >= 32 && it.code != 127 && it !in "<>:\"|?*" }.trim { it == '.' || it.isWhitespace() }
    .take(100).ifBlank { "file" }

/** No raw file data in log messages or saved instance state. */
internal class HiveUpload(name: String, type: String?, bytes: ByteArray) {
    val size = bytes.size.toLong().also { require(it in 1..HIVE_MAX_FILE) }
    val name = leaf(name)
    val thumbnail = bytes.takeIf { safeMime(type).startsWith("image/") }
    val payload = buildJsonObject {
        put("name", this@HiveUpload.name)
        put("mediaType", safeMime(type))
        put("data", Base64.getEncoder().encodeToString(bytes))
    }
}

internal fun HiveAttachmentLimits.accepts(files: List<HiveUpload>) =
    files.size in 1..maxFiles && files.all { it.size <= maxFileBytes } && files.sumOf { it.size } <= maxMessageBytes

internal sealed interface HiveDocument {
    val name: String
    val size: Long
    val here: Boolean

    data class Said(val record: String, val file: HiveRoomFile) : HiveDocument {
        override val name get() = file.name
        override val size get() = file.size
        override val here get() = file.here
    }

    data class Made(val task: String, val revision: String, val file: HiveRoomMade) : HiveDocument {
        override val name get() = file.path
        override val size get() = file.size
        override val here get() = file.here
    }
}

internal class HiveDownload(val name: String, val mime: String, val bytes: ByteArray)

internal enum class HivePreview { Image, Markdown, Text, Binary }

/** Host file type information can be generic for source files and task products. */
internal fun HiveDownload.preview(document: HiveDocument): HivePreview {
    val extension = name.substringAfterLast('.', "").lowercase()
    if (mime in setOf("image/png", "image/jpeg", "image/gif", "image/webp") ||
        document is HiveDocument.Made && extension in setOf("png", "jpg", "jpeg", "gif", "webp")) {
        return HivePreview.Image
    }
    if ((0 until minOf(2048, bytes.size)).any { bytes[it] == 0.toByte() }) return HivePreview.Binary
    if (mime == "text/markdown" || extension in setOf("md", "markdown")) return HivePreview.Markdown
    return if (document is HiveDocument.Made || mime.startsWith("text/") || mime == "application/json") {
        HivePreview.Text
    } else HivePreview.Binary
}

/** A path must originate in the latest finished branch of this exact room on the direct owner. */
internal fun HiveHostView.containsDocument(room: String, document: HiveDocument): Boolean {
    if (!document.here || room.isBlank() || room.length > 64 || document.size !in 0..HIVE_MAX_FILE) return false
    val log = rooms[room] ?: return false
    return when (document) {
        is HiveDocument.Said -> document.file.id.length in 1..64 && log.all.singleOrNull { it.id == document.record }
            ?.files?.contains(document.file) == true
        is HiveDocument.Made -> document.task.length in 1..64 && document.file.path.length in 1..4096 &&
            log.view(hostId = { id }).tasks[document.task]?.let {
                it.rev == document.revision && it.state == HiveRoomTaskState.Done && document.file in it.made
            } == true
    }
}

internal fun HiveDocument.decode(reply: JsonElement?): HiveDownload {
    val raw = reply as? JsonObject ?: error("File unavailable")
    val length = (raw["size"] as? JsonPrimitive)?.longOrNull ?: error("File size missing")
    require(length in 0..HIVE_MAX_FILE && length == size)
    val data = (raw["data"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("File data missing")
    require(data.length.toLong() == (length + 2) / 3 * 4)
    val bytes = Base64.getDecoder().decode(data)
    require(bytes.size.toLong() == length)
    val mime = safeMime((raw["mediaType"] as? JsonPrimitive)?.contentOrNull)
    return HiveDownload(leaf(name), mime, bytes)
}
