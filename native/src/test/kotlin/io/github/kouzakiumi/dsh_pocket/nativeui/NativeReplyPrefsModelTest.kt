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

    @Test fun parsesValidModelIncludingEmptyTextAndUnsignedLongColors() {
        val model = checkNotNull(NativeReplyPrefsModel.parse(validMap("text" to "", "savedText" to "", "error" to "")))
        assertEquals(1, model.viewEpoch)
        assertEquals(65536, model.maxChars)
        assertEquals("", model.text)
        assertEquals(0xff111111L.toInt(), model.fg)
        assertEquals(0x004455ff, model.accent)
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
            validMap("text" to "a".repeat(65536 * 4 + 1)),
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

    @Test fun saveIsSingleFlightAndRespectsLimitsAndTrimDelete() {
        val sync = NativeReplyPrefsSyncState()
        val model = checkNotNull(NativeReplyPrefsModel.parse(validMap("maxChars" to 10, "text" to "hello", "savedText" to "hello")))
        sync.onRender(model)
        assertFalse(sync.canSave(model))
        assertNull(sync.onSaveTap(model))

        // Clearing saved text to whitespace enables saving (delete on Dart side).
        assertEquals(1, sync.onTextChanged("   ", loaded = true, saving = false))
        assertTrue(sync.canSave(model))
        val firstSave = checkNotNull(sync.onSaveTap(model))
        assertEquals(1, firstSave["viewEpoch"])
        assertEquals("   ", firstSave["text"])
        assertEquals(1, firstSave["editSeq"])
        assertEquals(1, firstSave["saveSeq"])

        // Duplicate tap while submitting is rejected.
        assertTrue(sync.submitting)
        assertFalse(sync.canSave(model))
        assertNull(sync.onSaveTap(model))
        assertNull(sync.onTextChanged("x", loaded = true, saving = false))

        // Stale ackSaveSeq keeps submitting locked.
        val stillBusy = checkNotNull(NativeReplyPrefsModel.parse(validMap("maxChars" to 10, "ackSaveSeq" to 0, "saving" to false, "text" to "   ", "savedText" to "hello")))
        sync.onRender(stillBusy)
        assertTrue(sync.submitting)

        // Matching ackSaveSeq with saving=false unlocks after failure.
        val failed = checkNotNull(NativeReplyPrefsModel.parse(validMap("maxChars" to 10, "ackSaveSeq" to 1, "saving" to false, "text" to "   ", "savedText" to "hello", "error" to "Couldn't save")))
        sync.onRender(failed)
        assertFalse(sync.submitting)
        assertTrue(sync.canSave(failed))

        // Text exceeding maxChars cannot be saved.
        assertEquals(2, sync.onTextChanged("12345678901", loaded = true, saving = false))
        assertFalse(sync.canSave(failed))
        assertNull(sync.onSaveTap(failed))
        assertNotNull(failed)
    }
}
