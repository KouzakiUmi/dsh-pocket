package io.github.kouzakiumi.dsh_pocket.settings

import java.util.Locale
import kotlin.math.roundToLong

internal enum class MarketSection { Official, Adapted }
internal enum class MarketOrder { Default, Trending, Downloads, Likes, Newest }
internal data class MarketLabel(
    val id: String, val text: String, val rank: Int, val title: LocalizedPluginText?,
) {
    val noise get() = id == "npm" || id == "git" || stars.matches(id)
    private companion object { val stars = Regex("""stars-\d+""") }
}

internal fun formatMarketCount(n: Long, locale: String): String {
    fun decimal(unit: Double) = String.format(Locale.ROOT, "%.1f", n / unit).removeSuffix(".0")
    return when {
        n <= 0 -> "0"
        n < 1000 -> n.toString()
        n < 9950 -> decimal(1000.0) + "k"
        locale.startsWith("zh", true) ->
            (if (n < 99950) decimal(10000.0) else (n / 10000.0).roundToLong().toString()) + "w"
        n < 999500 -> (n / 1000.0).roundToLong().toString() + "k"
        n < 9950000 -> decimal(1000000.0) + "M"
        else -> (n / 1000000.0).roundToLong().toString() + "M"
    }
}

internal data class MarketResults(
    val entries: List<MarketEntry>, val categories: List<MarketLabel>, val tags: List<MarketLabel>, val hidden: Int,
)

/** Each catalog owns its filters, and both use the same search text. */
internal data class MarketFilter(
    val section: MarketSection? = null,
    val category: String? = null,
    val tags: Set<String> = emptySet(),
    val web: Boolean = false,
    val order: MarketOrder = MarketOrder.Default,
) {
    val active get() = section != null || category != null || tags.isNotEmpty()
    fun reset() = copy(section = null, category = null, tags = emptySet())

    fun apply(
        all: List<MarketEntry>, official: Boolean, query: String, stats: Map<String, MarketCounts>,
    ): MarketResults {
        val scoped = all.filter { section == null || it.section == section }
        val categories = scoped.filter { official || web || !it.webOnly || category == it.category?.id }
            .mapNotNull { it.category }.distinctBy { it.id }.sortedBy { it.rank }
        val selected = scoped.filter { category == null || it.category?.id == category }
        val visible = selected.filter { official || web || !it.webOnly || category != null }
        val frequency = visible.flatMap { it.tags }.groupingBy { it.id }.eachCount()
        val labels = all.flatMap { it.tags }.distinctBy { it.id }.filter {
            it.id in tags || it.id in frequency && (official || !it.noise)
        }.sortedBy { it.rank }
        val choices = if (official) labels else labels.sortedByDescending { frequency[it.id] ?: 0 }
            .filterIndexed { index, label -> index < 16 || label.id in tags }
        val terms = query.trim().lowercase().split(Regex("\\s+"))
        fun matches(entry: MarketEntry) = tags.all { id -> entry.tags.any { it.id == id } } &&
            terms.all(entry.search::contains)
        val hidden = if (official || category != null) 0 else selected.count { it.webOnly && matches(it) }
        val entries = visible.filter(::matches)
        fun counts(entry: MarketEntry) = stats[entry.name] ?: MarketCounts()
        val ordered = when (order) {
            MarketOrder.Default -> entries
            MarketOrder.Trending -> entries.sortedWith(compareByDescending<MarketEntry> { counts(it).recent }
                .thenByDescending { counts(it).likes }.thenByDescending { counts(it).downloads })
            MarketOrder.Downloads -> entries.sortedByDescending { counts(it).downloads }
            MarketOrder.Likes -> entries.sortedByDescending { counts(it).likes }
            MarketOrder.Newest -> entries.sortedByDescending { it.target.published }
        }
        return MarketResults(ordered, categories, choices, hidden)
    }
}

/** Preserve the selected directory's ordering. Identically named official packages retain the official pin. */
internal fun mergeMarket(community: List<MarketEntry>, official: List<MarketEntry>?): List<MarketEntry> {
    if (official == null) return community.map { it.copy(sourceReady = false) }
    val pins = official.associateBy { it.name }
    return (community.map { pins[it.name] ?: it } + official).distinctBy { it.name }
}
