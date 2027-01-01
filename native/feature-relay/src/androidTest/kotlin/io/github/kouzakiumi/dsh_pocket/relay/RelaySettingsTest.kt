// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RelaySettingsTest {
    @get:Rule val compose = createComposeRule()
    private val strings = L10n.forTag("en")
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "relay-test-" + UUID.randomUUID()
    private val prefs = FlutterSharedPrefsStore(context, file)
    private val calls = CopyOnWriteArrayList<String>()

    @Test fun networkSheetRefreshesOnlyTheLiveSessionAndShowsFailureWithoutRawData() {
        var reads = 0
        val online = androidx.compose.runtime.mutableStateOf(true)
        val network = RelayNetwork(false, 182L, null, null) {
            if (++reads == 1) RelayIce("turn", 43L, "IPv4", "IPv6", "UDP") else error("sensitive input")
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                RelayNetworkSheet(strings, "Desk", network, online.value, { online.value }) {}
            }
        }
        val refresh = compose.onNodeWithTag("remote-network-refresh")
        refresh.performScrollTo().performClick()
        compose.onNodeWithText(strings.remoteNetworkMilliseconds(43L)).assertExists()
        compose.onNodeWithText("IPv6").assertExists()
        compose.onNodeWithText("UDP").assertExists()
        refresh.performScrollTo().performClick()
        compose.onNodeWithText(strings.remoteNetworkMeasureFailed).assertExists()
        compose.onNodeWithText("sensitive input", substring = true).assertDoesNotExist()
        compose.runOnIdle { online.value = false }
        refresh.assertIsNotEnabled()
        compose.onNodeWithText(strings.remoteNetworkDisconnected).assertExists()
        compose.runOnIdle { assertEquals(2, reads) }
    }

    @Test fun directButtonsUseTheServerListWithGitHubFirstAndGenericFallback() {
        val providers = listOf("zhihu", "github", "google").map { OAuthProvider(it, it, "/unused") }
        val picked = mutableListOf<String?>()
        val list = androidx.compose.runtime.mutableStateOf(providers)
        compose.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column {
                    ProviderButtons(strings, list.value, true) { picked.add(it?.id) }
                }
            }
        }
        val github = compose.onNodeWithTag("remote-auth-github")
        val zhihu = compose.onNodeWithTag("remote-auth-zhihu")
        val google = compose.onNodeWithTag("remote-auth-google")
        assertTrue(github.fetchSemanticsNode().boundsInRoot.top < zhihu.fetchSemanticsNode().boundsInRoot.top)
        assertTrue(zhihu.fetchSemanticsNode().boundsInRoot.top < google.fetchSemanticsNode().boundsInRoot.top)
        google.performClick()
        compose.runOnIdle { list.value = emptyList() }
        github.assertDoesNotExist()
        compose.onNodeWithTag("remote-auth-browser").performClick()
        compose.runOnIdle { assertEquals(listOf("google", null), picked) }
        assertTrue(calls.isEmpty())
    }

    @After fun cleanup() { context.deleteSharedPreferences(file) }

    @Test fun onlyTheSelectedRelayServerCanForgetTheSavedRelay() {
        val relay = """{"kind":"relay","id":"mac","name":"Office"}"""
        val local = """{"kind":"local","id":"local"}"""
        assertTrue(prefs.putBoolean("remote_auto_connect_on_startup", false))
        assertTrue(prefs.putString("active_host", relay))
        prefs.saveRelayServer(DEFAULT_SERVER)
        assertEquals(relay, prefs.string("active_host"))
        prefs.saveRelayServer("https://other.test")
        assertEquals(local, prefs.string("active_host"))
        assertTrue(prefs.putString("active_host", relay))
        assertTrue(prefs.forgetSignedOutRelay(DEFAULT_SERVER))
        assertEquals(relay, prefs.string("active_host"))
        assertTrue(prefs.forgetSignedOutRelay("https://other.test"))
        assertEquals(local, prefs.string("active_host"))
        val ssh = """{"kind":"ssh","id":"mac"}"""
        assertTrue(prefs.putString("active_host", ssh))
        prefs.saveRelayServer(DEFAULT_SERVER)
        assertEquals(ssh, prefs.string("active_host"))
        assertFalse(prefs.boolean("remote_auto_connect_on_startup")!!)
    }

    private val local = object : DshCarrier {
        override val kind = "http"
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected stream")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls.add(endpoint)
            return DshRpcResult.Ok(when (endpoint) {
                "account/getState" -> wireObject("""{"status":"credential-stored"}""")
                "account/getProfile" -> wireObject("""{"status":"ready","value":{"id":"private-user-id"}}""")
                else -> error("Unexpected account method")
            })
        }
    }

    private fun show(withLocal: Boolean) {
        val secrets = object : SecretStore {
            override suspend fun contains(key: String) = false
            override suspend fun read(key: String): String? = null
            override suspend fun readAll() = emptyMap<String, String>()
            override suspend fun write(key: String, value: String) = error("Unconfirmed secret write")
            override suspend fun delete(key: String) = error("Unconfirmed delete")
            override suspend fun deleteAll() = error("Unconfirmed wipe")
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                val scope = rememberCoroutineScope()
                val page = remember {
                    val source = PairingAccount(if (withLocal) local else null, "http://127.0.0.1:9821", "1", "en")
                    RelayPresenter(scope, prefs, secrets, "1", source,
                        { error("No browser before confirmation") }, { _, _, _ -> error("No connection") }, { false })
                }
                RelayScreen(strings, page) {}
            }
        }
        compose.waitUntil(5_000L) {
            compose.onAllNodes(hasTestTag("relay-server") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun row(tag: String): SemanticsNodeInteraction {
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag(tag))
        return compose.onNodeWithTag(tag).performScrollTo()
    }

    @Test fun invalidServerNeverChangesStoredOriginAndLocalGateRequiresVerifiedEngine() {
        show(false)
        row("relay-local-auth").assertIsNotEnabled()
        row("relay-server").performTextReplacement("http://public.example.org")
        row("relay-select-server").performClick()
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithText(strings.remoteErrInvalidServer).fetchSemanticsNodes().isNotEmpty()
        }
        assertNull(prefs.string(SERVER_PREF))
        assertTrue(calls.isEmpty())
    }

    @Test fun compactPreferenceAndPasswordCancellationAreLocalOnly() {
        show(false)
        row("relay-compact").performClick()
        compose.waitUntil(5_000L) { prefs.boolean(COMPACT_PREF) == true }
        row("relay-email").performTextReplacement("user@example.test")
        row("relay-password-login").performClick()
        compose.onNodeWithTag("relay-private-input").performTextInput("never-write")
        compose.onNodeWithText(strings.commonCancel).performClick()
        compose.onNodeWithTag("relay-private-input").assertDoesNotExist()
        assertEquals(setOf(COMPACT_PREF), prefs.keys())
    }

    @Test fun pastedQrRequiresOriginConfirmationAndDoesNotEchoTicketOrLocalIdentity() {
        show(true)
        row("relay-local-auth").performClick()
        compose.waitUntil(5_000L) { calls.size == 2 }
        row("relay-paste").performClick()
        val ticket = "A".repeat(43)
        compose.onNodeWithTag("relay-private-input").performTextInput("https://pairing.test/pair#v1.$ticket")
        compose.onNodeWithText(strings.commonContinue).performClick()
        compose.onNodeWithText(strings.remotePairSwitchServer).assertIsDisplayed()
        compose.onNodeWithText(ticket, substring = true).assertDoesNotExist()
        compose.onNodeWithText("private-user-id", substring = true).assertDoesNotExist()
        compose.onNodeWithText(strings.commonCancel).performClick()
        assertNull(prefs.string(SERVER_PREF))
        assertEquals(listOf("account/getState", "account/getProfile"), calls.toList())
    }

    @Test fun initialLoadUsesLoadingTextAndNonRetryableErrorClosesWithoutWipingInput() {
        val gate = CompletableDeferred<Unit>()
        val secrets = object : SecretStore {
            override suspend fun contains(key: String) = false
            override suspend fun read(key: String): String? {
                gate.await()
                return null
            }
            override suspend fun readAll() = emptyMap<String, String>()
            override suspend fun write(key: String, value: String) = error("Unconfirmed secret write")
            override suspend fun delete(key: String) = error("Unconfirmed delete")
            override suspend fun deleteAll() = error("Unconfirmed wipe")
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                val scope = rememberCoroutineScope()
                val page = remember {
                    val source = PairingAccount(null, "http://127.0.0.1:9821", "1", "en")
                    RelayPresenter(scope, prefs, secrets, "1", source,
                        { error("No browser") }, { _, _, _ -> error("No connection") }, { false })
                }
                RelayScreen(strings, page) {}
            }
        }
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithTag("relay-notice").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("relay-notice").assertTextEquals(strings.stateLoading)
        gate.complete(Unit)
        compose.waitUntil(5_000L) {
            compose.onAllNodes(hasTestTag("relay-server") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        row("relay-server").performTextReplacement("http://public.example.org")
        row("relay-select-server").performClick()
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithText(strings.remoteErrInvalidServer).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("relay-error-action").assertTextEquals(strings.commonClose).performClick()
        compose.onNodeWithTag("relay-notice").assertDoesNotExist()
        row("relay-server").assertTextContains("http://public.example.org")
    }
}
