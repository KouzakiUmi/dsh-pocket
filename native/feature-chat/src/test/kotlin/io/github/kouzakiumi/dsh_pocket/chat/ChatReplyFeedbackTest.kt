package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.design.DshBeat
import org.junit.Assert.*
import org.junit.Test

class ChatReplyFeedbackTest {
    @Test fun splitFencesAndParagraphsCountOnceAndReplacedHistoryDoesNotBuzz() {
        val stream = StreamTexture()
        assertNull(stream.next("history"))
        assertEquals(DshBeat.Stream, stream.next("history\n##"))
        assertEquals(DshBeat.StreamBreak, stream.next("history\n## Heading"))
        assertNull(stream.next("history\n## Heading"))
        assertNull(stream.next("other\n``"))
        assertEquals(DshBeat.StreamBreak, stream.next("other\n````"))
        assertEquals(DshBeat.StreamCode, stream.next("other\n````\n\ncode"))
        assertEquals(DshBeat.StreamBreak, stream.next("other\n````\n\ncode\n```"))
        assertNull(stream.next(null))
        assertNull(stream.next("restored"))
        assertEquals(DshBeat.StreamBreak, stream.next("restored\n\nnext"))
    }

    @Test fun failedToolsTakePriorityAndOnlyLongSuccessfulTurnsChime() {
        assertNull(ToolBeats(3, 2, 1).after(null))
        assertEquals(DshBeat.ToolFail, ToolBeats(3, 2, 1).after(ToolBeats(1, 0, 0)))
        assertEquals(DshBeat.Settle, endBeat("completed", 9999))
        assertEquals(DshBeat.Success, endBeat("max-tokens", 10000))
        assertEquals(DshBeat.Error, endBeat("error", 10))
        assertNull(endBeat("aborted", 50000))
    }
}
