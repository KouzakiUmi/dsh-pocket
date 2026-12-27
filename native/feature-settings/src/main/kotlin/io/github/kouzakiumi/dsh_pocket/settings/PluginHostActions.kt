package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Only a relay that cannot install may offer a copyable command. It is never sent or executed. */
internal fun PluginChange.computerCommand(): String? {
    if (imported != null || !allowed || !validPluginName(name)) return null
    if (removing) return "dsh plugin --profile web remove $name"
    val target = entry?.target ?: return null
    val spec = target.spec
    val argument = when {
        spec == "$name@${target.version}" && isMarketVersion(target.version) -> spec
        // The pinned Git form may include &path:/… which must not split a shell command.
        spec.matches(Regex("git[+]https://[A-Za-z0-9._@+:/-]+#[0-9a-fA-F]{40}(&path:/[A-Za-z0-9._@+/-]+)?")) ->
            "'$spec'"
        else -> return null
    }
    return "dsh plugin --profile web add $argument"
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Suppress("DEPRECATION")
@Composable
internal fun PluginCommandSheet(s: L10n, change: PluginChange, current: () -> Boolean, close: () -> Unit) {
    val command = change.computerCommand()
    val clipboard = LocalClipboardManager.current
    var feedback by remember(change) { mutableStateOf<String?>(null) }
    DshBottomSheet(onDismissRequest = close) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (change.removing) s.hubPluginRemoveComputer else s.hubPluginInstallComputer,
                style = MaterialTheme.typography.titleMedium)
            if (command == null) {
                Text(s.pluginsHostInstallBlocked)
            } else {
                Text(s.pluginsRelayCommandInstruction(s.pluginsThatComputer))
                SelectionContainer { Text(command, Modifier.testTag("plugins-computer-command")) }
                TextButton(
                    modifier = Modifier.testTag("plugins-computer-copy"),
                    onClick = {
                        if (!current()) close() else {
                            feedback = try {
                                clipboard.setText(AnnotatedString(command))
                                s.commonCopied
                            } catch (_: Exception) {
                                s.commonFailed
                            }
                        }
                    },
                ) { Text(feedback ?: s.commonCopy) }
                Text(s.pluginsCommandAfterInstall, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = close) { Text(s.commonClose) }
        }
    }
}

@Composable
internal fun PluginRestartDialog(s: L10n, message: String, restart: suspend () -> Unit, close: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    PluginPrompt(
        s.pluginsRestartRequired, if (failed) s.phoneSafeRestartIncomplete else message,
        if (failed) null else s.pluginsRestartEngine, if (failed) s.commonClose else s.commonLater,
        busy = busy,
        onConfirm = {
            if (!busy && !failed) {
                busy = true
                scope.launch {
                    try {
                        restart()
                        close()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Do not retry a refused/unknown restart on a potentially newer engine.
                        failed = true
                    } finally {
                        busy = false
                    }
                }
            }
        },
        onDismiss = close,
    )
}
