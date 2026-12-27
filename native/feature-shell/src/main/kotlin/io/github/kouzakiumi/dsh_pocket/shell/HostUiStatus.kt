package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import io.github.kouzakiumi.dsh_pocket.chat.settingLabel
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HostUiStatus(prefs: HostUiPreferences, strings: L10n) {
    val config = prefs.latest ?: return
    val applied = prefs.active
    var open by remember(config.host) { mutableStateOf(false) }
    val value = when {
        config.fatal -> strings.shellConfigNotApplied
        config.notAppliedCount > 0 -> strings.shellConfigDroppedCount(config.notAppliedCount.toLong())
        else -> strings.shellConfigAppliedCount(config.appliedCount.toLong())
    }
    DshSettingsSection {
        DshSettingsRow(strings.shellInterfaceConfig, Modifier.testTag("ui-config-status"),
            value = value, onClick = { open = true })
    }
    if (open) DshBottomSheet({ open = false }, title = strings.shellInterfaceConfig) {
        val clipboard = LocalClipboardManager.current
        val issues = config.issues.sortedBy { it.kind == "adjusted" }
        val summary = when {
            config.fatal && applied.entries.isNotEmpty() -> strings.shellConfigUsingPrevious
            config.fatal -> strings.shellConfigNotApplied
            else -> listOfNotNull(strings.shellConfigAppliedCount(config.appliedCount.toLong()),
                value.takeIf { config.notAppliedCount > 0 }).joinToString(" · ")
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ui.json · " + summary, Modifier.weight(1f).testTag("ui-config-summary"),
                    color = DshThemeTokens.colors.textTertiary)
                if (issues.isNotEmpty()) {
                    var copied by remember(issues) { mutableStateOf(false) }
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(issues.joinToString("\n") { it.line }))
                        copied = true
                    }) { Text(if (copied) strings.commonCopied else strings.commonCopy) }
                }
            }
            if (prefs.failed) Text(strings.commonSaveFailedRetry, color = MaterialTheme.colorScheme.error)
            for ((adjusted, issues) in issues.groupBy { it.kind == "adjusted" }) {
                Text(if (adjusted) strings.shellConfigNotesHeading else strings.shellConfigDroppedHeading,
                    style = MaterialTheme.typography.titleSmall)
                for (issue in issues) SelectionContainer { Text(issue.line) }
            }
            if (!config.fatal && applied.entries.isNotEmpty()) DshSettingsSection(title = strings.shellConfigAppliedHeading,
                footer = strings.shellFromUiJson) {
                for ((key, entry) in applied.entries) {
                    val (label, detail) = entry.settingLabel(strings)
                    DshSettingsSwitchRow(label, key !in applied.ignored, { prefs.toggle(key) },
                        subtitle = detail)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HostModeSource(prefs: HostUiPreferences, s: L10n) {
    val active = prefs.active
    if (active.themeMode == null) return
    val entry = active.entries["theme.mode"] ?: return
    var show by remember(active.host, entry.hash) { mutableStateOf(false) }
    TextButton({ show = true }, Modifier.testTag("theme-source")) { Text(s.shellFromUiJson) }
    if (show) DshBottomSheet({ show = false }, title = s.shellFromUiJson) {
        val (label, value) = entry.settingLabel(s)
        DshSettingsSection {
            DshSettingsValueRow(s.shellSourcePosition, entry.pointer)
            DshSettingsValueRow(label, value)
        }
        Button(onClick = {
            if (prefs.active === active && active.themeMode != null) prefs.toggle(entry.key)
            show = false
        }, modifier = Modifier.padding(16.dp).fillMaxWidth().heightIn(min = 48.dp)
            .testTag("ui-json-restore-default")) { Text(s.shellRestoreDefaults) }
    }
}
