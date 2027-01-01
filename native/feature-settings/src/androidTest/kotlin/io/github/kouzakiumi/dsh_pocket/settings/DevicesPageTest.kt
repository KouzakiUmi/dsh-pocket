package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DevicesPageTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.of(L10nLocale.En)
    private class Host : DshCarrier {
        override val kind = "http"
        var reads = 0
        var writes = 0
        var fail = false
        var releaseFailure: CompletableDeferred<Unit>? = null
        val receipt = CompletableDeferred<String>()
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            val text = when (endpoint) {
                "deviceHub/list" -> {
                    reads++
                    if (fail) {
                        releaseFailure?.await()
                        throw DshTransportException("secret-error")
                    }
                    """{"hostId":"test","currentDeviceId":"private-id","pollIntervalMs":120000,
                        "devices":[{"id":"secret-other","kind":"desktop","model":"Mac","secure":false,"states":[]},
                        {"id":"private-id","kind":"phone","model":"Phone","secure":true,"states":[]}]}"""
                }
                "deviceHub/requestLogout" -> {
                    assertEquals(buildJsonObject { put("deviceId", "secret-other") }, args)
                    writes++
                    receipt.await()
                }
                else -> error("Unexpected call")
            }
            return DshRpcResult.Ok(Json.parseToJsonElement(text))
        }
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected stream")
    }

    private var host by mutableStateOf(Host())
    private fun show() = compose.setContent {
        DshTheme(darkTheme = false) { DevicesPage(host, s, {}, { true }, "Office") }
    }
    private fun node(tag: String) = compose.onNodeWithTag("devices-$tag")
    private fun awaitNode(tag: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("devices-$tag").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun confirmationIsSingleUseAndOnlyCompletedRowsFoldAfterTheRequest() {
        show()
        compose.onNodeWithText("Office").assertExists()
        node("item-0").assertHasNoClickAction()
        compose.onNodeWithText("private-id", substring = true).assertDoesNotExist()
        node("item-1").performClick()
        node("cancel").performClick()
        compose.runOnIdle { assertEquals(0, host.writes) }
        node("item-1").performClick()
        val action = checkNotNull(node("confirm").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { action(); action() }
        node("item-1").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(1, host.writes)
            host.receipt.complete("""{"status":"completed","deviceId":"secret-other","issuers":[]}""")
        }
        node("item-1").assertDoesNotExist()
        compose.runOnIdle { assertEquals(2, host.reads) }
    }

    @Test fun failedIssuerRetainsTheDeviceAndRefreshesWithoutAnotherLogout() {
        host.receipt.complete("""{"status":"failed","deviceId":"secret-other","issuers":[]}""")
        show()
        node("item-1").performClick()
        node("confirm").performClick()
        node("item-1").assertHasClickAction()
        compose.runOnIdle { assertEquals(1, host.writes); assertEquals(2, host.reads) }
    }

    private fun showWithFailingRead(recoverOnNextRead: Boolean) {
        host.fail = true
        val firstFailure = CompletableDeferred<Unit>()
        host.releaseFailure = firstFailure
        show()
        compose.waitUntil(5_000) { compose.runOnUiThread { host.reads == 1 } }
        awaitNode("loading")
        node("loading").assertExists()
        node("retry").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, host.reads)
            host.fail = !recoverOnNextRead
            firstFailure.complete(Unit)
        }
    }

    @Test fun transientReadFailureRecoversWithoutManualRetry() {
        showWithFailingRead(recoverOnNextRead = true)
        awaitNode("item-1")
        node("item-1").assertHasClickAction()
        node("retry").assertDoesNotExist()
        compose.runOnIdle { assertEquals(2, host.reads) }
    }

    @Test fun failedReadRetriesAndAReplacedLoginRetiresTheOpenDialog() {
        showWithFailingRead(recoverOnNextRead = false)
        // A generic transport error gets two automatic retries before manual retry.
        awaitNode("retry")
        node("retry").assertExists()
        compose.runOnIdle { assertEquals(3, host.reads) }
        compose.onNodeWithText("secret-error", substring = true).assertDoesNotExist()
        compose.runOnIdle { host.fail = false }
        node("retry").performClick()
        awaitNode("item-1")
        node("item-1").performClick()
        compose.runOnIdle { assertEquals(4, host.reads) }
        val action = checkNotNull(node("confirm").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        val before = host
        compose.runOnIdle { host = Host() }
        node("confirm").assertDoesNotExist()
        compose.runOnIdle { action(); assertEquals(0, before.writes); assertEquals(0, host.writes) }
    }
}
