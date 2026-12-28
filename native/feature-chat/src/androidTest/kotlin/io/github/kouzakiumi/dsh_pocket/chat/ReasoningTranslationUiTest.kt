package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatTranslate
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatTranslationUnavailable
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ReasoningTranslationUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val strings = L10n.forTag("en")
    private val prose = "The quick brown fox jumps over the lazy dog and checks the settings again"

    private fun carrier(calls: AtomicInteger, endpoints: MutableList<String>, failLimitsWith: Int?): DshCarrier =
        object : DshCarrier {
            override val kind = "test"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no link")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                endpoints.add(endpoint)
                if (endpoint == "cotTranslation/limits") {
                    calls.incrementAndGet()
                    if (failLimitsWith != null) throw DshHttpException(failLimitsWith, "limits failed")
                    return DshRpcResult.Ok(
                        Json.parseToJsonElement(
                            """{"preferences":{"provider":"bing","targetLanguage":"zh"},"availableProviders":["bing"],"maxTextChars":4000}""",
                        ),
                    )
                }
                error("translation request must not be sent automatically: $endpoint")
            }
        }

    private fun render(translator: ReasoningTranslator) {
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalReasoningTranslator provides translator) {
                    ReasoningBody(
                        original = prose,
                        active = false,
                        expanded = true,
                        s = strings,
                        body = { text -> Text(text, Modifier.testTag("reasoning-body")) },
                    )
                }
            }
        }
    }

    @Test fun http404LimitsShowsNeitherUnavailableBannerNorRetryAndLeavesOriginal() {
        val calls = AtomicInteger(0)
        val endpoints = mutableListOf<String>()
        val host = carrier(calls, endpoints, failLimitsWith = 404)
        val translator = ReasoningTranslator(host, "s", "zh-Hans", { true }, {})
        render(translator)

        rule.waitUntil(5_000) { calls.get() >= 1 }
        rule.waitForIdle()
        // Give any (incorrect) follow-up effect a chance to run; 404 must settle to null limits.
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()

        assertEquals(1, calls.get())
        rule.onNodeWithText(strings.chatTranslationUnavailable).assertDoesNotExist()
        rule.onNodeWithText(strings.commonRetry).assertDoesNotExist()
        rule.onNodeWithText(strings.chatTranslate).assertDoesNotExist()
        rule.onNodeWithTag("reasoning-body").assertIsDisplayed().assertTextEquals(prose)
        assertEquals(listOf("cotTranslation/limits"), endpoints)
    }

    @Test fun http500LimitsStillShowsTranslationUnavailableAndRetry() {
        val calls = AtomicInteger(0)
        val endpoints = mutableListOf<String>()
        val host = carrier(calls, endpoints, failLimitsWith = 500)
        val translator = ReasoningTranslator(host, "s", "zh-Hans", { true }, {})
        render(translator)

        rule.waitUntil(5_000) {
            rule.onAllNodes(hasText(strings.chatTranslationUnavailable))
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()

        rule.onNodeWithText(strings.chatTranslationUnavailable).assertIsDisplayed()
        rule.onNodeWithText(strings.commonRetry).assertIsDisplayed()
        rule.onNodeWithTag("reasoning-body").assertIsDisplayed().assertTextEquals(prose)
        assertEquals("cotTranslation/limits", endpoints.first())
    }

    @Test fun availableLimitsOfferTranslateButtonSoControlCaseIsMeaningful() {
        val calls = AtomicInteger(0)
        val endpoints = mutableListOf<String>()
        val host = carrier(calls, endpoints, failLimitsWith = null)
        val translator = ReasoningTranslator(host, "s", "zh-Hans", { true }, {})
        render(translator)

        rule.waitUntil(5_000) {
            rule.onAllNodes(hasText(strings.chatTranslate))
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(strings.chatTranslate).assertIsDisplayed()
        rule.onNodeWithText(strings.chatTranslationUnavailable).assertDoesNotExist()
    }
}
