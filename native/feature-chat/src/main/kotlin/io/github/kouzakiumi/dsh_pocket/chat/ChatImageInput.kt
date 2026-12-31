package io.github.kouzakiumi.dsh_pocket.chat

import android.Manifest
import android.content.ContentResolver
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShareFile
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.NativeShareIntake
import io.github.kouzakiumi.dsh_pocket.core.protocol.PromptImage
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/* Limits from Flutter `attachments.dart`; the total is tighter because base64 stays on the heap. */
const val MaxChatImages = 9
internal const val MaxChatImageBytes = 20 * 1024 * 1024
internal const val MaxChatImagesTotalBytes = 32 * 1024 * 1024
internal const val MaxChatImageSide = 2560
private const val ThumbnailSide = 128
private const val JpegQuality = 88

enum class ChatAttachmentFailure { CountLimit, SizeLimit, CameraPermission, ReadFailed }

/** Create once per live registration. Never resolve message text as a URL or a local file. */
fun chatImageLoader(
    current: () -> Boolean,
    read: suspend (ImageAttachment) -> ByteArray,
): suspend (ImageAttachment) -> ByteArray {
    val slots = Semaphore(2)
    val cache = object : android.util.LruCache<String, ByteArray>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }
    return { image ->
        slots.withPermit {
            if (!current()) throw CancellationException("Retired image source")
            cache.get(image.attachmentId) ?: read(image).also {
                if (!current()) throw CancellationException("Retired image source")
                if (it.size <= cache.maxSize()) cache.put(image.attachmentId, it)
            }
        }
    }
}

internal sealed interface LoadedChatPart {
    val byteCount: Int
}

/** One decoded pick, ready to show and send. */
internal class LoadedChatImage(val image: PromptImage, override val byteCount: Int, val preview: Any?) : LoadedChatPart

/** Recovered before opening the fork, using the active session's attachment reader only. */
class ReplyImages internal constructor(internal val loaded: List<LoadedChatImage>) {
    val attachments = loaded.map { ChatComposerAttachment(UUID.randomUUID().toString(), it.image.name ?: "image", it.preview) }
}

suspend fun readReplyImages(
    images: List<ImageAttachment>, read: (suspend (ImageAttachment) -> ByteArray)?,
): ReplyImages {
    require(images.size <= MaxChatImages)
    var remaining = MaxChatImagesTotalBytes
    val loaded = images.mapIndexed { index, image ->
        val bytes = checkNotNull(read)(image)
        require(bytes.size in 1..minOf(MaxChatImageBytes, remaining))
        remaining -= bytes.size
        withContext(Dispatchers.Default) {
            val type = sniffImageType(bytes) ?: image.mediaType
            val name = image.name?.trim()?.takeIf { it.isNotEmpty() } ?: imageFileName("image-${index + 1}", type)
            val thumbnail = try { decodeUpright(bytes, ThumbnailSide) } catch (_: OutOfMemoryError) { null }
            LoadedChatImage(PromptImage.fromBytes(bytes, type, name), bytes.size, checkNotNull(thumbnail))
        }
    }
    return ReplyImages(loaded)
}

private class LoadedChatFile(val file: IncomingShareFile) : LoadedChatPart {
    override val byteCount get() = file.bytes.size
}

/** Kept only by this chat's attachment tray until the user submits or removes the file. */
class ChatFileDraft(val id: String, val name: String, val bytes: ByteArray)

/** Blocking read of one `content:` URI; null when it is not a usable image. */
internal fun interface ChatImageLoader {
    fun load(uri: Uri): LoadedChatImage?
}

internal class ChatInputEntry(val attachment: ChatComposerAttachment, val loaded: LoadedChatPart)

/** Immutable, in-memory originals for a prompt the phone itself sent. A removed file needs a fresh upload. */
class QueuedChatAttachments internal constructor(internal val entries: List<ChatInputEntry>) {
    val attachments = entries.map { it.attachment }
    val byteCount = entries.sumOf { it.loaded.byteCount }
    val images = entries.mapNotNull { (it.loaded as? LoadedChatImage)?.image }
    val files = entries.mapNotNull { entry ->
        val file = (entry.loaded as? LoadedChatFile)?.file ?: return@mapNotNull null
        ChatFileDraft(entry.attachment.id, file.name, file.bytes)
    }
}

/**
 * One shared count and memory budget for the images and files of this conversation.
 * Confine calls to the main thread.
 */
@Stable
class ChatImageInput internal constructor(
    internal val sessionKey: String,
    private val loader: ChatImageLoader,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    main: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val readFile: suspend (Uri, Int) -> IncomingShareFile? = { _, _ -> null },
) {
    private val scope = CoroutineScope(SupervisorJob() + main)
    private var entries by mutableStateOf(emptyList<ChatInputEntry>())
    // Only in this session and only for this phone's own sent queue entries. A server file reference
    // alone is never sufficient to reconstruct an upload. Reuse the tray's original attachment budget.
    private val queued = linkedMapOf<String, List<ChatInputEntry>>()
    private val seenQueued = mutableSetOf<String>()
    private var pending by mutableIntStateOf(0)
    private var generation = 0
    private var queue = Mutex()
    private var closed = false
    internal var onFailure: (() -> Unit)? = null
    internal var onFailureDetail: ((ChatAttachmentFailure) -> Unit)? = null
    internal var openPicker: (() -> Unit)? = null
    internal var openCamera: (() -> Unit)? = null
    internal var cameraFile: File? = null
    internal var openFiles: (() -> Unit)? = null
    internal val pickerKey = UUID.randomUUID().toString()

    internal fun fail(reason: ChatAttachmentFailure) {
        onFailureDetail?.invoke(reason)
        onFailure?.invoke()
    }

    val attachments: List<ChatComposerAttachment> by derivedStateOf { entries.map { it.attachment } }
    val images: List<PromptImage> by derivedStateOf { entries.mapNotNull { (it.loaded as? LoadedChatImage)?.image } }
    val files: List<ChatFileDraft> by derivedStateOf {
        entries.mapNotNull { entry ->
            val file = (entry.loaded as? LoadedChatFile)?.file ?: return@mapNotNull null
            ChatFileDraft(entry.attachment.id, file.name, file.bytes)
        }
    }

    fun pickFiles() {
        if (closed) return
        if (entries.size >= MaxChatImages) fail(ChatAttachmentFailure.CountLimit) else openFiles?.invoke()
    }

    /** True while picks are still being read. Hold sending until it is false. */
    val busy: Boolean get() = pending > 0

    /** Called from the camera action in this chat's attachment menu. */
    fun takePhoto() {
        if (closed || cameraFile != null) return
        if (entries.size >= MaxChatImages) fail(ChatAttachmentFailure.CountLimit) else openCamera?.invoke()
    }

    /** A different input or a cleared tray cannot consume the old camera result. */
    internal fun finishPhoto(
        file: File,
        image: Uri?,
        failed: Boolean = false,
        reason: ChatAttachmentFailure = ChatAttachmentFailure.ReadFailed,
    ) {
        if (cameraFile != file) {
            file.delete()
            return
        }
        cameraFile = null
        if (image != null) {
            enqueue(listOf(image), files = false, photo = file)
        } else {
            file.delete()
            if (failed) fail(reason)
        }
    }

    /** Opens the system photo picker. */
    fun pick() {
        if (closed) return
        if (entries.size >= MaxChatImages) {
            fail(ChatAttachmentFailure.CountLimit)
            return
        }
        openPicker?.invoke()
    }

    /**
     * Adds pasted or picked images in order. Only `content:` URIs are read; anything
     * unreadable or over a limit is left out and reported once per call.
     */
    fun receive(uris: List<Uri>) = enqueue(uris, files = false)

    fun receiveFiles(uris: List<Uri>) = enqueue(uris, files = true)

    /** A generated workspace picture has no content URI. Use the same image and tray budgets. */
    suspend fun receiveGenerated(name: String, load: suspend () -> ByteArray, current: () -> Boolean): Boolean {
        if (closed || busy || entries.size >= MaxChatImages || cameraFile != null || !current()) return false
        val owner = generation
        val before = entries
        val remaining = MaxChatImagesTotalBytes - entries.sumOf { it.loaded.byteCount }
        val limit = minOf(MaxChatImageBytes, remaining)
        if (limit <= 0) return false
        pending++
        try {
            val data = load()
            if (data.size !in 1..limit || owner != generation || !current()) return false
            val loaded = withContext(io) { prepareChatImage(data, name) } ?: return false
            if (closed || entries !== before || generation != owner || loaded.byteCount !in 1..limit || !current()) return false
            val chip = ChatComposerAttachment(UUID.randomUUID().toString(), loaded.image.name ?: "image", loaded.preview)
            entries = entries + ChatInputEntry(chip, loaded)
            return true
        } finally {
            if (generation == owner) pending--
        }
    }

    fun receiveReplay(file: IncomingShareFile): Boolean = receiveMarkdown(file)

    /** Only a confirmed replay or bundled guide uses this path. Incoming provider URIs
     * must go through the normal permission and size checks. */
    fun receiveMarkdown(file: IncomingShareFile): Boolean {
        val remaining = MaxChatImagesTotalBytes - entries.sumOf { it.loaded.byteCount }
        if (closed || busy || entries.size >= MaxChatImages || file.mime != "text/markdown" ||
            !file.name.endsWith(".md") || file.name.length !in 4..128 ||
            file.name.any { it == '/' || it == '\\' || it.isISOControl() } ||
            file.bytes.size !in 1..minOf(MaxChatImageBytes, remaining)) {
            if (!closed) {
                val reason = when {
                    entries.size >= MaxChatImages -> ChatAttachmentFailure.CountLimit
                    remaining <= 0 || file.bytes.size > minOf(MaxChatImageBytes, remaining) -> ChatAttachmentFailure.SizeLimit
                    else -> ChatAttachmentFailure.ReadFailed
                }
                fail(reason)
            }
            return false
        }
        val chip = ChatComposerAttachment(UUID.randomUUID().toString(), file.name)
        entries = entries + ChatInputEntry(chip, LoadedChatFile(file))
        return true
    }

    /** A late result must not append to another conversation or to the user's newer picks. */
    fun restoreReplyImages(key: String, images: ReplyImages): Boolean {
        if (closed || busy || key != sessionKey || entries.isNotEmpty() || cameraFile != null) return false
        entries = images.loaded.mapIndexed { index, loaded -> ChatInputEntry(images.attachments[index], loaded) }
        return true
    }

    fun retainQueued(requestId: String, ids: List<String>) {
        if (closed || ids.isEmpty() || ids != entries.map { it.attachment.id }) return
        retainQueued(requestId, QueuedChatAttachments(entries))
    }

    fun retainQueued(requestId: String, payload: QueuedChatAttachments) {
        if (closed) return
        queued[requestId] = payload.entries
        while (queued.values.sumOf { parts -> parts.sumOf { it.loaded.byteCount.toLong() } } > MaxChatImagesTotalBytes ||
            queued.size > MaxChatImages) discardQueued(queued.keys.first())
    }

    fun discardQueued(requestId: String) {
        queued.remove(requestId)
        seenQueued.remove(requestId)
    }

    fun queuedAttachments(requestId: String, count: Int): QueuedChatAttachments? =
        queued[requestId]?.takeIf { !closed && it.size == count }?.let(::QueuedChatAttachments)

    fun completedDraft(): QueuedChatAttachments? =
        if (closed || entries.isEmpty()) null else QueuedChatAttachments(entries)

    internal fun saveQueued(media: ChatDraftMedia, key: String) {
        media.saveQueue(key, queued.mapValues { (id, parts) -> QueuedChatAttachments(parts) to (id in seenQueued) })
    }

    internal fun restoreQueue(media: ChatDraftMedia, key: String) {
        for ((id, row) in media.takeQueue(key)) {
            retainQueued(id, row.first)
            if (row.second) seenQueued += id
        }
    }

    fun restoreQueued(payload: QueuedChatAttachments): Boolean {
        if (closed || busy || entries.isNotEmpty() || cameraFile != null) return false
        entries = payload.entries
        return true
    }

    fun reconcileQueued(inbox: Set<String>, items: List<ChatItem>) {
        if (queued.isEmpty()) return
        for (id in queued.keys.toList()) {
            if (id in inbox) seenQueued += id
            else if (id in seenQueued || items.any { it is UserChatItem && it.requestId == id }) discardQueued(id)
        }
    }

    /** Capture an immutable receipt before removeQueueItem. Its event can arrive ahead of the RPC response. */
    fun queuedRestore(requestId: String, count: Int): (() -> Boolean)? {
        val previous = queuedAttachments(requestId, count) ?: return null
        return {
            restoreQueued(previous).also { if (it) discardQueued(requestId) }
        }
    }

    private fun enqueue(uris: List<Uri>, files: Boolean, photo: File? = null) {
        if (closed || uris.isEmpty()) return
        val owner = generation
        val turn = queue
        pending++
        scope.launch {
            var failure: ChatAttachmentFailure? = null
            try {
                // One decode at a time bounds memory.
                turn.withLock {
                    for (uri in uris) {
                        if (owner != generation) break
                        if (entries.size >= MaxChatImages) {
                            failure = failure ?: ChatAttachmentFailure.CountLimit
                            break
                        }
                        val remaining = MaxChatImagesTotalBytes - entries.sumOf { it.loaded.byteCount }
                        if (remaining <= 0) {
                            failure = failure ?: ChatAttachmentFailure.SizeLimit
                            continue
                        }
                        val loaded = if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
                            load(uri, files, minOf(MaxChatImageBytes, remaining))
                        } else null
                        // A clear or session change while reading discards the result.
                        if (owner != generation) break
                        if (loaded == null || loaded.byteCount !in 1..minOf(MaxChatImageBytes, remaining)) {
                            failure = failure ?: if (loaded != null && loaded.byteCount > minOf(MaxChatImageBytes, remaining)) {
                                ChatAttachmentFailure.SizeLimit
                            } else {
                                ChatAttachmentFailure.ReadFailed
                            }
                            continue
                        }
                        val id = UUID.randomUUID().toString()
                        val chip = when (loaded) {
                            is LoadedChatImage -> ChatComposerAttachment(id, loaded.image.name ?: "image", loaded.preview)
                            is LoadedChatFile -> ChatComposerAttachment(id, loaded.file.name)
                        }
                        entries = entries + ChatInputEntry(chip, loaded)
                    }
                }
            } finally {
                photo?.delete()
                if (owner == generation) pending--
            }
            failure?.let { reason -> if (owner == generation) fail(reason) }
        }
    }

    fun remove(id: String) {
        entries = entries.filterNot { it.attachment.id == id }
    }

    /** Drops every image, including ones still being read. */
    fun clear() {
        generation++
        cameraFile?.delete()
        cameraFile = null
        // A provider that never returns must not block later picks.
        queue = Mutex()
        pending = 0
        entries = emptyList()
    }

    internal fun close() {
        closed = true
        queued.clear()
        seenQueued.clear()
        clear()
        scope.cancel()
    }

    private suspend fun load(uri: Uri, files: Boolean, limit: Int): LoadedChatPart? = withContext(io) {
        try {
            if (!files) return@withContext loader.load(uri)
            val file = readFile(uri, limit) ?: return@withContext null
            if (file.bytes.size !in 1..limit) return@withContext null
            if (sniffImageType(file.bytes) != null || file.mime?.startsWith("image/") == true) {
                prepareChatImage(file.bytes, file.name)
            } else LoadedChatFile(file)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}

/** Keeps the pending images across activity recreation. */
/** Login-private, memory-only attachment drafts. Never cache a URI grant, camera
 * request, in-flight read, submission receipt or remote upload reference. */
class ChatDraftMedia : AutoCloseable {
    private val saved = linkedMapOf<String, QueuedChatAttachments>()
    // Originals for the phone's own inbox items. Keep a separate tray-sized budget
    // across all inactive conversations, and never save host upload receipts.
    private val queues = linkedMapOf<String, Map<String, Pair<QueuedChatAttachments, Boolean>>>()
    private val forgotten = mutableSetOf<String>()
    private var closed = false

    internal fun save(key: String, draft: QueuedChatAttachments?) {
        saved.remove(key)
        if (closed || draft == null || key in forgotten) return
        saved[key] = draft
        while (saved.size > 30 || saved.values.sumOf { row ->
                row.entries.sumOf { it.loaded.byteCount.toLong() }
            } > MaxChatImagesTotalBytes) {
            saved.remove(saved.keys.first())
        }
    }

    internal fun take(key: String) = saved.remove(key)

    /** Preserve a pre-existing tray when an editor acquires its final session address. */
    fun hasDraft(key: String) = saved.containsKey(key)
    fun takeForHolding(key: String): QueuedChatAttachments? = take(key)

    internal fun saveQueue(key: String, rows: Map<String, Pair<QueuedChatAttachments, Boolean>>) {
        queues.remove(key)
        if (closed || rows.isEmpty() || key in forgotten) return
        queues[key] = rows
        while (queues.size > 30 || queues.values.sumOf { group ->
                group.values.sumOf { it.first.byteCount.toLong() }
            } > MaxChatImagesTotalBytes) queues.remove(queues.keys.first())
    }

    internal fun takeQueue(key: String) = queues.remove(key).orEmpty()

    fun move(from: String, to: String) {
        if (from != to) saved.remove(from)?.let { save(to, it) }
    }

    override fun close() {
        closed = true
        saved.clear()
        queues.clear()
        forgotten.clear()
    }

    fun forget(key: String) {
        saved.remove(key)
        queues.remove(key)
        forgotten += key
    }
}

internal class ChatImageHolder : ViewModel() {
    private var input: ChatImageInput? = null
    private var media: ChatDraftMedia? = null
    private var key = ""

    fun forSession(
        sessionKey: String, drafts: ChatDraftMedia? = null, draftKey: String = sessionKey,
        create: () -> ChatImageInput,
    ): ChatImageInput {
        input?.let { previous ->
            if (media === drafts && previous.sessionKey == sessionKey) {
                // The first send moves the editor from the pending draft to a real session.
                key = draftKey
                return previous
            }
            if (media === drafts && drafts != null) {
                drafts.save(key, previous.completedDraft())
                previous.saveQueued(drafts, key)
            }
            previous.close()
        }
        media = drafts
        key = draftKey
        return create().also { next ->
            input = next
            drafts?.take(key)?.let { next.restoreQueued(it) }
            if (drafts != null) next.restoreQueue(drafts, key)
        }
    }

    override fun onCleared() {
        // A navigation entry may close before the Host editor does.
        input?.let { tray ->
            media?.let { drafts ->
                drafts.save(key, tray.completedDraft())
                tray.saveQueued(drafts, key)
            }
        }
        input?.close()
        input = null
        media = null
    }
}

/** Only completed attachments can return to the same login and conversation.
 * A changed key always invalidates reads and pending system picker results. */
@Composable
fun rememberChatImageInput(
    sessionKey: String,
    drafts: ChatDraftMedia? = null,
    draftKey: String = sessionKey,
    onFailureDetail: ((ChatAttachmentFailure) -> Unit)? = null,
    // Keep the generic callback last for existing trailing-lambda callers.
    onFailure: () -> Unit,
): ChatImageInput {
    val app = LocalContext.current.applicationContext
    val holder: ChatImageHolder = viewModel { ChatImageHolder() }
    val input = remember(holder, sessionKey, drafts, draftKey) {
        holder.forSession(sessionKey, drafts, draftKey) {
            ChatImageInput(sessionKey, ContentChatImageLoader(app.contentResolver),
                readFile = { uri, budget -> NativeShareIntake.readFile(app, uri, budget) })
        }
    }
    // The picker outlives recompositions and even the activity: remember who asked.
    var pickingFor by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MaxChatImages),
    ) { uris ->
        if (pickingFor == input.pickerKey) input.receive(uris)
        pickingFor = null
    }
    var filesFor by rememberSaveable { mutableStateOf<String?>(null) }
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (filesFor == input.pickerKey) input.receiveFiles(uris)
        filesFor = null
    }
    // The saved token identifies only a private cache file. Its owner lives in the
    // session-scoped input, so a restored result cannot be attached to another chat.
    var capture by rememberSaveable { mutableStateOf<UUID?>(null) }
    fun output() = capture?.let { File(app.cacheDir, "chat-camera/$it.jpg") }
    fun uri(file: File) = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
    fun finish(saved: Boolean, failed: Boolean = false, reason: ChatAttachmentFailure = ChatAttachmentFailure.ReadFailed) {
        val file = output() ?: return
        capture = null
        val image = if (saved) runCatching { uri(file) }.getOrNull() else null
        input.finishPhoto(file, image, failed || (saved && image == null), reason)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved -> finish(saved) }
    fun launchCamera() {
        val file = output() ?: return
        if (file != input.cameraFile) return finish(false)
        try {
            file.parentFile?.mkdirs()
            check(file.createNewFile())
            camera.launch(uri(file))
        } catch (_: Exception) {
            finish(false, failed = true)
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else finish(false, failed = true, reason = ChatAttachmentFailure.CameraPermission)
    }
    input.openCamera = {
        if (capture == null) {
            capture = UUID.randomUUID()
            input.cameraFile = output()
            if (app.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                launchCamera()
            } else try {
                permission.launch(Manifest.permission.CAMERA)
            } catch (_: RuntimeException) {
                finish(false, failed = true)
            }
        }
    }
    input.onFailure = onFailure
    input.onFailureDetail = onFailureDetail
    input.openFiles = {
        filesFor = input.pickerKey
        try {
            documents.launch(arrayOf("*/*"))
        } catch (_: RuntimeException) {
            filesFor = null
            input.fail(ChatAttachmentFailure.ReadFailed)
        }
    }
    input.openPicker = {
        pickingFor = input.pickerKey
        try {
            launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: RuntimeException) {
            pickingFor = null
            input.fail(ChatAttachmentFailure.ReadFailed)
        }
    }
    DisposableEffect(input) {
        onDispose {
            input.onFailure = null
            input.onFailureDetail = null
            input.openPicker = null
            input.openCamera = null
            input.openFiles = null
        }
    }
    return input
}

private class ContentChatImageLoader(private val resolver: ContentResolver) : ChatImageLoader {
    override fun load(uri: Uri): LoadedChatImage? {
        val bytes = resolver.openInputStream(uri)?.use { readAtMost(it, MaxChatImageBytes) } ?: return null
        return prepareChatImage(bytes, displayName(uri))
    }

    private fun displayName(uri: Uri): String? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }
}

/** The whole stream, or null once it passes [limit]; provider size metadata is not trusted. */
internal fun readAtMost(input: InputStream, limit: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) return out.toByteArray()
        if (count > limit - out.size()) return null
        out.write(buffer, 0, count)
    }
}

/** The inline type DSH accepts, decided from the bytes; null for anything else. */
internal fun sniffImageType(bytes: ByteArray): String? {
    fun at(offset: Int, vararg signature: Int) =
        bytes.size >= offset + signature.size &&
            signature.indices.all { bytes[offset + it] == signature[it].toByte() }
    return when {
        at(0, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "image/png"
        at(0, 0xFF, 0xD8, 0xFF) -> "image/jpeg"
        at(0, 0x47, 0x49, 0x46, 0x38) -> "image/gif"
        at(0, 0x52, 0x49, 0x46, 0x46) && at(8, 0x57, 0x45, 0x42, 0x50) -> "image/webp"
        else -> null
    }
}

/** Longest side at most [limit], aspect kept. */
internal fun fitImageSide(width: Int, height: Int, limit: Int): Pair<Int, Int> {
    val long = max(width, height)
    if (long <= limit) return width to height
    val scale = limit.toDouble() / long
    return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
}

internal fun imageFileName(name: String?, mediaType: String): String {
    val extension = if (mediaType == "image/jpeg") "jpg" else mediaType.substringAfter('/')
    val base = name?.substringAfterLast('/')?.substringBeforeLast('.')?.trim()?.take(100)
    return "${base?.ifEmpty { null } ?: "image"}.$extension"
}

/**
 * PNG, JPEG and WebP that already fit go unchanged, as do GIFs (animation). Anything larger,
 * or in another format such as HEIC, is re-encoded upright at [MaxChatImageSide].
 */
internal fun prepareChatImage(bytes: ByteArray, name: String?): LoadedChatImage? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var data = bytes
    var type = sniffImageType(bytes)
    val fits = max(bounds.outWidth, bounds.outHeight) <= MaxChatImageSide
    if (type == null || type != "image/gif" && !fits) {
        val bitmap = decodeUpright(bytes, MaxChatImageSide) ?: return null
        val png = bitmap.hasAlpha()
        val out = ByteArrayOutputStream()
        val format = if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val encoded = bitmap.compress(format, JpegQuality, out)
        bitmap.recycle()
        if (!encoded) return null
        data = out.toByteArray()
        type = if (png) "image/png" else "image/jpeg"
    }
    val thumbnail = decodeUpright(data, ThumbnailSide) ?: return null
    return LoadedChatImage(PromptImage.fromBytes(data, type, imageFileName(name, type)), data.size, thumbnail)
}

/** Shared bounded, orientation-aware decode for local system photo picks. Does not attach or store anything. */
fun readBoundedPicture(input: InputStream, byteLimit: Int, side: Int): Bitmap? {
    require(byteLimit > 0 && side > 0)
    return readAtMost(input, byteLimit)?.let { decodeUpright(it, side) }
}

internal fun decodeUpright(bytes: ByteArray, side: Int): Bitmap? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decodeModern(bytes, side) else decodeLegacy(bytes, side)

/** ImageDecoder applies the EXIF orientation itself. */
@RequiresApi(Build.VERSION_CODES.P)
private fun decodeModern(bytes: ByteArray, side: Int): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        val (width, height) = fitImageSide(info.size.width, info.size.height, side)
        decoder.setTargetSize(width, height)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

private fun decodeLegacy(bytes: ByteArray, side: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    // Never allocate more than the requested side.
    while (max(bounds.outWidth, bounds.outHeight) / sample > side) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    val orientation = try {
        ExifInterface(ByteArrayInputStream(bytes))
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        else -> return decoded
    }
    val upright = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    if (upright !== decoded) decoded.recycle()
    return upright
}
