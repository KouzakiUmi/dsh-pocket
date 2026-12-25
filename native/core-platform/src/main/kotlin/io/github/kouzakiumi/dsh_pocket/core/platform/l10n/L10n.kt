package io.github.kouzakiumi.dsh_pocket.core.platform.l10n

import java.util.Locale

/** The six shipped locales; [tag] matches the `app_<tag>.arb` file. */
enum class L10nLocale(val tag: String) {
    Zh("zh"),
    En("en"),
    Ja("ja"),
    Ko("ko"),
    Ru("ru"),
    Es("es"),
    ;

    companion object {
        val Default: L10nLocale = En

        /** Mirrors AppLocale.resolve, including the empty system list on first launch. */
        fun resolve(preference: String?, system: List<String>): L10nLocale {
            entries.firstOrNull { it.tag == preference }?.let { return it }
            for (tag in system) {
                val language = tag.substringBefore('-').substringBefore('_')
                entries.firstOrNull { it.tag.equals(language, ignoreCase = true) }?.let { return it }
            }
            return if (system.isEmpty()) Zh else En
        }

        /** Maps a BCP-47 / Java language tag ("zh-CN", "en_US") to a shipped locale, or [fallback]. */
        fun fromTag(tag: String?, fallback: L10nLocale = Default): L10nLocale {
            val lang = tag?.trim()?.lowercase(Locale.ROOT)?.split('-', '_')?.firstOrNull().orEmpty()
            return entries.firstOrNull { it.tag == lang } ?: fallback
        }
    }
}

/**
 * Entry point of the generated strings. Texts are generated as extension members
 * (`val L10n.someKey`, `fun L10n.someKey(count: Long)`) in per-shard files, so this
 * class stays tiny and only the shards that are used get loaded.
 */
class L10n(val locale: L10nLocale) {
    companion object {
        private val cache: Map<L10nLocale, L10n> = L10nLocale.entries.associateWith { L10n(it) }

        fun of(locale: L10nLocale): L10n = cache.getValue(locale)
        fun forTag(tag: String?): L10n = of(L10nLocale.fromTag(tag))
    }
}
