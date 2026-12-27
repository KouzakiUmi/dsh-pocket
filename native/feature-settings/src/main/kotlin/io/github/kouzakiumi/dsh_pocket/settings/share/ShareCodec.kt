package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import io.github.kouzakiumi.dsh_pocket.settings.REPLY_LIMIT
import io.github.kouzakiumi.dsh_pocket.settings.MarketEntry
import io.github.kouzakiumi.dsh_pocket.settings.requireReplyText
import io.github.kouzakiumi.dsh_pocket.settings.validPluginName
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import kotlinx.serialization.json.*

internal const val FILE_LIMIT = 4 * 1024 * 1024
internal const val SHARE_MIME = "application/vnd.dshgo+json"
internal const val ORIGIN = "https://go.chimneys.ai"
internal const val LEGACY = "https://go.dshtui.com"
internal val shareId = Regex("[A-Za-z0-9]{10}")
internal val hostedKey = Regex("[A-Za-z0-9_-]{43}")
private val codePattern = Regex("""[A-Za-z0-9_-]+\.[A-Za-z0-9_-]{8}""")
private val gist = Regex("gist=([a-f0-9]{20,40})&c=([A-Za-z0-9_-]{8})")

// Neither key-bearing links nor imported payloads belong in logs, routes or saved state.
internal class ShareLink(val kind: String?, val code: String? = null, val id: String? = null, val key: String? = null)
fun isShareLink(text: String): Boolean = parseLink(text) != null

internal fun parseLink(text: String): ShareLink? {
    if (text.length > 1024 * 1024) return null
    val uri = runCatching { URI(text.trim()) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (uri.rawAuthority.lowercase() != host || uri.scheme !in setOf("https", "dshgo")) return null
    val path = uri.rawPath.removeSuffix("/index.html").removeSuffix("/")
    val knownHost = host == "go.chimneys.ai" || host == "go.dshtui.com"
    val app = uri.scheme == "dshgo" && host == "share" && uri.rawFragment == null
    val kind = if (app) path.removePrefix("/").takeIf { it in listOf("plugin", "profile", "conversation") }
        ?: return null else null
    if (!app) {
        if (uri.rawQuery != null) return null
        if (knownHost && uri.rawPath.startsWith("/c/")) {
            val id = uri.rawPath.removePrefix("/c/").removeSuffix("/")
            val key = uri.rawFragment?.takeIf { it.startsWith("k=") }?.substring(2) ?: return null
            return if (shareId.matches(id) && hostedKey.matches(key)) ShareLink("conversation", id = id, key = key) else null
        }
        if (uri.scheme != "https" || !(knownHost && path == "/share" ||
                host == "ccch1mneyyy.github.io" && path == "/dsh-go/share")) return null
    }
    val params = (if (app) uri.rawQuery else uri.rawFragment) ?: return null
    if (params.startsWith("p=") && codePattern.matches(params.substring(2))) return ShareLink(kind, params.substring(2))
    val parts = gist.matchEntire(params)?.groupValues ?: return null
    if (kind != null && kind != "profile") return null
    return ShareLink("profile", id = parts[1], key = parts[2])
}

internal fun String.limit(n: Int): String = when {
    length <= n -> this
    n > 0 && this[n - 1].isHighSurrogate() -> take(n - 1)
    else -> take(n)
}

private val notes = Regex("""(?s)<dsh-note>.*?(?:</dsh-note>\n?|\z)""")
private val images = Regex("""!\[([^\]\n]*)\]\([^\n]*?\)""")
private val secret = Regex(
    """(?i)\b(?:sk[-_]|rk_|AIza|gh[pousr]_|github_pat_|glpat-|npm_|hf_|AKIA|ASIA|LTAI|AKID|xox.-|whsec_)[a-z0-9_.+-]{6,}|""" +
        """\beyJ[\w-]+\.[\w-]+\.[\w-]+|(?s:-----BEGIN [^\n]*?PRIVATE KEY-----.*?(?:-----END [^\n]*?PRIVATE KEY-----|\z))""",
)
private val credential = Regex(
    """(?i)(\b(?:Bearer|Basic)\s+|\b(?:[\w-]{0,64}?(?:api[_-]?key|secret|token|password|passwd|access[_-]?key|private[_-]?key)|dsh-auth-[\w-]+)["']?\s*[:=]\s*["']?|#k=)[^\s"',;})]+""",
)
private val homes = Regex("""(?i)(?:/home|/Users)/[^/\s]+|[a-z]:\\Users\\[^\\\s]+""")
private val localData = Regex("""/data/(?:user/\d+|data)/[A-Za-z0-9._]+""")
private val userInfo = Regex("""(?i)([a-z][\w+.-]{0,15}://)[^/@\s]+@""")

private val sensitiveHeader = Regex("""(?i)\b(?:cookie|authorization|passphrase|credentials?)["']?\s*[:=]""")
private val privateHeaderValue = Regex("""(?i)(\b(?:cookie|set-cookie|passphrase|credentials?)["']?\s*[:=]\s*["']?)[^"'\r\n]+""")
internal fun sensitivePreferences(text: String) =
    secret.containsMatchIn(text) || credential.containsMatchIn(text) ||
        userInfo.containsMatchIn(text) || sensitiveHeader.containsMatchIn(text)

internal fun redactShare(value: String): String = value.replace(notes, "")
    .replace(images) { it.groupValues[1] }
    .replace(privateHeaderValue) { it.groupValues[1] + "••••••" }
    .replace(credential) {
        val value = it.value.removePrefix(it.groupValues[1])
        if (value.startsWith('$') || value.startsWith('<') || value.all { c -> c == '*' || c == '•' }) it.value
        else it.groupValues[1] + "••••••"
    }
    .replace(secret, "••••••").replace(userInfo) { it.groupValues[1] + "••••••@" }
    .replace(homes, "~").replace(localData, "…")

internal data class ReplayEntry(
    val type: String, val time: Long, val text: String, val files: List<String> = emptyList(),
    val duration: Long? = null, val interrupted: Boolean = false, val pictures: List<ByteArray> = emptyList(),
    val plain: String? = null, val thinking: String? = null, val name: String? = null,
    val summary: String? = null, val status: String? = null, val verb: String? = null,
    val noticeKind: String? = null, val line: String? = null, val imageCount: Int = pictures.size,
    val result: String? = null, val omitted: Int = 0, val model: String? = null,
    // Selection and attachment ownership are local. Never put these identifiers in an export.
    val messageKey: String? = null, val round: Int = 0, val turn: Int = 0,
    val references: List<ImageAttachment> = emptyList(),
    val arguments: JsonObject? = null, val step: Int? = null,
)

internal data class ReplayRange(val first: Long, val last: Long, val total: Long)

internal class Replay(
    val title: String, val start: Instant, val entries: List<ReplayEntry>, val conversation: Boolean = true,
    val preferences: String? = null, val model: String? = null, val range: ReplayRange? = null,
    val include: SharePrivacy = SharePrivacy(false, false, false),
    val profile: ProfileBundle? = null,
) {
    fun markdown(strings: L10n) = continuationMarkdown(strings)

    fun code(): String {
        require(conversation && entries.isNotEmpty() && entries.size <= 20_000)
        val body = buildJsonObject {
            put("v", 2)
            put("kind", "conversation")
            put("schema", 1)
            put("title", title)
            put("start", start.toString())
            model?.let { put("model", it) }
            range?.let { selection ->
                putJsonObject("range") {
                    put("from", selection.first)
                    put("to", selection.last)
                    put("of", selection.total)
                }
            }
            putJsonObject("include") { put("thinking", include.thinking); put("tools", include.tools) }
            putJsonArray("entries") {
                entries.forEach { item ->
                    addJsonObject {
                        put("type", item.type)
                        put("t", item.time)
                        item.duration?.let { put("d", it) }
                        if (item.type == "tool") {
                            put("name", item.name.orEmpty())
                            item.arguments?.let { put("args", it) }
                            put("summary", item.summary.orEmpty())
                            put("status", item.status ?: "cancelled")
                            item.verb?.let { put("verb", it) }
                            item.result?.let { put("result", it) }
                            if (item.omitted > 0) put("more", item.omitted)
                        } else put("text", item.text)
                        item.plain?.let { put("plain", it) }
                        item.model?.let { put("model", it) }
                        item.noticeKind?.let { put("kind", it) }
                        if (include.thinking) item.thinking?.let { put("think", it) }
                        if (include.images && item.pictures.isNotEmpty()) putJsonArray("images") {
                            item.pictures.forEach { bytes -> addJsonObject { put("id", pictureId(bytes)) } }
                        }
                        if (item.interrupted) put("cut", true)
                        if (item.files.isNotEmpty()) putJsonArray("files") {
                            item.files.forEach { file -> addJsonObject { put("name", file) } }
                        }
                    }
                }
            }
        }.toString().toByteArray()
        require(body.size <= 16 * 1024 * 1024)
        return encodeBody(body)
    }

    fun file(): String = buildJsonObject {
        put("dshgo", 2)
        put("kind", "conversation")
        put("name", title)
        put("code", code())
        if (include.images && entries.any { it.pictures.isNotEmpty() }) putJsonObject("assets") {
            val seen = hashSetOf<String>()
            for (entry in entries) for (bytes in entry.pictures) {
                val id = pictureId(bytes)
                if (seen.add(id)) putJsonObject(id) {
                    put("type", pictureMime(bytes))
                    put("data", Base64.getEncoder().encodeToString(bytes))
                }
            }
        }
    }.toString() + "\n"
}

private fun encodeBody(body: ByteArray): String {
    val bytes = ByteArrayOutputStream()
    val zip = Deflater(9, true)
    try {
        DeflaterOutputStream(bytes, zip).use { it.write(body) }
    } finally {
        zip.end()
    }
    val code = b64(bytes.toByteArray()) + "." + b64(sha256(body).copyOf(6))
    require(code.length <= 6 * 1024 * 1024)
    return code
}

internal fun profileCode(body: JsonObject): String {
    require(body.number("v") == 1L && body.str("kind") == "profile")
    val bytes = body.toString().encodeToByteArray()
    if (bytes.size > 1024 * 1024) throw TooLarge()
    return encodeBody(bytes).also { if (it.length > 1024 * 1024) throw TooLarge() }
}

internal fun preferencesCode(value: String, name: String): String {
    require(value.isNotBlank() && value.length <= REPLY_LIMIT && !sensitivePreferences(value))
    requireReplyText(value)
    return encodeBody(buildJsonObject {
        put("v", 1)
        put("kind", "profile")
        put("name", name.limit(40))
        put("created", Instant.now().toString())
        put("agentsMd", value)
    }.toString().toByteArray())
}

/** Flutter v1's plugin share only carries its public catalog metadata and exact install target. */
internal fun marketShareCode(entry: MarketEntry): String {
    require(validPluginName(entry.name))
    val spec = entry.target.spec
    val source = if (spec == entry.name + "@" + entry.version) "npm" else {
        val git = Regex("""git\+https://([A-Za-z0-9.-]+)/[A-Za-z0-9_./-]+#[a-f0-9]{40}(&path:/[A-Za-z0-9_./@+-]+)?""")
        val host = requireNotNull(git.matchEntire(spec)).groupValues[1]
        if (host == "github.com") "github" else "git"
    }
    return encodeBody(buildJsonObject {
        put("v", 1)
        put("kind", "plugin")
        putJsonObject("plugin") {
            put("name", entry.name)
            put("source", source)
            put("spec", spec)
            put("version", entry.version)
            if (source == "npm") entry.integrity?.let { put("integrity", it) }
            put("title", entry.title.limit(80))
            entry.author?.let { put("author", it.limit(80)) }
            if (entry.summary.isNotBlank()) put("summary", entry.summary.limit(200))
        }
    }.toString().toByteArray())
}

/** Snapshot only finalized, visible messages. No extra history, tool args, reasoning or attachment reads. */
internal fun conversation(items: List<ChatItem>, title: String, strings: L10n): Replay =
    shareSource(items, title, strings).selectMessages(null, SharePrivacy(false, false, false))

internal fun b64(value: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(value)
internal fun sha256(value: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(value)
internal fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }
    ?.longOrNull?.takeIf { it >= 0 }
internal fun InputStream.bounded(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val block = ByteArray(8192)
    while (true) {
        val n = read(block)
        if (n < 0) return out.toByteArray()
        require(n > 0 && n <= limit - out.size())
        out.write(block, 0, n)
    }
}

internal fun decodeShare(raw: String, strings: L10n, expected: ShareLink? = null): Replay {
    val text = raw.trim()
    val header = if (text.startsWith('{')) Json.parseToJsonElement(text).jsonObject else null
    if (header != null) require(header.number("dshgo") in listOf(1L, 2L))
    val code = header?.str("code") ?: text
    require(code.length <= 6 * 1024 * 1024 && codePattern.matches(code))
    val sum = code.substringAfter('.')
    if (expected?.kind == "profile" && expected.id != null) require(sum == expected.key)
    val zip = Inflater(true)
    val bytes = try {
        val data = Base64.getUrlDecoder().decode(code.substringBefore('.'))
        // Inflater(nowrap = true) can require a trailing dummy byte.
        InflaterInputStream((data + 0.toByte()).inputStream(), zip).use {
            val decoded = it.bounded(16 * 1024 * 1024)
            require(zip.finished() && zip.bytesRead >= data.size)
            decoded
        }
    } finally {
        zip.end()
    }
    require(sum == b64(sha256(bytes).copyOf(6)))
    val body = Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
    val kind = body.str("kind")
    require(expected?.kind == null || kind == expected.kind)
    if (kind != "conversation") {
        require(body.number("v") == 1L && bytes.size <= 1024 * 1024 && code.length <= 1024 * 1024)
        return profilePreview(body, strings)
    }
    require(body.number("v") in listOf(1L, 2L) && body.number("schema") == 1L)
    val start = Instant.parse(body.str("start") ?: error("start"))
    val entries = body.getValue("entries").jsonArray
    require(entries.size <= 20_000)
    val assets = header?.get("assets") as? JsonObject
    val pictures = mutableMapOf<String, ByteArray?>()
    val rows = entries.mapNotNull { rawRow ->
        val row = rawRow.jsonObject
        val type = row.str("type") ?: return@mapNotNull null
        val text = when (type) {
            "turn" -> ""
            "user", "reply", "notice", "goal" -> row.str("text")
            "tool" -> listOfNotNull(row.str("name"), row.str("summary"), row.str("status"), row.str("result")?.limit(64000))
                .joinToString("\n")
            "command" -> listOfNotNull(row.str("line"), row.str("text")).joinToString("\n")
            "todos" -> (row["items"] as? JsonArray)?.take(200)?.mapNotNull { (it as? JsonObject)?.str("text") }?.joinToString("\n")
            else -> return@mapNotNull null
        }
        val files = (row["files"] as? JsonArray)?.take(20)?.mapNotNull { (it as? JsonObject)?.str("name")?.limit(200) }.orEmpty()
        val images = (row["images"] as? JsonArray)?.take(20)?.mapNotNull image@{ ref ->
            val id = (ref as? JsonObject)?.str("id")?.takeIf { it.length == 12 } ?: return@image null
            if (id !in pictures) {
                val asset = assets?.get(id) as? JsonObject
                pictures[id] = if (asset?.str("type") in listOf("image/jpeg", "image/png", "image/webp", "image/gif")) {
                    runCatching { Base64.getDecoder().decode(requireNotNull(asset?.str("data"))) }.getOrNull()
                        ?.takeIf { b64(sha256(it).copyOf(9)) == id }
                } else null
            }
            pictures[id]
        }.orEmpty()
        ReplayEntry(type, row.number("t") ?: 0L, text.orEmpty().limit(400_000), files,
            row.number("d"), row["cut"] == JsonPrimitive(true), images,
            plain = row.str("plain")?.limit(400_000), thinking = row.str("think")?.limit(400_000),
            name = row.str("name")?.limit(200), summary = row.str("summary")?.limit(2_000),
            status = row.str("status"), verb = row.str("verb")?.limit(120),
            noticeKind = row.str("kind"), line = row.str("line")?.limit(2_000),
            result = row.str("result")?.limit(64000), model = row.str("model")?.limit(80),
            arguments = row["args"] as? JsonObject,
            imageCount = (row["images"] as? JsonArray)?.size?.coerceAtMost(20) ?: 0)
    }
    val range = (body["range"] as? JsonObject)?.let {
        val first = it.number("from")
        val last = it.number("to")
        val total = it.number("of")
        if (first != null && last != null && total != null && first <= last && last <= total)
            ReplayRange(first, last, total) else null
    }
    val privacy = body["include"] as? JsonObject
    return Replay(body.str("title")?.limit(120) ?: strings.pluginsChat, start, rows,
        model = body.str("model")?.limit(80), range = range,
        include = SharePrivacy(privacy?.get("thinking") != JsonPrimitive(false),
            privacy?.get("tools") != JsonPrimitive(false), pictures.isNotEmpty()))
}

// Preview is passive. The separate review page re-checks the active host and authorizes each action.
private fun profilePreview(body: JsonObject, strings: L10n): Replay {
    val lines = mutableListOf<String>()
    fun plugin(value: JsonElement) {
        val plugin = value.jsonObject
        val name = requireNotNull(plugin.str("name")).also { require(validPluginName(it)) }
        require(plugin.str("source") in listOf("npm", "git", "github", "official"))
        lines += listOfNotNull(name, plugin.str("version")?.limit(80), plugin.str("source")).joinToString(" · ")
    }
    val title = when (body.str("kind")) {
        "plugin" -> strings.pluginsPluginShareTitle.also { plugin(body.getValue("plugin")) }
        "profile" -> {
            (body["plugins"] as? JsonArray)?.take(200)?.forEach(::plugin)
            lines += strings.stateShareSettingCount(((body["settings"] as? JsonObject)?.size ?: 0).toLong())
            lines += strings.stateShareSkillCount(((body["skills"] as? JsonArray)?.size ?: 0).toLong())
            body.str("name")?.limit(120) ?: strings.pluginsProfileTitle
        }
        else -> error("kind")
    }
    val preferences = if (body.str("kind") == "profile" && body["agentsMd"] != null && body["agentsMd"] !is JsonNull) {
        val value = requireNotNull(body.str("agentsMd"))
        require(value.length <= REPLY_LIMIT)
        requireReplyText(value)
        when {
            value.isBlank() -> null
            sensitivePreferences(value) -> {
                lines += strings.pluginsSecretsUnshareable
                null
            }
            else -> value.also { lines += strings.pluginsPersonalPreferences + "\n" + value }
        }
    } else null
    return Replay(title, Instant.EPOCH, lines.map { ReplayEntry("summary", 0, it) }, false, preferences,
        profile = ProfileBundle.decode(body, preferences))
}
