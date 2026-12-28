package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

@Composable
internal fun EngineFileSettings(
    host: EngineRecoveryHost, s: L10n, report: EngineReport, enabled: Boolean,
    ask: (EngineRecovery) -> Unit, run: (EngineRecovery) -> Unit,
) {
    val files = report.files
    val lock = report.maintenance
    val activity = LocalContext.current.findComponentActivity()
    var guide by remember(host, report) { mutableStateOf(false) }
    fun allow(request: EngineRecovery) = enabled && report.allows(request)
    if (report.showSharing) DshSettingsSection(title = s.fileSharingTitle) {
        val share = allow(EngineRecovery.Share)
        DshSettingsRow(s.fileSharingWorkspaceTitle, settingFocus("fileSharingWorkspaceTitle").testTag("saf-workspace-share"),
            subtitle = if (files.shared) s.fileSharingWorkspaceActive else s.fileSharingWorkspaceHint,
            enabled = share, role = Role.Switch,
            trailing = { DshSwitch(files.shared, onCheckedChange = null, enabled = share, mergeWithRowSemantics = true) },
            onClick = { run(EngineRecovery.Share) })
        val maintain = allow(EngineRecovery.Maintenance)
        DshSettingsRow(s.fileSharingRootMaintenanceTitle, settingFocus("fileSharingRootMaintenanceTitle").testTag("saf-root-maintenance"),
            subtitle = if (lock) s.fileSharingRootMaintenanceActive else s.fileSharingRootMaintenanceHint,
            enabled = maintain, role = Role.Switch,
            trailing = { DshSwitch(lock, onCheckedChange = null, enabled = maintain, mergeWithRowSemantics = true) },
            onClick = {
                if (lock) run(EngineRecovery.Maintenance)
                else ask(EngineRecovery.Maintenance)
            })
        DshSettingsRow(s.fileSharingOpenFilesTitle, settingFocus("fileSharingOpenFilesTitle").testTag("saf-open-documents-ui"),
            subtitle = s.fileSharingOpenFilesHint, enabled = enabled, onClick = {
                guide = (!lock && !files.shared) || activity == null ||
                    !runCatching { host.openEngineFiles(activity, report) }.getOrDefault(false)
            })
    }
    if (guide) AlertDialog(
        modifier = Modifier.testTag("file-sharing-mount-guide"),
        onDismissRequest = { guide = false },
        title = { Text(s.fileSharingMountGuideTitle) },
        text = {
            val prefix = if (lock || files.shared) "" else s.fileSharingMountGuideEnableFirst + "\n\n"
            Text(prefix + s.fileSharingMountGuideBody, Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = { TextButton({ guide = false }) { Text(s.commonClose) } },
    )
    if (report.hasRuntime) {
        DshSettingsSection(title = s.workspaceRecoveryTitle) {
            DshSettingsRow(if (files.rescue) s.workspaceRecoveryDisable else s.workspaceRecoveryEnable,
                settingFocus("workspaceRecoveryEnable").testTag("workspace-recovery"),
                subtitle = if (files.rescue) s.workspaceRecoveryActive else s.workspaceRecoveryHint,
                enabled = allow(EngineRecovery.Index), onClick = { ask(EngineRecovery.Index) })
        }
        DshSettingsSection {
            DshSettingsRow(s.phoneEngineReset, settingFocus("phoneEngineReset").testTag("engine-reset"), subtitle = s.phoneEngineResetHint,
                danger = true, enabled = allow(EngineRecovery.Reset()), showChevron = false,
                onClick = { ask(EngineRecovery.Reset()) })
            DshSettingsRow(s.localEnvUninstall, settingFocus("localEnvUninstall").testTag("engine-uninstall"), subtitle = s.localEnvUninstallHint,
                danger = true, enabled = allow(EngineRecovery.Uninstall), showChevron = false,
                onClick = { ask(EngineRecovery.Uninstall) })
        }
    }
}

@Composable
internal fun EngineRecoveryDialog(
    s: L10n, report: EngineReport, request: EngineRecovery,
    dismiss: () -> Unit, confirm: (EngineRecovery) -> Unit,
) {
    if (request is SafeRepair) {
        SafeRepairDialog(s, request, dismiss, confirm)
        return
    }
    if (request is EngineRecovery.Reset) {
        var keep by remember(request) { mutableStateOf<EngineRecovery.Reset>(request) }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(s.phoneEngineResetTitle) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(when {
                        keep.uiSkills && keep.plugins -> s.phoneResetBodyChatsWorkspaces
                        keep.uiSkills -> s.phoneResetBodyWithPlugins
                        keep.plugins -> s.phoneResetBodyWithUi
                        else -> s.phoneResetBodyEverything
                    })
                    Spacer(Modifier.height(8.dp))
                    Text(s.phoneResetAlsoDeletes)
                    Spacer(Modifier.height(12.dp))
                    KeepRow(s.phoneEngineKeepUiSkills, "engine-keep-ui", keep.uiSkills) {
                        keep = keep.copy(uiSkills = it)
                    }
                    KeepRow(s.phoneEngineKeepPluginsSettings, "engine-keep-plugins", keep.plugins) {
                        keep = keep.copy(plugins = it)
                    }
                }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text(s.commonCancel) } },
            confirmButton = {
                Button({ confirm(keep) }, Modifier.testTag("engine-reset-confirm"),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError)) { Text(s.phoneEngineDeleteReset) }
            },
        )
        return
    }
    val (title, text, button) = when (request) {
        EngineRecovery.Index -> if (report.files.rescue)
            Triple(s.workspaceRecoveryDisable, s.workspaceRecoveryDisableBody, s.workspaceRecoveryDisableStart)
            else Triple(s.workspaceRecoveryEnable, s.workspaceRecoveryEnableBody, s.workspaceRecoveryEnableStart)
        EngineRecovery.Maintenance -> Triple(s.fileSharingEnableRootTitle, s.fileSharingEnableRootBody,
            s.fileSharingEnableRootConfirm)
        EngineRecovery.Uninstall -> Triple(s.localEnvUninstallTitle, s.localEnvUninstallBody, s.localEnvUninstallConfirm)
        else -> return
    }
    AlertDialog(
        onDismissRequest = dismiss, title = { Text(title) },
        text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
        dismissButton = { TextButton(onClick = dismiss) { Text(s.commonCancel) } },
        confirmButton = {
            val tag = when (request) {
                EngineRecovery.Index -> "workspace-recovery-confirm"
                EngineRecovery.Maintenance -> "root-maintenance-confirm"
                else -> "engine-uninstall-confirm"
            }
            Button({ confirm(request) }, Modifier.testTag(tag),
                colors = if (request == EngineRecovery.Index) ButtonDefaults.buttonColors() else
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError)) { Text(button) }
        },
    )
}

@Composable
private fun KeepRow(label: String, tag: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().testTag(tag).toggleable(checked, role = Role.Checkbox, onValueChange = change),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
