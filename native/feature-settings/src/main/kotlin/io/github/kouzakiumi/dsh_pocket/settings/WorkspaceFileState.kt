package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.serialization.json.*

internal data class WorkspaceLocation(
    val path: String = "",
    val offset: Int = 0,
    val version: String? = null,
    val absolutePath: String? = null,
    val bytes: Long? = null,
    val query: String = "",
) {
    val folder get() = offset == 0
    val expected get() = if (version != null || absolutePath != null || bytes != null) {
        WorkspaceFileStat(absolutePath, version, bytes)
    } else null

    fun pinned(stat: WorkspaceFileStat) = copy(
        version = stat.version ?: version,
        absolutePath = stat.absolutePath ?: absolutePath,
        bytes = stat.bytes ?: bytes,
    )
}

internal enum class WorkspaceFileKind { Text, Markdown, Csv, Tsv, Image, Pdf, Office, Audio, Video, Zip }

internal fun workspaceFileKind(path: String): WorkspaceFileKind = when (path.substringAfterLast('.', "").lowercase()) {
    "md", "markdown", "mdown", "mkd" -> WorkspaceFileKind.Markdown
    "csv" -> WorkspaceFileKind.Csv
    "tsv" -> WorkspaceFileKind.Tsv
    "jpg", "jpeg", "gif", "png", "webp", "bmp", "heif", "heic", "avif" -> WorkspaceFileKind.Image
    "pdf" -> WorkspaceFileKind.Pdf
    "doc", "docx", "ppt", "pptx", "xlsx", "xls", "xlsm", "ods", "odt", "odp" -> WorkspaceFileKind.Office
    "mp3", "m4a", "flac", "wav", "ogg", "opus", "aac" -> WorkspaceFileKind.Audio
    "mp4", "m4v", "mov", "3gp", "mkv", "webm" -> WorkspaceFileKind.Video
    "zip" -> WorkspaceFileKind.Zip
    else -> WorkspaceFileKind.Text
}

internal sealed interface WorkspacePage {
    data class Folder(val children: List<WorkspaceFileEntry>, val truncated: Boolean) : WorkspacePage
    data class TextPage(
        val text: String,
        val stat: WorkspaceFileStat,
        val lines: Int,
        val next: Int?,
        val chunks: List<String>,
        val markdown: String? = null,
        val table: WorkspaceFileTable? = null,
    ) : WorkspacePage {
        val version get() = stat.version
    }
    data class Archive(val listing: WorkspaceFileArchive) : WorkspacePage
    data class Media(val kind: WorkspaceFileKind, val payload: WorkspaceFilePayload) : WorkspacePage
    data object Changed : WorkspacePage
    data class Failed(val code: String? = null) : WorkspacePage
}

/** The local backend's dev:ino:size:mtimeNs:ctimeNs is the only known timestamp format.
 * Other backends' opaque versions remain usable for revision checks, never as dates. */
internal fun workspaceModified(version: String?, now: Instant = Instant.now()): Instant? {
    val fields = version?.split(':', limit = 6) ?: return null
    if (fields.size != 5 || fields.any { field -> field.isEmpty() || field.any { it !in '0'..'9' } }) return null
    val nanos = fields[3].toLongOrNull() ?: return null
    return Instant.ofEpochMilli(nanos / 1_000_000).takeIf {
        it.epochSecond >= 631_152_000L && it <= now.plusSeconds(86_400)
    }
}

/** Never retain previous file contents just to navigate back one page. */
internal class WorkspaceReader(private val carrier: DshCarrier, private val sessionId: String) {
    val files = WorkspaceFileClient(carrier, sessionId)
    private class RetryLocatedWatch : Exception()

    /** A watch is only an invalidation hint. Read the authoritative listing on this same
     * login after each burst and on a late/reconnected ready, never trust paths in frames. */
    suspend fun watchFolder(location: WorkspaceLocation, ready: CompletableDeferred<Unit>, invalidate: () -> Unit) {
        val endpoint = "workspaceFiles/changes"
        try {
            if (!location.folder || location.query.isNotBlank() ||
                location.path.isNotEmpty() && !validWorkspaceFilePath(location.path)) return
            while (carrier.allowsEndpoint(endpoint)) {
                currentCoroutineContext().ensureActive()
                val id = UUID.randomUUID().toString()
                val changes = Channel<Unit>(Channel.CONFLATED)
                try {
                    val target = files.watchArguments(location.path)
                    val link = carrier.openLink()
                    try {
                        currentCoroutineContext().ensureActive()
                        link.start({ frame ->
                            if (frame["streamId"] == JsonPrimitive(id)) when (frame["type"]) {
                                JsonPrimitive("item") -> when ((frame["value"] as? JsonObject)?.get("kind")) {
                                    JsonPrimitive("ready") -> if (!ready.complete(Unit)) changes.trySend(Unit)
                                    JsonPrimitive("change") -> changes.trySend(Unit)
                                    else -> Unit
                                }
                                JsonPrimitive("end") -> changes.close()
                                JsonPrimitive("error") -> changes.close(
                                    if (files.retryWatch(target, frame)) RetryLocatedWatch() else null)
                                else -> Unit
                            }
                        }, { loss, _ -> changes.close(loss) })
                        link.open(id, endpoint, buildJsonObject { put("args", target) })
                        changes.receiveAsFlow().collectLatest {
                            delay(250)
                            invalidate()
                        }
                        return // A normal end or Host refusal is not a broken connection.
                    } finally {
                        changes.cancel()
                        runCatching { link.cancel(id) }
                        withContext(NonCancellable) { runCatching { link.close() } }
                    }
                } catch (_: RetryLocatedWatch) {
                    continue
                } catch (_: DshCarrierLostException) {
                    delay(1_000)
                } catch (_: DshTransportException) {
                    delay(1_000)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Unsupported watches must not prevent a unary listing or manual refresh.
        } finally {
            ready.complete(Unit)
        }
    }

    suspend fun read(location: WorkspaceLocation): WorkspacePage = try {
        val (path, offset) = location
        require(offset >= 0 && (path.isNotEmpty() || offset == 0))
        require(path.isEmpty() || validWorkspaceFilePath(path))
        if (location.folder) {
            val data = if (location.query.isBlank()) files.list(path) else files.search(location.query)
            WorkspacePage.Folder(data.children, data.truncated)
        } else when (val kind = workspaceFileKind(path)) {
            WorkspaceFileKind.Text, WorkspaceFileKind.Markdown, WorkspaceFileKind.Csv, WorkspaceFileKind.Tsv -> {
                val page = files.text(path, offset, location.expected)
                // File content must not initiate arbitrary image/network loads in
                // the chat renderer. The source switch preserves the exact text.
                val markdown = if (kind == WorkspaceFileKind.Markdown && page.text.length <= 64 * 1024) {
                    page.text.replace("![", "[")
                } else null
                val table = when (kind) {
                    WorkspaceFileKind.Csv -> workspaceFileTable(page.text, ',', page.next != null)
                    WorkspaceFileKind.Tsv -> workspaceFileTable(page.text, '\t', page.next != null)
                    else -> null
                }
                // A quoted cell can straddle windows. Re-read its first physical
                // line on the next request rather than losing half a record.
                val complete = table?.repeatAtLine
                val next = complete?.let { offset + it } ?: page.next
                val visible = if (complete == null) page.text else {
                    var end = -1
                    repeat(complete) { end = page.text.indexOf('\n', end + 1) }
                    page.text.substring(0, end).removeSuffix("\r")
                }
                WorkspacePage.TextPage(
                    visible, page.stat, complete ?: page.lines, next, workspaceTextChunks(visible), markdown, table,
                )
            }
            WorkspaceFileKind.Zip -> WorkspacePage.Archive(files.archive(path, location.expected))
            WorkspaceFileKind.Office -> WorkspacePage.Media(kind, files.office(path, location.expected))
            else -> WorkspacePage.Media(kind, files.preview(path, location.expected))
        }
    } catch (e: DshRemoteException) {
        if (e.code == "workspace-file/changed") WorkspacePage.Changed else WorkspacePage.Failed(e.code)
    } catch (_: DshProtocolException) {
        WorkspacePage.Failed()
    }
}

/** Epoch by reference. A refreshed folder or a return to the same path is a new request. */
internal class WorkspaceFileRequest(val location: WorkspaceLocation)

internal class WorkspaceFileState {
    var request by mutableStateOf(WorkspaceFileRequest(WorkspaceLocation()))
        private set
    private val parents = mutableListOf<WorkspaceLocation>()
    private val offsets = mutableListOf<Int>()

    fun open(source: WorkspaceFileRequest, entry: WorkspaceFileEntry) {
        if (source !== request || !source.location.folder || !validWorkspaceFilePath(entry.path)) return
        parents += source.location
        offsets.clear()
        request = WorkspaceFileRequest(WorkspaceLocation(entry.path, if (entry.directory) 0 else 1))
    }

    fun search(source: WorkspaceFileRequest, query: String) {
        if (!source.location.folder || query.length > 512 || query.any { it.isISOControl() }) return
        if (source === request) request = WorkspaceFileRequest(source.location.copy(query = query))
    }

    fun refresh(source: WorkspaceFileRequest, restart: Boolean = false) {
        if (source !== request) return
        val current = source.location
        if (restart) offsets.clear()
        request = WorkspaceFileRequest(if (restart && !current.folder) WorkspaceLocation(current.path, 1) else current)
    }

    fun page(source: WorkspaceFileRequest, page: WorkspacePage.TextPage, next: Boolean) {
        if (source !== request || source.location.folder) return
        val current = source.location
        val offset = if (next) {
            val target = page.next?.takeIf { it > current.offset } ?: return
            offsets += current.offset
            target
        } else {
            if (offsets.isEmpty()) return
            offsets.removeAt(offsets.lastIndex)
        }
        request = WorkspaceFileRequest(current.pinned(page.stat).copy(offset = offset))
    }

    fun folder(source: WorkspaceFileRequest, path: String) {
        if (source !== request || (path.isNotEmpty() && !validWorkspaceFilePath(path))) return
        offsets.clear()
        parents.clear()
        var prefix = ""
        if (path.isNotEmpty()) for (segment in path.split('/')) {
            parents += WorkspaceLocation(prefix)
            prefix = if (prefix.isEmpty()) segment else "$prefix/$segment"
        }
        request = WorkspaceFileRequest(WorkspaceLocation(path))
    }

    fun canGoUp(source: WorkspaceFileRequest, initialFile: String?): Boolean =
        source === request && source.location.path != initialFile &&
            (source.location.query.isNotEmpty() || parents.isNotEmpty())

    fun up(source: WorkspaceFileRequest, exit: () -> Unit) {
        if (source !== request) return
        if (source.location.query.isNotEmpty()) {
            search(source, "")
        } else if (parents.isNotEmpty()) {
            offsets.clear()
            request = WorkspaceFileRequest(parents.removeAt(parents.lastIndex))
        } else exit()
    }
}

/** Use identity even when two different Host connections deliberately compare equal. */
internal class WorkspaceFileOwner(val carrier: DshCarrier, val sessionId: String) {
    override fun equals(other: Any?) = other is WorkspaceFileOwner &&
        carrier === other.carrier && sessionId == other.sessionId
    override fun hashCode() = 31 * System.identityHashCode(carrier) + sessionId.hashCode()
}

internal fun workspaceTextChunks(text: String): List<String> = buildList {
    var at = 0
    while (at < text.length) {
        var end = minOf(at + 4096, text.length)
        if (end < text.length) {
            var cursor = end - 1
            while (cursor > at + 2048 && text[cursor] != '\n') cursor--
            if (cursor > at + 2048) end = cursor + 1
            if (text[end - 1].isHighSurrogate()) end--
        }
        add(text.substring(at, end))
        at = end
    }
}
