package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.settings.CommunityMarketEntry
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

private const val STATS_KEY = "market.stats.v1"
private const val MAX_STATS_SIZE = 2 * 1024 * 1024
private val statsSources = listOf("https://dl.chimneys.ai/market/stats.json", "https://go.chimneys.ai/market/stats.json")

internal data class CommunityCounts(val downloads: Long, val likes: Long, val recent: Long)
internal data class CommunityListing(val pick: CommunityPlugin, val title: String, val summary: String?, val counts: CommunityCounts?)

internal fun parseCommunityStats(text: String): Map<String, CommunityCounts> {
    require(text.length <= MAX_STATS_SIZE && text.toByteArray().size <= MAX_STATS_SIZE)
    val data = Json.parseToJsonElement(text).jsonObject
    require(data["schema"] == JsonPrimitive(1))
    return buildMap {
        val plugins = data["plugins"] as? JsonObject ?: return@buildMap
        for ((name, entry) in plugins) {
            if (entry !is JsonObject) continue
            fun count(key: String) = (entry[key] as? JsonPrimitive)?.longOrNull?.coerceAtLeast(0L) ?: 0L
            val row = CommunityCounts(count("d"), count("l"), count("t"))
            if (row.downloads > 0 || row.likes > 0) put(name, row)
        }
    }
}

internal fun communityListings(
    picks: List<CommunityPlugin>, market: List<CommunityMarketEntry>, stats: Map<String, CommunityCounts>,
): List<CommunityListing> {
    val byName = market.associateBy { it.name }
    val candidates = picks.ifEmpty {
        market.filter { it.name in stats }.map { CommunityPlugin(it.name, null) }
    }
    val matches = candidates.mapNotNull { pick ->
        val listing = byName[pick.name] ?: return@mapNotNull null
        CommunityListing(pick, listing.title, pick.note ?: listing.summary.takeIf(String::isNotBlank), stats[pick.name])
    }
    val ranked = matches.sortedWith(compareByDescending<CommunityListing> { it.counts?.recent ?: 0 }
        .thenByDescending { it.counts?.likes ?: 0 }.thenByDescending { it.counts?.downloads ?: 0 })
    return if (picks.isEmpty()) ranked.take(5) else ranked
}

/** Reuse the Flutter snapshot, including per-mirror ETags. Failure leaves the last known counts visible. */
internal suspend fun communityStats(prefs: PrefsStore, now: Instant = Instant.now()): Map<String, CommunityCounts> {
    val cache = runCatching { prefs.string(STATS_KEY)?.let { Json.parseToJsonElement(it).jsonObject } }.getOrNull()
    fun field(name: String) = (cache?.get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content
    val previous = field("text")
    val saved = runCatching { previous?.let(::parseCommunityStats) }.getOrNull()
    val at = runCatching { field("at")?.let(Instant::parse) }.getOrNull()
    if (saved != null && at != null && Duration.between(at, now).seconds in 0L..599L) return saved
    for (url in statsSources) {
        currentCoroutineContext().ensureActive()
        val tag = field("etag")?.takeIf { saved != null && field("url") == url }
        val (result, etag) = runCatching { communityFile(url, MAX_STATS_SIZE, tag) }.getOrNull() ?: continue
        val text = result ?: previous ?: continue
        val entries = runCatching { parseCommunityStats(text) }.getOrNull() ?: continue
        currentCoroutineContext().ensureActive()
        runCatching {
            prefs.putString(STATS_KEY, buildJsonObject {
                put("text", text)
                if (etag != null) put("etag", etag)
                put("url", url)
                put("at", now.toString())
            }.toString())
        }
        return entries
    }
    return saved.orEmpty()
}
