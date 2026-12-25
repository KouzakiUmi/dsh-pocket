package io.github.kouzakiumi.dsh_pocket.core.platform.l10n

import org.junit.Assert.assertEquals
import org.junit.Test

class GeneratedL10nTest {
    @Test fun realCatalogsKeepLiteralIndexesAndUseTheSelectedPluralRule() {
        assertEquals(
            listOf("深色", "Dark", "ダーク", "다크", "Тёмная", "Oscuro"),
            L10nLocale.entries.map { L10n.of(it).commonDark },
        )
        assertEquals("1 ready", L10n.forTag("en-US").agentsReady(1L))
        assertEquals("3 готовы", L10n.forTag("ru").agentsReady(3L))
        assertEquals("5 готово", L10n.forTag("ru").agentsReady(5L))
        assertEquals("3件利用可能", L10n.forTag("ja-JP").agentsReady(3L))
    }
}
