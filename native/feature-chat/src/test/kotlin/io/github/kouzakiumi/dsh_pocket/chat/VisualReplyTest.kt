package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiReplyChoice
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class VisualReplyTest {
    @Test fun pluginVisualOnlyAcceptsStaticLeavesWithoutChatSideEffects() {
        fun part(raw: String) = pluginVisual(Json.parseToJsonElement(raw).jsonObject)
        assertTrue(part("""{"type":"chart","kind":"line","categories":["A","B"],"series":[{"values":[1,2]}]}""")
            is ReplyPart.Chart)
        assertTrue(part("""{"type":"steps","items":["one","two"]}""") is ReplyPart.Rows)
        assertNull(part("""{"type":"confirm","id":"send"}"""))
        assertNull(part("""{"type":"stack","children":[{"type":"confirm","id":"send"}]}"""))
        assertNull(part("""{"type":"options","options":["send"]}"""))
    }

    @Test fun guestExampleUsesTheClosedMarkdownFenceAndUnsupportedCardsRemainCode() {
        // Same fixed card as the Android guest instructions.
        val json = """{"type":"stack","title":"近 4 个月支出","children":[{"type":"metric","label":"月均","value":"¥4,180"},{"type":"chart","kind":"bar","categories":["5月","6月","7月","8月"],"series":[{"values":[3800,4100,4520,4300]}],"unit":"元"}]}"""
        val block = ChatMarkdownParser.parse("~~~dsh-ui\n$json\n~~~").blocks.single() as MarkdownBlock.CodeBlock
        val group = requireNotNull(parseVisualReply(block)).body as ReplyPart.Group
        assertEquals("¥4,180", (group.items.first() as ReplyPart.Metric).value)
        assertEquals(4520.0, (group.items.last() as ReplyPart.Chart).series.single().values[2], 0.0)
        assertNull(parseVisualReply(block.copy(closed = false)))
        assertNull(parseVisualReply(block.copy(language = "json")))
        assertNull(parseVisualReply(block.copy(code = json.replace("4520,", ""))))
        assertNull(parseVisualReply(block.copy(code = json + " ".repeat(16_384))))
        assertNull(parseVisualReply(block.copy(code = """{"type":"options","options":[{"label":"A","action":"run"}]}""")))
    }

    @Test fun visibleAnswerOnlyAppendsToAnEditableDraftForTheCurrentReply() {
        val block = MarkdownBlock.CodeBlock("dsh-ui",
            """{"type":"options","title":"选一个方案","id":"private","options":[{"label":"方案 A"}]}""")
        val card = requireNotNull(parseVisualReply(block))
        val label = (card.body as ReplyPart.Options).choices.single().label
        val answer = card.answer(L10n.of(L10nLocale.Zh).viewUiReplyChoice(label))
        assertEquals("[dsh-ui reply] 选一个方案\n选择：方案 A", answer)
        assertEquals("draft\n\n$answer", appendVisualAnswer("draft", answer))
        assertNull(appendVisualAnswer("/new", answer))
        val item = AssistantChatItem("a1", block.code, "", seq = 1)
        val state = ChatScreenState(items = listOf(item))
        assertSame(item, state.answerableReply())
        assertNull(state.copy(running = true).answerableReply())
        assertNull(state.copy(items = listOf(item, AssistantChatItem("d2", "…", "", streaming = true))).answerableReply())
    }
}
