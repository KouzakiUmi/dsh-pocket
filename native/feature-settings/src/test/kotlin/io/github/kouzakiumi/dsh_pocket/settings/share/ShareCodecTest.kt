package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import io.github.kouzakiumi.dsh_pocket.settings.ReplyConflict
import io.github.kouzakiumi.dsh_pocket.settings.ReplyPreferences
import java.io.File
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ShareCodecTest {
    private val strings = L10n.forTag("en")

    @Test fun continueChatUsesAnEditablePromptAndSafeMarkdownFileWithoutToolOutputsOrReasoning() {
        val replay = Replay("Build / result\nnotes", java.time.Instant.parse("2026-05-02T12:00:00Z"), listOf(
            ReplayEntry("user", 0, "Hi", listOf("notes.txt"), imageCount = 1),
            ReplayEntry("reply", 1, "visual block", plain = "Summary", thinking = "private thoughts"),
            ReplayEntry("tool", 2, "private result", name = "read", summary = "file.md", status = "denied"),
            ReplayEntry("notice", 3, "ignored", noticeKind = "retry"),
            ReplayEntry("notice", 4, "stopped", noticeKind = "aborted"),
            ReplayEntry("reply", 5, "Again", interrupted = true),
        ), model = "Model", range = ReplayRange(1, 2, 3))
        val file = replay.continuation(strings)
        val text = file.bytes.decodeToString()
        assertEquals("Build result notes.md", file.name)
        assertEquals("text/markdown", file.mime)
        assertTrue(text.startsWith("# Build / result notes\n"))
        for (word in listOf("Model", strings.viewContinueRange(1, 2, 3), "notes.txt", "Summary", "file.md",
            strings.viewContinueDeclined, "stopped", strings.viewContinueInterrupted)) assertTrue(text.contains(word))
        for (word in listOf("private", "visual block", "ignored")) assertFalse(text.contains(word))
        assertTrue(runCatching { Replay("x", replay.start, replay.entries, conversation = false).continuation(strings) }.isFailure)
    }

    @Test fun openExistingWebCryptoConversationAndRejectBadTagOrForeignOrigin() {
        val fixture = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/test/share_hosted/fixtures/webcrypto_vectors.json") }.first { it.isFile }
        val row = Json.parseToJsonElement(fixture.readText()).jsonObject.getValue("vectors").jsonArray
            .map { it.jsonObject }.single { it.str("name") == "conversation" }
        val blob = Base64.getDecoder().decode(row.str("blob")!!)
        val key = row.str("key")!!
        val file = openShare(blob, key)
        assertEquals(row.str("text"), file)
        val chat = decodeShare(file, strings)
        assertEquals("修复登录重复提交", chat.title)
        assertTrue(chat.entries.any { it.type == "reply" })
        assertTrue(isShareLink("dshgo://go.chimneys.ai/c/aBc1234567#k=$key"))
        assertFalse(isShareLink("https://go.chimneys.ai@other.invalid/c/aBc1234567#k=$key"))
        blob[blob.lastIndex] = (blob.last().toInt() xor 1).toByte()
        assertTrue(runCatching { openShare(blob, key) }.isFailure)
    }

    @Test fun profileOnlyOffersSafePreferencesAndRejectsAStaleReplacement() {
        val text = "中文回答。\n\nKeep spacing. 👩🏽‍💻\n"
        val code = preferencesCode(text, "My preferences")
        val proposal = decodeShare(code, strings, parseLink("dshgo://share/profile?p=$code"))
        assertFalse(proposal.conversation)
        assertEquals(text, proposal.preferences)
        assertTrue(runCatching { preferencesCode(" <!-- dsh-app:managed -->", "test") }.isFailure)
        assertTrue(runCatching { preferencesCode("API_KEY=do-not-send-this", "test") }.isFailure)
        val before = ReplyPreferences("original", "1")
        assertTrue(runCatching { before.verify(ReplyPreferences("edited", "1")) }.exceptionOrNull() is ReplyConflict)
    }

    @Test fun snapshotSharesVisibleTextOnlyAndChecksItsChecksum() {
        val rows = listOf(
            UserChatItem(1, 10, "<dsh-note>hidden</dsh-note>Hi\nAuthorization: Bearer hidden", emptyList(), emptyList()),
            AssistantChatItem("a2", "你好 👋", "hidden", seq = 2, time = 20),
            AssistantChatItem("d3", "hidden", "", seq = 3, streaming = true),
        )
        val chat = conversation(rows, "API_KEY=hidden", strings)
        val result = decodeShare(chat.file(), strings)
        assertEquals(2, result.entries.size)
        assertFalse(result.markdown(strings).contains("hidden"))
        assertEquals("你好 👋", result.entries.last().text)
        val code = chat.code()
        val bad = code.dropLast(1) + if (code.last() == 'X') "Y" else "X"
        assertTrue(runCatching { decodeShare(bad, strings) }.isFailure)
    }
}
