package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShare
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request

internal const val COMMUNITY_MAX_BYTES = 256 * 1024
private const val FRESH_MS = 6 * 60 * 60 * 1000L
private const val FEED = "community.feed"
private const val FETCHED = "community.fetchedAt"
private const val SOURCE = "community.source"
private val sources = linkedMapOf(
    "github" to "https://raw.githubusercontent.com/$POCKET_REPO/main/community.json",
    "jsdelivr" to "https://cdn.jsdelivr.net/gh/$POCKET_REPO@main/community.json",
    "fastly" to "https://fastly.jsdelivr.net/gh/$POCKET_REPO@main/community.json",
)
private val packageName = Regex("""(?:@[a-z0-9][\w.-]*/)?[a-z0-9][\w.-]*""")
private val horizontalEnd = Regex("[ \\t]+$", RegexOption.MULTILINE)
private val spaces = Regex("\\s+")

internal data class CommunityPlugin(val name: String, val note: String?) {
    fun open() = ShellEntry.Page(ShellPage.Plugins, plugin = name)
}

internal data class CommunityPrompt(val title: String, val summary: String?, val icon: String?, val prompt: String) {
    // Use the existing workspace chooser and draft path. A feed cannot select a host or send.
    fun draft() = ShellEntry.Compose(IncomingShare(prompt, emptyList(), 0))
}

internal data class CommunityGroup(
    val title: String, val kind: String, val subtitle: String?, val url: String?, val qrData: String?, val copy: String?,
)
internal data class CommunityNews(val date: Instant, val title: String, val summary: String?, val url: String?)

private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.text(key: String, limit: Int, multiline: Boolean = false): String? {
    val value = string(key)?.takeUnless(String::isBlank) ?: return null
    val cleaned = if (multiline) value.trimStart().replace(horizontalEnd, "") else value.trim().replace(spaces, " ")
    if (cleaned.length <= limit) return cleaned
    return cleaned.take(limit - 1).trimEnd { it.isHighSurrogate() } + "…"
}

private fun String?.https(): String? {
    val url = this?.trim() ?: return null
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    return url.takeIf {
        uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
            uri.port in -1..65535 && uri.port != 0
    }
}

private fun String.newsTime(): Instant? {
    val zone = ZoneId.systemDefault()
    return runCatching { Instant.parse(this) }.getOrNull()
        ?: runCatching { LocalDateTime.parse(this).atZone(zone).toInstant() }.getOrNull()
        ?: runCatching { LocalDate.parse(this).atStartOfDay(zone).toInstant() }.getOrNull()
}

internal data class CommunityFeed(
    val revision: Long,
    val plugins: List<CommunityPlugin> = emptyList(),
    val prompts: List<CommunityPrompt> = emptyList(),
    val groups: List<CommunityGroup> = emptyList(),
    val updates: List<CommunityNews> = emptyList(),
) {
    val empty get() = plugins.isEmpty() && prompts.isEmpty() && groups.isEmpty() && updates.isEmpty()

    companion object {
        fun parse(text: String): CommunityFeed {
            require(text.length <= COMMUNITY_MAX_BYTES && text.toByteArray().size <= COMMUNITY_MAX_BYTES)
            val data = Json.parseToJsonElement(text).jsonObject
            require(data["schema"] == JsonPrimitive(1))
            val revision = data["revision"]?.jsonPrimitive
            require(revision != null && !revision.isString && revision.long >= 0)
            fun rows(key: String) = (data[key] as? JsonArray)?.take(50)?.filterIsInstance<JsonObject>().orEmpty()
            return CommunityFeed(
                revision.long,
                plugins = rows("plugins").mapNotNull { row ->
                    val name = row.text("name", 214)?.takeIf(packageName::matches) ?: return@mapNotNull null
                    CommunityPlugin(name, row.text("note", 60))
                },
                prompts = rows("prompts").mapNotNull { row ->
                    val title = row.text("title", 24) ?: return@mapNotNull null
                    val prompt = row.text("prompt", 4000, multiline = true) ?: return@mapNotNull null
                    CommunityPrompt(title, row.text("summary", 40), row.text("icon", 24), prompt)
                },
                groups = rows("groups").mapNotNull { row ->
                    val title = row.text("title", 24) ?: return@mapNotNull null
                    val url = row.string("url").https()
                    val qr = row.text("qr", 500)
                    val copy = row.text("copy", 64)
                    if (qr != null && "://" in qr && qr.https() == null) return@mapNotNull null
                    if (url == null && qr == null && copy == null) return@mapNotNull null
                    CommunityGroup(title, row.text("kind", 16)?.lowercase() ?: "link", row.text("subtitle", 40), url, qr ?: url, copy)
                },
                updates = rows("updates").mapNotNull { row ->
                    val date = row.string("date")?.newsTime() ?: return@mapNotNull null
                    val title = row.text("title", 40) ?: return@mapNotNull null
                    CommunityNews(date, title, row.text("summary", 120), row.string("url").https())
                }.sortedByDescending { it.date }.take(8),
            )
        }
    }
}

private val communityHttp by lazy {
    OkHttpClient.Builder().followRedirects(false).connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build()
}

/** Anonymous, bounded public feeds only. No engine, account or session headers. */
internal fun communityFile(url: String, maxBytes: Int, tag: String? = null): Pair<String?, String?> {
    val request = Request.Builder().url(url).header("Accept", "application/json")
    if (tag != null) request.header("If-None-Match", tag)
    return communityHttp.newCall(request.build()).execute().use { response ->
        if (response.code == 304 && tag != null) return@use null to tag
        check(response.code == 200)
        val source = checkNotNull(response.body).source()
        check(!source.request(maxBytes + 1L))
        source.readUtf8() to response.header("ETag")
    }
}

/** Called off the UI thread. The first frame always uses the bundle or the newer saved revision. */
internal class CommunityStore(
    private val prefs: PrefsStore,
    private val bundle: () -> String,
    private val now: () -> Long = System::currentTimeMillis,
    private val fetch: (String) -> String = { checkNotNull(communityFile(it, COMMUNITY_MAX_BYTES).first) },
) {
    private val bundled by lazy { runCatching { CommunityFeed.parse(bundle()) }.getOrNull() }

    fun cached(): CommunityFeed? {
        val base = bundled
        val saved = runCatching { prefs.string(FEED) }.getOrNull()?.let { raw ->
            runCatching { CommunityFeed.parse(raw) }.onFailure { runCatching { prefs.remove(FEED) } }.getOrNull()
        }
        return if (saved != null && (base == null || saved.revision > base.revision)) saved else base
    }

    suspend fun refresh(current: CommunityFeed?, force: Boolean = false): CommunityFeed? {
        val previous = runCatching { prefs.long(FETCHED) }.getOrNull()
        if (!force && current != null && previous != null && now() - previous in 0 until FRESH_MS) return current
        val preferred = runCatching { prefs.string(SOURCE) }.getOrNull()
        for ((id, url) in sources.entries.sortedByDescending { it.key == preferred }) {
            currentCoroutineContext().ensureActive()
            val raw = runCatching { fetch(url) }.getOrNull() ?: continue
            val feed = runCatching { CommunityFeed.parse(raw) }.getOrNull() ?: continue
            currentCoroutineContext().ensureActive()
            val useNew = current == null || feed.revision > current.revision ||
                (current === bundled && feed.revision == current.revision)
            runCatching {
                if (useNew) prefs.putString(FEED, raw)
                prefs.putLong(FETCHED, now())
                prefs.putString(SOURCE, id)
            }
            return if (useNew) feed else current
        }
        return current
    }
}
