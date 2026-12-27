package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.settings.CommunityMarketEntry
import io.github.kouzakiumi.dsh_pocket.settings.MarketCounts
import io.github.kouzakiumi.dsh_pocket.settings.loadMarketStats
import io.github.kouzakiumi.dsh_pocket.settings.parseMarketStats
import java.time.Instant

internal typealias CommunityCounts = MarketCounts
internal data class CommunityListing(val pick: CommunityPlugin, val title: String, val summary: String?, val counts: CommunityCounts?)

internal fun parseCommunityStats(text: String) = parseMarketStats(text).filterValues { it.hasCounts }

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
internal suspend fun communityStats(prefs: PrefsStore, now: Instant = Instant.now()) =
    loadMarketStats(prefs, now).filterValues { it.hasCounts }
