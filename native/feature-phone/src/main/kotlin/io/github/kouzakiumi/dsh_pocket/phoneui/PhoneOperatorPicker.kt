package io.github.kouzakiumi.dsh_pocket.phoneui

import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException

@Composable
internal fun PhoneScope.OperatorPicker(snapshot: PhoneSnapshot) = with(strings) {
    val options = snapshot.options
    val available = local && idle && !state.loading && snapshot.engine.phase == "running" &&
        !snapshot.engine.safeMode && snapshot.status.enabled && snapshot.status.bridgeListening &&
        !snapshot.status.busy && options.disclosureAccepted
    var show by remember(available) { mutableStateOf(false) }
    DshSettingsRow(phoneOperatorModelTitle, subtitle = options.operatorModel ?: phoneOperatorModelOffDetail,
        enabled = available, onClick = { show = true }, modifier = Modifier.testTag("phone-operator-picker"))
    // Revocation never needs a catalog, key, working model or an idle task.
    if (options.operatorConfigured) DshSettingsRow(phoneOperatorModelOff, subtitle = phoneOperatorModelOffDetail,
        onClick = { change(PhoneChange.ClearOperator) }, enabled = state.canSubmit(PhoneChange.ClearOperator),
        modifier = Modifier.testTag("phone-operator-off"))
    if (show && available) {
        var attempt by remember { mutableIntStateOf(0) }
        var failed by remember { mutableStateOf(false) }
        var choices by remember { mutableStateOf<List<PhoneOperatorChoice>?>(null) }
        LaunchedEffect(model, attempt) {
            failed = false
            choices = null
            try { choices = model.host.operatorChoices() } catch (e: Exception) {
                if (e is CancellationException) throw e
                failed = true
            }
        }
        PhoneDialog(phoneOperatorModelTitle, commonCancel, { show = false }) {
            Text(phoneOperatorModelHint)
            when {
                failed -> DshSettingsRow(commonRetry, subtitle = viewModelLoadFailed, onClick = { attempt++ })
                choices == null -> LinearProgressIndicator()
                choices.isNullOrEmpty() -> DshSettingsRow(viewModelNone, subtitle = viewModelEnterKey,
                    onClick = { attempt++ }, value = commonRetry)
                else -> choices.orEmpty().forEach { choice ->
                    DshSettingsRow(choice.label, subtitle = "${choice.provider} / ${choice.model}\n${choice.destination}",
                        onClick = { show = false; change(PhoneChange.SelectOperator(choice)) })
                }
            }
            providers?.let { manage -> DshSettingsRow(viewModelManageProviders,
                subtitle = commonThisPhone, onClick = { show = false; manage() }) }
        }
    }
    Unit
}
