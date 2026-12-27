package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RelayWebPageTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.of(L10nLocale.En)

    @Test fun cachedCapabilityOnAnotherCarrierCannotTriggerAnOpenOrRetry() {
        val stale = object : DshCarrier {
            override val kind = "remote-relay"
            override val peerCapabilities = setOf("harness.remote.v3", "dsh.web.v1")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
                error("No generic RPC")
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No subscription")
        }
        var closed = false
        compose.setContent { DshTheme(darkTheme = false) {
            RelayWebPage(stale, s, current = { true }, onClose = { closed = true })
        } }
        compose.onNodeWithText(s.remoteWebReconnect).assertExists()
        compose.onNodeWithText(s.commonRetry).assertDoesNotExist()
        compose.onNodeWithTag("relay-web-refresh").assertIsNotEnabled()
        compose.onNodeWithContentDescription(s.commonBack).performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    @Test fun onlyDocumentOrExchangeHttpErrorsRetireThePage() {
        assertNull(relayHttpError("/assets/a.png", 404))
        assertNull(relayHttpError("/__remote/session-bootstrap", 401))
        for (path in listOf("/", "/__remote/session")) {
            assertEquals(s.remoteWebBusy, s.relayWebProblem(requireNotNull(relayHttpError(path, 429))))
            for (status in listOf(400, 403, 405)) {
                assertEquals(s.remoteWebExchangeRejected, s.relayWebProblem(requireNotNull(relayHttpError(path, status))))
            }
            for (status in listOf(401, 404, 410, 425)) {
                assertEquals(s.remoteWebSessionExpired, s.relayWebProblem(requireNotNull(relayHttpError(path, status))))
            }
        }
        assertEquals(s.remoteWebUnsafeUrl, s.relayWebProblem("UNTRUSTED_WEB_URL"))
        assertEquals(s.remoteWebPairingRequired, s.relayWebProblem("DEVICE_REVOKED"))
        assertEquals(s.remoteWebHostNotReady, s.relayWebProblem("DSH_WEB_NOT_READY"))
        assertEquals(s.remoteWebTryAgain, s.relayWebProblem("untrusted response detail"))
    }
}
