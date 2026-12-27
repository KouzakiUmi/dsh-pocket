package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatConnecting
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatReconnecting
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonWaitingAnswer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateChatSynchronizing
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateEngineAuthFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateEngineDisconnected
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAnswerHint
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestion
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatScreenStateTest {
    @Test fun compactChromeOnlyFoldsDuringTypingAndOnlyNarrowTallPanesOfferTheFooter() {
        assertEquals(ChatViewport(true, false), chatViewport(false, 479, true))
        assertEquals(ChatViewport(false, false), chatViewport(true, 479, false))
        assertEquals(ChatViewport(false, true), chatViewport(true, 480, true))
        assertEquals(ChatViewport(false, false), chatViewport(false, 480, false))
    }

    private val en = L10n.of(L10nLocale.En)

    private fun pending(sessionId: String, eventId: String, event: HostEvent): PendingHostRequest {
        val ctor = PendingHostRequest::class.java.getDeclaredConstructor(
            String::class.java,
            String::class.java,
            HostEvent::class.java,
        )
        ctor.isAccessible = true
        return ctor.newInstance(sessionId, eventId, event)
    }

    private fun approval(eventId: String = "ap-1") = pending(
        "s1",
        eventId,
        ApprovalRequestedEvent(
            ApprovalRequest(
                eventId = eventId,
                sessionId = "s1",
                toolName = "bash",
                reason = "check",
                raw = JSONObject(),
            ),
        ),
    )

    private fun question(eventId: String = "q-1") = pending(
        "s1",
        eventId,
        UserQuestionRequestedEvent(
            UserQuestionRequest(
                eventId = eventId,
                sessionId = "s1",
                questions = listOf(UserQuestion(id = "q1", header = "H", question = "Pick", options = emptyList(), multiSelect = false)),
                raw = JSONObject(),
            ),
        ),
    )

    @Test
    fun buildChatTimelineLabelsCoversEveryToolStatusAndLocale() {
        for (locale in L10nLocale.entries) {
            val labels = buildChatTimelineLabels(L10n.of(locale))
            assertTrue(labels.fullText.isNotBlank())
            assertTrue(labels.close.isNotBlank())
            assertTrue(labels.markdown.copy.isNotBlank())
            assertTrue(labels.markdown.wrap.isNotBlank())
            assertTrue(labels.markdown.unwrap.isNotBlank())
            assertTrue(MarkdownAlertKind.entries.all { labels.markdown.alertTitle(it).isNotBlank() })
            assertTrue(labels.fork.isNotBlank())
            assertTrue(labels.edit.isNotBlank())
            assertTrue(labels.quote.isNotBlank())
            assertTrue(labels.thinking.isNotBlank())
            assertTrue(labels.tool.isNotBlank())
            assertTrue(labels.notice.isNotBlank())
            assertTrue(labels.process.isNotBlank())
            assertTrue(labels.changedFiles.isNotBlank())
            assertTrue(labels.created.isNotBlank())
            assertTrue(labels.modified.isNotBlank())
            assertTrue(labels.deleted.isNotBlank())
            assertTrue(labels.image.isNotBlank())
            assertTrue(labels.file.isNotBlank())
            assertTrue(labels.attachment.isNotBlank())
            assertTrue(labels.streaming.isNotBlank())
            assertTrue(labels.expand.isNotBlank())
            assertTrue(labels.collapse.isNotBlank())
            for (status in ToolStatus.entries) {
                val text = labels.toolStatus[status]
                assertNotNull("missing label for $status in $locale", text)
                assertTrue("blank label for $status in $locale", text!!.isNotBlank())
            }
        }
    }

    @Test
    fun bannerPriorityPrefersExplicitErrorOverConnectionAndSync() {
        assertNull(chatScreenBanner(ChatScreenState(), en))

        val syncing = chatScreenBanner(ChatScreenState(sessionReady = false), en)
        assertEquals(en.stateChatSynchronizing, syncing?.message)
        assertEquals(ChatBannerTone.Info, syncing?.tone)
        assertTrue(syncing?.showProgress == true)

        val connecting = chatScreenBanner(
            ChatScreenState(connection = ChatConnectionState.Connecting, sessionReady = false),
            en,
        )
        assertEquals(en.chatConnecting, connecting?.message)
        assertTrue(connecting?.showProgress == true)

        val reconnecting = chatScreenBanner(
            ChatScreenState(connection = ChatConnectionState.Reconnecting),
            en,
        )
        assertEquals(en.chatReconnecting, reconnecting?.message)
        assertTrue(reconnecting?.showProgress == true)

        val disconnected = chatScreenBanner(
            ChatScreenState(connection = ChatConnectionState.Disconnected),
            en,
        )
        assertEquals(en.stateEngineDisconnected, disconnected?.message)
        assertEquals(ChatBannerTone.Warning, disconnected?.tone)
        assertEquals(ChatBannerAction.Reconnect, disconnected?.action)

        val failed = chatScreenBanner(
            ChatScreenState(connection = ChatConnectionState.Disconnected, statusError = "Send failed"),
            en,
        )
        assertEquals("Send failed", failed?.message)
        assertEquals(ChatBannerTone.Error, failed?.tone)
        assertEquals(ChatBannerAction.Retry, failed?.action)
        assertTrue(failed?.dismissible == true)
    }

    @Test
    fun signInRequiredOverridesAnOldFailureAndDisablesWrites() {
        val state = ChatScreenState(
            connection = ChatConnectionState.SignInRequired,
            statusError = "Old send failed",
        )
        val banner = checkNotNull(chatScreenBanner(state, en))
        assertEquals(en.stateEngineAuthFailed, banner.message)
        assertEquals(ChatBannerTone.Error, banner.tone)
        assertEquals(ChatBannerAction.SignIn, banner.action)
        assertFalse(banner.dismissible)
        assertFalse(state.canRespondRequests)
        assertNull(chatDraftSubmission(state, "draft", null))
    }

    @Test
    fun pendingHintAndRequestEnablementReflectState() {
        assertNull(chatPendingHint(emptyList(), en))
        val single = question()
        val answering = ChatScreenState(pendingRequests = listOf(single))
        assertTrue(answering.composerQuestion() === single)
        assertEquals(en.chatAnswerHint, chatPendingHint(listOf(single), en, answering = true))
        assertEquals(en.commonWaitingAnswer, chatPendingHint(listOf(single), en))
        assertNull(chatPendingHint(listOf(approval()), en))
        assertNull(chatPendingHint(listOf(single, approval()), en))
        assertNull(answering.composerQuestion("quoted passage"))
        assertNull(answering.copy(attachments = listOf(ChatComposerAttachment("id", "file"))).composerQuestion())
        assertNull(answering.copy(generatingMedia = true).composerQuestion())
        assertNull(answering.copy(requestsEnabled = false).composerQuestion())
        assertNull(answering.copy(pendingRequests = listOf(single, approval())).composerQuestion())
        assertNull(answering.copy(pendingRequests = listOf(single, question("second"))).composerQuestion())

        val ready = ChatScreenState(pendingRequests = listOf(approval()))
        assertTrue(ready.canRespondRequests)
        assertTrue(ready.composerStatus().waiting)

        assertFalse(ready.copy(connection = ChatConnectionState.Disconnected).canRespondRequests)
        assertFalse(ready.copy(sessionReady = false).canRespondRequests)
        assertFalse(ready.copy(busy = true).canRespondRequests)
        assertFalse(ready.copy(requestsEnabled = false).canRespondRequests)
    }

    @Test
    fun draftSubmissionRespectsReadinessAndDoesNotDropQuote() {
        val state = ChatScreenState()
        assertNull(chatDraftSubmission(state, "   ", null))
        assertNull(chatDraftSubmission(state.copy(connection = ChatConnectionState.Disconnected), "hi", null))
        assertNull(chatDraftSubmission(state.copy(sessionReady = false), "hi", null))
        assertNull(chatDraftSubmission(state.copy(sendAllowed = false), "hi", null))
        assertNull(chatDraftSubmission(state.copy(busy = true), "hi", null))

        val submitted = chatDraftSubmission(state, "hello", "quoted line")
        assertEquals(ChatDraftSubmission(text = "hello", quote = "quoted line"), submitted)

        val blankQuote = chatDraftSubmission(state, "hello", "   ")
        assertEquals(ChatDraftSubmission(text = "hello", quote = null), blankQuote)

        val continued = chatDraftSubmission(state.copy(sendWhenEmpty = true), "", null)
        assertEquals(ChatDraftSubmission(text = "", quote = null), continued)

        val withAttachment = chatDraftSubmission(
            state.copy(attachments = listOf(ChatComposerAttachment(id = "a1", name = "shot.png"))),
            "",
            null,
        )
        assertEquals(1, withAttachment?.attachments?.size)
    }

    @Test
    fun draftAndQuoteClearOnlyWhenAcceptedTokenAdvancesAndContentUnchanged() {
        assertFalse(shouldClearDraftAfterAccept(0, 0, "hello", "hello"))
        assertFalse(shouldClearDraftAfterAccept(0, 1, "hello", null))
        assertFalse(shouldClearDraftAfterAccept(0, 1, "hello edited", "hello"))
        assertTrue(shouldClearDraftAfterAccept(0, 1, "hello", "hello"))

        assertFalse(shouldClearQuoteAfterAccept(0, 0, "q1", "q1"))
        assertFalse(shouldClearQuoteAfterAccept(0, 1, "q1", null))
        assertFalse(shouldClearQuoteAfterAccept(0, 1, "q2", "q1"))
        assertTrue(shouldClearQuoteAfterAccept(0, 1, "q1", "q1"))
    }
}
