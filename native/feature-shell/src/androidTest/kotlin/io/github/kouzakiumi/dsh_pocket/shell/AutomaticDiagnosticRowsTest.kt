package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** No real preferences, evidence, model account or HTTP client. */
class AutomaticDiagnosticRowsTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.forTag("en")
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val local = object : DshCarrier {
        override val kind = "test"
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult = error(endpoint)
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected subscription")
    }
    private val owner = mutableStateOf<DshCarrier?>(local)
    private var enabled = false
    private var report: String? = null
    private lateinit var model: AutomaticDiagnostics

    @After fun cleanup() { scope.cancel() }

    private fun open(saved: String? = null) {
        compose.runOnIdle {
            model = AutomaticDiagnostics(scope, object : AutomaticDiagnosticHost {
                override val diagnosticForeground = MutableStateFlow<Any?>(Any())
                override fun diagnosticFacts() = mapOf(
                    "runtime" to mapOf("phase" to "running", "mode" to "normal"),
                    "evidence" to mapOf(
                        "availability" to evidenceKinds.associateWith { "available" },
                        "appErrors" to emptyList<Any>(), "voiceStages" to emptyList<Any>(),
                        "processExits" to emptyList<Any>(),
                    ),
                )
            }, DiagnosticStorage({ enabled }, { enabled = it; true }, { saved }, { true }), { owner.value },
                DiagnosticSender { _, _, _, _ -> error("unexpected send") }, worker = Dispatchers.Unconfined)
        }
        compose.setContent {
            DshTheme(false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AutomaticDiagnosticRows(s, model, { owner.value }) { source, id ->
                        assertSame(local, source)
                        report = id
                    }
                }
            }
        }
        compose.waitUntil { model.loaded }
    }

    @Test fun onlyExplicitConsentEnablesAndChangingHostDismissesTheRiskSheet() {
        open()
        compose.onNodeWithTag("automatic-enabled").performClick()
        compose.onNodeWithText(s.automaticDiagnosticsConsent).assertExists()
        compose.runOnIdle { assertFalse(enabled); owner.value = null }
        compose.onNodeWithTag("risk-confirm").assertDoesNotExist()
        compose.onNodeWithTag("automatic-enabled").assertIsNotEnabled()
        compose.runOnIdle { owner.value = local }
        compose.onNodeWithTag("automatic-enabled").performClick()
        compose.onNodeWithTag("risk-confirm").performClick()
        compose.waitUntil { model.enabled }
        compose.runOnIdle { assertTrue(enabled); owner.value = null }
        compose.onNodeWithText(s.automaticDiagnosticsWaiting).assertExists()
        compose.onNodeWithTag("automatic-enabled").assertIsEnabled().performClick()
        compose.waitUntil { !model.enabled }
        compose.runOnIdle { assertFalse(enabled) }
    }

    @Test fun savedReportAndExplicitRecoveryAreForTheLocalOwnerOnly() {
        open(DiagnosticCheckpoint(sessionId = "report").failed("store_failed").encode())
        compose.onNodeWithText(s.automaticDiagnosticsStoreFailed).assertExists()
        compose.runOnIdle { owner.value = null }
        compose.onNodeWithTag("automatic-report").assertIsNotEnabled()
        compose.onNodeWithTag("automatic-recover").assertIsNotEnabled()
        compose.runOnIdle { owner.value = local }
        compose.onNodeWithTag("automatic-recover").performScrollTo().performClick()
        compose.waitUntil { !model.checkpoint.locked }
        compose.onNodeWithTag("automatic-recover").assertDoesNotExist()
        compose.onNodeWithTag("automatic-report").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("report", report); assertFalse(enabled) }
    }
}
