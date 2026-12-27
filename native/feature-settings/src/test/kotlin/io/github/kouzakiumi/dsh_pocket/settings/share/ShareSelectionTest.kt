package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ShareSelectionTest {
    private val strings = L10n.forTag("en")
    private val token = "shareOnlyCredential1234567890"

    @Test fun replySummaryIsRedactedForHumansWhileReplayRetainsItsCardStructure() {
        val body = "~~~dsh-ui\n" + """{"type":"text","text":"Bearer $token"}""" + "\n~~~"
        val row = shareSource(listOf(AssistantChatItem("a2", body, "", seq = 2)), "test", strings)
            .entries.single()
        assertTrue("~~~dsh-ui" in row.text)
        val plain = checkNotNull(row.plain)
        assertTrue(plain.startsWith("[View] Text:"))
        assertFalse("dsh-ui" in plain)
        assertFalse(token in plain || token in row.text)
        assertNull(shareSource(listOf(AssistantChatItem("a3", "hello", "", seq = 3)), "test", strings)
            .entries.single().plain)
    }

    @Test fun flutterGalleryAndCaptureThresholds() {
        assertEquals(1200, decodeBound(0))
        assertEquals(1200, decodeBound(8))
        assertEquals(1131, decodeBound(9))
        assertEquals(600, decodeBound(32))
        assertEquals(300, decodeBound(128))
        assertEquals(3, pixelRatio(2000))
        assertEquals(2, pixelRatio(2001))
    }

    private fun source(scheme: String = "Bearer"): Replay {
        val command = "curl -H \"Authorization: $scheme $token\" https://example.invalid/api"
        val refs = listOf(ImageAttachment("local-attachment-id", "image/png"))
        return shareSource(listOf(
            UserChatItem(1, 1000, "first question", emptyList(), emptyList()),
            AssistantChatItem("a2", "first answer", "earlier", seq = 2, time = 1200, turn = 1),
            UserChatItem(3, 2000, "last question", refs, emptyList()),
            ToolChatItem("call", "bash", buildJsonObject {
                put("command", command)
                put("timeout", 30)
                put("api_key", token)
            }.toString(), ToolStatus.SUCCEEDED, seq = 4, resultParts = listOf(TextPart("Authorization: $scheme $token"))),
            AssistantChatItem("a5", "last answer", "thought", seq = 5, time = 3100, model = "model", turn = 2),
            AssistantChatItem("a6", "draft", "secret", seq = 6, streaming = true),
        ), "Session", strings, listOf(
            SessionTraceEvent(SessionTraceEvent.Kind.Call, 4, 2200, 2, callId = "call"),
            SessionTraceEvent(SessionTraceEvent.Kind.Result, 5, 2300, 2, callId = "call", callSeq = 4),
            SessionTraceEvent(SessionTraceEvent.Kind.Reply, 5, 3100, 2, firstToken = 2800),
        ))
    }

    @Test fun selectedReplyCarriesOnlyItsQuestionWorkAndTiming() {
        val source = source()
        val pair = source.initialMessages(null)
        assertEquals(setOf("u3", "a5"), pair)
        assertTrue(source.initialMessages("gone").isEmpty())
        val selected = source.selectMessages(pair, SharePrivacy())
        val decoded = decodeShare(selected.file(), strings)
        assertEquals(ReplayRange(2, 2, 2), decoded.range)
        assertEquals("model", decoded.model)
        assertEquals(listOf("user", "tool", "reply"), decoded.entries.map { it.type })
        assertEquals(listOf(0L, 200L, 800L), decoded.entries.map { it.time })
        assertEquals(100L, decoded.entries[1].duration)
        assertEquals(300L, decoded.entries.last().duration)
        assertEquals("thought", decoded.entries.last().thinking)
        assertEquals(5, source.selectMessages(null, SharePrivacy()).entries.size)
        assertEquals("user", source.selectMessages(setOf("u3"), SharePrivacy()).entries.single().type)
        val minimal = source.selectMessages(pair, SharePrivacy(false, false, false))
        assertEquals(0, minimal.entries.first().imageCount)
        assertTrue(minimal.entries.first().references.isEmpty())
        assertNull(decodeShare(minimal.code(), strings).entries.last().thinking)
        assertEquals(listOf("user", "reply"), minimal.entries.map { it.type })
    }

    @Test fun toolHeadersAreMaskedBeforeSerializationIncludingNestedArguments() {
        for (scheme in listOf("Basic", "Bearer")) {
            val replay = source(scheme).selectMessages(null, SharePrivacy())
            val tool = decodeShare(replay.code(), strings).entries.single { it.type == "tool" }
            assertTrue(tool.arguments?.str("command").orEmpty().contains("Authorization: $scheme ••••••"))
            assertEquals(JsonPrimitive(30), tool.arguments?.get("timeout"))
            assertFalse(tool.arguments.toString().contains(token))
            assertFalse(tool.text.contains(token))
            assertEquals("Authorization: $scheme ••••••", tool.result)
        }
    }

    @Test fun useOnlySelectedPicturesOnceAndRefuseRetiredRegistration() = runBlocking {
        val replay = source().selectMessages(null, SharePrivacy())
        val cache = ShareAttachments()
        var loads = 0
        val bytes = byteArrayOf(0x89.toByte(), 80, 78, 71, 13, 10, 26, 10)
        suspend fun prepare(active: Boolean) = cache.prepare(replay, { active }, {
            loads++
            assertEquals("local-attachment-id", it.attachmentId)
            bytes
        }, { it })
        assertTrue(runCatching { prepare(false) }.isFailure)
        assertEquals(0, loads)
        val file = prepare(true).file()
        assertFalse(file.contains("local-attachment-id"))
        assertArrayEquals(bytes, decodeShare(file, strings).entries.flatMap { it.pictures }.single())
        prepare(true)
        assertEquals(1, loads)
        assertTrue(runCatching { prepare(false) }.isFailure)
    }
}
