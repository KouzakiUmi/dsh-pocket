package io.github.kouzakiumi.dsh_pocket.settings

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
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*

/** The chat's control registration is the outer composition key. Never resume an unopened chat. */
@Composable
fun SessionWorktreeRow(carrier: DshCarrier, session: String, s: L10n, under: Boolean, current: () -> Boolean) {
    if (session.isBlank() || !current() || !carrier.allowsEndpoint("worktreeUi/follow")) return
    val revision = pluginSurfaceRevision.longValue
    key(PresetOwnerKey(carrier), session, revision) {
        val host = rememberPaneHost(carrier) { current() && revision == pluginSurfaceRevision.longValue }
        val client = remember { WorktreeClient(host, session) }
        var supported by remember { mutableStateOf(false) }
        var open by remember { mutableStateOf(false) }
        LaunchedEffect(client) {
            supported = try {
                client.supported() && host.live()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                false
            }
        }
        if (supported) {
            SessionOverviewSetting(s.pluginConfigNameWorktree, s.commonOpen, under, 0xe023, "overview-worktree") {
                if (host.live()) open = true
            }
            if (open) WorktreeSheet(client, s) { open = false }
        }
    }
}

private fun WorktreeReading.status(s: L10n) = when {
    creating -> s.worktreeCreating
    missing -> s.worktreeMissing
    waiting -> s.worktreeWaiting
    requested -> s.worktreePending
    else -> s.pluginConfigNameWorktree
}

private fun WorktreeAction.label(s: L10n) = when (this) {
    WorktreeAction.Request -> s.worktreeUse
    WorktreeAction.Cancel -> s.worktreeCancel
    WorktreeAction.Stop -> s.worktreeStop
    WorktreeAction.Retry -> s.commonRetry
    WorktreeAction.Fetched -> s.worktreeFetched
    WorktreeAction.Restore -> s.worktreeRestore
    WorktreeAction.Leave -> s.worktreeLeave
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorktreeSheet(client: WorktreeClient, s: L10n, close: () -> Unit) {
    val host = client.host
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var reload by remember { mutableIntStateOf(0) }
    var reading by remember { mutableStateOf<WorktreeReading?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun dismiss() { if (!busy) close() }
    LaunchedEffect(client, reload, lifecycle) {
        var first = true
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            loading = true
            reading = null
            try {
                if (!client.supported()) return@repeatOnLifecycle
                if (!first) host.optional { client.revisit() }
                first = false
                client.follow { state ->
                    reading = state
                    loading = false
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // The sheet offers an explicit fresh read. It never retries a write on reconnect.
            } finally {
                reading = null
                loading = false
            }
        }
    }
    val shown = reading
    val canDismiss by rememberUpdatedState(!busy)
    val sheet = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || canDismiss },
    )
    DshBottomSheet(
        onDismissRequest = { if (canDismiss) close() else scope.launch { sheet.show() } },
        title = shown?.status(s) ?: s.pluginConfigNameWorktree,
        closeContentDescription = s.commonClose,
        sheetState = sheet,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (busy || loading || shown?.inspecting == true || shown?.creating == true) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (shown == null && !loading) {
                Text(s.worktreeUnavailable)
                TextButton({ if (host.live()) reload++ }, enabled = !busy) { Text(s.commonRetry) }
            }
            if (shown != null) {
                shown.location?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                (shown.branch ?: shown.current)?.let { Text(it) }
                if (shown.failed || failed) Text(s.worktreeFailed, color = MaterialTheme.colorScheme.error)
                if (shown.blocker == "read-only" || shown.blocker == "outside-writable-root") Text(s.worktreeBlocked)
                else if (!shown.inspecting && !shown.creating && shown.actions.isEmpty() && shown.branch == null) {
                    Text(s.worktreeUnavailable)
                }
                fun submit(action: WorktreeAction, base: String? = null, name: String? = null) {
                    if (busy || reading !== shown || !host.live() || !scope.isActive) return
                    busy = true
                    failed = false
                    scope.launch {
                        try {
                            client.apply(action, shown, base, name) { reading === shown && host.live() }
                            if (host.live()) close()
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            busy = false
                        }
                    }
                }
                for (action in shown.actions) {
                    if (!host.allows(action.endpoint)) continue
                    if (action == WorktreeAction.Request) key(shown.base, shown.name) {
                        WorktreeRequest(client, shown, s, busy) { base, name -> submit(action, base, name) }
                    } else {
                        TextButton({ submit(action) }, Modifier.fillMaxWidth().testTag("worktree-$action"), enabled = !busy) {
                            Text(action.label(s))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorktreeRequest(
    client: WorktreeClient, shown: WorktreeReading, s: L10n, busy: Boolean, submit: (String?, String) -> Unit,
) {
    var name by remember { mutableStateOf(shown.name.orEmpty()) }
    var base by remember { mutableStateOf(shown.base) }
    var picking by remember { mutableStateOf(false) }
    if (client.host.allows("worktreeUi/worktreeBases")) {
        DshSettingsRow(s.worktreeBase, Modifier.testTag("worktree-base"), subtitle = base ?: "HEAD",
            enabled = !busy, onClick = { picking = !picking })
    }
    if (picking) {
        var query by remember { mutableStateOf("") }
        var attempt by remember { mutableIntStateOf(0) }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
            enabled = !busy, label = { Text(s.worktreeSearch) })
        TextButton({ base = null; picking = false }, enabled = !busy) { Text("HEAD") }
        key(query, attempt) {
            var branches by remember { mutableStateOf<Map<String, String>?>(null) }
            var error by remember { mutableStateOf(false) }
            LaunchedEffect(query, attempt) {
                if (query.isNotEmpty()) delay(250)
                try {
                    branches = client.bases(query)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    error = true
                }
            }
            if (error) TextButton({ attempt++ }, enabled = !busy) { Text(s.commonRetry) }
            else if (branches == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            val currentBranches = branches
            if (!error && currentBranches != null) {
                val page = worktreeBranchPage(currentBranches)
                if (page.shown.isEmpty()) {
                    Text(
                        s.commonNoResults,
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("worktree-branches-empty"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    page.shown.forEach { (ref, label) ->
                        DshSettingsRow(label, subtitle = ref, enabled = !busy,
                            onClick = { base = ref; picking = false })
                    }
                    if (page.truncated) {
                        Text(
                            "${page.shown.size} / ${page.total} · ${s.worktreeSearch}",
                            Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("worktree-branches-truncated"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().testTag("worktree-name"),
        enabled = !busy, singleLine = true, label = { Text(s.worktreeName) }, placeholder = { Text(shown.prefix.orEmpty()) })
    Button({ submit(base, name) }, Modifier.fillMaxWidth().testTag("worktree-request"), enabled = !busy && !picking) {
        Text(s.worktreeUse)
    }
}
