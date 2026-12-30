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

/** The parent form owns an in-flight receipt. Leaving this page must not replay a save,
 * abandon a recoverable edit, or let a late callback pop a different page. */
internal class McpAdvancedEdit(val server: CustomMcpServer) {
    var visible by mutableStateOf(true)
    var saving by mutableStateOf(false)
    var detail by mutableStateOf<PluginConfigEntryDetail?>(null)
    var draft by mutableStateOf(McpHostDraft())
    var error by mutableStateOf<String?>(null)
    var locked by mutableStateOf(false)
    var replaced by mutableStateOf(false)
}

private fun PluginConfigEntryDetail.advancedDraft() = McpHostDraft.from(McpHostServer(entryId, value, false))

/** Copy only fields the user touched. Never move edits to a different server or basic form. */
internal fun restoreAdvancedEdits(
    before: PluginConfigEntryDetail, edited: McpHostDraft, fresh: PluginConfigEntryDetail,
): McpHostDraft? {
    if (before.entryId != fresh.entryId ||
        McpServerDraft.fromEntry(before.entryId, before.value) != McpServerDraft.fromEntry(fresh.entryId, fresh.value) ||
        before.secretPaths != fresh.secretPaths) return null
    val original = before.advancedDraft()
    val latest = fresh.advancedDraft()
    val edits = (McpHostDraft.timeouts + McpHostDraft.oauthTimeouts + McpHostDraft.reconnectTimes + "maxAttempts")
        .filter { original[it] != edited[it] }.associateWith { edited[it] }
    return latest.copy(
        onDemand = if (original.onDemand == edited.onDemand) latest.onDemand else edited.onDemand,
        reconnect = if (original.reconnect == edited.reconnect) latest.reconnect else edited.reconnect,
        fields = latest.fields + edits,
    )
}

private fun keepEdits(s: L10n) = when (s.locale) {
    L10nLocale.Zh -> "保留我的修改"
    L10nLocale.En -> "Keep my edits"
    L10nLocale.Ja -> "自分の変更を残す"
    L10nLocale.Ko -> "내 변경 사항 유지"
    L10nLocale.Ru -> "Оставить мои правки"
    L10nLocale.Es -> "Conservar mis cambios"
}

private fun useLatest(s: L10n) = when (s.locale) {
    L10nLocale.Zh -> "使用主机当前值"
    L10nLocale.En -> "Use current host values"
    L10nLocale.Ja -> "ホストの現在の値を使う"
    L10nLocale.Ko -> "현재 호스트 값 사용"
    L10nLocale.Ru -> "Взять значения с хоста"
    L10nLocale.Es -> "Usar los valores del equipo"
}

@Composable
internal fun McpAdvancedPage(
    gateway: PluginSettingsGateway, controller: McpSettingsController, edit: McpAdvancedEdit,
    strings: L10n, modifier: Modifier, owner: CoroutineScope, close: () -> Unit,
) {
    val server = edit.server
    var refresh by remember { mutableIntStateOf(0) }
    var reading by remember { mutableStateOf(false) }
    var readJob by remember { mutableStateOf<Job?>(null) }
    var discard by remember { mutableStateOf(false) }
    var comparison by remember { mutableStateOf<Pair<PluginConfigEntryDetail, McpHostDraft>?>(null) }
    val before = edit.detail
    val initial = remember(before) { before?.advancedDraft() }
    val enabled = before?.writable == true && !edit.locked && !edit.saving && !reading
    val page = remember { controller.state.value.page }
    fun stillEditing(): Boolean = owner.isActive && gateway.isCurrent() && controller.state.value.let { state ->
        state.page === page && page is McpPageMode.Edit && state.servers.any { it === server } && state.acceptsRuntime(server.name)
    }
    fun adopt(row: PluginConfigEntryDetail, draft: McpHostDraft) {
        if (!stillEditing()) return
        edit.detail = row
        edit.draft = draft
        edit.replaced = false
        edit.locked = false
        edit.error = null
        comparison = null
    }
    fun withdraw() {
        edit.detail = null
        edit.draft = McpHostDraft()
        comparison = null
        edit.locked = true
        edit.error = strings.mcpAdvancedUnavailable
    }
    LaunchedEffect(refresh) {
        // Reopening while a write is in flight must not overwrite its draft.
        if (refresh == 0 && (edit.detail != null || edit.locked)) return@LaunchedEffect
        reading = true
        readJob = coroutineContext.job
        try {
            check(stillEditing())
            val row = gateway.readPluginConfig(server.id)
            ensureActive()
            check(row.entryId == server.id && stillEditing())
            val latest = row.advancedDraft()
            val kept = before?.let { restoreAdvancedEdits(it, edit.draft, row) }
            when {
                before == null || kept == latest -> adopt(row, latest)
                kept == null -> {
                    edit.replaced = true
                    edit.error = strings.mcpChangedElsewhere
                }
                !row.writable -> {
                    edit.locked = true
                    edit.error = strings.mcpAdvancedReadOnly
                }
                before.revision == row.revision && before.value == row.value -> adopt(row, kept)
                else -> {
                    // Keep the form visible until the user chooses which values to edit.
                    comparison = row to kept
                    edit.error = strings.pluginsSettingsChanged
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (!stillEditing() || failure.revokesPluginAccess()) withdraw()
            else edit.error = strings.mcpAdvancedUnavailable
        } finally {
            if (readJob === coroutineContext.job) {
                reading = false
                readJob = null
            }
        }
    }
    fun save() {
        if (before == null || !enabled || edit.saving || edit.locked || !stillEditing()) return
        val changes = try {
            edit.draft.advancedOps(before, strings)
        } catch (failure: McpHostProblem) {
            edit.error = failure.text
            return
        }
        if (changes.isEmpty()) { close(); return }
        edit.saving = true
        edit.error = null
        owner.launch {
            try {
                check(stillEditing())
                val updated = gateway.writePluginConfig(server.id, before.revision, changes)
                ensureActive()
                check(updated.entryId == server.id && stillEditing())
                // The basic editor can be used while the watch catches up to the confirmed write.
                edit.visible = false
                fun ownsForm() = owner.isActive && gateway.isCurrent() && controller.state.value.page === page
                try { controller.refreshAdvanced(server, ::ownsForm) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* the next form save still checks the original base */ }
                ensureActive()
                if (ownsForm()) close() else withdraw()
            } catch (cancelled: CancellationException) {
                if (!isActive) throw cancelled
                edit.locked = true
                edit.error = strings.hostCardUnconfirmed
            } catch (failure: Exception) {
                when {
                    !stillEditing() || failure.revokesPluginAccess() -> withdraw()
                    failure is DshRemoteException && failure.code == "plugin-config/entry-unavailable" -> {
                        edit.locked = true
                        edit.error = strings.mcpAdvancedUnavailable
                    }
                    failure is DshRemoteException && failure.code != "plugin-config/conflict" ->
                        edit.error = strings.stateSettingsInvalidValue
                    else -> {
                        edit.locked = true
                        edit.error = if (failure is DshRemoteException) strings.pluginsSettingsChanged else strings.hostCardUnconfirmed
                    }
                }
            } finally { edit.saving = false }
        }
    }
    fun back() {
        // A delayed read must not replace the draft underneath the discard confirmation.
        readJob?.cancel()
        when {
            edit.saving -> edit.visible = false
            initial != null && initial != edit.draft -> discard = true
            else -> close()
        }
    }
    BackHandler { back() }
    DshSettingsScaffold(title = strings.mcpAdvanced, modifier = modifier.testTag("mcp-advanced-form"),
        onNavigateBack = { back() }, backContentDescription = strings.commonBack, contentPadding = PaddingValues(16.dp),
        actions = {
            if (edit.saving || reading) {
                CircularProgressIndicator(Modifier.padding(horizontal = 16.dp).size(20.dp), strokeWidth = 2.dp)
            } else if (before?.writable == true && !edit.locked) {
                TextButton({ save() }, Modifier.testTag("mcp-advanced-save"), enabled = enabled) { Text(strings.commonSave) }
            }
        },
        bottomBar = {
            val error = edit.error
            val proposal = comparison
            if (error != null) Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(error, color = MaterialTheme.colorScheme.error)
                    when {
                        proposal != null -> Row(Modifier.fillMaxWidth()) {
                            TextButton({ adopt(proposal.first, proposal.second) },
                                Modifier.weight(1f).testTag("mcp-advanced-keep")) { Text(keepEdits(strings)) }
                            TextButton({ adopt(proposal.first, proposal.first.advancedDraft()) },
                                Modifier.weight(1f).testTag("mcp-advanced-latest")) { Text(useLatest(strings)) }
                        }
                        edit.replaced -> TextButton({ back() }) { Text(strings.commonBack) }
                        edit.locked || before == null -> TextButton(
                            { if (!reading) { reading = true; refresh++ } },
                            Modifier.testTag("mcp-advanced-refresh"), enabled = !reading,
                        ) { Text(if (before == null) strings.commonRetry else strings.pluginsRefresh) }
                    }
                }
            }
        }) {
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(server.name, style = MaterialTheme.typography.titleMedium)
                if (before != null) {
                    if (!before.writable) Text(strings.mcpAdvancedReadOnly)
                    fun change(value: McpHostDraft) {
                        if (enabled && !edit.saving && !edit.locked && edit.detail === before) {
                            edit.draft = value
                            edit.error = null
                        }
                    }
                    McpOptions(edit.draft, enabled, strings, ::change)
                    if (edit.draft.oauth) {
                        val update: (String, String) -> Unit = { key, value -> change(edit.draft.text(key, value)) }
                        McpInput(edit.draft, "requestTimeoutMs", strings.mcpOAuthRequestTimeout, enabled, update, "10")
                        McpInput(edit.draft, "authorizationTimeoutMs", strings.mcpOAuthWait, enabled, update, "600")
                    }
                }
            }
        }
    }
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text(strings.botsDiscardTitle) },
        dismissButton = { TextButton({ discard = false }) { Text(strings.commonCancel) } },
        confirmButton = { TextButton(close) { Text(strings.pluginConfigDiscard) } })
}
