package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import kotlinx.coroutines.*

class AgentInventoryActions(
    val channelLabel: (@Composable () -> String?)? = null,
    val channels: (() -> Unit)? = null,
    val settings: (() -> Unit)? = null,
    val signIn: (() -> Unit)? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentInventoryPage(
    chat: AgentChat, backend: AgentBackendInfo?, initial: InventoryPart, s: L10n,
    actions: AgentScreenActions, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var part by remember { mutableStateOf(initial) }
    var request by remember { mutableStateOf(AgentWorkId()) }
    var loaded by remember { mutableStateOf<AgentInventory?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var file by remember { mutableStateOf<AgentInstruction?>(null) }
    var selected by remember { mutableStateOf<AgentServer?>(null) }
    var changing by remember { mutableStateOf(false) }
    val controller = actions.activity
    val acp = chat.backendId.startsWith("acp:")
    val label = backend?.label ?: chat.backendId
    fun back() {
        when {
            changing -> Unit
            part == initial -> close()
            else -> part = initial
        }
    }
    fun reload() {
        selected = null
        file = null
        loaded = null
        error = null
        request = AgentWorkId()
    }
    BackHandler(onBack = ::back)
    LaunchedEffect(request, chat.activity.visit) {
        val owner = request
        try {
            val data = controller.inventory(chat)
            if (owner === request && isActive) {
                loaded = data
                if (data == null) error = s.agentInventoryLater
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (owner === request && isActive) error = if (e is DshRemoteException &&
                e.code in listOf("agent-backends/unknown-op", "agent-backends/unsupported")
            ) s.agentInventoryUpdateHostHint else s.agentInventoryFailed
        }
    }
    val inventory = loaded
    fun active() = scope.isActive && inventory === loaded && !changing && selected == null && file == null
    var keys by remember(chat.activity.attachment) { mutableStateOf(false) }
    val keyPage = actions.keyPage
    if (keys && keyPage != null) {
        keyPage(chat.backendId, { keys && scope.isActive && actions.ownsComposer(chat) }) { keys = false }
        return
    }
    val editing = file
    if (inventory != null && editing != null) {
        key(editing) {
            InstructionEditor(chat, inventory, editing, s, controller, current = {
                loaded === inventory && file === editing && scope.isActive
            }, close = { file = null }, saved = ::reload)
        }
        return
    }
    val server = selected
    if (inventory != null && server != null) {
        fun choose(reconnect: Boolean) {
            if (selected !== server || changing || loaded !== inventory ||
                !inventory.canManage(chat, server, reconnect)) return
            selected = null
            changing = true
            message = null
            scope.launch {
                try {
                    if (!controller.server(chat, inventory, server, reconnect)) message = s.agentInventoryLater
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    message = s.agentMcpActionFailed(s.commonSaveFailed)
                } finally {
                    changing = false
                    if (isActive && loaded === inventory) reload()
                }
            }
        }
        DshBottomSheet(title = server.name, closeContentDescription = s.commonClose,
            onDismissRequest = { if (selected === server) selected = null }) {
            if (inventory.canManage(chat, server, true)) DshSettingsRow(s.agentMcpReconnect,
                Modifier.testTag("agent-mcp-reconnect"), onClick = { choose(true) })
            if (inventory.canManage(chat, server, false)) DshSettingsRow(
                if (server.disabled) s.agentMcpEnable else s.agentMcpDisable,
                Modifier.testTag("agent-mcp-toggle"), onClick = { choose(false) })
        }
    }
    val title = when (part) {
        InventoryPart.Settings -> label
        InventoryPart.Mcp -> s.agentInventoryMcp
        InventoryPart.Skills -> s.agentInventorySkills
        InventoryPart.Instructions -> s.agentInventoryInstructions
    }
    val note = if (!acp) s.agentInventoryNote(label) else if (part == InventoryPart.Mcp)
        s.agentInventoryMcpClientOnly else s.agentInventoryCliManaged
    fun count(n: Int) = if (acp) null else if (n == 0) s.agentInventoryNone else s.agentInventoryCount(n.toLong())
    val routes = actions.inventoryActions
    val route = if (part == InventoryPart.Settings) routes?.channelLabel?.invoke() else null
    val currentBackend by rememberUpdatedState(backend)
    val currentRoute by rememberUpdatedState(route)
    fun settingsActive() = active() && part == InventoryPart.Settings && !keys && actions.ownsComposer(chat) &&
        backend === currentBackend && route == currentRoute
    key(part) {
        DshSettingsScaffold(title, Modifier.testTag("agent-inventory"), onNavigateBack = ::back,
            backContentDescription = s.commonBack, actions = {
                TextButton({ message = null; reload() }, enabled = !changing && (inventory != null || error != null)) {
                    Text(s.pluginsRefresh)
                }
            }) {
            if (part == InventoryPart.Settings) item {
                DshSettingsSection(title = s.agentSettingsTitle) {
                    if (backend?.offerSignIn == true && routes?.signIn != null) DshSettingsRow(s.agentSettingsSignIn,
                        Modifier.testTag("agent-inventory-login"),
                        subtitle = if (backend.signInMissing) s.agentSignInMissing else null,
                        leading = { ChatGlyph(0xe0b9) }, onClick = { if (settingsActive()) routes.signIn.invoke() })
                    if (route != null && routes?.channels != null) {
                        DshSettingsRow(s.agentSettingsChannels, Modifier.testTag("agent-settings-channels"),
                            subtitle = route, leading = { ChatGlyph(0xe0b4) },
                            onClick = { if (settingsActive()) routes.channels.invoke() })
                    } else if (routes != null && backend != null && backend.id in agentKeyBackends && keyPage != null) {
                        val pi = backend.id == "acp:pi"
                        DshSettingsRow(if (pi) s.agentProvidersCustom else s.agentSettingsApi,
                            Modifier.testTag("agent-settings-keys"), leading = { ChatGlyph(0xe0b4) },
                            subtitle = when (backend.id) {
                                "acp:pi" -> s.agentProvidersCustomHint
                                "acp:agy" -> s.agentApiKeyGeminiHint
                                "claude" -> s.agentApiKeyClaudeHint
                                else -> s.agentApiKeyCodexHint
                            }, onClick = { if (settingsActive()) keys = true })
                    }
                    if (routes?.settings != null) DshSettingsRow(s.agentSettingsTitle,
                        Modifier.testTag("agent-inventory-settings"), subtitle = s.agentSettingsEntryHint,
                        leading = { ChatGlyph(0xe03c) }, onClick = { if (settingsActive()) routes.settings.invoke() })
                    DshSettingsRow(s.commonVersion, value = backend?.version ?: "—")
                    if (backend?.id?.startsWith("acp:custom-") == true && actions.onCustom != null) {
                        DshSettingsRow(s.agentCustomTitle, Modifier.testTag("agent-settings-custom"),
                            subtitle = s.agentCustomEntryHint, onClick = { if (settingsActive()) actions.onCustom.invoke() })
                    }
                }
            }
            message?.let { failure -> item { Text(failure, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) } }
            if (changing || inventory == null && error == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (error != null) item { DshSettingsSection {
                DshSettingsRow(s.commonRetry, subtitle = error, onClick = ::reload)
            } }
            if (inventory == null) return@DshSettingsScaffold
            when (part) {
                InventoryPart.Settings -> item {
                    DshSettingsSection(title = s.agentInventoryGroup) {
                        DshSettingsRow(s.agentInventoryMcp, subtitle = s.agentInventoryMcpClientOnly.takeIf { acp },
                            value = count(inventory.servers.size), leading = { ChatGlyph(0xe0a1) },
                            onClick = { if (active()) part = InventoryPart.Mcp })
                        DshSettingsRow(s.agentInventorySkills, subtitle = s.agentInventoryCliManaged.takeIf { acp },
                            value = count(inventory.skills.size + inventory.subagents.size),
                            onClick = { if (active()) part = InventoryPart.Skills })
                        DshSettingsRow(s.agentInventoryInstructions, subtitle = s.agentInventoryCliManaged.takeIf { acp },
                            value = count(inventory.files.size), leading = { ChatGlyph(0xe04c) },
                            onClick = { if (active()) part = InventoryPart.Instructions })
                    }
                }
                InventoryPart.Mcp -> item {
                    DshSettingsSection(footer = note) {
                        if (inventory.servers.isEmpty()) DshSettingsRow(if (acp) s.agentInventoryMcpClientOnly else s.agentInventoryNoMcp)
                        inventory.servers.forEachIndexed { index, row ->
                            val writable = inventory.canManage(chat, row, true) || inventory.canManage(chat, row, false)
                            DshSettingsRow(row.name, Modifier.testTag("agent-mcp-$index"),
                                subtitle = row.detail(s, acp), leading = { ChatGlyph(0xe0a1) },
                                enabled = !changing, onClick = if (!writable) null else {
                                    { if (active() && part == InventoryPart.Mcp) selected = row }
                                })
                        }
                    }
                }
                InventoryPart.Skills -> {
                    if (inventory.skills.isEmpty() && inventory.subagents.isEmpty()) item {
                        Text(if (acp) s.agentInventoryCliManaged else s.agentInventoryNoSkills, Modifier.padding(16.dp))
                    }
                    if (inventory.skills.isNotEmpty()) item {
                        DshSettingsSection(title = s.agentContextSkills, footer = note) {
                            inventory.skills.forEach { DshSettingsRow(it.name, subtitle = it.description) }
                        }
                    }
                    if (inventory.subagents.isNotEmpty()) item {
                        DshSettingsSection(title = s.hubTabSubagents) {
                            inventory.subagents.forEach { DshSettingsRow(it.name, subtitle = it.description) }
                        }
                    }
                }
                InventoryPart.Instructions -> item {
                    DshSettingsSection(footer = note) {
                        if (inventory.files.isEmpty()) DshSettingsRow(if (acp) s.agentInventoryCliManaged else s.agentInventoryNoInstructions)
                        inventory.files.forEachIndexed { index, row ->
                            DshSettingsRow(row.name, Modifier.testTag("agent-instruction-$index"),
                                subtitle = row.detail(s), leading = { ChatGlyph(0xe04c) },
                                enabled = inventory.canEdit(chat, row), onClick = {
                                    if (active() && part == InventoryPart.Instructions) file = row
                                })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InstructionEditor(
    chat: AgentChat, inventory: AgentInventory, file: AgentInstruction, s: L10n,
    controller: AgentActivityController, current: () -> Boolean, close: () -> Unit, saved: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var retry by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf<String?>(if (file.exists) null else "") }
    var value by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        if (!file.exists) return@LaunchedEffect
        error = null
        try {
            val read = controller.instruction(chat, inventory, file)
            if (isActive && current()) {
                if (read == null) error = s.agentInventoryLater
                else {
                    loaded = read
                    value = read
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (isActive && current()) error = s.agentInstructionLoadFailed
        }
    }
    fun back() {
        if (saving || !current()) return
        if (loaded != null && value != loaded) discard = true else close()
    }
    fun save() {
        if (saving || discard || !current() || loaded == null || loaded == value) return
        val submission = value
        saving = true
        error = null
        scope.launch {
            try {
                if (current() && controller.saveInstruction(chat, inventory, file, submission)) {
                    if (isActive && current()) saved()
                } else error = s.agentInventoryLater
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isActive && current()) error = s.commonSaveFailedRetry
            } finally {
                saving = false
            }
        }
    }
    BackHandler(onBack = ::back)
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text(s.pluginConfigUnsaved) },
        confirmButton = { TextButton({ if (current()) close() }) { Text(s.pluginConfigDiscard) } },
        dismissButton = { TextButton({ discard = false }) { Text(s.commonCancel) } })
    DshSettingsScaffold(file.name, onNavigateBack = ::back, backContentDescription = s.commonBack, actions = {
        TextButton(::save, enabled = !saving && loaded != null && loaded != value) { Text(s.commonSave) }
    }) {
        item { Text(file.path, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium) }
        if (saving || loaded == null && error == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        error?.let { reason -> item {
            DshSettingsRow(reason, onClick = if (loaded != null) null else ({ retry++ }))
        } }
        if (loaded != null) item {
            OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth().padding(16.dp)
                .testTag("agent-instruction-text"), enabled = !saving, minLines = 12, maxLines = 24,
                placeholder = { Text(s.agentInstructionPlaceholder) })
        }
    }
}
