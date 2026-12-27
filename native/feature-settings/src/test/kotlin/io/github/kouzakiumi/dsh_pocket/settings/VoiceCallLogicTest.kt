package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import org.junit.Assert.*
import org.junit.Test

class VoiceCallLogicTest {
    @Test fun readingEvidenceIsPerReplyAndNeverIncludesSpokenTextOrEndpoint() {
        val observations = mutableListOf<Pair<String, String>>()
        val report = VoiceReadEvidence { stage, backend -> observations += stage to backend }
        report.failed() // No request was made before authorization.
        assertTrue(observations.isEmpty())
        repeat(3) {
            report.requested(true)
            report.opening()
            report.started()
        }
        report.failed()
        report.failed()
        assertEquals(listOf("synthesis_requested", "playback_opening", "playback_started", "failed")
            .map { it to "deepseek" }, observations)
        observations.clear()
        val other = VoiceReadEvidence { stage, backend -> observations += stage to backend }
        other.requested(false)
        other.opening()
        other.failed()
        other.started() // Late TTS callback.
        assertEquals(listOf("synthesis_requested" to "unknown", "failed" to "unknown"), observations)
        assertEquals(listOf("HungUp", "Permission", "Microphone", "NoRecognizer", "Background", "Failed"),
            CallEnd.entries.map { it.name })
    }

    private val en = L10n.of(L10nLocale.En)
    private fun reply(key: String, text: String, live: Boolean = false) =
        AssistantChatItem(key, text, "", streaming = live)

    @Test fun settingsMatchTheSavedCallAndDefaultToTheOriginalGlassLight() {
        assertEquals(CallChoices(), CallChoices.parse(null))
        assertEquals(CallChoices(), CallChoices.parse("invalid"))
        val raw = """{"speaker":false,"cue":false,"background":false,"pause":"patient","visual":"ring",
            "spoken":false,"bargeIn":false,"showInChatHeader":true,"backdrop":"image","image":"saved"}"""
        val choices = CallChoices.parse(raw)
        assertFalse(choices.bargeIn || choices.spoken || choices.speaker || choices.background || choices.cue)
        assertEquals("ring", choices.visual)
        assertEquals("image", choices.backdrop)
        assertEquals("saved", choices.image)
        assertTrue(choices.showInChatHeader)
        assertEquals(2600L, choices.confirmMs)
        assertEquals(2000L, CallChoices().confirmMs)
        assertEquals(1600L, choices.copy(pause = "quick").confirmMs)
    }

    @Test fun agreementStopsAndRealQuestionsAreDistinctOnlyDuringOverlap() {
        for (sound in listOf("嗯嗯、好的", "对对对", "ok okay", "Yep... I see", "Got it", "?!")) {
            assertEquals(sound, OverWords.Agreement, overWords(sound))
        }
        for (sound in listOf("停。", "别说了", "等等", "hold on!", "STOP")) {
            assertEquals(sound, OverWords.Stop, overWords(sound))
        }
        for (speech in listOf("嗯，我想问", "stopwatch", "OK go", "等一下吃什么", "42")) {
            assertEquals(speech, OverWords.Speech, overWords(speech))
        }
    }

    @Test fun onlyTheFirstUserTurnGetsTheHintAndOnlyTheAudibleTailGoesInTheNextNote() {
        assertEquals("<dsh-note>" + en.speechCallHint + "</dsh-note>\nHello", callPrompt(en, "Hello", true, null))
        assertEquals("again", callPrompt(en, "again", false, null))
        val early = callPrompt(en, "now", false, "")
        assertTrue(early.contains(en.speechCallCutEarly))
        val tail = callPrompt(en, "next", false, "ignored " + "x".repeat(22) + "</dsh-note>")
        assertFalse(tail.contains("ignored"))
        assertTrue(tail.contains("<\\/dsh-note>"))
        assertTrue(tail.endsWith("</dsh-note>\nnext"))
    }

    @Test fun aSystemRecognizerCannotBeAskedToTranscribeAnExistingCallRecording() {
        assertEquals(listOf("deepseek", "engine"), callRecognizerOrder("system"))
        assertEquals(callRecognizerOrder("system"), callRecognizerOrder("auto"))
        assertEquals(listOf("engine", "deepseek"), callRecognizerOrder("engine"))
        assertEquals(listOf("cloud", "deepseek", "engine"), callRecognizerOrder("cloud"))
        assertTrue(callRecognizerOrder("unknown").isEmpty())
    }

    @Test fun onlyNewStepsAreSpokenAndFinalCorrectionsReplaceDrafts() {
        val history = listOf(reply("old", "never read"))
        val tracker = CallReplyTracker(history, false)
        assertEquals("", tracker.update(history, false))
        assertFalse(tracker.done)
        val steps = history + reply("a", "Checking.")
        assertEquals("Checking.\nwrong", tracker.update(steps + reply("b", "wrong", true), true))
        assertTrue(tracker.sawRunning)
        assertEquals("Checking.\nok", tracker.update(steps + reply("b", "ok"), false))
        assertTrue(tracker.done)
        val empty = CallReplyTracker(history, true)
        assertEquals("wrong", empty.update(history + reply("d", "wrong", true), true))
        assertEquals("", empty.update(history, false))
        assertTrue(empty.done)
    }

    @Test fun sentencesStayInOrderAndFencedCodeNeverEntersIncrementalTts() {
        assertEquals("", speakableReply("part", false))
        assertEquals("One.", speakableReply("One. two", false))
        assertEquals("One. two", speakableReply("One. two", true))
        val fenced = "Hi。\n" + "~~~\nprivate.\n"
        assertEquals("Hi。", speakableReply(fenced, false))
        assertEquals("Hi。\nEnd!", speakableReply(fenced + "~~~\nEnd!", true))
        assertFalse(speakableReply("Hi sk-abcdefghijk.", true).contains("abcdefghijk"))
    }
}
