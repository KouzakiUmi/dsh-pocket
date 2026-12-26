package io.github.kouzakiumi.dsh_pocket.core.platform.entry

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Read grants are temporary. The composer must ask before reading the attachments. */
data class IncomingShare(
    val text: String,
    val images: List<Uri>,
    val skipped: Int,
    val files: List<Uri> = emptyList(),
    val shareCode: Uri? = null,
)

class IncomingShareFile(val name: String, val mime: String?, val bytes: ByteArray)

/** System share intake only. No persistent grants, disk copies, network calls or sending. */
object NativeShareIntake {
    suspend fun read(context: Context, intent: Intent): IncomingShare? =
        read(AndroidShareSource(context), intent)

    /** Read a single confirmed attachment within the composer's remaining byte budget. */
    suspend fun readFile(context: Context, uri: Uri, maxBytes: Int): IncomingShareFile? =
        readFile(AndroidShareSource(context), uri, maxBytes)

    /** A .dshgo is only for the confirmed replay/import preview, never the composer. */
    suspend fun readShareFile(context: Context, uri: Uri, maxBytes: Int): IncomingShareFile? =
        readFile(AndroidShareSource(context), uri, minOf(maxBytes, 4 * 1024 * 1024), shareCode = true)

    internal suspend fun read(source: ShareSource, intent: Intent): IncomingShare? = withContext(Dispatchers.IO) {
        val view = intent.action == Intent.ACTION_VIEW && intent.data?.scheme == "content"
        if ((!view && intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) ||
            intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return@withContext null

        // A broken Bundle may fail before even a single extra can be inspected.
        val parts = safely { ShareParts().apply { take(intent) } }
            ?: return@withContext IncomingShare("", emptyList(), 1)
        val images = mutableListOf<Uri>()
        val files = mutableListOf<Uri>()
        val requested = intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
        for (raw in parts.streams) {
            currentCoroutineContext().ensureActive()
            val entry = if (requested) safely { source.inspect(raw, intent.type) } else null
            when {
                entry == null -> parts.skipped++
                entry.shareCode && parts.streams.size == 1 && parts.skipped == 0 ->
                    return@withContext IncomingShare("", emptyList(), 0, shareCode = entry.uri)
                entry.shareCode || view -> parts.skipped++
                entry.isImage -> images += entry.uri
                else -> files += entry.uri
            }
        }
        if (view || (parts.text.isEmpty() && images.isEmpty() && files.isEmpty() && parts.skipped == 0)) null
        else IncomingShare(parts.text, images, parts.skipped, files)
    }

    internal suspend fun readFile(source: ShareSource, uri: Uri, maxBytes: Int, shareCode: Boolean = false): IncomingShareFile? =
        withContext(Dispatchers.IO) {
            if (maxBytes <= 0) return@withContext null
            safely {
                val entry = source.inspect(uri.toString(), null) ?: return@safely null
                if (entry.shareCode != shareCode) return@safely null
                if (entry.size != null && entry.size > maxBytes) return@safely null
                currentCoroutineContext().ensureActive()
                // A grant may have been revoked during the metadata query.
                if (!source.hasReadGrant(entry.uri)) return@safely null
                val bytes = source.open(entry.uri)?.use { NativeShareRules.readBytes(it, maxBytes) }
                    ?: return@safely null
                IncomingShareFile(entry.name, entry.mime, bytes)
            }
        }

    private data class Entry(val uri: Uri, val name: String, val mime: String?, val size: Long?, val shareCode: Boolean) {
        val isImage get() = mime?.startsWith("image/") == true
    }

    private fun ShareSource.inspect(raw: String, intentType: String?): Entry? {
        // Never pass the original Parcelable's possibly inconsistent decoded fields to a provider.
        val authority = NativeShareRules.externalAuthority(raw, packageName) ?: return null
        val uri = Uri.parse(raw)
        if (uri.encodedAuthority != authority || !hasReadGrant(uri) || !isExternalProvider(authority)) return null
        val fallback = NativeShareRules.mime(intentType)
        val info = describe(uri)
        if (info.size != null && info.size > NativeShareRules.MaxFileBytes) return null
        if (info.name != null && info.name.length > 4096) return null
        val type = NativeShareRules.mime(info.mime)
        val shareCode = NativeShareRules.isShareCode(info.name ?: uri.lastPathSegment, type)
        if (!shareCode && NativeShareRules.isShareCode(uri.lastPathSegment, fallback)) return null
        val name = NativeShareRules.safeName(info.name ?: uri.lastPathSegment.orEmpty())
        val extension = name.substringAfterLast('.', "").lowercase()
        val mime = type?.takeUnless { it == "application/octet-stream" }
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: fallback ?: type
        if (!shareCode && NativeShareRules.isShareCode(name, mime)) return null
        return Entry(uri, name, mime, info.size, shareCode)
    }
}

/** Isolate platform grant/ownership checks from provider calls so denied inputs never reach a resolver. */
internal interface ShareSource {
    val packageName: String
    fun hasReadGrant(uri: Uri): Boolean
    fun isExternalProvider(authority: String): Boolean
    fun describe(uri: Uri): ShareMetadata
    fun open(uri: Uri): InputStream?
}

internal data class ShareMetadata(val name: String?, val mime: String?, val size: Long?)

private class AndroidShareSource(private val context: Context) : ShareSource {
    override val packageName get() = context.packageName

    override fun hasReadGrant(uri: Uri): Boolean =
        context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION") // Also available on Android 8.
    override fun isExternalProvider(authority: String): Boolean {
        val provider = context.packageManager.resolveContentProvider(authority, 0) ?: return false
        val owner = provider.applicationInfo ?: return false
        return owner.uid != Process.myUid() && provider.packageName != packageName
    }

    override fun describe(uri: Uri): ShareMetadata {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri)
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        resolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val size = cursor.getColumnIndex(OpenableColumns.SIZE)
                return ShareMetadata(
                    if (name >= 0 && !cursor.isNull(name)) cursor.getString(name) else null,
                    mime,
                    if (size >= 0 && !cursor.isNull(size)) cursor.getLong(size) else null,
                )
            }
        }
        return ShareMetadata(null, mime, null)
    }

    override fun open(uri: Uri): InputStream? = context.contentResolver.openInputStream(uri)
}

private inline fun <T> safely(block: () -> T): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

/** Bound traversal and storage separately. A long list of duplicates must not cause more provider calls. */
private class ShareParts {
    private companion object {
        const val MaxParts = 64
    }

    val streams = linkedSetOf<String>()
    var skipped = 0
    var text = ""
        private set
    private val body = StringBuilder()

    @Suppress("DEPRECATION") // SEND and SEND_MULTIPLE permit both singleton and heterogeneous list shapes.
    fun take(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) {
            addStream(intent.data)
            return
        }
        val extras = intent.extras
        fun extra(key: String): Any? = try {
            extras?.get(key)
        } catch (_: RuntimeException) {
            skipped++
            null
        }
        each(extra(Intent.EXTRA_TEXT), ::addText)
        each(extra(Intent.EXTRA_STREAM), ::addStream)
        val needText = body.isEmpty()
        val needStreams = streams.isEmpty()
        // Android frequently mirrors the entire extras payload into ClipData. Never take it twice.
        val clip = intent.clipData
        if (clip != null && (needText || needStreams)) {
            val count = if (needText && needStreams) boundedCount(clip.itemCount) else minOf(clip.itemCount, MaxParts)
            for (i in 0 until count) {
                val item = clip.getItemAt(i)
                if (item.uri != null) {
                    if (needStreams) addStream(item.uri)
                } else if (item.text != null) {
                    if (needText) addText(item.text)
                } else {
                    // Do not launch nested intents or call coerceToText(), which can open a URI.
                    skipped++
                }
            }
        }
        val subject = extra(Intent.EXTRA_SUBJECT)
        val title = when (subject) {
            null -> ""
            is CharSequence -> NativeShareRules.prefix(subject, NativeShareRules.MaxTextChars).trim()
            else -> {
                skipped++
                ""
            }
        }
        val composed = NativeShareRules.composeText(body.toString(), title)
        text = if (composed.length <= NativeShareRules.MaxTextChars) composed else {
            skipped++
            body.toString() // Keep a complete link when the title would push it past the limit.
        }
    }

    private fun boundedCount(count: Int): Int {
        val limit = minOf(count, MaxParts)
        skipped += count - limit
        return limit
    }

    private fun each(extra: Any?, accept: (Any?) -> Unit) {
        when (extra) {
            null -> Unit
            is ArrayList<*> -> for (i in 0 until boundedCount(extra.size)) accept(extra[i])
            else -> accept(extra)
        }
    }

    private fun addText(value: Any?) {
        if (value !is CharSequence) {
            skipped++
            return
        }
        val separator = if (body.isEmpty()) "" else "\n\n"
        val remaining = NativeShareRules.MaxTextChars - body.length - separator.length
        if (remaining <= 0) {
            skipped++
            return
        }
        if (value.length > remaining) skipped++
        val part = NativeShareRules.prefix(value, remaining).trim()
        if (part.isNotEmpty()) body.append(separator).append(part)
    }

    private fun addStream(value: Any?) {
        val raw = (value as? Uri)?.let { safely { it.toString() } }
        if (raw == null || streams.size >= NativeShareRules.MaxItems || !streams.add(raw)) skipped++
    }
}
