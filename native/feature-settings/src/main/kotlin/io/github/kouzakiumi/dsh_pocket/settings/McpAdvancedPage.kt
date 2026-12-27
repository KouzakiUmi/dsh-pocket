package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import kotlinx.coroutines.*

@Composable
internal fun McpAdvancedPage(
    gateway: PluginSettingsGateway, controller: McpSettingsController, server: CustomMcpServer,
    strings: L10n, modifier: Modifier, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<PluginConfigEntryDetail?>(null) }
    var draft by remember { mutableStateOf(McpHostDraft()) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    val before = detail
    val initial = remember(before) { before?.let { McpHostDraft.from(McpHostServer(it.entryId, it.value, false)) } }
    val enabled = before?.writable == true && !locked && !saving
    fun stillEditing(): Boolean = scope.isActive && controller.state.value.let { state ->
        state.page is McpPageMode.Edit && state.servers.any { it === server } && state.acceptsRuntime(server.name)
    }
    LaunchedEffect(refresh) {
        error = null
        try {
            check(stillEditing())
            val row = gateway.readPluginConfig(server.id)
            ensureActive()
            check(row.entryId == server.id && stillEditing())
            detail = row
            draft = McpHostDraft.from(McpHostServer(row.entryId, row.value, false))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { error = strings.mcpAdvancedUnavailable }
    }
    fun save() {
        if (before == null || !enabled || saving || locked || !stillEditing()) return
        val changes = try {
            draft.advancedOps(before, strings)
        } catch (failure: McpHostProblem) {
            error = failure.text
            return
        }
        if (changes.isEmpty()) { close(); return }
        saving = true
        error = null
        scope.launch {
            try {
                check(stillEditing())
                val updated = gateway.writePluginConfig(server.id, before.revision, changes)
                ensureActive()
                check(updated.entryId == server.id && stillEditing())
                // The write already succeeded. A failed refresh must not offer to submit it again.
                try { controller.refreshAdvanced(server) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* the next form save still checks the original base */ }
                ensureActive()
                close()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: DshRemoteException) {
                locked = failure.code == "plugin-config/conflict"
                error = if (locked) strings.mcpChangedElsewhere else strings.stateSettingsInvalidValue
            } catch (_: Exception) {
                locked = true
                error = strings.hostCardUnconfirmed
            } finally { saving = false }
        }
    }
    fun back() {
        if (saving) return
        if (initial != null && initial != draft) discard = true else close()
    }
    BackHandler { back() }
    DshSettingsScaffold(title = strings.mcpAdvanced, modifier = modifier.testTag("mcp-advanced-form"),
        onNavigateBack = ::back, backContentDescription = strings.commonBack, contentPadding = PaddingValues(16.dp),
        actions = {
            if (before?.writable == true) TextButton(::save, Modifier.testTag("mcp-advanced-save"), enabled = enabled) {
                Text(strings.commonSave)
            }
        }) {
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(server.name, style = MaterialTheme.typography.titleMedium)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (before == null) {
                    if (error == null) CircularProgressIndicator()
                    else TextButton({ refresh++ }) { Text(strings.commonRetry) }
                } else {
                    if (!before.writable) Text(strings.mcpAdvancedReadOnly)
                    if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                    McpOptions(draft, enabled, strings) { draft = it }
                    if (draft.oauth) {
                        val update: (String, String) -> Unit = { key, value -> draft = draft.text(key, value) }
                        McpInput(draft, "requestTimeoutMs", strings.mcpOAuthRequestTimeout, enabled, update, "10")
                        McpInput(draft, "authorizationTimeoutMs", strings.mcpOAuthWait, enabled, update, "600")
                    }
                }
            }
        }
    }
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text(strings.botsDiscardTitle) },
        dismissButton = { TextButton({ discard = false }) { Text(strings.commonCancel) } },
        confirmButton = { TextButton(close) { Text(strings.pluginConfigDiscard) } })
}
