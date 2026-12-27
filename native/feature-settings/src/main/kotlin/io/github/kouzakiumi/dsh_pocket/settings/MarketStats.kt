package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request

private const val STATS_KEY = "market.stats.v1"
private const val MAX_STATS_SIZE = 2 * 1024 * 1024
internal val reactionOrder = listOf("stable", "adapted", "useful", "polished", "fun", "cute")

data class MarketCounts(
    val downloads: Long = 0,
    val likes: Long = 0,
    val recent: Long = 0,
    val reactions: Map<String, Long> = emptyMap(),
) {
    val hasCounts: Boolean get() = downloads > 0 || likes > 0
}

internal fun JsonObject.countAt(key: String): Long =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.coerceAtLeast(0L) ?: 0L

internal fun reactionCounts(value: JsonElement?): Map<String, Long> {
    val row = value as? JsonObject ?: return emptyMap()
    return reactionOrder.associateWith(row::countAt).filterValues { it > 0 }
}

internal data class MarketSnapshot(val at: Instant?, val rows: Map<String, MarketCounts>)

private fun snapshot(text: String): MarketSnapshot {
    require(text.length <= MAX_STATS_SIZE && text.toByteArray().size <= MAX_STATS_SIZE)
    val data = Json.parseToJsonElement(text).jsonObject
    require(data["schema"] == JsonPrimitive(1))
    val at = runCatching { data["generatedAt"]?.jsonPrimitive?.content?.let(Instant::parse) }.getOrNull()
    return MarketSnapshot(at, buildMap {
        val plugins = data["plugins"] as? JsonObject ?: return@buildMap
        for ((name, row) in plugins) {
            if (row !is JsonObject) continue
            put(name, MarketCounts(row.countAt("d"), row.countAt("l"), row.countAt("t"), reactionCounts(row["r"])))
        }
    })
}

fun parseMarketStats(text: String): Map<String, MarketCounts> = snapshot(text).rows

/** Only public server-confirmed totals follow the user from the detail sheet back to Community. */
internal class MarketTotals {
    private data class Override(val at: Instant, val totals: MarketCounts?, val reactions: Map<String, Long>?)
    private val changes = mutableMapOf<String, Override>()

    @Synchronized
    fun confirm(name: String, at: Instant, row: MarketCounts, like: Boolean) {
        val previous = changes[name]
        changes[name] = Override(
            at, if (like) row else previous?.totals, if (like) previous?.reactions else row.reactions,
        )
    }

    @Synchronized
    fun resolve(data: MarketSnapshot): Map<String, MarketCounts> {
        if (changes.isEmpty()) return data.rows
        data.at?.let { at -> changes.entries.removeAll { it.value.at < at } }
        return data.rows.toMutableMap().apply {
            for ((name, update) in changes) {
                val row = get(name) ?: MarketCounts()
                put(name, row.copy(
                    downloads = update.totals?.downloads ?: row.downloads,
                    likes = update.totals?.likes ?: row.likes,
                    reactions = update.reactions ?: row.reactions,
                ))
            }
        }
    }
}

internal val marketTotals = MarketTotals()

// The active DSH host, forum credentials and third-party catalog never participate in these calls.
internal val marketStatsHttp by lazy {
    OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(12, TimeUnit.SECONDS).build()
}

private val snapshotLock = Mutex()

/** Share Flutter's snapshot and per-mirror ETag cache with the Community recommendations. */
suspend fun loadMarketStats(
    prefs: PrefsStore,
    now: Instant = Instant.now(),
    refresh: Boolean = false,
): Map<String, MarketCounts> = withContext(Dispatchers.IO) {
    snapshotLock.withLock {
        val cache = runCatching { prefs.string(STATS_KEY)?.let { Json.parseToJsonElement(it).jsonObject } }.getOrNull()
        fun field(name: String) = (cache?.get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content
        val previous = field("text")
        val saved = runCatching { previous?.let(::snapshot) }.getOrNull()
        val at = runCatching { field("at")?.let(Instant::parse) }.getOrNull()
        if (!refresh && saved != null && at != null && Duration.between(at, now).seconds in 0L..599L) {
            return@withLock marketTotals.resolve(saved)
        }
        for (base in MarketSource.Official.urls) {
            ensureActive()
            val url = base + "stats.json"
            val tag = field("etag")?.takeIf { saved != null && field("url") == url }
            val (text, etag) = runCatching {
                val request = Request.Builder().url(url).header("Accept", "application/json")
                if (tag != null) request.header("If-None-Match", tag)
                marketStatsHttp.newCall(request.build()).execute().use { response ->
                    if (response.code == 304 && tag != null) {
                        checkNotNull(previous) to (response.header("ETag") ?: tag)
                    } else {
                        check(response.code == 200)
                        val source = checkNotNull(response.body).source()
                        check(!source.request(MAX_STATS_SIZE + 1L))
                        source.readUtf8() to response.header("ETag")
                    }
                }
            }.getOrNull() ?: continue
            val parsed = runCatching { snapshot(text) }.getOrNull() ?: continue
            ensureActive()
            runCatching {
                prefs.putString(STATS_KEY, buildJsonObject {
                    put("text", text)
                    if (etag != null) put("etag", etag)
                    put("url", url)
                    put("at", now.toString())
                }.toString())
            }
            return@withLock marketTotals.resolve(parsed)
        }
        marketTotals.resolve(saved ?: MarketSnapshot(null, emptyMap()))
    }
}
