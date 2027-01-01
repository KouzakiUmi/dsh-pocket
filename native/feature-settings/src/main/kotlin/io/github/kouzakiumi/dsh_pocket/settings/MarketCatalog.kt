package io.github.kouzakiumi.dsh_pocket.settings

import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

internal enum class MarketSource(val key: String, vararg val urls: String) {
    Official("official", "https://dl.chimneys.ai/market/", "https://go.chimneys.ai/market/"),
    Pro(
        "dsh-market-pro",
        "https://dsh-market-pro.com/index.json",
        "https://fastly.jsdelivr.net/gh/bruc3van/awesome-dsh-plugin-pro@main/data/dsh-market-index.json",
        "https://cdn.jsdelivr.net/gh/bruc3van/awesome-dsh-plugin-pro@main/data/dsh-market-index.json",
        "https://bruc3van.com/dsh-plugins/index.json",
    ),
    Dshfind("dshfind", "https://api.dshfind.com/market/dsh-index.json"),
}

internal data class MarketTarget(
    val version: String, val spec: String, val registry: String? = null, val published: Long = 0,
)

internal data class MarketEntry(
    val name: String,
    val title: String,
    val summary: String,
    val search: String,
    val target: MarketTarget,
    val webOnly: Boolean,
    val risk: String?,
    val flags: List<String>,
    val integrity: String?,
    val needsApp: String?,
    val withdrawn: List<String>,
    val sourceReady: Boolean,
    val section: MarketSection? = null,
    val category: MarketLabel? = null,
    val tags: List<MarketLabel> = emptyList(),
    val author: String? = null,
    val features: List<String> = emptyList(),
    val screenshots: List<String> = emptyList(),
    val listed: Boolean = false,
    val stars: Long? = null,
    val homepage: String? = null,
    val icon: String? = null,
) {
    val version get() = target.version
    fun allowsInstall(over: PluginBundle?): Boolean {
        if (dshUploadModule(name) || !sourceReady || needsApp != null || version in withdrawn) return false
        if (over == null) return true
        if (over.name != name || over.readOnlyReason != null) return false
        if (!over.installed && over.availability == "missing") {
            return !over.official || over.installTargetSpec == target.spec && target.registry == null
        }
        val previous = over.version ?: return false
        return over.canRemove && isMarketVersion(previous) && compareVersions(version, previous) > 0
    }
}

/** Only honor a host's exact, same-package on-demand target. Never send an arbitrary host spec. */
internal fun PluginBundle.onDemand(): MarketEntry? {
    if (!official || installed || availability != "missing" || !validPluginName(name)) return null
    val spec = installTargetSpec?.takeIf { it.startsWith("$name@") } ?: return null
    val pin = spec.substring(name.length + 1).takeIf(::isMarketVersion) ?: return null
    return MarketEntry(name, name, "", name, MarketTarget(pin, spec), false, null, emptyList(), null, null, emptyList(), true)
}

internal val PluginBundle.canRemove: Boolean get() =
    installed && removable && !optional && availability == "profile" && readOnlyReason == null

private val packageName = Regex("(?:@[a-z0-9][a-z0-9._~-]*/)?[a-z0-9][a-z0-9._~-]*")
internal fun validPluginName(name: String) = name.length <= 214 && packageName.matches(name)

/** An external link identifies one package. Registry, version and actions come from the trusted catalog. */
fun marketPluginLinkName(link: String): String? {
    if (link.length > 1024) return null
    val uri = runCatching { URI(link) }.getOrNull() ?: return null
    if (!uri.scheme.equals("dshgo", true) && !uri.scheme.equals("https", true)) return null
    if (uri.rawAuthority?.lowercase() !in setOf("go.chimneys.ai", "go.dshtui.com") ||
        uri.rawQuery != null || uri.rawFragment != null || !uri.rawPath.startsWith("/p/")
    ) return null
    return uri.path.removePrefix("/p/").removeSuffix("/").takeIf(::validPluginName)
}

private val semver = Regex("""(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-([a-zA-Z0-9.-]+))?(?:\+([a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*))?""")
internal fun isMarketVersion(version: String): Boolean {
    val match = semver.matchEntire(version.takeIf { it.length <= 256 } ?: return false) ?: return false
    return match.groups[4]?.value?.split('.')?.all {
        it.isNotEmpty() && !(it.length > 1 && it.first() == '0' && it.all(Char::isDigit))
    } != false
}

// Compare numeric identifiers by length before lexical order, including prerelease numbers.
private fun compareVersions(left: String, right: String, app: Boolean = false): Int {
    val a = semver.matchEntire(left)!!.groupValues
    val b = semver.matchEntire(right)!!.groupValues
    fun compare(x: String, y: String): Int = when {
        x.all(Char::isDigit) && y.all(Char::isDigit) -> x.length.compareTo(y.length).takeIf { it != 0 } ?: x.compareTo(y)
        x.all(Char::isDigit) -> -1
        y.all(Char::isDigit) -> 1
        else -> x.compareTo(y)
    }
    for (i in 1..3) if (a[i] != b[i]) return compare(a[i], b[i])
    if (a[4] == b[4]) return if (app && a[5].isNotEmpty() && b[5].isNotEmpty()) compare(a[5], b[5]) else 0
    if (a[4].isEmpty()) return 1
    if (b[4].isEmpty()) return -1
    val x = a[4].split('.')
    val y = b[4].split('.')
    for (i in 0 until minOf(x.size, y.size)) if (x[i] != y[i]) return compare(x[i], y[i])
    return x.size.compareTo(y.size)
}

private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.strings(key: String) = (get(key) as? JsonArray)?.mapNotNull {
    (it as? JsonPrimitive)?.takeIf { value -> value.isString && value.content.isNotBlank() }?.content
}.orEmpty()

private val segment = Regex("[a-zA-Z0-9._@+-]+")
private fun validPath(path: String) = path.split('/').all { it != "." && it != ".." && segment.matches(it) }
private fun validSource(url: String, git: Boolean): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    if (uri.scheme != "https" || uri.host.isNullOrEmpty() || uri.userInfo != null ||
        uri.query != null || uri.fragment != null || uri.port !in -1..65535 || uri.port == 0) return false
    val path = uri.rawPath.trim('/')
    if (git && ('/' !in path || path.endsWith(".tgz", true) || path.endsWith(".tar.gz", true))) return false
    return path.isEmpty() || validPath(path)
}

private val commit = Regex("[0-9a-f]{40}")
private fun marketTarget(name: String, json: JsonElement): MarketTarget? {
    val row = json as? JsonObject ?: return null
    val version = row.text("version")?.takeIf(::isMarketVersion) ?: return null
    val published = (row["publishTimestamp"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return null
    if (published !in 0L until 100_000_000_000L) return null
    val source = row["source"] as? JsonObject ?: return null
    return when (source.text("type")) {
        "npm" -> {
            val registry = source.text("registry")
            if ("registry" in source && (registry == null || !validSource(registry, false))) return null
            MarketTarget(version, "$name@$version", registry, published)
        }
        "git" -> {
            val url = source.text("url")?.takeIf { validSource(it, true) } ?: return null
            val hash = source.text("commit")?.takeIf(commit::matches) ?: return null
            val path = if ("path" in source) source.text("path")?.takeIf(::validPath) ?: return null else null
            val repo = if (url.endsWith(".git")) url else "$url.git"
            MarketTarget(version, "git+$repo#$hash" + (path?.let { "&path:/$it" } ?: ""), published = published)
        }
        else -> null
    }
}

private val sri = Regex("""sha(?:256|384|512)-[A-Za-z0-9+/]+={0,2}""")
private val webName = Regex("""client-ui|web-ui|webui|(?:^|[-/])(?:themes?|skins?)(?:-|$)""")
private val webCategory = Regex("""\b(ui|themes?|skins?|panels?|clients?|appearance|web|webui)\b""", RegexOption.IGNORE_CASE)

/** A sidecar can upgrade risk and pin an exact version only for its own official index. */
internal fun parseMarket(
    index: JsonObject, sidecar: JsonObject?, locale: String, appVersion: String,
    indexUrl: String? = null,
): List<MarketEntry> {
    require(index["format"] == JsonPrimitive(1))
    val listings = sidecar?.let {
        require(it["schema"] == JsonPrimitive(1))
        it.getValue("plugins").jsonObject
    }
    fun declarations(key: String): Map<String, MarketLabel> {
        val entries = (index["metadata"] as? JsonObject)?.get(key) as? JsonObject ?: return emptyMap()
        return entries.entries.mapIndexed { i, (id, row) ->
            val title = LocalizedPluginText.fromJson((row as? JsonObject)?.get("title"))
            id to MarketLabel(id, title?.resolve(locale) ?: id, i, title)
        }.toMap()
    }
    val categories = declarations("categories")
    val labels = declarations("labels")
    return index.getValue("plugins").jsonArray.mapNotNull { item ->
        val plugin = item as? JsonObject ?: return@mapNotNull null
        val name = plugin.text("name")?.takeIf(::validPluginName) ?: return@mapNotNull null
        val target = (plugin["versions"] as? JsonArray)?.mapNotNull { marketTarget(name, it) }
            ?.maxWithOrNull { a, b -> compareVersions(a.version, b.version) } ?: return@mapNotNull null
        val details = listings?.get(name) as? JsonObject
        val risk = details?.get("risk") as? JsonObject
        val flags = risk?.strings("flags").orEmpty()
        val level = risk?.text("level")
        val minimum = (details?.get("dshGo") as? JsonObject)?.get("minApp")?.takeUnless { it is JsonNull }
        val min = (minimum as? JsonPrimitive)?.content?.removePrefix("v")?.removePrefix("V")
            ?.let { if (it.count { c -> c == '.' } == 1) "$it.0" else it }
        val integrity = details?.text("integrity")
        val ready = listings == null || details != null && details.text("version") == target.version &&
            details.text("tier") in listOf("official", "community") && level in listOf("low", "medium", "high") &&
            (risk?.get("flags") as? JsonArray)?.size == flags.size &&
            (minimum == null || min != null && isMarketVersion(min)) &&
            (details["integrity"] == null || details["integrity"] is JsonNull || integrity?.matches(sri) == true)
        val names = LocalizedPluginText.fromJson(details?.get("title")) ?: LocalizedPluginText.fromJson(plugin["title"])
        val desc = LocalizedPluginText.fromJson(details?.get("summary")) ?: LocalizedPluginText.fromJson(plugin["description"])
        val metadata = plugin["metadata"] as? JsonObject
        val category = metadata?.text("category").orEmpty()
        val tag = categories[category]
        val tags = metadata?.strings("labels").orEmpty().distinct().mapNotNull(labels::get)
        val go = details?.get("dshGo") as? JsonObject
        val features = go?.strings("features").orEmpty()
        val homepage = listOfNotNull(plugin.text("homepage"), (plugin["repository"] as? JsonObject)?.text("url"))
            .firstOrNull { raw ->
                raw.length <= 1024 && runCatching {
                    URI(raw).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null }
                }.getOrDefault(false)
            }
        val search = listOfNotNull(name, plugin.text("author"), category, names?.all, desc?.all, tag?.title?.all,
            LocalizedPluginText.fromJson(plugin["title"])?.all, LocalizedPluginText.fromJson(plugin["description"])?.all,
            metadata?.strings("keywords"), metadata?.strings("labels"), tags.mapNotNull { it.title?.all }, features)
            .joinToString(" ").lowercase()
        MarketEntry(
            name, names?.resolve(locale) ?: name, desc?.resolve(locale).orEmpty(), search, target,
            webOnly = webName.containsMatchIn(name) || webCategory.containsMatchIn("$category " + tag?.title?.resolve("en")),
            risk = when {
                level == "high" || flags.any { it == "install-scripts" || it == "native-code" } -> "high"
                flags.any { it in listOf("shell", "filesystem", "obfuscated") } -> "medium"
                else -> level
            },
            flags = flags,
            integrity = integrity?.takeUnless { target.spec.startsWith("git+") },
            needsApp = min?.takeIf { isMarketVersion(it) && (!isMarketVersion(appVersion) || compareVersions(it, appVersion, true) > 0) },
            withdrawn = details?.strings("blockedVersions").orEmpty(),
            sourceReady = ready,
            section = when {
                details?.text("tier") == "official" -> MarketSection.Official
                go?.get("adapted") == JsonPrimitive(true) && "not-adapted" !in flags -> MarketSection.Adapted
                else -> null
            },
            category = tag, tags = tags, author = plugin.text("author"), features = features,
            listed = details != null,
            stars = ((metadata?.get("sortKeys") as? JsonObject)?.get("stars") as? JsonPrimitive)
                ?.longOrNull?.takeIf { it >= 0 },
            homepage = homepage,
            icon = pluginPicture(plugin.text("icon"), indexUrl),
            screenshots = details?.strings("screenshots").orEmpty().filter { raw ->
                runCatching { URI(raw).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null } }
                    .getOrDefault(false)
            }.take(4),
        )
    }.distinctBy { it.name }
}

// Dedicated anonymous client. Never attach a DSH credential to a registry or follow an index redirect.
private val marketHttp by lazy {
    OkHttpClient.Builder().followRedirects(false).callTimeout(35, TimeUnit.SECONDS).build()
}
private fun marketFile(url: String): JsonObject =
    marketHttp.newCall(Request.Builder().url(url).build()).execute().use { response ->
        check(response.code == 200)
        val source = checkNotNull(response.body).source()
        check(!source.request(32L * 1024 * 1024 + 1))
        Json.parseToJsonElement(source.readUtf8()).jsonObject
    }

internal suspend fun loadMarket(source: MarketSource, locale: String, app: String, linked: String? = null): List<MarketEntry> =
    withContext(Dispatchers.IO) {
        fun read(from: MarketSource): List<MarketEntry> {
            for (base in from.urls) {
                ensureActive()
                try {
                    if (from != MarketSource.Official) return parseMarket(marketFile(base), null, locale, app, base)
                    val index = base + "index.json"
                    return parseMarket(marketFile(index), marketFile(base + "dsh-go.json"), locale, app, index)
                } catch (_: Exception) { /* Try the next built-in mirror only. */ }
            }
            error("Market unavailable")
        }
        val official = runCatching { read(MarketSource.Official) }.getOrNull()
        if (source == MarketSource.Official || (linked != null && official?.any { it.name == linked } == true)) {
            return@withContext checkNotNull(official)
        }
        val community = read(source)
        // Never let a community entry replace an official pin or bypass its checks during an outage.
        mergeMarket(community, official)
    }

internal const val MAX_MARKET_README_CHARS = 32_000
private const val MAX_MARKET_README_BYTES = 8L * 1024 * 1024

internal fun isSafeMarketUrl(url: String): Boolean = url.length <= 1024 && runCatching {
    URI(url).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null }
}.getOrDefault(false)

internal fun sanitizeMarketMarkdown(text: String, maxChars: Int = MAX_MARKET_README_CHARS): String {
    val cleaned = text.trim().replace("![", "[")
    if (cleaned.length <= maxChars) return cleaned
    val end = if (maxChars > 0 && Character.isHighSurrogate(cleaned[maxChars - 1])) maxChars - 1 else maxChars
    return cleaned.substring(0, end) + "\n\n…"
}

internal fun marketReadmeUrl(entry: MarketEntry): String? {
    if (entry.target.spec.startsWith("git+") || !validPluginName(entry.name)) return null
    val base = (entry.target.registry ?: "https://registry.npmjs.org").trimEnd('/')
    if (!validSource(base, false)) return null
    return runCatching {
        base.toHttpUrl().newBuilder().addPathSegment(entry.name).build().toString()
    }.getOrNull()
}

internal fun extractMarketReadme(doc: JsonObject): String? {
    val raw = doc.text("readme")?.trim() ?: return null
    if (raw.isEmpty() || raw.equals("ERROR: No README data found!", ignoreCase = true)) return null
    return sanitizeMarketMarkdown(raw).takeIf { it.isNotBlank() }
}

private fun marketReadmeFile(url: String): JsonObject =
    marketHttp.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { response ->
        check(response.code == 200)
        val source = checkNotNull(response.body).source()
        check(!source.request(MAX_MARKET_README_BYTES + 1))
        Json.parseToJsonElement(source.readUtf8()).jsonObject
    }

internal suspend fun loadMarketReadme(
    entry: MarketEntry,
    fetch: (String) -> JsonObject = ::marketReadmeFile,
): String? = withContext(Dispatchers.IO) {
    val url = marketReadmeUrl(entry) ?: return@withContext null
    extractMarketReadme(fetch(url))
}

internal suspend fun npmIntegrity(name: String, version: String): String? = withContext(Dispatchers.IO) {
    val uri = "https://registry.npmjs.org/".toHttpUrl().newBuilder().addPathSegment(name).addPathSegment(version).build()
    (marketFile(uri.toString())["dist"] as? JsonObject)?.text("integrity")
}
