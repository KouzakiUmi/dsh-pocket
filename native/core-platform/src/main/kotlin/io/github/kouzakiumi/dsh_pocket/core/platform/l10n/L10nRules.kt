package io.github.kouzakiumi.dsh_pocket.core.platform.l10n

import java.text.NumberFormat
import java.util.Locale

enum class L10nCategory { Zero, One, Two, Few, Many, Other }

/** CLDR plural categories for the shipped locales. */
object L10nRules {
    fun category(locale: L10nLocale, n: Long): L10nCategory = when (locale) {
        L10nLocale.Zh, L10nLocale.Ja, L10nLocale.Ko -> L10nCategory.Other
        L10nLocale.En -> if (n == 1L) L10nCategory.One else L10nCategory.Other
        L10nLocale.Es -> when {
            n == 1L -> L10nCategory.One
            n != 0L && n % 1_000_000L == 0L -> L10nCategory.Many
            else -> L10nCategory.Other
        }
        L10nLocale.Ru -> {
            val m10 = Math.floorMod(n, 10L)
            val m100 = Math.floorMod(n, 100L)
            when {
                m10 == 1L && m100 != 11L -> L10nCategory.One
                m10 in 2L..4L && m100 !in 12L..14L -> L10nCategory.Few
                else -> L10nCategory.Many
            }
        }
    }

    /** Whole values use the integer rules; fractions select `other`. */
    fun category(locale: L10nLocale, n: Double): L10nCategory =
        if (n.isFinite() && n == Math.rint(n) && Math.abs(n) < 9.0e15) {
            category(locale, n.toLong())
        } else {
            L10nCategory.Other
        }
}

object L10nFormat {
    private val javaLocales = mapOf(
        L10nLocale.Zh to Locale.SIMPLIFIED_CHINESE,
        L10nLocale.En to Locale.ENGLISH,
        L10nLocale.Ja to Locale.JAPANESE,
        L10nLocale.Ko to Locale.KOREAN,
        L10nLocale.Ru to Locale.forLanguageTag("ru"),
        L10nLocale.Es to Locale.forLanguageTag("es"),
    )

    /** Equivalent of Dart `NumberFormat.decimalPattern` (locale grouping). */
    fun decimal(locale: L10nLocale, value: Long): String =
        NumberFormat.getIntegerInstance(javaLocales.getValue(locale)).format(value)

    fun decimal(locale: L10nLocale, value: Double): String =
        NumberFormat.getNumberInstance(javaLocales.getValue(locale)).format(value)

    fun decimal(locale: L10nLocale, value: Any): String = when (value) {
        is Long -> decimal(locale, value)
        is Int -> decimal(locale, value.toLong())
        is Number -> decimal(locale, value.toDouble())
        else -> value.toString()
    }
}
