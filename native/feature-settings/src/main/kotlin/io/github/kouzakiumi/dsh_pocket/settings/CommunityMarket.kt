package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import kotlinx.coroutines.CancellationException

/** Read-only previews. The market looks up the package again before displaying any install prompt. */
data class CommunityMarketEntry(val name: String, val title: String, val summary: String)

data class CommunityMarket(
    val entries: List<CommunityMarketEntry>,
    val pro: Boolean,
    val partial: Boolean,
)

suspend fun loadCommunityMarket(prefs: PrefsStore, locale: String, version: String): CommunityMarket {
    val selected = runCatching { prefs.string("market.community.source") }.getOrNull()
    val source = if (selected == MarketSource.Dshfind.key) MarketSource.Dshfind else MarketSource.Pro
    var partial = false
    val entries = try {
        loadMarket(source, locale, version)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        partial = true
        loadMarket(MarketSource.Official, locale, version)
    }
    return CommunityMarket(
        entries.map { CommunityMarketEntry(it.name, it.title, it.summary) },
        pro = source == MarketSource.Pro,
        partial = partial,
    )
}
