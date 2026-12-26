package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSettingsSearchIndexTest {
    private fun synonym(text: String, normalized: String): Map<String, Any?> =
        mapOf("text" to text, "normalized" to normalized)

    private fun words(
        title: String,
        path: String = "",
        synonyms: List<Map<String, Any?>> = emptyList(),
    ): Map<String, Any?> = mapOf("title" to title, "path" to path, "synonyms" to synonyms)

    private fun entry(
        id: String,
        title: String,
        normalizedTitle: String,
        detail: String = "$id detail",
        feature: Boolean = false,
        enabled: Boolean = true,
        bonus: Int = 0,
        path: String = "",
        synonyms: List<Map<String, Any?>> = emptyList(),
        extraWords: List<Map<String, Any?>> = emptyList(),
    ): Map<String, Any?> = mapOf(
        "id" to id,
        "title" to title,
        "detail" to detail,
        "feature" to feature,
        "enabled" to enabled,
        "bonus" to bonus,
        "words" to listOf(words(normalizedTitle, path, synonyms)) + extraWords,
    )

    @Test fun normalizesFullWidthDiacriticsWhitespaceAndCyrillic() {
        val spanish = entry(
            "spanish",
            "Configuración",
            "configuracion",
            bonus = 2,
            synonyms = listOf(synonym("Búsqueda", "busqueda")),
        )
        val index = NativeSettingsSearchIndex(listOf(spanish))
        for (query in listOf("ＣＯＮＦＩＧＵＲＡＣＩＯＮ", "configuracio\u0301n", " Configuración ")) {
            val hit = index.search(query).single()
            assertEquals("spanish", hit.id)
            assertEquals(102, hit.score)
            assertNull(hit.synonym)
        }
        val synonym = index.search("ＢＵＳＱＵＥＤＡ").single()
        assertEquals("Búsqueda", synonym.synonym)
        assertEquals(52, synonym.score)

        val multilingual = NativeSettingsSearchIndex(
            listOf(
                entry("cyrillic", "Ещё", "еще"),
                entry("chinese", "深色模式", "深色模式"),
            ),
        )
        assertEquals("cyrillic", multilingual.search("Ещё").single().id)
        assertEquals(80, multilingual.search("深 色").single().score)
    }

    @Test fun ranksTitleMatchesAboveSynonymsAndPath() {
        val index = NativeSettingsSearchIndex(
            listOf(
                entry("exact", "Alpha", "alpha"),
                entry("prefix", "Alphabet", "alphabet"),
                entry("contains", "Beta Alpha", "betaalpha"),
                entry("synonym-exact", "Other", "other", synonyms = listOf(synonym(" Alpha ", "alpha"))),
                entry("synonym", "Other too", "othertoo", synonyms = listOf(synonym("Alphabet", "alphabet"))),
                entry("path", "Elsewhere", "elsewhere", path = "settings/alpha"),
            ),
        )
        val hits = index.search("alpha")
        assertEquals(
            listOf("exact", "prefix", "contains", "synonym-exact", "synonym", "path"),
            hits.map { it.id },
        )
        assertEquals(listOf(100, 80, 60, 50, 40, 20), hits.map { it.score })
        assertEquals(" Alpha ", hits[3].synonym)
        assertEquals("Alphabet", hits[4].synonym)
        for (index in listOf(0, 1, 2, 5)) assertNull(hits[index].synonym)
    }

    @Test fun titleWinsAcrossLanguagesAndSynonymOnlySurvivesWhenBest() {
        val index = NativeSettingsSearchIndex(
            listOf(
                entry(
                    "multilingual",
                    "Alpha",
                    "unused",
                    extraWords = listOf(
                        words("other", synonyms = listOf(synonym("Alpha", "alpha"))),
                        words("alpha"),
                    ),
                ),
            ),
        )
        val hit = index.search("alpha").single()
        assertEquals(100, hit.score)
        assertNull(hit.synonym)
    }

    @Test fun onlySettingsReceiveBonusAndTiesKeepOriginalOrder() {
        val feature = entry("feature", "Feature", "alpha", feature = true, enabled = false, bonus = 99)
        val frequent = entry("frequent", "Frequent", "alpha", bonus = 2)
        val stable = entry("stable", "Stable", "alpha")
        val hits = NativeSettingsSearchIndex(listOf(feature, frequent, stable)).search("alpha")
        assertEquals(listOf("frequent", "feature", "stable"), hits.map { it.id })
        assertEquals(listOf(102, 100, 100), hits.map { it.score })
        assertTrue(hits[1].feature)
        assertFalse(hits[1].enabled)
        assertEquals("feature detail", hits[1].detail)
    }

    @Test fun skipsMalformedEntriesAndKeepsTheFirstValidDuplicateId() {
        val first = entry("dup", "First", "first")
        val other = entry("other", "Other", "other")
        val malformed = listOf(
            null,
            "not a map",
            entry("bad-bonus", "Bad bonus", "badbonus").toMutableMap().apply { this["bonus"] = "1" },
            entry("bad-words", "Bad words", "badwords").toMutableMap().apply { this["words"] = "bad" },
            entry("bad-synonym", "Bad synonym", "badsynonym", synonyms = listOf(mapOf("text" to "bad", "normalized" to 1))),
            entry("", "Blank id", "blankid"),
            entry("dup", "Second", "second"),
        )
        val index = NativeSettingsSearchIndex(listOf(first) + malformed + listOf(other))
        assertEquals(listOf("dup"), index.search("first").map { it.id })
        assertTrue(index.search("second").isEmpty())
        assertEquals(listOf("other"), index.search("other").map { it.id })
    }

    @Test fun returnsAtMostTwentyHitsWithoutReorderingEqualScores() {
        val entries = List(25) { index -> entry("entry-$index", "Entry $index", "alpha") }
        val hits = NativeSettingsSearchIndex(entries).search("alpha")
        assertEquals(20, hits.size)
        assertEquals(List(20) { "entry-$it" }, hits.map { it.id })
        assertTrue(hits.all { it.score == 100 })
    }

    @Test fun pastedWhitespaceAndDottedIUseDartRuneRules() {
        val index = NativeSettingsSearchIndex(listOf(entry("api", "API", "api")))
        for (query in listOf("APİ", "\uFEFFAPI", "AP\u0085I")) {
            assertEquals("api", index.search(query).single().id)
        }
        assertTrue(index.search("A\u001cPI").isEmpty())
    }

    @Test fun blankNormalizedQueriesReturnNoHits() {
        val index = NativeSettingsSearchIndex(listOf(entry("alpha", "Alpha", "alpha")))
        for (query in listOf("", " ", "\u3000", "\u0301", "\t\n")) {
            assertTrue(index.search(query).isEmpty())
        }
    }
}
