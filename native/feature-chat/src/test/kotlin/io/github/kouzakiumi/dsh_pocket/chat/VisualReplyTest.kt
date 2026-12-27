package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiReplyChoice
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class VisualReplyTest {
    @Test fun visualCopyUsesTheFlutterSummaryForBareAndFencedCardsWithoutEatingCodeExamples() {
        val zh = L10n.of(L10nLocale.Zh)
        val value = """{"type":"stack","title":"支出","children":[{"type":"metric","label":"月均","value":"¥4,180"}]}"""
        val expected = "结论在这里。\n\n[视图] 支出：月均=¥4,180\n\n后记"
        val bare = "结论在这里。\n\n$value\n\n后记"
        val fenced = "结论在这里。\n\n```dsh-ui\n$value\n```\n\n后记"
        assertEquals(fenced, fenceBareVisualReplies(bare))
        assertEquals(expected, chatReplyPlainText(bare, zh))
        assertEquals(expected, chatReplyPlainText(fenced, zh))
        val example = "~~~~markdown\n~~~dsh-ui\n$value\n~~~\n~~~~\n~~~json\n$value\n~~~"
        assertEquals(example, chatReplyPlainText(example, zh))
        assertEquals(example, fenceBareVisualReplies(example))
        assertEquals("前文\n[视图]（格式有误，未能显示）", chatReplyPlainText("前文\n~~~dsh-ui\n{\"type\":\"te", zh))
        assertEquals("prefix $value\n$value suffix", fenceBareVisualReplies("prefix $value\n$value suffix"))
        val partial = value.dropLast(1)
        assertEquals(partial, fenceBareVisualReplies(partial))
    }

    @Test fun quotedAppTitlesAndValidMultilineCardsDoNotIncludeTheirImplementation() {
        val en = L10n.forTag("en")
        val app = "> > ~~~dsh-app demo\n> > <TITLE>  <b>Clock</b>   app</TITLE>\n> > <script>run()</script>\n> > ~~~\nMore"
        assertEquals("> > [Mini app] Clock app\nMore", chatReplyPlainText(app, en))
        assertEquals("[Mini app] Mini app", chatReplyPlainText("~~~dsh-app\n<title>missing end", en))
        val body = "{\n\"type\":\"text\",\n\"text\":\"} inside a string\"\n}"
        assertEquals("[View] Text: } inside a string", chatReplyPlainText(body, en))
        assertEquals("[View] Chart: A=3,800 USD, B=4,100 USD", chatReplyPlainText(
            """{"type":"chart","kind":"bar","unit":"USD","categories":["A","B"],"series":[{"values":[3800,4100]}]}""", en))
    }

    @Test fun onlyRoomyTablesAndNonDonutChartsGetTheFullscreenKey() {
        fun table(n: Int, m: Int) = visualTable(List(n) { "Column $it" }, emptyList(), List(m) { listOf("1") })
        assertFalse(table(3, 6).expands())
        assertTrue(table(3, 7).expands())
        assertTrue(table(4, 6).expands())
        val data = ReplyPart.Chart("donut", listOf("Jan"), listOf(ReplyPart.Series(null, listOf(2.0))), "", null)
        assertFalse(data.expands())
        assertTrue(data.copy(kind = "line").expands())
        val trimmed = table(9, 51)
        assertTrue(trimmed.trimmedRows && trimmed.trimmedColumns)
        assertEquals(8, trimmed.columns.size)
        assertEquals(50, trimmed.rows.size)
    }

    @Test fun tableFillsMissingCellsHonoursAlignmentAndRejectsActionsInValues() {
        val text = """{"v":2,"type":"table","columns":["Name","Price",{"label":"Count","align":"start"}],"rows":[["A","¥5,000",3],["B","12.5%"]]}"""
        val block = MarkdownBlock.CodeBlock("dsh-ui", text)
        val table = requireNotNull(parseVisualReply(block)).body as ReplyPart.Table
        assertEquals(setOf(1), table.right)
        assertEquals(listOf("B", "12.5%", ""), table.rows.last())
        assertNull(parseVisualReply(block.copy(code = text.replace("\"A\"", """{"action":"open"}"""))))
    }

    @Test fun optionalFreeTextIsASeparateVisibleReplyLineAndCannotSupplyAnAction() {
        val json = """{"type":"options","title":"选一个","options":["北京","上海"],"freetext":"其他城市"}"""
        val block = MarkdownBlock.CodeBlock("dsh-ui", json)
        val card = requireNotNull(parseVisualReply(block))
        assertEquals("其他城市", (card.body as ReplyPart.Options).freeText)
        assertEquals("[dsh-ui reply] 选一个\n选择：北京\n其他：杭州 下周",
            card.answer("选择：北京", "其他：杭州\n下周"))
        assertEquals("[dsh-ui reply] 选一个\n其他：杭州", card.answer("", "其他：杭州"))
        assertNull(parseVisualReply(block.copy(code = json.replace("\"其他城市\"", """{"action":"send"}"""))))
    }

    @Test fun countdownDatesCountLocalCalendarDaysEvenThroughClockChanges() {
        val zone = ZoneId.of("America/New_York")
        val from = visualTimerDate("2026-03-07 12:30", zone)
        val to = visualTimerDate("2026-03-08T12:31:05", zone)
        assertEquals(1L to 65_000L, visualCalendarSpan(from, to, zone))
        assertEquals("00:00", visualClockText(999))
        assertEquals("1:05:09", visualClockText(3_909_999))
        assertEquals(visualTimerDate("2026-03-08T16:31:05Z"), to)
    }

    @Test fun countdownStopwatchAndChecklistRemainBoundedAndLocal() {
        fun part(value: String) = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", value))?.body
        assertEquals(ReplyPart.Timer(null), part("""{"type":"timer"}"""))
        assertEquals(ReplyPart.Timer(null, 90), part("""{"type":"timer","minutes":1.5}"""))
        assertEquals(ReplyPart.Timer(null, 86400), part("""{"type":"timer","duration":1e30}"""))
        assertNull(part("""{"type":"timer","minutes":0}"""))
        assertNull(part("""{"type":"countdown","until":"no date"}"""))
        assertNull(part("""{"type":"timer","seconds":20,"action":"run"}"""))
        val list = part("""{"type":"checklist","items":["one",{"text":"two","checked":true}]}""") as ReplyPart.Checklist
        assertEquals(setOf(1), list.checked)
        assertNull(part("""{"type":"checklist","items":[{"text":"two","action":"send"}]}"""))
    }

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
