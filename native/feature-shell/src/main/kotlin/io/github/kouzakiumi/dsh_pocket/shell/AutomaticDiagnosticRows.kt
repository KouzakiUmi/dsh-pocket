package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AutomaticDiagnosticRows(
    s: L10n, automatic: AutomaticDiagnostics, local: () -> DshCarrier?,
    open: (DshCarrier, String) -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val token = automatic.foreground.collectAsState().value
    val owner = local()
    val checkpoint = automatic.checkpoint
    var confirming by remember(owner, token) { mutableStateOf(false) }
    val ready = token != null && owner != null
    fun current() = ready && lifecycle.currentState == Lifecycle.State.RESUMED &&
        automatic.foreground.value === token && local() === owner
    val phase = automatic.phase
    val status = when {
        automatic.preferenceError -> s.automaticDiagnosticsStoreFailed
        phase == "failed" -> when (checkpoint.failureCode) {
            "store_failed" -> s.automaticDiagnosticsStoreFailed
            "cancel_failed" -> s.automaticDiagnosticsCancelFailed
            else -> s.automaticDiagnosticsFailed
        }
        !automatic.enabled -> s.automaticDiagnosticsOff
        !ready -> s.automaticDiagnosticsWaiting
        phase == "collecting" -> s.automaticDiagnosticsCollecting
        phase == "analyzing" -> s.automaticDiagnosticsAnalyzing
        phase == "complete" -> s.automaticDiagnosticsComplete
        phase == "cancelled" -> s.automaticDiagnosticsCancelled
        else -> s.automaticDiagnosticsReady
    }
    DshSettingsSection(title = s.automaticDiagnosticsTitle) {
        DshSettingsSwitchRow(
            s.automaticDiagnosticsTitle, checked = automatic.enabled, modifier = Modifier.testTag("automatic-enabled"),
            subtitle = s.automaticDiagnosticsHint,
            enabled = automatic.loaded && !automatic.changing && !confirming && (ready || automatic.enabled),
            onCheckedChange = { enabled ->
                if (!enabled) automatic.change(false, owner)
                else if (current()) confirming = true
            },
        )
        DshSettingsRow(s.commonStatus, Modifier.testTag("automatic-status"), subtitle = status)
        if (checkpoint.locked) DshSettingsRow(
            s.automaticDiagnosticsRecover, Modifier.testTag("automatic-recover"),
            subtitle = s.automaticDiagnosticsRecoverHint, enabled = ready && !automatic.changing && !automatic.busy,
            onClick = {
                if (owner != null && current()) scope.launch { automatic.recover(owner, ::current) }
            },
        )
        checkpoint.sessionId?.let { id ->
            DshSettingsRow(
                s.automaticDiagnosticsViewReport, Modifier.testTag("automatic-report"),
                subtitle = s.automaticDiagnosticsReportHint, enabled = ready,
                onClick = {
                    if (owner != null && current() && automatic.checkpoint.sessionId == id) open(owner, id)
                },
            )
        }
    }
    // High risk: never offer a "do not ask again" shortcut. Dismissal is not consent.
    if (confirming && ready) DshBottomSheet(
        onDismissRequest = { confirming = false }, title = s.automaticDiagnosticsConsentTitle,
        showDragHandle = false, closeContentDescription = s.commonCancel,
    ) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Text(
                s.automaticDiagnosticsConsent,
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            Button(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("risk-confirm"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError,
                ),
                onClick = {
                    if (confirming && current()) automatic.change(true, owner)
                    confirming = false
                },
            ) { Text(s.automaticDiagnosticsEnable) }
        }
    }
}
