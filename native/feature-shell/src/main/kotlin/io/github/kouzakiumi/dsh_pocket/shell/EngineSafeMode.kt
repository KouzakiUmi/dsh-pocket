package io.github.kouzakiumi.dsh_pocket.shell

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun EngineSafeMode(
    host: EngineRepairHost, s: L10n, current: EngineReport, plan: EngineRepairPlan, enabled: Boolean,
    ask: (SafeRepair) -> Unit, run: (SafeRepair) -> Unit, draft: (() -> Unit)?,
) {
    var log by remember(host, current) { mutableStateOf(false) }
    val failure = plan.failure?.takeIf { plan.showFailure || current.safe }
    fun allow(request: SafeRepair) = enabled && current.allows(request)
    val profile = SafeRepair.Profile(!current.safe)
    val move = plan.hazards.takeIf { it.isNotEmpty() }?.let { SafeRepair.Move(it) }
    if (current.safe || failure != null || current.phase == "running" || plan.thirdParty.isNotEmpty()) {
        DshSettingsSection {
            if (current.safe || failure != null) {
                val safeFailed = plan.failedSafe && current.phase == "error"
                DshSettingsRow(
                    when {
                        safeFailed -> s.phoneFailureSafeStartup
                        current.safe -> s.phoneSafeMode
                        else -> checkNotNull(failure).title(s)
                    },
                    subtitle = if (safeFailed) s.phoneFailureSafeStartupHint else plan.explanation(s, current.safe),
                    danger = current.phase == "error",
                )
                if (current.safe && current.phase == "running" && draft != null) {
                    DshSettingsRow(s.phoneSafeRepair, Modifier.testTag("engine-repair-draft"),
                        enabled = enabled, onClick = draft)
                }
                if (current.safe && move != null) {
                    DshSettingsRow(if (move.hazards.all { it.patch }) s.phoneSafeMovePatch else s.phoneSafeMoveFiles,
                        Modifier.testTag("engine-move-aside"), subtitle = move.hazards.joinToString("\n") { it.path },
                        enabled = allow(move), onClick = { ask(move) })
                }
                plan.restore?.takeIf { it.useful }?.let {
                    val restore = SafeRepair.Restore(it)
                    DshSettingsRow(s.phoneFailureRestore, Modifier.testTag("engine-restore"),
                        enabled = allow(restore), onClick = { ask(restore) })
                }
                if (plan.tawc && current.allows(SafeRepair.Tawc)) {
                    DshSettingsRow(s.phoneFailureRetryWithTawcroot, Modifier.testTag("engine-tawc-retry"),
                        enabled = enabled, onClick = { run(SafeRepair.Tawc) })
                }
                if (failure != null) DshSettingsRow(s.phoneSafeFailureLog, Modifier.testTag("engine-failure-log"),
                    enabled = enabled, onClick = { log = true })
            }
            if (current.phase == "running") {
                DshSettingsRow(if (current.safe) s.phoneSafeLeave else s.phoneSafeStartSettings,
                    settingFocus("phoneSafeStartSettings").testTag(if (current.safe) "engine-normal" else "engine-safe"),
                    subtitle = if (current.safe) s.phoneSafeNormalSettingsHint else s.phoneSafeStartSettingsHint,
                    enabled = allow(profile), onClick = { ask(if (profile.safe && move != null) move else profile) })
            }
            if (plan.thirdParty.isNotEmpty()) {
                val disable = SafeRepair.Disable(plan.thirdParty)
                DshSettingsRow(s.phoneSafeDisableThirdPartySettings, Modifier.testTag("engine-disable-plugins"),
                    subtitle = s.phoneSafeDisableThirdPartySettingsHint(plan.thirdParty.size.toLong()),
                    enabled = allow(disable), onClick = { ask(disable) })
            }
        }
    }
    if (log) FailureLog(host, current, s) { log = false }
}

private fun EngineRestorePlan.description(s: L10n): String = buildList {
    add(at?.let { s.phoneSafeRestoreAt(DateFormat.getDateTimeInstance().format(Date(it))) } ?: s.phoneSafeRestoreIntro)
    if (disable.isNotEmpty()) {
        add(s.phoneSafeRestoreDisable(disable.joinToString(s.phoneListSeparator)))
        if (changed.isNotEmpty()) add(s.phoneSafeRestoreChanged(changed.joinToString(s.phoneListSeparator)))
    }
    if (enable.isNotEmpty()) add(s.phoneSafeRestoreEnable(enable.joinToString(s.phoneListSeparator)))
    if (patchChanged) add(s.phoneSafeRestoreSettings)
    add(s.phoneSafeRestoreNote)
}.joinToString("\n\n")

@Composable
internal fun SafeRepairDialog(s: L10n, request: SafeRepair, dismiss: () -> Unit, confirm: (EngineRecovery) -> Unit) {
    val (title, body, button) = when (request) {
        is SafeRepair.Restore -> Triple(s.phoneSafeRestoreTitle, request.plan.description(s), s.phoneSafeRestoreStart)
        is SafeRepair.Disable -> Triple(s.phoneSafeDisableThirdPartyTitle, listOf(s.phoneSafeDisableThirdPartyIntro,
            s.phoneSafeRestoreDisable(request.plugins.joinToString(s.phoneListSeparator)),
            s.phoneSafeDisableThirdPartyNote).joinToString("\n\n"), s.phoneSafeDisableThirdPartyStart)
        is SafeRepair.Move -> Triple(s.phoneSafeMoveAsideTitle, buildList {
            add(s.phoneSafeMoveAsideIntro)
            request.hazards.forEach {
                add(it.path + "\n" + if (it.patch) s.phoneFailureGlobalPatch else s.phoneFailureEnvironment)
            }
            add(s.phoneSafeMoveAsideNote)
        }.joinToString("\n\n"), s.phoneSafeMoveAsideStart)
        is SafeRepair.Profile -> if (request.safe)
            Triple(s.phoneSafeStartSettings, s.phoneSafeStartSettingsHint, s.phoneFailureEnterSafe)
            else Triple(s.phoneSafeLeaveTitle, s.phoneSafeLeaveBody, s.phoneSafeLeave)
        SafeRepair.Tawc -> return
    }
    AlertDialog(
        onDismissRequest = dismiss, title = { Text(title) },
        text = { Text(body, Modifier.verticalScroll(rememberScrollState())) },
        dismissButton = {
            TextButton(onClick = dismiss) { Text(s.commonCancel) }
        },
        confirmButton = {
            Column {
                if (request is SafeRepair.Move) {
                    TextButton({ confirm(SafeRepair.Profile(true)) }, Modifier.testTag("engine-safe-direct")) {
                        Text(s.phoneSafeStartDirectly)
                    }
                }
                Button({ confirm(request) }, Modifier.testTag("engine-repair-confirm")) { Text(button) }
            }
        },
    )
}

@Composable
private fun FailureLog(host: EngineRepairHost, report: EngineReport, s: L10n, dismiss: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(host, report) {
        try {
            text = withContext(Dispatchers.IO) { host.failureLog(report).joinToString("\n").takeLast(120_000) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            error = true
        }
    }
    AlertDialog(
        onDismissRequest = dismiss, title = { Text(s.phoneSafeFailureLog) },
        text = {
            Column {
                if (error) Text(s.commonFailedTryAgain)
                val body = text
                if (body == null && !error) LinearProgressIndicator()
                if (body != null) SelectionContainer {
                    Text(body.ifEmpty { s.phoneSafeFailureLogEmpty },
                        Modifier.verticalScroll(rememberScrollState()),
                        style = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall))
                }
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(s.commonClose) } },
        confirmButton = {
            val body = text
            if (!body.isNullOrEmpty()) Row {
                TextButton({
                    error = runCatching {
                        checkNotNull(context.getSystemService(ClipboardManager::class.java))
                            .setPrimaryClip(ClipData.newPlainText(s.phoneSafeFailureLog, body))
                    }.isFailure
                }) { Text(s.phoneLogCopyAll) }
                TextButton({
                    error = runCatching {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body)
                        context.startActivity(Intent.createChooser(send, s.phoneSafeFailureLog))
                    }.isFailure
                }) { Text(s.commonShare) }
            }
        },
    )
}
