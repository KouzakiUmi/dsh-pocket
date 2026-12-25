package io.github.kouzakiumi.dsh_pocket.core.platform.l10n

import kotlin.test.Test
import kotlin.test.assertEquals

class L10nRulesTest {
    @Test fun cjkIsAlwaysOther() {
        for (l in listOf(L10nLocale.Zh, L10nLocale.Ja, L10nLocale.Ko)) {
            assertEquals(L10nCategory.Other, L10nRules.category(l, 1L))
        }
    }

    @Test fun englishAndSpanish() {
        assertEquals(L10nCategory.One, L10nRules.category(L10nLocale.En, 1L))
        assertEquals(L10nCategory.Other, L10nRules.category(L10nLocale.En, 0L))
        assertEquals(L10nCategory.One, L10nRules.category(L10nLocale.Es, 1L))
        assertEquals(L10nCategory.Many, L10nRules.category(L10nLocale.Es, 1_000_000L))
        assertEquals(L10nCategory.Other, L10nRules.category(L10nLocale.Es, 5L))
    }

    @Test fun russian() {
        val r = L10nLocale.Ru
        assertEquals(L10nCategory.One, L10nRules.category(r, 1L))
        assertEquals(L10nCategory.One, L10nRules.category(r, 21L))
        assertEquals(L10nCategory.Many, L10nRules.category(r, 11L))
        assertEquals(L10nCategory.Few, L10nRules.category(r, 3L))
        assertEquals(L10nCategory.Few, L10nRules.category(r, 24L))
        assertEquals(L10nCategory.Many, L10nRules.category(r, 12L))
        assertEquals(L10nCategory.Many, L10nRules.category(r, 0L))
        assertEquals(L10nCategory.Many, L10nRules.category(r, 100L))
    }

    @Test fun fractionIsOther() {
        assertEquals(L10nCategory.Other, L10nRules.category(L10nLocale.En, 1.5))
        assertEquals(L10nCategory.One, L10nRules.category(L10nLocale.En, 1.0))
    }

    @Test fun appPreferenceAndSystemLanguageOrder() {
        assertEquals(L10nLocale.Ko, L10nLocale.resolve("ko", listOf("ru")))
        assertEquals(L10nLocale.Ja, L10nLocale.resolve("system", listOf("fr", "ja-JP", "zh")))
        assertEquals(L10nLocale.En, L10nLocale.resolve(null, listOf("fr")))
        assertEquals(L10nLocale.Zh, L10nLocale.resolve(null, emptyList()))
    }

    @Test fun tagMapping() {
        assertEquals(L10nLocale.Ja, L10nLocale.fromTag("ja_JP"))
        assertEquals(L10nLocale.En, L10nLocale.fromTag("fr"))
        assertEquals(L10nLocale.En, L10nLocale.fromTag(null, L10nLocale.En))
    }

    @Test fun decimalGrouping() {
        assertEquals("1,234", L10nFormat.decimal(L10nLocale.En, 1234L))
    }
}
