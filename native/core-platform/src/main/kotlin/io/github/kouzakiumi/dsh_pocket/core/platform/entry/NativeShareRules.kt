package io.github.kouzakiumi.dsh_pocket.core.platform.entry

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Shared by intent intake and the later, user-confirmed file read. */
internal object NativeShareRules {
    const val MaxItems = 9
    const val MaxTextChars = 200_000
    const val MaxFileBytes = 20 * 1024 * 1024

    private const val PocketId = "io.github.kouzakiumi.dsh_pocket"
    private val authorityPattern = Regex("[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,254}")
    private val mimePattern = Regex("[a-z0-9!#$&^_.+-]+/([a-z0-9!#$&^_.+-]+|[*])")
    private val unsafeName = Regex("""[\p{Cc}\p{Cf}:*?"<>|]""")

    /** Only literal provider names. In particular, reject user IDs, aliases and encoded delimiters. */
    fun externalAuthority(raw: String, packageName: String): String? {
        if (raw.length > 8192 || !raw.startsWith("content://")) return null
        val uri = try {
            URI(raw)
        } catch (_: URISyntaxException) {
            return null
        }
        val authority = uri.rawAuthority ?: return null
        if (!authorityPattern.matches(authority) || uri.rawFragment != null || uri.rawPath.isNullOrEmpty()) return null
        fun belongsTo(app: String) = authority.equals(app, ignoreCase = true) ||
            authority.startsWith("$app.", ignoreCase = true)
        return authority.takeUnless { belongsTo(packageName) || belongsTo(PocketId) }
    }

    /** SharePlugin.textOf + IncomingShare.composedText: keep a title only above a bare web link. */
    fun composeText(body: String, title: String): String {
        if (title.isEmpty() || body.isEmpty() || body.any { it.isWhitespace() }) return body
        val uri = try {
            URI(body)
        } catch (_: URISyntaxException) {
            return body
        }
        if (!uri.scheme.equals("https", true) && !uri.scheme.equals("http", true)) return body
        if (uri.host.isNullOrEmpty() || body.contains(title)) return body
        return "$title\n$body"
    }

    fun prefix(value: CharSequence, limit: Int): String {
        var end = minOf(value.length, limit)
        if (end in 1 until value.length && value[end - 1].isHighSurrogate() && value[end].isLowSurrogate()) end--
        return value.subSequence(0, end).toString()
    }

    fun safeName(value: String): String {
        val base = value.substringAfterLast('/').substringAfterLast('\\')
            .replace(unsafeName, "_").trimStart { it == '.' || it.isWhitespace() }.trimEnd().ifEmpty { "shared" }
        return prefix(base, 120)
    }

    fun mime(value: String?): String? = value?.substringBefore(';')?.trim()
        ?.takeIf { it.length <= 256 }?.lowercase()?.takeIf(mimePattern::matches)

    fun isShareCode(name: String?, mime: String?): Boolean =
        mime == "application/vnd.dshgo+json" || name?.trimEnd { it.isWhitespace() || it == '.' || it.isISOControl() }
            ?.endsWith(".dshgo", ignoreCase = true) == true

    /** Probe at most one byte past the limit, even if the provider omits or lies about SIZE. */
    suspend fun readBytes(input: InputStream, maxBytes: Int): ByteArray? {
        val limit = minOf(maxBytes, MaxFileBytes)
        if (limit <= 0) return null
        val chunk = ByteArray(minOf(64 * 1024, limit + 1))
        val bytes = ByteArrayOutputStream(minOf(chunk.size, limit))
        while (true) {
            currentCoroutineContext().ensureActive()
            val remaining = limit - bytes.size()
            val count = input.read(chunk, 0, minOf(chunk.size, remaining + 1))
            if (count < 0) return if (bytes.size() == 0) null else bytes.toByteArray()
            if (count == 0 || count > remaining) return null
            bytes.write(chunk, 0, count)
        }
    }
}
