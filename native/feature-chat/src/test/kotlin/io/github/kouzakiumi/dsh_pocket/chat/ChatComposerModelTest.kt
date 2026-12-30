package io.github.kouzakiumi.dsh_pocket.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatComposerModelTest {
    @Test fun attachmentGridUsesTheOriginalWidthAndScaledLabelThresholds() {
        assertEquals(4, plusGridColumns(288f, 14f))
        assertEquals(3, plusGridColumns(288f, 17.5f))
        assertEquals(4, plusGridColumns(340f, 17.5f))
        assertEquals(2, plusGridColumns(640f, 24f))
        assertEquals(2, plusGridColumns(152f, 14f))
        assertEquals(1, plusGridColumns(55f, 14f))
    }

    private val ready = ChatComposerStatus()
    private val running = ready.copy(running = true)
    private val noVoice = ComposerVoiceState.Unavailable

    private fun controls(
        status: ChatComposerStatus = ready,
        blank: Boolean = false,
        attachments: Boolean = false,
        voice: ComposerVoiceState = noVoice,
    ) = composerControls(status, blank, attachments, voice)

    @Test fun sendNeedsADraftOrAttachment() {
        assertTrue(controls().enabled)
        assertFalse(controls(blank = true).enabled)
        assertTrue(controls(blank = true, attachments = true).enabled)
    }

    @Test fun sendIsBlockedUntilTheSessionAllowsIt() {
        for (status in listOf(
            ready.copy(connected = false),
            ready.copy(sessionReady = false),
            ready.copy(sendAllowed = false),
            ready.copy(busy = true),
        )) {
            assertFalse(status.toString(), controls(status).enabled)
        }
    }

    @Test fun runningShowsStopOnlyWithoutADraft() {
        assertEquals(ComposerKeyMode.StopRun, controls(running, blank = true).mode)
        assertEquals(ComposerKeyMode.Send, controls(running).mode)
        assertEquals(ComposerKeyMode.StopRun, controls(running.copy(sendAllowed = false)).mode)
        val stopping = controls(running.copy(stopping = true), blank = true)
        assertTrue(stopping.busy)
        assertFalse(stopping.enabled)
        assertTrue(controls(running.copy(waiting = true), blank = true).quiet)
        val cleared = controls(running.copy(busy = true), blank = true)
        assertEquals(ComposerKeyMode.StopRun, cleared.mode)
        assertFalse(cleared.enabled || cleared.busy || cleared.readOnly)
        assertTrue(controls(running.copy(busy = true)).busy)
    }

    @Test fun emptySendIsQuiet() {
        val controls = controls(ready.copy(sendWhenEmpty = true), blank = true)
        assertTrue(controls.enabled && controls.emptySend && controls.quiet)
    }

    @Test fun voiceModes() {
        assertEquals(ComposerKeyMode.Mic, controls(blank = true, voice = ComposerVoiceState.Idle).mode)
        assertEquals(ComposerKeyMode.Send, controls(voice = ComposerVoiceState.Idle).mode)
        val starting = controls(blank = true, voice = ComposerVoiceState.Starting)
        assertTrue(starting.busy && starting.readOnly)
        val listening = controls(voice = ComposerVoiceState.Listening)
        assertEquals(ComposerKeyMode.StopVoice, listening.mode)
        assertTrue(listening.enabled && listening.readOnly && listening.dictating)
        assertFalse(controls(voice = ComposerVoiceState.Transcribing).enabled)
    }

    @Test fun localFullscreenEditingStaysSeparateFromSendingAndDictation() {
        assertTrue(ready.copy(connected = false).canExpandDraft(noVoice))
        assertTrue(running.canExpandDraft(ComposerVoiceState.Idle))
        assertFalse(ready.copy(sendAllowed = false).canExpandDraft(noVoice))
        assertFalse(ready.copy(busy = true).canExpandDraft(noVoice))
        val keys = ComposerKeyHandler()
        for (voice in listOf(ComposerVoiceState.Starting, ComposerVoiceState.Listening, ComposerVoiceState.Transcribing)) {
            assertFalse(ready.canExpandDraft(voice))
            assertEquals(ComposerKeyAction.Consume, keys.handle(enter(ctrl = true), ready, false, false, voice))
        }
    }

    @Test fun changingCandidateBarHeightDoesNotFoldTheModelPicker() {
        val keyboard = ComposerKeyboard()
        assertFalse(keyboard.update(0))
        assertFalse(keyboard.update(420))
        assertFalse(keyboard.update(330))
        assertFalse(keyboard.update(210))
        assertTrue(keyboard.update(160))
        assertTrue(keyboard.update(0))
        assertFalse(keyboard.update(320))
    }

    @Test fun hintPriority() {
        assertEquals(ComposerHint.Disconnected, composerHint(ready.copy(connected = false), noVoice, true))
        assertEquals(ComposerHint.Synchronizing, composerHint(ready.copy(sessionReady = false), noVoice, true))
        assertEquals(ComposerHint.Waiting, composerHint(running, noVoice, true))
        assertEquals(ComposerHint.Running, composerHint(running, noVoice, false))
        assertEquals(ComposerHint.Idle, composerHint(running.copy(waiting = true), noVoice, false))
        assertEquals(ComposerHint.Listening, composerHint(ready, ComposerVoiceState.Listening, false))
    }

    private fun ComposerKeyHandler.press(
        press: ComposerKeyPress,
        status: ChatComposerStatus = ready,
        blank: Boolean = false,
    ) = handle(press, status, blank, false, noVoice)

    private fun enter(
        composing: Boolean = false,
        ctrl: Boolean = false,
        shift: Boolean = false,
        soft: Boolean = false,
        repeat: Boolean = false,
    ) = ComposerKeyPress(
        ComposerKey.Enter,
        timeMillis = 0,
        repeat = repeat,
        composing = composing,
        ctrlOrMeta = ctrl,
        shift = shift,
        softKeyboard = soft,
    )

    @Test fun enterSends() {
        val keys = ComposerKeyHandler()
        val enterSends = ready.copy(hardwareEnterSends = true)
        assertEquals(ComposerKeyAction.Pass, keys.press(enter()))
        assertEquals(ComposerKeyAction.Send, keys.press(enter(ctrl = true)))
        assertEquals(ComposerKeyAction.Send, keys.press(enter(), enterSends))
        assertEquals(ComposerKeyAction.Pass, keys.press(enter(shift = true), enterSends))
        assertEquals(ComposerKeyAction.Pass, keys.press(enter(soft = true), enterSends))
        assertEquals(ComposerKeyAction.Pass, keys.press(enter(composing = true, ctrl = true), enterSends))
        assertEquals(ComposerKeyAction.Consume, keys.press(enter(repeat = true), enterSends))
        assertEquals(ComposerKeyAction.Consume, keys.press(enter(), enterSends, blank = true))
        assertEquals(
            ComposerKeyAction.Consume,
            keys.press(enter(), enterSends.copy(sessionReady = false)),
        )
    }

    @Test fun twoEscapesStopTheTurn() {
        val keys = ComposerKeyHandler()
        fun escape(at: Long) = ComposerKeyPress(ComposerKey.Escape, at)
        assertEquals(ComposerKeyAction.Pass, keys.press(escape(0)))
        assertEquals(ComposerKeyAction.Consume, keys.press(escape(1_000), running))
        assertEquals(ComposerKeyAction.Consume, keys.press(escape(1_600), running))
        assertEquals(ComposerKeyAction.Stop, keys.press(escape(2_000), running))
        assertEquals(ComposerKeyAction.Consume, keys.press(escape(3_000), running))
        keys.press(ComposerKeyPress(ComposerKey.Other, 3_100), running)
        assertEquals(ComposerKeyAction.Consume, keys.press(escape(3_200), running))
    }

    @Test fun slash() {
        assertNull(slashQuery(""))
        assertNull(slashQuery("a /b"))
        assertEquals("mo", slashQuery("  /mo"))
        assertEquals(SlashCompletion("/model ", 7), slashCompletion("/mo", "model"))
        assertEquals(SlashCompletion("  /model fast", 9), slashCompletion("  /mo fast", "model"))
        assertEquals(SlashCompletion("/model ", 7), slashCompletion("", "model"))
    }

    @Test fun lineBudget() {
        assertEquals(6, composerMaxLines(2_000f, 40f))
        assertEquals(3, composerMaxLines(300f, 40f))
        assertEquals(2, composerMaxLines(50f, 40f))
        assertEquals(2, composerMaxLines(0f, 40f))
    }
}
