package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.time.Duration
import org.junit.Assert.*
import org.junit.Test

class ReasoningTranslationTest {
    @Test fun intactParagraphsAndUnfinishedTailRespectUtf16Boundaries() {
        val text = "alpha beta\r\n \r\n🙂xy\n\nlast"
        val rows = reasoningFragments(text, true, 6)
        assertEquals(listOf("alpha", "beta", "🙂xy", "last"), rows.map { it.text })
        assertEquals(text, rows.joinToString("") { it.text + it.suffix })
        assertFalse(rows.last().complete)
        assertTrue(rows.dropLast(1).all { it.complete })
        assertTrue(reasoningFragments(text, false, 6).last().complete)
        assertEquals(listOf("🙂", "x"), reasoningFragments("🙂x", false, 1).map { it.text })
        assertEquals("a", reasoningFragments("a🙂b", false, 2).first().text)
    }

    @Test fun handlesMixedProseAndLeavesIdentifiersEquationsAndLocalScriptsAlone() {
        val chinese = "先看一下已有文档，再决定下一步怎么修改。"
        assertTrue(reasoningNeedsTranslation(chinese + "\nI will check again.", "zh-CN"))
        assertFalse(reasoningNeedsTranslation(chinese + "\n`flutter run apk`\nθ + α", "zh"))
        assertFalse(reasoningNeedsTranslation(chinese + "\n```\nI will check\n```", "zh"))
        assertFalse(reasoningNeedsTranslation(chinese + "\n\\[I will check\\]", "zh"))
        assertFalse(reasoningNeedsTranslation("The button says 登录 here.", "en"))
        assertTrue(reasoningNeedsTranslation("Θα ελέγξω πρώτα.", "zh"))
        assertFalse(reasoningNeedsTranslation("設定を確認します。", "ja"))
        assertTrue(reasoningNeedsTranslation("設定を確認します。", "ko"))
    }

    @Test fun limitsContainNoContentAndAnExpiredSessionCannotTranslate(): Unit = runBlocking {
        var live = true
        var calls = 0
        val host = object : DshCarrier {
            override val kind = "test"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no link")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls++
                if (endpoint == "cotTranslation/limits") {
                    assertTrue(args.isEmpty())
                    return DshRpcResult.Ok(Json.parseToJsonElement(
                        """{"preferences":{"provider":"a","targetLanguage":"auto"},"availableProviders":["a"],"maxTextChars":9}"""))
                }
                assertEquals("cotTranslation/translate", endpoint)
                assertEquals(Json.parseToJsonElement(
                    """{"request":{"text":"alpha","targetLanguage":"zh","provider":"a","sessionId":"s"}}"""), args)
                return DshRpcResult.Ok(JsonPrimitive("甲"))
            }
        }
        val translator = ReasoningTranslator(host, "s", "zh-Hans", { live }, {})
        val limits = checkNotNull(translator.limits())
        assertEquals(9, limits.max)
        assertEquals("甲", translator.translate(limits, "alpha"))
        live = false
        try { translator.translate(limits, "beta"); fail() } catch (_: CancellationException) { }
        assertEquals(2, calls)
    }

    @Test fun missingTranslationEndpointIsAbsentRatherThanAFailure(): Unit = runBlocking {
        val host = object : DshCarrier {
            override val kind = "test"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no link")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
                throw DshHttpException(404, "missing")
        }
        assertNull(ReasoningTranslator(host, "s", "zh-Hans", { true }, {}).limits())
    }

    @Test fun translationServerFailureStillPropagates(): Unit = runBlocking {
        val host = object : DshCarrier {
            override val kind = "test"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no link")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
                throw DshHttpException(500, "failed")
        }
        try {
            ReasoningTranslator(host, "s", "zh-Hans", { true }, {}).limits()
            fail()
        } catch (error: DshHttpException) {
            assertEquals(500, error.statusCode)
        }
    }
}
