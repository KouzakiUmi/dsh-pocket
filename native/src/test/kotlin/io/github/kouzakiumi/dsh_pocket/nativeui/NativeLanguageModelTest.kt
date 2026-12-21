package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeLanguageModelTest {
    private val labels = mapOf(
        "system" to "跟随系统",
        "zh" to "简体中文",
        "en" to "English",
        "ja" to "日本語",
        "ru" to "Русский",
        "es" to "Español",
        "ko" to "한국어",
    )

    private fun options(override: List<Map<String, Any?>>? = null): List<Map<String, Any?>> =
        override ?: NativeLanguageModel.EXPECTED_IDS.map { id -> mapOf("id" to id, "label" to labels[id]) }

    private fun validMap(vararg overrides: Pair<String, Any?>): Map<String, Any?> {
        val base = linkedMapOf<String, Any?>(
            "viewEpoch" to 1,
            "selectedId" to "zh",
            "options" to options(),
            "fg" to 0xff111111L,
            "muted" to 0xff666666L,
            "card" to 0xffffffffL,
            "accent" to 0x004455ff,
            "selection" to 0xffddeeffL,
            "divider" to 0xffddddddL,
        )
        for ((k, v) in overrides) base[k] = v
        return base
    }

    @Test fun parsesAllSevenLanguagesAndUnsignedLongColors() {
        val model = checkNotNull(NativeLanguageModel.parse(validMap()))
        assertEquals(1, model.viewEpoch)
        assertEquals("zh", model.selectedId)
        assertEquals(NativeLanguageModel.EXPECTED_IDS, model.options.map { it.id })
        assertEquals(0xff111111L.toInt(), model.fg)
        assertEquals(0x004455ff, model.accent)
    }

    @Test fun rejectsMissingDuplicateOrUnknownOptionsAndBadColors() {
        val duplicate = options().toMutableList().apply { this[6] = this[0] }
        val unknown = options().toMutableList().apply { this[6] = mapOf("id" to "fr", "label" to "Français") }
        val blankLabel = options().toMutableList().apply { this[2] = mapOf("id" to "en", "label" to "  ") }
        val bad = listOf<Any?>(
            null,
            emptyMap<String, Any?>(),
            validMap("viewEpoch" to 0),
            validMap("viewEpoch" to 1L),
            validMap("selectedId" to "fr"),
            validMap("options" to options().take(6)),
            validMap("options" to duplicate),
            validMap("options" to unknown),
            validMap("options" to blankLabel),
            validMap("fg" to "bad"),
            validMap("card" to 0x1_0000_0000L),
            validMap("divider" to -1L),
            validMap() - "accent",
        )
        for (payload in bad) {
            assertNull("Expected rejection for $payload", NativeLanguageModel.parse(payload))
        }
    }

    @Test fun syncStateRejectsStaleEpochsAndEmitsSelectionOnce() {
        val sync = NativeLanguageSyncState()
        assertNull(sync.onSelectTap("en"))

        val m1 = checkNotNull(NativeLanguageModel.parse(validMap("viewEpoch" to 2, "selectedId" to "zh")))
        assertTrue(sync.onRender(m1))
        assertEquals("zh", sync.selectedId)

        // Stale epoch render is ignored.
        val stale = checkNotNull(NativeLanguageModel.parse(validMap("viewEpoch" to 1, "selectedId" to "ko")))
        assertFalse(sync.onRender(stale))
        assertEquals("zh", sync.selectedId)

        // First tap emits once and locks subsequent taps.
        assertEquals(mapOf("viewEpoch" to 2, "language" to "en"), sync.onSelectTap("en"))
        assertTrue(sync.submitted)
        assertEquals("en", sync.selectedId)
        assertNull(sync.onSelectTap("ja"))
        assertNull(sync.onSelectTap("en"))

        // Same-epoch re-render while submitted keeps locked state.
        assertTrue(sync.onRender(checkNotNull(NativeLanguageModel.parse(validMap("viewEpoch" to 2, "selectedId" to "zh")))))
        assertEquals("en", sync.selectedId)
        assertTrue(sync.submitted)

        // Newer retry epoch unlocks selection cleanly.
        assertTrue(sync.onRender(checkNotNull(NativeLanguageModel.parse(validMap("viewEpoch" to 3, "selectedId" to "zh")))))
        assertFalse(sync.submitted)
        assertEquals("zh", sync.selectedId)
        assertEquals(mapOf("viewEpoch" to 3, "language" to "ja"), sync.onSelectTap("ja"))
    }
}
