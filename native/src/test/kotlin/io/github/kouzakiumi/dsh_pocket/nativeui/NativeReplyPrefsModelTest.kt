package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeReplyPrefsModelTest {
    private fun validMap(vararg overrides: Pair<String, Any?>): Map<String, Any?> {
        val base = linkedMapOf<String, Any?>(
            "viewEpoch" to 1,
            "ackEditSeq" to 0,
            "ackSaveSeq" to 0,
            "maxChars" to 65536,
            "loaded" to true,
            "saving" to false,
            "text" to "Reply in Chinese.\n",
            "savedText" to "Reply in Chinese.\n",
            "description" to "New chats will follow these instructions",
            "hint" to "For example: Reply in Chinese.",
            "saveLabel" to "Save",
            "savingLabel" to "Saving",
            "error" to "",
            "retryLabel" to "",
            "fg" to 0xff111111L,
            "muted" to 0xff666666L,
            "card" to 0xffffffffL,
            "border" to 0xffddddddL,
            "accent" to 0x004455ff,
            "onAccent" to 0xffffffffL,
            "danger" to 0xffcc2222L,
            "disabledBg" to 0x1f000000,
            "disabledFg" to 0x61000000,
        )
        for ((k, v) in overrides) base[k] = v
        return base
    }

    @Test fun parsesValidModelIncludingRetryLabelAndLongComplexGraphemes() {
        val zwj = "👨‍👩‍👧‍👦".repeat(100)
        val emojiLimit = "a".repeat(65535) + "🌙"
        val longPreexisting = "👨‍👩‍👧‍👦".repeat(30_000) // > 65536 * 4 UTF-16 code units!
        val model = checkNotNull(
            NativeReplyPrefsModel.parse(
                validMap(
                    "text" to longPreexisting,
                    "savedText" to emojiLimit,
                    "error" to "Load failed",
                    "retryLabel" to "Retry",
                ),
            ),
        )
        assertEquals(1, model.viewEpoch)
        assertEquals(65536, model.maxChars)
        assertEquals(longPreexisting, model.text)
        assertEquals("Retry", model.retryLabel)
        assertEquals(0xff111111L.toInt(), model.fg)
        assertEquals(0x004455ff, model.accent)
        assertEquals(100, countExtendedGraphemes(zwj))
        assertEquals(65536, countExtendedGraphemes(emojiLimit))
    }

    @Test fun countsExtendedGraphemesAccurately() {
        assertEquals(0, countExtendedGraphemes(""))
        assertEquals(1, countExtendedGraphemes("🌙"))
        assertEquals(1, countExtendedGraphemes("e\u0301"))
        assertEquals(1, countExtendedGraphemes("👨‍👩‍👧‍👦"))
        assertEquals(1, countExtendedGraphemes("👍🏽"))
        assertEquals(1, countExtendedGraphemes("🇨🇳"))
        assertEquals(2, countExtendedGraphemes("🇨🇳🇺🇸"))
        assertEquals(1, countExtendedGraphemes("\r\n"))
        assertEquals(2, countExtendedGraphemes("a\r\nb".replace("b", "")))
        assertEquals(65536, countExtendedGraphemes("a".repeat(65535) + "🌙"))
        assertEquals(65536, countExtendedGraphemes("a".repeat(65535) + "e\u0301"))
        assertEquals(65537, countExtendedGraphemes("a".repeat(65536) + "🌙"))
    }

    @Test fun rejectsMalformedPayloads() {
        val bad = listOf<Any?>(
            null,
            emptyMap<String, Any?>(),
            validMap("viewEpoch" to 0),
            validMap("viewEpoch" to 1L),
            validMap("ackEditSeq" to -1),
            validMap("ackSaveSeq" to -1),
            validMap("maxChars" to 0),
            validMap("maxChars" to 2_000_000),
            validMap("loaded" to 1),
            validMap("saving" to "no"),
            validMap("description" to ""),
            validMap("hint" to "   "),
            validMap("saveLabel" to ""),
            validMap("savingLabel" to ""),
            validMap("retryLabel" to 123),
            validMap("fg" to "bad"),
            validMap("card" to 0x1_0000_0000L),
            validMap("border" to -1L),
            validMap() - "danger",
        )
        for (payload in bad) {
            assertNull("Expected rejection for $payload", NativeReplyPrefsModel.parse(payload))
        }
    }

    @Test fun syncStateIgnoresStaleEpochsAndProtectsInFlightTyping() {
        val sync = NativeReplyPrefsSyncState()
        val initial = checkNotNull(NativeReplyPrefsModel.parse(validMap("viewEpoch" to 2, "text" to "A", "savedText" to "A")))
        assertTrue(sync.onRender(initial))
        assertEquals("A", sync.displayedText)

        // Older epoch render is ignored completely.
        val staleEpoch = checkNotNull(NativeReplyPrefsModel.parse(validMap("viewEpoch" to 1, "text" to "OLD")))
        assertFalse(sync.onRender(staleEpoch))
        assertEquals("A", sync.displayedText)

        // User types rapidly before Dart ack arrives.
        assertEquals(1, sync.onTextChanged("AB", loaded = true, saving = false))
        assertEquals(2, sync.onTextChanged("ABC", loaded = true, saving = false))
        assertNull(sync.onTextChanged("ABC", loaded = true, saving = false))

        // Stale render with ackEditSeq < 2 must not overwrite local typing.
        val staleEdit = checkNotNull(NativeReplyPrefsModel.parse(validMap("viewEpoch" to 2, "ackEditSeq" to 1, "text" to "AB", "savedText" to "A")))
        assertTrue(sync.onRender(staleEdit))
        assertEquals("ABC", sync.displayedText)

        // Confirmed render with ackEditSeq >= 2 applies Dart text.
        val confirmed = checkNotNull(NativeReplyPrefsModel.parse(validMap("viewEpoch" to 2, "ackEditSeq" to 2, "text" to "ABC", "savedText" to "A")))
        assertTrue(sync.onRender(confirmed))
        assertEquals("ABC", sync.displayedText)
    }

    @Test fun saveUsesGraphemeClustersIsSingleFlightAndRespectsTrimDelete() {
        val sync = NativeReplyPrefsSyncState()
        val model = checkNotNull(NativeReplyPrefsModel.parse(validMap("maxChars" to 3, "text" to "", "savedText" to "")))
        sync.onRender(model)
        assertFalse(sync.canSave(model))

        // 2 ASCII + 1 astral emoji = 3 graphemes (4 UTF-16 units) -> allowed!
        assertEquals(1, sync.onTextChanged("aa🌙", loaded = true, saving = false))
        assertTrue(sync.canSave(model))

        // Combining mark + ZWJ family + flag = 3 graphemes (17 UTF-16 units) -> allowed!
        assertEquals(2, sync.onTextChanged("e\u0301👨‍👩‍👧‍👦🇨🇳", loaded = true, saving = false))
        assertTrue(sync.canSave(model))

        // 4 graphemes -> blocked!
        assertEquals(3, sync.onTextChanged("e\u0301👨‍👩‍👧‍👦🇨🇳x", loaded = true, saving = false))
        assertFalse(sync.canSave(model))
        assertNull(sync.onSaveTap(model))

        // Clearing to whitespace enables saving (delete on Dart side).
        assertEquals(4, sync.onTextChanged("   ", loaded = true, saving = false))
        val nonEmptySaved = model.copy(savedText = "hello")
        assertTrue(sync.canSave(nonEmptySaved))
        val firstSave = checkNotNull(sync.onSaveTap(nonEmptySaved))
        assertEquals(1, firstSave["viewEpoch"])
        assertEquals("   ", firstSave["text"])
        assertEquals(4, firstSave["editSeq"])
        assertEquals(1, firstSave["saveSeq"])

        // Duplicate tap while submitting is rejected.
        assertTrue(sync.submitting)
        assertFalse(sync.canSave(nonEmptySaved))
        assertNull(sync.onSaveTap(nonEmptySaved))
        assertNull(sync.onTextChanged("x", loaded = true, saving = false))

        // Stale ackSaveSeq keeps submitting locked.
        val stillBusy = nonEmptySaved.copy(ackSaveSeq = 0, saving = false, text = "   ")
        sync.onRender(stillBusy)
        assertTrue(sync.submitting)

        // Matching ackSaveSeq with saving=false unlocks after failure.
        val failed = nonEmptySaved.copy(ackSaveSeq = 1, saving = false, text = "   ", error = "Couldn't save")
        sync.onRender(failed)
        assertFalse(sync.submitting)
        assertTrue(sync.canSave(failed))
        assertNotNull(failed)
    }
}
