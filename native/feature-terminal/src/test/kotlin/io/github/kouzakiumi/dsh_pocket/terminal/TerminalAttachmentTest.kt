package io.github.kouzakiumi.dsh_pocket.terminal

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalAttachmentTest {
    private val sent = mutableListOf<JsonObject>()

    private fun attachment(environment: TerminalEnvironment = TerminalEnvironment()) =
        TerminalAttachment(environment) { sent.add(it) }

    private fun TerminalAttachment.frame(text: String) = accept(Json.parseToJsonElement(text))

    private fun snapshot(writable: Boolean = true, window: Int = 1_000_000) =
        """{"type":"snapshot","sequence":4,"screen":"","writable":$writable,
            "info":{"id":"t","cols":80,"rows":24},"inputWindow":{"maxBytes":$window}}"""

    private fun data() = sent.map { it.text("data") }

    @Test fun nothingIsWrittenBeforeTheSnapshotOrWithoutControl() {
        val attachment = attachment()
        assertFalse(attachment.write("x"))
        attachment.frame(snapshot(writable = false))
        assertFalse(attachment.write("x"))
        assertTrue(sent.isEmpty())
    }

    @Test fun framesMustArriveInOrder() {
        assertThrows(TerminalStreamException::class.java) {
            attachment().frame("""{"type":"output","sequence":1,"data":""}""")
        }
        val attachment = attachment()
        attachment.frame(snapshot())
        attachment.frame("""{"type":"output","sequence":5,"data":"a"}""")
        assertThrows(TerminalStreamException::class.java) {
            attachment.frame("""{"type":"output","sequence":7,"data":"b"}""")
        }
        assertFalse(attachment.writable)
    }

    @Test fun aRefusalStopsInputAndDropsWhatWaited() {
        val attachment = attachment()
        // A window of one command: the rest waits for its acknowledgement.
        attachment.frame(snapshot(window = 60))
        assertTrue(attachment.write("first"))
        assertTrue(attachment.write("second"))
        assertEquals(listOf("first"), data())
        attachment.frame("""{"type":"ack","sequence":1,"refusal":"read-only"}""")
        assertFalse(attachment.writable)
        assertEquals(listOf("first"), data())
    }

    @Test fun acknowledgementsReleaseTheWindowAndMustMatch() {
        val attachment = attachment()
        attachment.frame(snapshot(window = 60))
        attachment.write("first")
        attachment.write("second")
        attachment.frame("""{"type":"ack","sequence":1}""")
        assertEquals(listOf("first", "second"), data())
        assertThrows(TerminalStreamException::class.java) { attachment.frame("""{"type":"ack","sequence":9}""") }
    }

    @Test fun aNewAttachmentNeverReplaysInput() {
        val old = attachment()
        old.frame(snapshot())
        old.write("rm file\r")
        old.close()
        sent.clear()
        attachment().frame(snapshot())
        assertTrue(sent.isEmpty())
    }

    @Test fun largePastesSplitBetweenCodePoints() {
        val attachment = attachment(TerminalEnvironment(maxInputBytes = 7))
        attachment.frame(snapshot())
        attachment.write("中中中ab")
        assertEquals(listOf("中中", "中ab"), data())
        assertEquals(listOf(1L, 2L), sent.map { it.long("sequence") })
    }

    @Test fun sizeIsClampedAndOnlySentWhenItChanges() {
        val attachment = attachment(TerminalEnvironment(maxCols = 100))
        attachment.frame(snapshot())
        assertFalse(attachment.resize(80, 24))
        assertTrue(attachment.resize(500, 30))
        assertFalse(attachment.resize(500, 30))
        assertEquals(100 to 30, sent.single().int("cols") to sent.single().int("rows"))
    }

    @Test fun losingControlDiscardsQueuedCommandsEvenIfTheSameStreamRegainsControl() {
        val attachment = attachment()
        attachment.frame(snapshot(window = 64))
        attachment.write("in flight")
        attachment.write("stale")
        attachment.resize(60, 20)
        attachment.frame("""{"type":"state","info":{"id":"t"},"writable":false}""")
        attachment.frame("""{"type":"state","info":{"id":"t"},"writable":true}""")
        attachment.frame("""{"type":"ack","sequence":1}""")
        assertTrue(attachment.write("fresh"))
        assertEquals(listOf("in flight", "fresh"), data())
        assertEquals(listOf(1L, 2L), sent.map { it.long("sequence") })
    }

    @Test fun tinyUtf8BudgetsNeverSendAPrefixOrSplitASurrogatePair() {
        for ((limit, text) in listOf(1 to "Aé", 2 to "é中", 3 to "abc🙂", 4 to "ok\uD800")) {
            val attachment = attachment(TerminalEnvironment(maxInputBytes = limit))
            attachment.frame(snapshot())
            val error = assertThrows(TerminalStreamException::class.java) { attachment.write(text) }
            assertEquals("inputFull", error.issue)
            assertTrue(sent.isEmpty())
        }
        val attachment = attachment(TerminalEnvironment(maxInputBytes = 4))
        attachment.frame(snapshot())
        assertTrue(attachment.write("a中🙂éé"))
        assertEquals(listOf("a中", "🙂", "éé"), data())
    }

    @Test fun unrelatedSnapshotsAndStatusUpdatesCannotGrantControl() {
        val wrong = TerminalAttachment(TerminalEnvironment(), "other") { sent.add(it) }
        assertThrows(TerminalStreamException::class.java) { wrong.frame(snapshot()) }
        val attached = attachment()
        attached.frame(snapshot(writable = false))
        assertThrows(TerminalStreamException::class.java) {
            attached.frame("""{"type":"state","info":{"id":"other"},"writable":true}""")
        }
        assertFalse(attached.write("x"))
        assertTrue(sent.isEmpty())
    }
}
