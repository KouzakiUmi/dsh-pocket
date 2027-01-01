package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MarketEngagementComposeTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.forTag("en")

    @Test fun imageCardUsesThePublicScopedLinkAndOriginalExportWidth() {
        val entry = MarketEntry(
            "@dsh-go/test", "Example", "Sample description", "", MarketTarget("1.2.0", "@dsh-go/test@1.2.0"),
            false, "low", emptyList(), null, null, emptyList(), true, listed = true,
        )
        val link = checkNotNull(marketShareLink(entry, "unused"))
        assertEquals("https://go.chimneys.ai/p/%40dsh-go%2Ftest", link)
        assertEquals(entry.name, marketPluginLinkName(link))
        val card = marketImage(entry, link, s, androidx.compose.material3.lightColorScheme())
        try {
            assertEquals(1170, card.width)
            assertTrue(card.height > 900)
        } finally {
            card.recycle()
        }
    }

    @Test fun pendingLikeCannotRepeatAndRateLimitRestoresTheOriginalChoice() {
        val reply = CompletableDeferred<MarketVote>()
        val requests = AtomicInteger()
        val initial = MarketVote(MarketChoice(), MarketCounts())
        assertNull(s.marketMetrics(initial.counts, false))
        compose.setContent {
            DshTheme(darkTheme = false) {
                Column {
                    MarketVoteControls(s, initial, true, { _, _ ->
                        requests.incrementAndGet()
                        reply.await()
                    }, { error("rate limit must not be persisted") })
                }
            }
        }
        val like = compose.onNodeWithTag("market-like")
        like.assertIsNotSelected().performClick()
        like.assertIsSelected().assertIsNotEnabled()
        compose.runOnIdle { reply.completeExceptionally(MarketRateLimited()) }
        compose.onNodeWithText(s.marketLikeRateLimited).assertExists()
        like.assertIsEnabled().assertIsNotSelected()
        assertEquals(1, requests.get())
    }

    @Test fun thirdReactionIsBlockedUntilAnExistingChoiceIsRemoved() {
        val current = mutableStateOf(MarketVote(MarketChoice(tags = listOf("stable", "fun")), MarketCounts()))
        val requested = AtomicInteger()
        compose.setContent {
            DshTheme(darkTheme = false) {
                Column {
                    MarketVoteControls(s, current.value, true, { next, _ ->
                        requested.incrementAndGet()
                        next
                    }, { current.value = it })
                }
            }
        }
        val cute = compose.onNodeWithTag("market-reaction-cute")
        cute.performClick().assertIsNotSelected()
        compose.onNodeWithText(s.marketReactionsLimitNotice).assertExists()
        assertEquals(0, requested.get())
        compose.onNodeWithTag("market-reaction-stable").performClick().assertIsNotSelected()
        cute.performClick().assertIsSelected()
        compose.runOnIdle { assertEquals(listOf("fun", "cute"), current.value.choice.tags) }
        assertEquals(2, requested.get())
    }

    @Test fun marketDetailsLoadsReadmeOnlyOnDemandAndRecoversFromFailure() {
        val requests = AtomicInteger()
        val entry = MarketEntry(
            "demo-plugin", "Demo", "Summary text", "", MarketTarget("1.0.0", "demo-plugin@1.0.0"),
            false, "low", emptyList(), null, null, emptyList(), true,
            listed = true, homepage = "https://example.org/demo",
        )
        compose.setContent {
            DshTheme(darkTheme = false) {
                MarketDetails(
                    s = s,
                    entry = entry,
                    installed = null,
                    label = "Ready",
                    loading = false,
                    vote = MarketVote(MarketChoice(), MarketCounts()),
                    ready = true,
                    send = { next, _ -> next },
                    onConfirmed = {},
                    onSelect = {},
                    onDismiss = {},
                    loadReadme = {
                        if (requests.incrementAndGet() == 1) error("offline")
                        "# Readme Heading\n\nDetailed docs"
                    },
                )
            }
        }
        compose.onNodeWithTag("market-homepage").assertExists()
        compose.onNodeWithTag("market-readme-load").assertExists()
        compose.runOnIdle { assertEquals(0, requests.get()) }
        compose.onNodeWithTag("market-readme-load").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("market-readme-retry").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, requests.get())
        compose.onNodeWithTag("market-readme-retry").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("market-readme-content").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(2, requests.get())
    }
}
