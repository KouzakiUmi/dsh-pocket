package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.kouzakiumi.dsh_pocket.chat.ChatPictureSource
import io.github.kouzakiumi.dsh_pocket.chat.ChatWorkspacePictures
import io.github.kouzakiumi.dsh_pocket.chat.readImagePath
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceFileClient
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private val windowsDrive = Regex("^[A-Za-z]:[/\\\\]")

/** Narrower than artifact links. No URL scheme, Android file, UNC path, or non-raster type
 * may reach the authenticated workspace downloader just because a message was displayed. */
internal fun workspaceReplyImagePath(raw: String, cwd: String?): String? {
    if (raw.length !in 1..4096 || raw.any { it.isISOControl() || it.category == CharCategory.FORMAT }) return null
    val link = raw.trim().removeSurrounding("<", ">")
    val windows = cwd != null && windowsDrive.containsMatchIn(cwd)
    if (link.startsWith("file:", true) || link.startsWith("//") || link.startsWith('\\')) return null
    val path = sessionArtifactPath(if (windows) link.replace('\\', '/') else link, cwd, link = true) ?: return null
    return path.takeIf { ':' !in it && it.none { c -> c.category == CharCategory.FORMAT } &&
        workspaceFileKind(it) == WorkspaceFileKind.Image }
}

/** The same per-host, per-session and per-turn first-read cache as the artifacts page.
 * These capabilities live only for one registration, even across reconnects to the same host. */
@Composable
fun rememberWorkspaceReplyImages(
    carrier: DshCarrier, session: String, host: String?, cwd: String?, registration: Any?,
    current: (ChatItem) -> Boolean,
): ChatWorkspacePictures? {
    if (registration == null || session.isBlank()) return null
    val root = LocalContext.current.applicationContext.filesDir
    return remember(WorkspaceFileOwner(carrier, session), registration, cwd, host, root) {
        val client = WorkspaceFileClient(carrier, session)
        if (!client.canDownload) return@remember null
        workspaceReplyImages(client, session, artifactSnapshotHost(host), cwd, SessionImageSnapshots(root), current)
    }
}

internal fun workspaceReplyImages(
    client: WorkspaceFileClient, session: String, host: String, cwd: String?, snapshots: SessionImageSnapshots,
    current: (ChatItem) -> Boolean,
): ChatWorkspacePictures {
    val slots = Semaphore(2)
    fun picture(reply: ChatItem, url: String, turn: Int?): ChatPictureSource? {
        if (!client.canDownload) return null
        val path = workspaceReplyImagePath(url, cwd) ?: return null
        val file = SessionArtifact(path)
        fun live() = current(reply) && client.canDownload
        fun checkCurrent() {
            if (!live()) throw CancellationException("Retired image source")
        }
        return ChatPictureSource(file.name) {
            slots.withPermit {
                checkCurrent()
                val sink = ByteArrayOutputStream()
                if (turn != null) {
                    ArtifactCopy(client, host, session, cwd, turn, file, null, snapshots, ::live)
                        .copyTo(path, sink, limit = ARTIFACT_IMAGE_LIMIT)
                } else {
                    client.copyTo(path, sink, limit = ARTIFACT_IMAGE_LIMIT) { _, _ -> checkCurrent() }
                }
                checkCurrent()
                sink.toByteArray()
            }
        }
    }
    return object : ChatWorkspacePictures {
        override fun resolve(reply: AssistantChatItem, url: String): ChatPictureSource? {
            if (reply.streaming || reply.screenLine || reply.seq == null) return null
            return picture(reply, url, reply.turn?.takeIf { it > 0 })
        }
        override fun toolImage(item: ToolChatItem, turn: Int?): ChatPictureSource? =
            item.readImagePath()?.let { picture(item, it, turn?.takeIf { n -> n > 0 }) }
    }
}
