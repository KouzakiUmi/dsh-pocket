package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (config.fatal && applied.entries.isNotEmpty()) Text(strings.shellConfigUsingPrevious)
            if (prefs.failed) Text(strings.commonSaveFailedRetry, color = MaterialTheme.colorScheme.error)
            for ((adjusted, issues) in config.issues.groupBy { it.kind == "adjusted" }) {
                Text(if (adjusted) strings.shellConfigNotesHeading else strings.shellConfigDroppedHeading,
                    style = MaterialTheme.typography.titleSmall)
                for (issue in issues) SelectionContainer { Text(issue.line) }
            }
            if (applied.entries.isNotEmpty()) DshSettingsSection(title = strings.shellConfigAppliedHeading,
                footer = strings.shellFromUiJson) {
                for ((key, entry) in applied.entries) {
                    DshSettingsSwitchRow(entry.pointer, key !in applied.ignored, { prefs.toggle(key) },
                        subtitle = entry.display)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
