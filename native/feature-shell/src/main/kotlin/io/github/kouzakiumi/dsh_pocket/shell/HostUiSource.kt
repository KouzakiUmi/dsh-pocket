package io.github.kouzakiumi.dsh_pocket.shell

import android.os.FileObserver
import io.github.kouzakiumi.dsh_pocket.chat.HostUiConfig
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.settings.parseHostSkills
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import org.json.JSONArray
import org.json.JSONObject

private const val LIMIT = 64 * 1024
private const val GUEST_FOLDER = "runtime/rootfs/root/.dsh/dsh-go"

internal sealed interface UiRead {
    data class Text(val value: String) : UiRead
    data object Missing : UiRead
    data object Unavailable : UiRead
    data object Invalid : UiRead
    data object TooLarge : UiRead
}

internal fun remoteUiPath(skill: String?, userHome: String?): String? {
    val dir = skill?.trimEnd('/')?.removeSuffix("/SKILL.md")
    val home = dir?.takeIf { it.endsWith("/skills/dsh-go-ui") }?.removeSuffix("/skills/dsh-go-ui")
        ?.takeIf { it.isNotEmpty() } ?: userHome?.takeIf { it.isNotBlank() }?.trimEnd('/')?.plus("/.dsh")
        ?: return null
    if (!home.startsWith('/') || home.split('/').any { it == ".." || it == "." } ||
        home.any(Char::isISOControl)) return null
    return "$home/dsh-go/ui.json"
}

internal fun uiSession(sessions: List<SessionSummary>): String? = sessions.minWithOrNull(
    compareBy<SessionSummary> { it.isSubagent }.thenBy { it.blank }.thenByDescending { it.updatedAt },
)?.sessionId

/** Reads through the existing session's file endpoint. Does not open another follow. */
internal class RemoteUiSource(
    private val carrier: DshCarrier, private val id: String, private val userHome: String?,
) {
    private var path: String? = null
    private val client = WorkspaceFileClient(carrier, id)

    private suspend fun locate(): String? {
        val skill = if (!carrier.allowsEndpoint("skills/list")) null else try {
            val request = buildJsonObject { putJsonObject("request") { put("sessionId", id) } }
            val reply = carrier.call("skills/list", request) as? DshRpcResult.Ok
            parseHostSkills(reply?.value).firstOrNull { it.name == "dsh-go-ui" }?.path
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null }
        return remoteUiPath(skill, userHome)
    }

    suspend fun read(): UiRead {
        val file = path ?: locate()?.also { path = it } ?: return UiRead.Unavailable
        return try {
            var page = client.text(file)
            val initial = page.stat
            val buffer = StringBuilder()
            var pages = 1
            var last = 1
            while (true) {
                if (page.text.length > LIMIT - buffer.length || (page.stat.bytes ?: 0L) > LIMIT) return UiRead.TooLarge
                buffer.append(page.text)
                val offset = page.next ?: break
                if (offset <= last || offset > LIMIT || page.text.isEmpty()) return UiRead.Unavailable
                if (++pages > 16) return UiRead.TooLarge
                buffer.append('\n')
                last = offset
                page = client.text(file, offset, initial)
            }
            val raw = buffer.toString()
            if (raw.toByteArray().size > LIMIT) UiRead.TooLarge else UiRead.Text(raw)
        } catch (cancel: CancellationException) { throw cancel }
        catch (e: DshRemoteException) {
            when (e.code) {
                "workspace-file/not-found", "workspace-file/not-regular-file" -> UiRead.Missing
                "workspace-file/too-large" -> UiRead.TooLarge
                "workspace-file/not-text" -> UiRead.Invalid
                else -> UiRead.Unavailable
            }
        } catch (_: Exception) { UiRead.Unavailable }
    }
}

/** Only a managed local engine can reach this directory. Reject symlinks in the
 * guest tree, including dangling ones, before every read or status update. */
internal class LocalUiSource(appFiles: File) {
    private val folder = File(appFiles.canonicalFile, GUEST_FOLDER)
    private fun checked(): File? {
        if (!folder.parentFile!!.isDirectory || folder.canonicalFile != folder) return null
        if (!folder.isDirectory && !folder.mkdir()) return null
        return folder.takeIf { it.canonicalFile == it && !Files.isSymbolicLink(it.toPath()) }
    }

    fun read(): UiRead {
        val file = File(checked() ?: return UiRead.Unavailable, "ui.json")
        if (Files.isSymbolicLink(file.toPath()) || file.canonicalFile != file) return UiRead.Unavailable
        if (!file.isFile) return UiRead.Missing
        if (file.length() > LIMIT) return UiRead.TooLarge
        val bytes = file.inputStream().use { input ->
            val data = ByteArray(LIMIT + 1)
            var size = 0
            while (size <= LIMIT) {
                val n = input.read(data, size, data.size - size)
                if (n <= 0) break
                size += n
            }
            if (size > LIMIT) return UiRead.TooLarge
            data.copyOf(size)
        }
        return try { UiRead.Text(bytes.decodeToString(throwOnInvalidSequence = true)) }
        catch (_: java.nio.charset.CharacterCodingException) { UiRead.Invalid }
    }

    @Suppress("DEPRECATION")
    fun changes(): Flow<Unit> = callbackFlow {
        val dir = checked()
        val observer = dir?.let { object : FileObserver(it.path, FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.DELETE or FileObserver.DELETE_SELF) {
            override fun onEvent(event: Int, path: String?) {
                if (path == null || path == "ui.json") trySend(Unit)
            }
        } }
        observer?.startWatching()
        trySend(Unit)
        awaitClose { observer?.stopWatching() }
    }.flowOn(Dispatchers.IO).conflate()

    private var last: String? = null
    fun status(config: HostUiConfig, previous: Boolean) {
        val folder = checked() ?: return
        val target = File(folder, "ui.status.json")
        if (Files.isSymbolicLink(target.toPath()) || target.canonicalFile != target) return
        val body = JSONObject().put("version", 1).put("applied", config.appliedCount)
            .put("fatal", config.fatal).put("usingPrevious", previous)
            .put("issues", JSONArray().apply {
                config.issues.forEach { put(JSONObject().put("pointer", it.pointer).put("kind", it.kind).put("message", it.message)) }
            })
        val stamp = body.toString()
        if (stamp == last && target.isFile) return
        val tmp = File.createTempFile("ui.status-", ".tmp", folder)
        try {
            tmp.writeText(body.put("readAt", Instant.now().toString()).toString(2) + "\n")
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            last = stamp
        } finally { tmp.delete() }
    }
}
