package io.github.kouzakiumi.dsh_pocket.settings.share

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.File
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal enum class Output(val suffix: String? = null, val mime: String = "text/plain") {
    Text, Code, File("dshgo", SHARE_MIME), Markdown("md", "text/markdown"), Html("html", "text/html"),
}

internal class TooLarge : Exception()

/** Fill the same self-contained, network-disabled page as app/tool/make_replay_viewer.py. */
private fun Context.html(title: String, file: String): String {
    fun asset(name: String) = assets.open("viewer.$name").bufferedReader().use { it.readText() }
    val script = asset("js").trimEnd() + "\nDshgoViewer.boot();\n"
    val digest = Base64.getEncoder().encodeToString(sha256(script.toByteArray()))
    val safeTitle = title.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    val data = file.trim().replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026")
        .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
    val values = mapOf(
        "TITLE" to "$safeTitle · DSH Pocket", "CSS" to asset("css").trim(), "JS" to script,
        "SCRIPT_HASH" to "sha256-$digest", "DATA" to data, "CONNECT" to "'none'",
    )
    return Regex("""\{\{([A-Z_]+)\}\}""").replace(asset("html")) { values.getValue(it.groupValues[1]) }
}

internal fun copyLink(context: Context, url: String) {
    val clip = ClipData.newPlainText(null, url)
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    checkNotNull(context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
}

internal fun shareText(context: Context, strings: L10n, text: String) {
    if (text.length > 200_000) throw TooLarge()
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(intent, strings.commonShare))
}

internal suspend fun export(
    context: Context, replay: Replay, format: Output, strings: L10n, current: () -> Boolean,
) {
    val content = exportContent(context, replay, format, strings)
    shareContent(context, strings, replay.title, format, content, current)
}

private suspend fun exportContent(context: Context, replay: Replay, format: Output, strings: L10n) =
    withContext(Dispatchers.Default) {
        fun document() = replay.file().also { if (it.toByteArray().size > FILE_LIMIT) throw TooLarge() }
        when (format) {
            Output.Text, Output.Markdown -> replay.markdown(strings)
            Output.Code -> replay.code().let {
                if (it.length + 34 <= 1800) "$ORIGIN/share/#p=$it" else it
            }
            Output.Html -> context.html(replay.title, document())
            Output.File -> document()
        }
    }

internal suspend fun saveExport(
    context: Context, replay: Replay, format: Output, strings: L10n, current: () -> Boolean,
    publish: suspend (File, String) -> String,
): String {
    val suffix = requireNotNull(format.suffix)
    val content = exportContent(context, replay, format, strings)
    return withContext(Dispatchers.IO) {
        check(current())
        val directory = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "chat-export-").toFile()
        val file = File(directory, conversationStem(replay.title, strings) + "." + suffix)
        try {
            file.writeText(content)
            check(current())
            publish(file, format.mime)
        } finally {
            file.delete()
            directory.delete()
        }
    }
}

internal suspend fun sharePreferences(
    context: Context, strings: L10n, value: String, file: Boolean, current: () -> Boolean,
) {
    val title = strings.pluginsPersonalPreferences
    val code = withContext(Dispatchers.Default) { preferencesCode(value, title) }
    shareProfile(context, strings, title, code, file, current)
}

internal suspend fun shareProfile(
    context: Context, strings: L10n, title: String, code: String, file: Boolean, current: () -> Boolean,
) {
    val payload = when {
        file -> buildJsonObject {
            put("dshgo", 1)
            put("kind", "profile")
            put("name", title)
            put("code", code)
        }.toString() + "\n"
        code.length + 34 <= 1800 -> "$ORIGIN/share/#p=$code"
        code.length > 200_000 -> throw TooLarge()
        else -> code
    }
    shareContent(context, strings, title, if (file) Output.File else Output.Code, payload, current)
}

private suspend fun shareContent(
    context: Context, strings: L10n, title: String, format: Output, content: String, current: () -> Boolean,
) {
    check(current())
    if (format.suffix == null) return shareText(context, strings, content)
    shareArtifact(context, strings, title, format.suffix, format.mime, null, current) {
        content.toByteArray().also { if (it.size > FILE_LIMIT && format == Output.File) throw TooLarge() }
    }
}

internal suspend fun sharePluginFile(
    context: Context, strings: L10n, title: String, code: String, current: () -> Boolean,
) {
    val file = buildJsonObject {
        put("dshgo", 1)
        put("kind", "plugin")
        put("name", title.limit(80))
        put("code", code)
    }.toString() + "\n"
    shareContent(context, strings, title, Output.File, file, current)
}

internal suspend fun sharePluginImage(
    context: Context, strings: L10n, title: String, caption: String, bytes: ByteArray, current: () -> Boolean,
) {
    check(bytes.size <= FILE_LIMIT)
    shareArtifact(context, strings, title, "png", "image/png", caption, current) { bytes }
}

private suspend fun shareArtifact(
    context: Context, strings: L10n, title: String, suffix: String, mime: String, caption: String?,
    current: () -> Boolean, encode: () -> ByteArray,
) = deliverArtifact(context, strings, title, suffix, mime, caption, current) { it.writeBytes(encode()) }

internal suspend fun exportCard(
    context: Context, strings: L10n, card: ShareCard, current: () -> Boolean,
    publish: (suspend (File, String) -> String)?,
): String? {
    val name = "dsh-go-" + java.time.LocalDateTime.now().format(
        java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", java.util.Locale.ROOT))
    if (publish == null) {
        deliverArtifact(context, strings, name, "png", "image/png", null, current) { file ->
            file.outputStream().buffered().use { card.png(it, current) }
        }
        return null
    }
    return withContext(Dispatchers.IO) {
        check(current())
        val directory = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "share-png-").toFile()
        val file = File(directory, "$name.png")
        try {
            file.outputStream().buffered().use { card.png(it, current) }
            check(current())
            publish(file, "image/png")
        } finally {
            file.delete()
            directory.delete()
        }
    }
}

private suspend fun deliverArtifact(
    context: Context, strings: L10n, title: String, suffix: String, mime: String, caption: String?,
    current: () -> Boolean, write: suspend (File) -> Unit,
) {
    check(current())
    val uri = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "artifacts/dsh-share-export")
        val name = title.replace(Regex("""[\p{Cc}\p{Cf}/\\:*?"<>|]"""), " ").trim(' ', '.')
            .limit(40).ifEmpty { "DSH" }
        val destination = File(folder, UUID.randomUUID().toString())
        check(destination.mkdirs())
        folder.listFiles()?.forEach { old ->
            if (old.isDirectory && old.canonicalFile.parentFile == folder.canonicalFile &&
                System.currentTimeMillis() - old.lastModified() > 86400000L) {
                old.listFiles()?.singleOrNull()?.takeIf { it.isFile }?.delete()
                old.delete()
            }
        }
        val file = File(destination, "$name.$suffix")
        try {
            write(file)
            check(current())
            FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        } catch (failure: Throwable) {
            file.delete()
            destination.delete()
            throw failure
        }
    }
    check(current())
    val intent = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (caption != null) intent.putExtra(Intent.EXTRA_TEXT, caption)
    intent.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(intent, strings.commonShare))
}
