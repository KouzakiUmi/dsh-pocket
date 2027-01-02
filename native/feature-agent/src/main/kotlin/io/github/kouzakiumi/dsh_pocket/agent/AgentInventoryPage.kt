package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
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

/** Each Host detection creates fresh rows, even when every visible field is unchanged. */
private class InventoryBackend(private val row: AgentBackendInfo?) {
    override fun equals(other: Any?) = other is InventoryBackend && other.row === row
    override fun hashCode() = System.identityHashCode(row)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentInventoryPage(
    chat: AgentChat, backend: AgentBackendInfo?, initial: InventoryPart, s: L10n,
    actions: AgentScreenActions, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val lists = remember { InventoryPart.entries.associateWith { LazyListState() } }
    val folded = remember { mutableStateMapOf<String, Boolean>() }
    var search by remember { mutableStateOf("") }
    val controller = actions.activity
    val initialInventory = remember(chat.activity.attachment, chat.key) { controller.peekInventory(chat) }
    var reading by remember(chat.activity.attachment, chat.key) { mutableStateOf(initialInventory == null) }
    var detail by remember { mutableStateOf<AgentResource?>(null) }
    var part by remember { mutableStateOf(initial) }
    var request by remember { mutableStateOf(AgentWorkId()) }
    var forceRefresh by remember(chat.activity.attachment, chat.key) { mutableStateOf(false) }
    var loaded by remember(chat.activity.attachment, chat.key) { mutableStateOf<AgentInventory?>(initialInventory) }
    var error by remember(chat.activity.attachment, chat.key) { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var file by remember { mutableStateOf<AgentInstruction?>(null) }
    var selected by remember { mutableStateOf<AgentServer?>(null) }
    var changing by remember { mutableStateOf(false) }
    val acp = chat.backendId.startsWith("acp:")
    val label = backend?.label ?: chat.backendId
    fun back() {
        when {
            changing -> Unit
            part == initial -> close()
            else -> part = initial
        }
    }
    fun reload(force: Boolean = true) {
        selected = null
        file = null
        detail = null
        reading = true
        error = null
        forceRefresh = force
        request = AgentWorkId()
    }
    BackHandler(onBack = ::back)
    LaunchedEffect(request, chat.activity.attachment) {
        if (!forceRefresh && loaded != null) {
            reading = false
            return@LaunchedEffect
        }
        val owner = request
        val refresh = forceRefresh
        try {
            val data = controller.inventory(chat, refresh = refresh)
            if (owner === request && isActive) {
                if (data != null) loaded = data
                else error = s.agentInventoryLater
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (owner === request && isActive) error = if (e is DshRemoteException &&
                e.code in listOf("agent-backends/unknown-op", "agent-backends/unsupported")
            ) s.agentInventoryUpdateHostHint else s.agentInventoryFailed
        } finally {
            if (owner === request && isActive) reading = false
        }
    }
    val inventory = loaded
    fun active() = scope.isActive && inventory === loaded && !changing && selected == null && file == null && detail == null
    val canEdit = !changing && !reading && error == null
    var keys by remember(chat.activity.attachment) { mutableStateOf(false) }
    val keyPage = actions.keyPage
    if (keys && keyPage != null) {
        keyPage(chat.backendId, { keys && scope.isActive && actions.ownsComposer(chat) }) { keys = false }
        return
    }
    val editing = file
    detail?.let { resource ->
        DshBottomSheet(title = resource.name, closeContentDescription = s.commonClose,
            onDismissRequest = { if (detail === resource) detail = null }) {
            Text(resource.description.orEmpty(), Modifier.verticalScroll(rememberScrollState()).padding(16.dp))
        }
    }
    if (inventory != null && editing != null) {
        key(editing) {
            InstructionEditor(chat, inventory, editing, s, controller, current = {
                loaded === inventory && file === editing && scope.isActive
            }, close = { file = null }, saved = { reload(force = true) })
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
    fun count(n: Int) = if (n > 0) s.agentInventoryCount(n.toLong()) else if (acp) null else s.agentInventoryNone
    val routes = actions.inventoryActions
    val route = if (part == InventoryPart.Settings) routes?.channelLabel?.invoke() else null
    val query = search.trim()
    val skills = remember(inventory, query) { inventory?.skills.orEmpty().matching(query) }
    val agents = remember(inventory, query) { inventory?.subagents.orEmpty().matching(query) }
    key(part) {
        DshSettingsScaffold(title, Modifier.testTag("agent-inventory"), onNavigateBack = ::back,
            listState = lists.getValue(part), listModifier = Modifier.testTag("agent-inventory-list"),
            itemSpacing = if (part == InventoryPart.Skills) 0.dp else DshSettingsMetrics.groupGap,
            backContentDescription = s.commonBack, actions = {
                if (reading || changing) CircularProgressIndicator(Modifier.padding(horizontal = 16.dp).size(20.dp),
                    strokeWidth = 2.dp)
                else TextButton({ if (active() && !reading) { message = null; reload() } },
                    Modifier.testTag("agent-inventory-refresh")) {
                    Text(s.pluginsRefresh)
                }
            }, bottomBar = {
                error?.let { failure ->
                    Surface(color = DshThemeTokens.surfaces.sheet.fallbackFill) {
                        DshSettingsRow(failure, Modifier.navigationBarsPadding().testTag("agent-inventory-retry"),
                            value = s.commonRetry, showChevron = false,
                            leading = { Icon(DshIcons.Warning, null, tint = DshThemeTokens.colors.warning) },
                            onClick = { if (active() && !reading) reload() })
                    }
                }
            }) {
            if (part == InventoryPart.Settings) item {
                // Reusing a clickable node would forward a delayed tap to the replacement row.
                key(InventoryBackend(backend), route) {
                    val visit = rememberCoroutineScope()
                    fun settingsActive() = visit.isActive && active() && part == InventoryPart.Settings &&
                        !keys && actions.ownsComposer(chat)
                    DshSettingsSection(title = s.agentSettingsTitle) {
                        var hasRow = false
                        if (backend?.offerSignIn == true && routes?.signIn != null) {
                            DshSettingsRow(s.agentSettingsSignIn,
                                Modifier.testTag("agent-inventory-login"),
                                subtitle = if (backend.signInMissing) s.agentSignInMissing else null,
                                leading = { ChatGlyph(0xe0b9) }, onClick = { if (settingsActive()) routes.signIn.invoke() })
                            hasRow = true
                        }
                        if (route != null && routes?.channels != null) {
                            if (hasRow) DshSettingsDivider()
                            DshSettingsRow(s.agentSettingsChannels, Modifier.testTag("agent-settings-channels"),
                                subtitle = route, leading = { ChatGlyph(0xe0b4) },
                                onClick = { if (settingsActive()) routes.channels.invoke() })
                            hasRow = true
                        } else if (routes != null && backend != null && backend.id in agentKeyBackends && keyPage != null) {
                            if (hasRow) DshSettingsDivider()
                            val pi = backend.id == "acp:pi"
                            DshSettingsRow(if (pi) s.agentProvidersCustom else s.agentSettingsApi,
                                Modifier.testTag("agent-settings-keys"), leading = { ChatGlyph(0xe0b4) },
                                subtitle = when (backend.id) {
                                    "acp:pi" -> s.agentProvidersCustomHint
                                    "acp:agy" -> s.agentApiKeyGeminiHint
                                    "claude" -> s.agentApiKeyClaudeHint
                                    else -> s.agentApiKeyCodexHint
                                }, onClick = { if (settingsActive()) keys = true })
                            hasRow = true
                        }
                        if (routes?.settings != null) {
                            if (hasRow) DshSettingsDivider()
                            DshSettingsRow(s.agentSettingsTitle,
                                Modifier.testTag("agent-inventory-settings"), subtitle = s.agentSettingsEntryHint,
                                leading = { ChatGlyph(0xe03c) }, onClick = { if (settingsActive()) routes.settings.invoke() })
                            hasRow = true
                        }
                        if (hasRow) DshSettingsDivider()
                        DshSettingsRow(s.commonVersion, value = backend?.version ?: "—")
                        if (backend?.id?.startsWith("acp:custom-") == true && actions.onCustom != null) {
                            DshSettingsDivider()
                            DshSettingsRow(s.agentCustomTitle, Modifier.testTag("agent-settings-custom"),
                                subtitle = s.agentCustomEntryHint, onClick = { if (settingsActive()) actions.onCustom.invoke() })
                        }
                    }
                }
            }
            message?.let { failure -> item { Text(failure, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) } }
            if (inventory == null) return@DshSettingsScaffold
            when (part) {
                InventoryPart.Settings -> item {
                    DshSettingsSection(title = s.agentInventoryGroup) {
                        DshSettingsRow(s.agentInventoryMcp, subtitle = s.agentInventoryMcpClientOnly.takeIf { acp },
                            value = count(inventory.servers.size), leading = { ChatGlyph(0xe0a1) },
                            onClick = { if (active()) part = InventoryPart.Mcp })
                        DshSettingsDivider()
                        DshSettingsRow(s.agentInventorySkills, Modifier.testTag("agent-inventory-skills"),
                            subtitle = s.agentInventoryCliManaged.takeIf { acp && inventory.skills.isEmpty() && inventory.subagents.isEmpty() },
                            leading = { ChatGlyph(0xe0a2) },
                            value = count(inventory.skills.size + inventory.subagents.size),
                            onClick = { if (active()) part = InventoryPart.Skills })
                        DshSettingsDivider()
                        DshSettingsRow(s.agentInventoryInstructions, subtitle = s.agentInventoryCliManaged.takeIf { acp && inventory.files.isEmpty() },
                            value = count(inventory.files.count { it.exists }), leading = { ChatGlyph(0xe04c) },
                            onClick = { if (active()) part = InventoryPart.Instructions })
                    }
                }
                InventoryPart.Mcp -> item {
                    DshSettingsSection(footer = note) {
                        if (inventory.servers.isEmpty()) DshSettingsRow(if (acp) s.agentInventoryMcpClientOnly else s.agentInventoryNoMcp)
                        inventory.servers.forEachIndexed { index, row ->
                            if (index > 0) DshSettingsDivider()
                            val writable = inventory.canManage(chat, row, true) || inventory.canManage(chat, row, false)
                            DshSettingsRow(row.name, Modifier.testTag("agent-mcp-$index"),
                                subtitle = row.detail(s, acp), leading = { ChatGlyph(0xe0a1) },
                                enabled = !writable || canEdit, onClick = if (!writable) null else {
                                    { if (active() && !reading && error == null && part == InventoryPart.Mcp) selected = row }
                                })
                        }
                    }
                }
                InventoryPart.Skills -> {
                    if (inventory.skills.isEmpty() && inventory.subagents.isEmpty()) item {
                        Text(if (acp) s.agentInventoryCliManaged else s.agentInventoryNoSkills, Modifier.padding(16.dp))
                    } else {
                        item("search") {
                            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth()
                                .padding(horizontal = DshSettingsMetrics.inset).testTag("agent-inventory-search"),
                                singleLine = true, shape = DshThemeTokens.style.cardShape(),
                                placeholder = { Text(s.catalogSearch) },
                                trailingIcon = if (search.isEmpty()) null else ({
                                    IconButton({ search = "" }) { Icon(DshIcons.Close, s.commonClear) }
                                }))
                        }
                        if (skills.isEmpty() && agents.isEmpty()) item {
                            DshSettingsSection(Modifier.padding(top = 12.dp)) { DshSettingsRow(s.commonNoResults) }
                        }
                        fun resources(id: String, name: String, glyph: Int, rows: List<AgentResource>) {
                            val key = if (query.isEmpty()) id else "$id-search"
                            val open = !(folded[key] ?: (query.isEmpty() && rows.size > 8))
                            resourceGroup(s, id, name, glyph, rows, open,
                                toggle = { folded[key] = open },
                                select = { if (active() && part == InventoryPart.Skills) detail = it })
                        }
                        resources("skills", s.agentContextSkills, 0xe0a2, skills)
                        resources("agents", s.hubTabSubagents, 0xe0a3, agents)
                        if (!acp) item { Text(note, Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall) }
                    }
                }
                InventoryPart.Instructions -> item {
                    DshSettingsSection(footer = note) {
                        if (inventory.files.isEmpty()) DshSettingsRow(if (acp) s.agentInventoryCliManaged else s.agentInventoryNoInstructions)
                        inventory.files.forEachIndexed { index, row ->
                            if (index > 0) DshSettingsDivider()
                            DshSettingsRow(row.name, Modifier.testTag("agent-instruction-$index"),
                                subtitle = row.detail(s), leading = { ChatGlyph(0xe04c) },
                                enabled = canEdit && inventory.canEdit(chat, row), onClick = {
                                    if (active() && !reading && error == null && part == InventoryPart.Instructions) file = row
                                })
                        }
                    }
                }
            }
        }
    }
}

private fun List<AgentResource>.matching(query: String) = if (query.isEmpty()) this else filter {
    it.name.contains(query, ignoreCase = true) || it.description?.contains(query, ignoreCase = true) == true
}

private fun LazyListScope.resourceGroup(
    s: L10n, id: String, title: String, glyph: Int, rows: List<AgentResource>, open: Boolean,
    toggle: () -> Unit, select: (AgentResource) -> Unit,
) {
    if (rows.isEmpty()) return
    item("group-$id") {
        DshSettingsSection(Modifier.padding(top = 14.dp)) {
            DshSettingsRow(title, Modifier.testTag("agent-group-$id"), value = s.agentInventoryCount(rows.size.toLong()),
                leading = { ChatGlyph(glyph) }, trailing = {
                    Icon(DshIcons.ChevronRight, if (open) s.commonCollapse else s.commonOpen,
                        Modifier.size(20.dp).rotate(if (open) 90f else 0f))
                }, onClick = toggle)
        }
    }
    if (open) itemsIndexed(rows, key = { index, row -> "$id-$index-${row.name}" }) { index, row ->
        Column(Modifier.padding(horizontal = DshSettingsMetrics.inset)) {
            if (index > 0) DshSettingsDivider()
            DshSettingsRow(row.name, Modifier.testTag("agent-$id-$index"), subtitle = row.description,
                onClick = if (row.description.isNullOrBlank()) null else ({ select(row) }))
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
        shape = DshThemeTokens.style.groupShape(),
        confirmButton = { TextButton({ if (current()) close() }) { Text(s.pluginConfigDiscard) } },
        dismissButton = { TextButton({ discard = false }) { Text(s.commonCancel) } })
    DshSettingsScaffold(file.name, modifier = Modifier.imePadding(), onNavigateBack = ::back,
        backEnabled = !saving, backContentDescription = s.commonBack, actions = {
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
                shape = DshThemeTokens.style.cardShape(), placeholder = { Text(s.agentInstructionPlaceholder) })
        }
    }
}
