package io.github.kouzakiumi.dsh_pocket.shell

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShareFile
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.NativeShareIntake
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceSnapshot
import io.github.kouzakiumi.dsh_pocket.settings.LocalWebHomeLaunch
import io.github.kouzakiumi.dsh_pocket.settings.PluginWebHost
import io.github.kouzakiumi.dsh_pocket.settings.WebHome
import io.github.kouzakiumi.dsh_pocket.settings.WebHomeDraft
import io.github.kouzakiumi.dsh_pocket.settings.WebLaunch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun ShellEntry.Page.hostRoute(): Any? = when (page) {
    ShellPage.Plugins -> PluginSettingsPage(plugin)
    ShellPage.Agents -> AgentSettingsPage
    ShellPage.Media -> MediaSettingsPage
    ShellPage.Channels -> ChannelSettingsPage
    ShellPage.Providers -> ProviderSettingsPage
    ShellPage.Schedules -> ScheduleSettingsPage()
    ShellPage.Permissions, ShellPage.Presets, ShellPage.Account,
    ShellPage.Personalization, ShellPage.ReplyPrefs -> HostSettingsPage(page)
    ShellPage.EngineSettings, ShellPage.WebSearch, ShellPage.Subagent,
    ShellPage.PluginInventory, ShellPage.AgentLoop, ShellPage.Shell -> EngineSettingsPage(page.engineNamespace)
    else -> null
}

/** In Web mode an explicit “Open in Web” from a native subpage targets the
 * existing login. The outer settings menu and the host navigator each supply
 * the correct return path through returnToChat. */
@Composable
internal fun WithWebHomeLaunch(
    model: ChatHostModel, carrier: DshCarrier, enabled: Boolean, returnToChat: () -> Unit,
    content: @Composable () -> Unit,
) {
    val visit = model.webVisit
    val relay = model.relayHost
    // Keep the NavHost in one composition slot while the directory resolves.
    val available by rememberUpdatedState(enabled && !model.safeMode && !model.agentOnly && (relay || visit != null))
    val launch: ((WebLaunch) -> Unit)? = if (!available) null else { request ->
        if (available && model.owns(carrier) && !model.safeMode && !model.agentOnly &&
            model.status != ChatHomeStatus.SignInRequired && model.relayHost == relay &&
            (relay || model.webVisit === visit)
        ) {
            if (!relay) visit?.request(request)
            returnToChat()
        }
    }
    CompositionLocalProvider(LocalWebHomeLaunch provides launch, content = content)
}

@Composable
internal fun WebHomeRoute(
    s: L10n, model: ChatHostModel, carrier: DshCarrier, shell: ShellModel, options: ShellOptions,
    request: ShellDelivery?, open: (Any) -> Unit, onSettings: () -> Unit,
    workspace: @Composable (WorkspaceActions, WorkspaceSnapshot, () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val host = remember(carrier, model.safeMode) { if (model.safeMode) null else model.pluginWeb(carrier) }
    val actions = model.workspaceActions
    val registry = model.workspace
    val page = model.webVisit
    val status = when {
        model.status == ChatHomeStatus.Failed || model.workspaceFailed -> ChatHomeStatus.Failed
        actions == null -> ChatHomeStatus.Loading
        else -> model.status
    }
    val failed by shell.saveFailed.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf<WebHomeDraft?>(null) }
    var issue by remember { mutableStateOf<String?>(null) }
    var manage by remember { mutableStateOf(false) }
    var switching by remember(carrier) { mutableStateOf(false) }
    val live = { model.owns(carrier) && !model.safeMode && !model.agentOnly &&
        model.status != ChatHomeStatus.SignInRequired && shell.configuration.value?.getOrNull()?.options?.webHome == true }
    val relay = model.relayHost
    // A relay landing has no script target. Directory updates must never reopen the lease.
    key(if (relay) carrier else page) {
        // Reporting a session updates the remembered destination for a later visit, not this WebView's key.
        val landing = remember { page?.session }
        val newChat = remember { page?.newChat == true && landing == null }
        WebHome(host, landing, newChat, model.managedLocal, model.relayHost, options.webPhoneLayout, s,
            current = { live() && (relay || model.webVisit === page && page != null) },
            onSession = { id -> if (page != null && live()) model.webSession(carrier, page, id) },
            restore = { page?.session }, launch = page?.launch,
            onLaunched = { item -> if (live() && model.webVisit === page) page?.delivered(item) },
            onNative = { if (model.owns(carrier)) shell.change { interfaceMode(false) } },
            onSettings = onSettings, onHost = { if (model.owns(carrier)) switching = true },
            onBack = { context.findComponentActivity()?.moveTaskToBack(true) },
            pending = host != null && page == null && status != ChatHomeStatus.Failed,
            retry = if (host != null && page == null && status == ChatHomeStatus.Failed) ({
                if (model.owns(carrier)) {
                    model.refresh()
                    model.followWorkspace()
                }
            }) else null,
            saveFailed = failed, draft = draft, onDraftResult = { item, error ->
                if (item === draft) {
                    draft = null
                    issue = error
                }
            })
    }
    // The handle opens the same host chooser as the native drawer. Only its
    // final row opens the remote directory. Back leaves the WebView in place.
    if (switching) {
        fun go(destination: Any) {
            if (switching && model.owns(carrier)) {
                switching = false
                open(destination)
            }
        }
        RemoteHostPicker(s, model, carrier, null, switcher = HostSwitcher(
            hive = { go(RoomsRoute()) }, manage = { go(RemoteHostsPage) },
            agents = { go(AgentSettingsPage) }, selectAgent = { go(SelectedBackend(it)) },
        ), onBack = { switching = false })
    }
    if (manage && actions != null && registry != null) workspace(actions, registry) { manage = false }
    val incoming = request?.entry
    if (request != null && incoming != null && !incoming.opensRemote() &&
        (incoming as? ShellEntry.Page)?.page?.availableBeforeLogin != true) {
        if (incoming is ShellEntry.Compose && draft == null) {
            if (relay) {
                // Never inject drafts or files into a tunnel. Offer the original text fallback
                // only on an explicit copy gesture, without opening any incoming URI.
                val share = incoming.share
                val text = share?.text.orEmpty().trim()
                val files = incoming.replay != null || !share?.images.isNullOrEmpty() ||
                    !share?.files.isNullOrEmpty() || (share?.skipped ?: 0) > 0
                if (text.isEmpty()) EntryProblem(if (files) s.webAttachmentFailed else s.webTargetNotLoaded, s) {
                    model.finishEntry(request)
                } else AlertDialog(
                    onDismissRequest = { model.finishEntry(request) }, title = { Text(s.commonCopy) },
                    text = { Text(text.take(1200) + if (files) "\n\n" + s.webAttachmentFailed else "") },
                    confirmButton = {
                        TextButton(onClick = {
                            if (live() && shell.inbox.current === request) {
                                issue = try {
                                    checkNotNull(context.getSystemService(ClipboardManager::class.java))
                                        .setPrimaryClip(ClipData.newPlainText(s.commonCopy, text))
                                    s.webTextCopied
                                } catch (_: Exception) { s.commonFailedTryAgain }
                                model.finishEntry(request)
                            }
                        }) { Text(s.commonCopy) }
                    },
                    dismissButton = {
                        TextButton(onClick = { model.finishEntry(request) }) { Text(s.commonCancel) }
                    },
                )
            } else if (host == null || PluginWebHost.views == null) {
                EntryProblem(s.webHostUnavailable, s) { model.finishEntry(request) }
            } else EntryDraftDialog(model, request, incoming, s, status, actions, webDraft = {
                fun owns() = live() && shell.inbox.current === request && model.workspaceActions === actions
                if (owns() && !request.creating && actions != null) {
                    request.creating = true
                    scope.launch {
                        try {
                            val files = mutableListOf<IncomingShareFile>()
                            var remaining = WebHomeDraft.MAX_BYTES
                            incoming.replay?.let {
                                remaining -= it.bytes.size
                                require(remaining >= 0)
                                files += it
                            }
                            incoming.share?.let { share ->
                                for (uri in share.images + share.files) {
                                    check(owns())
                                    val file = requireNotNull(NativeShareIntake.readFile(context, uri, remaining))
                                    remaining -= file.bytes.size
                                    files += file
                                }
                            }
                            check(owns())
                            draft = WebHomeDraft(incoming.share?.text.orEmpty().trim(), files)
                            model.finishEntry(request)
                        } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) {
                            request.failure = true
                        } finally { request.creating = false }
                    }
                }
            })
        } else LaunchedEffect(request, status, actions) {
            if (shell.inbox.current === request && model.owns(carrier)) when (incoming) {
                is ShellEntry.Recent -> if (status == ChatHomeStatus.Ready) {
                    model.openRecent(request, s.webChatGone)
                    if (model.error == s.webChatGone) {
                        issue = model.error
                        model.error = null
                    }
                }
                is ShellEntry.Page -> {
                    if (incoming.page == ShellPage.Workspaces) {
                        if (actions == null || actions !== model.workspaceActions) return@LaunchedEffect
                        manage = true
                    } else incoming.hostRoute()?.let(open)
                    model.finishEntry(request)
                }
                else -> Unit
            }
        }
    }
    issue?.let { message -> EntryProblem(message, s) { issue = null } }
}
