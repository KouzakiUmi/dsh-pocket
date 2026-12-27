package io.github.kouzakiumi.dsh_pocket.settings

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal val pluginRequestToken = Regex("[A-Za-z0-9_-]{32}")
private val mediaType = Regex("""[a-zA-Z0-9][a-zA-Z0-9!#$&^_.+-]{0,63}/[a-zA-Z0-9][a-zA-Z0-9!#$&^_.+-]{0,63}""")
private val choosing = AtomicBoolean(false)

internal class PluginPick(
    val request: String, val images: Boolean, val count: Int, val bytes: Int, val total: Int,
)

internal class PluginUpload(val name: String, val type: String, val bytes: ByteArray)

internal fun JsonObject.pluginPick(): PluginPick? {
    val explicit = field("type")
    val kind = explicit ?: keys.singleOrNull() ?: return null
    if (kind != "pickFile" && kind != "pickImage") return null
    val body = if (explicit != null) this else this[kind] as? JsonObject ?: return null
    val request = body.field("request")?.takeIf(pluginRequestToken::matches) ?: return null
    if (body.field("action")?.matches(pluginActionName) != true) return null
    fun limit(key: String, max: Int) = (body[key] as? JsonPrimitive)?.takeUnless { it.isString }
        ?.intOrNull?.takeIf { it in 1..max }
    return PluginPick(request, kind == "pickImage",
        limit("maxFiles", 4) ?: return null, limit("maxBytes", 8 * 1024 * 1024) ?: return null,
        limit("maxTotalBytes", 16 * 1024 * 1024) ?: return null)
}

internal fun pluginFilename(name: String?): String {
    val cleaned = name.orEmpty().substringAfterLast('/').substringAfterLast('\\').filterNot(Char::isISOControl)
    return cleaned.take(if (cleaned.getOrNull(127)?.isHighSurrogate() == true) 127 else 128)
        .takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "file"
}

private class Picked(val uri: Uri, val name: String, val type: String, val size: Long?)
private class FileLimit : Exception()
private class FileUnavailable : Exception()

private suspend fun <T> readStep(block: () -> T): T = withTimeoutOrNull(10_000L) {
    runInterruptible(Dispatchers.IO, block)
} ?: throw FileUnavailable()

private suspend fun ContentResolver.describePluginFile(uri: Uri): Picked = readStep {
    var name: String? = null
    var size: Long? = null
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val label = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val length = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (label >= 0 && !cursor.isNull(label)) name = cursor.getString(label)
            if (length >= 0 && !cursor.isNull(length)) size = cursor.getLong(length).takeIf { it >= 0 }
        }
    }
    val mime = getType(uri)?.takeIf(mediaType::matches) ?: "application/octet-stream"
    Picked(uri, pluginFilename(name), mime, size)
}

/** Like SelectedFileBudget.chunkSize, allow a single extra byte to detect an inaccurate provider SIZE. */
internal suspend fun pluginFileBytes(
    input: InputStream, handle: String, capacity: Int, budget: PluginFileBudget, current: () -> Boolean,
): ByteArray {
    require(capacity in 0..8 * 1024 * 1024)
    val bytes = ByteArray(capacity + 1)
    var length = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        check(current())
        val size = minOf(budget.chunkSize(handle), bytes.size - length)
        val count = readStep { input.read(bytes, length, size) }
        if (count < 0) break
        check(count > 0)
        try { budget.accept(handle, count) } catch (_: IllegalArgumentException) { throw FileLimit() }
        length += count
        if (length > capacity) throw FileLimit()
    }
    check(current())
    return bytes.copyOf(length)
}

internal class PluginSelection(val spec: PluginPick, val mayStart: () -> Boolean) {
    val result = CompletableDeferred<List<Uri>>()
}

/** This object belongs to one runtime. A system activity result cannot be delivered to another request. */
internal class PluginFiles(private val resolver: ContentResolver, private val strings: L10n) {
    var pending by mutableStateOf<PluginSelection?>(null)
        private set

    suspend fun run(
        spec: PluginPick, current: () -> Boolean, fresh: () -> Boolean,
        transfer: suspend (status: String?, file: PluginUpload?) -> JsonObject,
        notice: (String) -> Unit,
    ): JsonObject? {
        val platform = PluginWebHost.views
        val factory = platform?.pluginFileBudget
        var acquired = false
        var completed = false
        var fallback = "cancelled"
        try {
            if (!current() || !fresh() || platform == null || factory == null) return null
            if (!choosing.compareAndSet(false, true)) {
                notice(strings.plugslotsPickerBusy)
                return null
            }
            acquired = true
            val budget = factory(spec.count, spec.bytes, spec.total)
            val selection = PluginSelection(spec) { fresh() && current() }
            pending = selection
            val uris = try {
                withTimeoutOrNull(300_000L) {
                    while (!selection.result.isCompleted && current()) delay(100)
                    if (current()) selection.result.await() else null
                }
            } finally {
                selection.result.cancel()
                pending = null
            } ?: return null
            if (!current()) return null
            if (uris.size > spec.count) throw FileLimit()
            if (uris.isNotEmpty()) {
                check(uris.all { it.scheme == "content" && platform.acceptsDocument(it) })
                val entries = uris.map { check(current()); resolver.describePluginFile(it) }
                try { budget.metadata(entries.map { it.size }) } catch (_: IllegalArgumentException) { throw FileLimit() }
                var total = 0
                for ((index, entry) in entries.withIndex()) {
                    if (!current()) return null
                    val capacity = minOf(spec.bytes, spec.total - total)
                    val bytes = withContext(Dispatchers.IO) {
                        readStep { checkNotNull(resolver.openInputStream(entry.uri)) }.use {
                            pluginFileBytes(it, index.toString(), capacity, budget, current)
                        }
                    }
                    if (!current()) return null
                    total += bytes.size
                    transfer(null, PluginUpload(entry.name, entry.type, bytes))
                }
            }
            if (!current()) return null
            val reply = transfer(if (uris.isEmpty()) "cancelled" else "selected", null)
            completed = true
            return reply.takeIf { current() }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (problem: Exception) {
            if (current()) {
                fallback = "error"
                notice(when (problem) {
                    is FileLimit -> strings.plugslotsPickerLimit(spec.count.toLong())
                    is FileUnavailable -> strings.plugslotsPickerUnavailable
                    else -> strings.plugslotsPickerFailed
                })
            }
            return null
        } finally {
            try {
                if (!completed) withContext(NonCancellable) {
                    runCatching { transfer(fallback, null) }
                }
            } finally {
                if (acquired) choosing.set(false)
            }
        }
    }
}

private fun documentIntent(pick: PluginPick) = Intent(Intent.ACTION_OPEN_DOCUMENT)
    .addCategory(Intent.CATEGORY_OPENABLE)
    .setType(if (pick.images) "image/*" else "*/*")
    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, pick.count > 1)
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

@Composable
internal fun PluginSelectionLauncher(files: PluginFiles) {
    val selection = files.pending ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    key(selection) {
        val spec = selection.spec
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (files.pending !== selection || selection.result.isCompleted) return@rememberLauncherForActivityResult
            val data = result.data.takeIf { result.resultCode == Activity.RESULT_OK }
            val clip = data?.clipData
            val uris = if (clip != null) (0 until minOf(clip.itemCount, spec.count + 1)).mapNotNull { clip.getItemAt(it).uri }
                else listOfNotNull(data?.data)
            if (clip != null && clip.itemCount != uris.size) selection.result.completeExceptionally(FileLimit())
            else selection.result.complete(uris)
        }
        LaunchedEffect(selection) {
            if (!selection.mayStart() || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                selection.result.complete(emptyList())
            } else try {
                if (spec.images && Build.VERSION.SDK_INT >= 33) {
                    val intent = Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (spec.count > 1) intent.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX,
                        minOf(spec.count, MediaStore.getPickImagesMaxLimit()))
                    try { launcher.launch(intent) } catch (_: ActivityNotFoundException) {
                        launcher.launch(documentIntent(spec))
                    }
                } else launcher.launch(documentIntent(spec))
            } catch (_: Exception) {
                selection.result.completeExceptionally(FileUnavailable())
            }
        }
    }
}
