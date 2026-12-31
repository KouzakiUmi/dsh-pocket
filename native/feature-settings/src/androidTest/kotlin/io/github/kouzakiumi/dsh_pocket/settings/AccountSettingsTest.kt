package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AccountSettingsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun accountPixelsSurviveRowRecyclingButNeverCrossAProfileBoundary() {
        // Preload a tiny bitmap. An invalid local URL keeps the replacement row offline.
        val first = AccountProfile("one", "River", null, "invalid")
        val second = AccountProfile("one", "River", null, "invalid")
        val shown = mutableStateOf<AccountProfile?>(first)
        rule.setContent {
            DshTheme(darkTheme = false) {
                val side = with(LocalDensity.current) { 32.dp.roundToPx().coerceIn(16, 256) }
                remember(side) { ImageBitmap(2, 2).also { first.portrait.store(side, it) } }
                shown.value?.let { AccountAvatar(it, 32) }
            }
        }
        rule.onNodeWithTag("account-avatar-image").assertIsDisplayed()
        rule.runOnIdle { shown.value = null }
        rule.onNodeWithTag("account-avatar-image").assertDoesNotExist()
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { shown.value = first }
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithTag("account-avatar-image").assertExists()
            rule.runOnIdle { shown.value = second }
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithTag("account-avatar-image").assertDoesNotExist()
            rule.onNodeWithTag("account-avatar-initial").assertExists()
        } finally { rule.mainClock.autoAdvance = true }
    }

    @Test fun watchlessHostsRecheckOnReturnAndValueEqualConnectionsCannotReuseAnIdentity() {
        class Carrier(val name: String) : DshCarrier {
            var profiles = 0
            val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
            override val kind = "http"
            override fun equals(other: Any?) = other is Carrier
            override fun hashCode() = 1
            override fun allowsEndpoint(endpoint: String) = endpoint != "account/watch"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected subscription")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val reply = when (endpoint) {
                    "account/getState" -> """{"status":"credential-stored"}"""
                    "account/getProfile" -> {
                        profiles++
                        ready.await()
                        """{"status":"ready","value":{"id":"1","name":"$name"}}"""
                    }
                    else -> error(endpoint)
                }
                return DshRpcResult.Ok(Json.parseToJsonElement(reply))
            }
        }
        val first = Carrier("River").apply { ready.complete(Unit) }
        val second = Carrier("Lake")
        val connected = mutableStateOf(first, referentialEqualityPolicy())
        val visible = mutableStateOf(true)
        val valid = mutableStateOf(true)
        rule.setContent {
            val source = connected.value
            val session = rememberSettingsAccountSession(source, "http://127.0.0.1:4000", "1", "en",
                0, visible.value) { connected.value === source && valid.value }
            Text(session?.overview?.label ?: "Unknown")
        }
        rule.onNodeWithText("River").assertExists()
        rule.runOnIdle { visible.value = false }
        rule.onNodeWithText("River").assertDoesNotExist()
        rule.runOnIdle { visible.value = true }
        rule.onNodeWithText("River").assertExists()
        rule.runOnIdle {
            assertEquals(2, first.profiles)
            connected.value = second
        }
        rule.onNodeWithText("River").assertDoesNotExist()
        rule.runOnIdle { second.ready.complete(Unit) }
        rule.onNodeWithText("Lake").assertExists()
        rule.runOnIdle { valid.value = false }
        rule.onNodeWithText("Lake").assertDoesNotExist()
    }

    @Test fun overviewDropsAnOldProfileOnCredentialChangeBeforeTheNextReplyArrives() {
        val revision = mutableStateOf(0)
        val next = kotlinx.coroutines.CompletableDeferred<Unit>()
        val host = object : DshCarrier {
            override val kind = "http"
            override fun allowsEndpoint(endpoint: String) = endpoint != "account/watch"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected subscription")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val reply = when (endpoint) {
                    "account/getState" -> if (revision.value == 2) """{"status":"signed-out"}"""
                        else """{"status":"credential-stored"}"""
                    "account/getProfile" -> if (revision.value == 0) """{"status":"ready","value":{"name":"River"}}"""
                        else { next.await(); """{"status":"ready","value":{"contact":"a***@example.org"}}""" }
                    else -> error(endpoint)
                }
                return DshRpcResult.Ok(Json.parseToJsonElement(reply))
            }
        }
        rule.setContent {
            DshTheme(darkTheme = true) {
                val session = rememberSettingsAccountSession(host, "http://127.0.0.1:4000", "1", "en",
                    revision.value, visible = true) { true }
                session?.overview?.Avatar()
            }
        }
        rule.onNodeWithTag("account-avatar-initial").assertExists()
        rule.runOnIdle { revision.value = 1 }
        rule.onNodeWithTag("account-avatar-initial").assertDoesNotExist()
        rule.runOnIdle { next.complete(Unit) }
        rule.onNodeWithTag("account-avatar-glyph").assertExists()
        rule.runOnIdle { revision.value = 2 }
        rule.onNodeWithTag("account-avatar-glyph").assertDoesNotExist()
    }

    @Test fun lowBalanceDismissalCanDisableWarningsAndTheAccountLineCanRestoreThem() {
        val s = L10n.forTag("en")
        val saved = mutableListOf<Double>()
        var calls = 0
        rule.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                BalanceController(scope, { true }, { "sample" }, { error("Unexpected account") },
                    { 5.0 }, { saved += it }, { 0L }) {
                    calls++
                    balanceReply(200, """{"balance_infos":[{"currency":"CNY","total_balance":"1.25"}]}""")
                }
            }
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalBalance provides controller) {
                    Column {
                        LowBalanceBanner(s, false)
                        BalanceSettingsLine(s)
                    }
                }
            }
        }
        rule.onNodeWithTag("balance-warning").assertExists()
        rule.onNodeWithTag("balance-top-up").assertExists()
        rule.onNodeWithTag("balance-dismiss").performClick()
        rule.onNodeWithTag("balance-warning").assertDoesNotExist()
        rule.onNodeWithTag("balance-turn-off").performClick()
        rule.onNodeWithTag("account-balance-line").performClick()
        rule.onNodeWithTag("chat-balance").assertExists()
        rule.onNodeWithText(s.viewBalanceNoAlert).assertExists()
        rule.onNodeWithTag("balance-threshold").performClick()
        rule.onNodeWithTag("balance-threshold-10").performClick()
        rule.onNodeWithTag("balance-warning").assertExists()
        rule.runOnIdle {
            assertEquals(listOf(0.0, 10.0), saved)
            assertEquals(1, calls)
        }
    }

    @Test fun openingChatAndFinishingATurnWithAlertsOffWaitForExplicitBalanceView() {
        val s = L10n.forTag("en")
        val running = mutableStateOf(false)
        val viewing = mutableStateOf(false)
        var calls = 0
        rule.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                BalanceController(scope, { true }, { null }, {
                    calls++
                    balanceReply(200, """{"balance_infos":[{"currency":"CNY","total_balance":1}]}""")
                }, { 0.0 }, {}, { 0L })
            }
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalBalance provides controller) {
                    LowBalanceBanner(s, running.value)
                    if (viewing.value) BalanceCard(s)
                }
            }
        }
        rule.runOnIdle { running.value = true }
        rule.runOnIdle { running.value = false }
        rule.runOnIdle { assertEquals(0, calls); viewing.value = true }
        rule.onNodeWithText(s.viewBalanceNoAlert).assertExists()
        rule.runOnIdle { assertEquals(1, calls) }
    }

    @Test fun quotaRefreshDisablesTheButtonThenClearsFiguresWhenTheHostFails() {
        val s = L10n.forTag("en")
        val retry = kotlinx.coroutines.CompletableDeferred<Unit>()
        val carrier = object : DshCarrier {
            override val kind = "relay"
            var calls = 0
            override fun allowsEndpoint(endpoint: String) = true
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected subscription")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val reply = when (endpoint) {
                    "settings/describe" -> """{"namespaces":[{"ns":"llm-pi-ai","value":{"providers":{"openai-codex":{}}}}]}"""
                    "appAuth/usage" -> if (calls++ == 0) {
                        """{"provider":"openai-codex","status":"ok","windows":[{"id":"primary","usedPercent":31}]}"""
                    } else {
                        retry.await()
                        """{"provider":"openai-codex","status":"unavailable","reason":"network"}"""
                    }
                    else -> error(endpoint)
                }
                return DshRpcResult.Ok(Json.parseToJsonElement(reply))
            }
        }
        rule.setContent { DshTheme(darkTheme = false) {
            ChatUsageFooter(carrier, s, "openai-codex", false) { true }
        } }
        val figure = s.activityQuotaUsed("31%")
        rule.onNodeWithText(figure).assertExists()
        rule.onNodeWithTag("quota-refresh").performClick()
        rule.onNodeWithTag("quota-refresh").assertIsNotEnabled()
        rule.onNodeWithText(figure).assertDoesNotExist()
        rule.runOnIdle { retry.complete(Unit) }
        rule.onNodeWithText(s.activityQuotaNetworkError).assertExists()
        rule.onNodeWithTag("quota-refresh").assertIsEnabled()
        rule.onNodeWithText(figure).assertDoesNotExist()
    }

    @Test fun switchingLanguagesDoesNotStartAnotherAttemptOrLoseTheLocalConfirmation() {
        val events = mutableListOf<Boolean>()
        val language = mutableStateOf("en")
        val host = object : DshCarrier {
            override val kind = "http"
            @Volatile var phase = 0
            @Volatile var starts = 0
            override fun allowsEndpoint(endpoint: String) = endpoint != "account/watch"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected subscription")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val pending = """{"status":"signed-out","attempt":{"id":"one","phase":"waiting-browser"}}"""
                val reply = when (endpoint) {
                    "account/startSignIn" -> { starts++; phase = 1; pending }
                    "account/getState" -> when (phase) {
                        1 -> pending
                        2 -> """{"status":"credential-stored","attempt":{"id":"one","phase":"succeeded"}}"""
                        else -> """{"status":"signed-out"}"""
                    }
                    "account/getProfile" -> """{"status":"ready","value":{"id":"1","name":"River"}}"""
                    "account/getBalance" -> """{"status":"ready","value":[]}"""
                    "models/initializeDefaultModel" -> "{}"
                    else -> error(endpoint)
                }
                return DshRpcResult.Ok(Json.parseToJsonElement(reply))
            }
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                AccountSettings(host, "http://127.0.0.1:4000", L10n.forTag(language.value),
                    { true }, {}, {}, {}, onAccountSetup = { events.add(it) })
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("account-sign-in").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("account-sign-in").performScrollTo().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("account-reopen").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnIdle { language.value = "zh" }
        rule.runOnIdle { assertFalse(true in events); host.phase = 2 }
        rule.onNodeWithTag("account-refresh").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("River").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("account-refresh").performClick()
        rule.runOnIdle {
            assertEquals(1, host.starts)
            assertEquals(1, events.count { it })
            host.phase = 0
        }
        rule.onNodeWithTag("account-refresh").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("account-sign-in").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnIdle { assertFalse(events.last()) }
    }

    @Test fun runningTasksRequireConfirmationAndAnUntrustedTopUpLinkIsDisabled() {
        val strings = L10n.forTag("en")
        val host = object : DshCarrier {
            override val kind = "http"
            @Volatile var signedOut = false
            override fun allowsEndpoint(endpoint: String) = endpoint != "account/watch"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected subscription")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val reply = when (endpoint) {
                    "account/getState" -> """{"status":"credential-stored","links":{"topUpUrl":"https://bad.invalid/top_up"}}"""
                    "account/getProfile" -> """{"status":"ready","value":{"id":"1","name":"River"}}"""
                    "account/getBalance" -> """{"status":"ready","value":[{"currency":"USD","balance":"5"}]}"""
                    "account/hasRunningAccountTasks" -> "true"
                    "account/signOut" -> { signedOut = true; """{"status":"signed-out"}""" }
                    else -> error(endpoint)
                }
                return DshRpcResult.Ok(Json.parseToJsonElement(reply))
            }
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                AccountSettings(host, "http://127.0.0.1:4000", strings, { true }, {}, {}, {})
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("River").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("account-avatar-initial", useUnmergedTree = true).assertExists()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("account-top-up"))
        rule.onNodeWithTag("account-top-up").assertIsNotEnabled()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("account-sign-out"))
        rule.onNodeWithTag("account-sign-out").performClick()
        rule.onNodeWithText(strings.engineAccountSignOutBusy).assertExists()
        rule.onNodeWithText(strings.commonCancel).performClick()
        rule.runOnIdle { assertFalse(host.signedOut) }
    }
}
