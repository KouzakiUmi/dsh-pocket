package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.activity.compose.BackHandler
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.connectorsFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.connectorsServers
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.connectorsTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.connectorsStateConnecting
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.connectorsStateFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpEnableFailed
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshSwitch
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonAdd
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClose
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonConfirm
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonDelete
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonEdit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSave
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSaved
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpAddTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpAdvanced
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpAdvancedHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.engineProviderSaving
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpArgLines
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpArgs
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpAuth
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpAuthNone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpAuthToken
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpClientId
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpCommand
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpCommandHelp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpCommandRequired
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpConflict
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpCwd
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpCwdHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpDelete
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpDeleteBody
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpEnv
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpEnvAdd
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpHeaderAdd
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpHeaders
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpInheritedNote
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpImport
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpHostAdd
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpHostAddHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpNameFixed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpNameHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpNameRequired
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpOff
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpProblemAuthorizationHeader
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpProblemNameInvalid
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpProblemNameOAuth
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpProblemNameTaken
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpProblemRowKeyDuplicate
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpProblemRowKeyMissing
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpProblemRowKeyReserved
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpProblemRowSecretMissing
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpProblemUrlInvalid
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpRowSecret
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpRowValue
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpScope
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpSignIn
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpSecretKept
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpToken
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpTokenRequired
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpTransport
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpTransportHttp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpTransportStdio
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpUnrecognized
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpUnsupported
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpUrl
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.engineProviderBasicInfo
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpUrlRequired
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mcpUseOAuth
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsRefresh
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateLoading
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier

object McpSettingsTags {
    const val Root = "mcp-settings"
    const val Unsupported = "mcp-unsupported"
    const val Loading = "mcp-loading"
    const val Banner = "mcp-banner"
    const val Refresh = "mcp-refresh"
    const val Add = "mcp-add"
    const val Save = "mcp-save"
    const val NameInput = "mcp-name"
    const val UrlInput = "mcp-url"
    const val CommandInput = "mcp-command"
    const val TokenInput = "mcp-token"
    const val TransportHttp = "mcp-transport-http"
    const val TransportStdio = "mcp-transport-stdio"
    const val AuthNone = "mcp-auth-none"
    const val AuthToken = "mcp-auth-token"
    const val AuthOAuth = "mcp-auth-oauth"
    const val Problems = "mcp-problems"
    const val RiskDialog = "mcp-risk-dialog"
    const val RiskConfirm = "mcp-risk-confirm"
    const val DeleteDialog = "mcp-delete-dialog"
    const val DeleteConfirm = "mcp-delete-confirm"

    fun serverRow(id: String): String = "mcp-server:$id"
    fun serverToggle(id: String): String = "mcp-toggle:$id"
    fun serverEdit(id: String): String = "mcp-edit:$id"
    fun serverDelete(id: String): String = "mcp-delete:$id"
}

/**
 * Pure Compose MCP server list, enable/disable, and manual editor built on [DshSettingsScaffold].
 *
 * - Masks sensitive fields (Bearer token, secret headers/env) with [PasswordVisualTransformation].
 * - Requires explicit risk confirmation before saving local-command (`stdio`) servers or deleting.
 * - Never persists secrets. Probes and restarts are explicit requests to the current host.
 */
@Composable
fun McpSettings(
    carrier: DshCarrier,
    strings: L10n,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    current: () -> Boolean = { true },
    local: Boolean = false,
    safeMode: Boolean = true,
) = key(EngineOwner(carrier), local, safeMode) {
    McpSettingsPage(carrier, strings, onBack, modifier, current, local, safeMode)
}

@Composable
private fun McpSettingsPage(
    carrier: DshCarrier, strings: L10n, onBack: () -> Unit, modifier: Modifier, current: () -> Boolean,
    local: Boolean, safeMode: Boolean,
) {
    val scope = rememberCoroutineScope()
    val active by rememberUpdatedState(current)
    val gateway = remember(carrier) { CarrierMcpSettingsGateway(carrier) { active() } }
    val controller = remember(gateway, scope) { McpSettingsController(gateway, scope) }
    var importing by remember { mutableStateOf(false) }
    val plugins = remember(carrier) { CarrierPluginSettingsGateway(carrier) { active() } }
    val accounts = rememberConnectorAccounts(carrier, current, safeMode)
    val official = remember(plugins, scope) { OfficialConnectors(plugins, scope, local, safeMode) { active() } }
    var bundle by remember { mutableStateOf<String?>(null) }
    val state by controller.state.collectAsState()
    var advanced by remember(controller, state.page) { mutableStateOf<McpAdvancedEdit?>(null) }
    val hosted = remember(carrier, scope) { McpHostPage(PresetHost(carrier) { active() }, scope) }
    val runtime = remember(carrier, scope) {
        McpRuntime(carrier, scope, { name ->
            val editor = hosted.editor
            if (editor != null) editor.row?.name == name && editor.draft == editor.initial && !hosted.busy
            else controller.state.value.acceptsRuntime(name)
        }) { active() }
    }

    LaunchedEffect(controller) {
        controller.load()
        runtime.load()
        hosted.refresh()
        official.load()
    }
    DisposableEffect(controller) { onDispose { controller.cancel(); hosted.dispose() } }
    BackHandler(enabled = state.page is McpPageMode.Edit && advanced?.visible != true) { controller.navigateBack() }

    val hostEditor = hosted.editor
    val row = advanced
    val selected = bundle
    if (selected != null) {
        // Register only while visiting this plugin. Its own forms take precedence, but even
        // a management access change that sends it back to the list must still return to MCP.
        val closePlugin: () -> Unit = {
            if (bundle == selected) {
                bundle = null
                official.load()
            }
        }
        BackHandler(onBack = closePlugin)
        CompositionLocalProvider(LocalConnectorAccounts provides accounts) {
            PluginSettings(carrier, strings, onBack = closePlugin, current = { active() }, local = local,
                safeMode = safeMode, initialBundle = selected)
        }
    } else if (row != null && row.visible) {
        McpAdvancedPage(plugins, controller, row, strings, modifier, scope) {
            if (advanced === row) advanced = null
        }
    } else if (hostEditor != null) {
        val names = state.servers.map { it.name } + runtime.rows.keys + hostEditor.before.rows.map { it.name }
        McpHostForm(hosted, hostEditor, runtime, names, strings, modifier, accounts)
    } else McpSettingsContent(
        state = state,
        strings = strings,
        onBack = { if (!controller.navigateBack()) onBack() },
        onRefresh = {
            controller.load()
            runtime.load()
            hosted.refresh()
            accounts.load()
            official.load()
        },
        onStartAdd = controller::startAdd,
        onStartEdit = controller::startEdit,
        onToggle = controller::toggleServer,
        onDelete = controller::removeServer,
        onUpdateDraft = controller::updateDraft,
        onValidate = controller::validateCurrent,
        onSave = controller::saveDraft,
        onDismissBanner = controller::dismissBanner,
        modifier = modifier,
        runtime = runtime,
        hosted = hosted,
        accounts = accounts,
        official = official,
        openPlugin = { if (active() && validPluginName(it)) bundle = it },
        onAdvanced = if (plugins.capabilities().canConfigure) ({ server ->
            if (active() && controller.state.value.acceptsRuntime(server.name) &&
                controller.state.value.servers.any { it === server }) {
                if (row != null && row.server === server) row.visible = true else advanced = McpAdvancedEdit(server)
            }
        }) else null,
        advancedStatus = row,
        onImport = if (gateway.canImport) ({ if (active()) importing = true }) else null,
    )
    if (importing) McpImportSheet(gateway, strings) {
        importing = false
        if (active()) controller.load()
    }
    runtime.result?.let { McpProbeSheet(it, strings, runtime::dismiss) }
}

@Composable
internal fun McpSettingsContent(
    state: McpSettingsState,
    strings: L10n,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onStartAdd: () -> Unit,
    onStartEdit: (CustomMcpServer) -> Unit,
    onToggle: (CustomMcpServer, Boolean) -> Unit,
    onDelete: (CustomMcpServer) -> Unit,
    onUpdateDraft: ((McpServerDraft) -> McpServerDraft) -> Unit,
    onValidate: () -> Boolean,
    onSave: () -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier,
    runtime: McpRuntime? = null,
    hosted: McpHostPage? = null,
    accounts: ConnectorAccounts? = null,
    official: OfficialConnectors? = null,
    openPlugin: ((String) -> Unit)? = null,
    onAdvanced: ((CustomMcpServer) -> Unit)? = null,
    advancedStatus: McpAdvancedEdit? = null,
    onImport: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val dshColors = DshThemeTokens.colors
    var pendingDelete by remember(state.revision, state.page) { mutableStateOf<CustomMcpServer?>(null) }
    var pendingRiskConfirm by remember(state.page, state.draft) { mutableStateOf(false) }

    val title = when (state.page) {
        McpPageMode.List -> strings.connectorsTitle
        is McpPageMode.Edit -> if (state.page.editingId == null) strings.mcpAddTitle else (state.page.editingName ?: strings.commonEdit)
    }

    DshSettingsScaffold(
        title = title,
        modifier = modifier.testTag(McpSettingsTags.Root),
        onNavigateBack = onBack,
        backContentDescription = strings.commonBack,
        actions = {
            if (state.page == McpPageMode.List &&
                (state.capabilities.canListCustom || runtime?.rows?.isNotEmpty() == true || hosted?.snapshot != null)) {
                TextButton(
                    onClick = onRefresh,
                    enabled = !state.loading && state.busyIds.isEmpty() && runtime?.busy.isNullOrEmpty(),
                    modifier = Modifier.testTag(McpSettingsTags.Refresh),
                ) { Text(strings.pluginsRefresh) }
                if (state.available && state.capabilities.canSave && (state.revision != null || state.canEnable)) {
                    TextButton(
                        onClick = onStartAdd,
                        enabled = !state.loading && state.busyIds.isEmpty(),
                        modifier = Modifier.testTag(McpSettingsTags.Add),
                    ) { Text(strings.commonAdd) }
                }
            }
        },
        contentPadding = PaddingValues(top = DshSpace.sm, bottom = DshSpace.xxxl),
    ) {
        if (state.conflict || state.error != null || state.savedNotice) {
            item(key = "banner") {
                val message = when {
                    state.conflict -> strings.mcpConflict
                    state.savedNotice -> strings.commonSaved
                    state.canEnable -> strings.mcpEnableFailed
                    else -> strings.connectorsFailed
                }
                val bg = when {
                    state.savedNotice -> dshColors.successContainer
                    state.conflict -> dshColors.warningContainer
                    else -> colors.errorContainer
                }
                val fg = when {
                    state.savedNotice -> dshColors.onSuccessContainer
                    state.conflict -> dshColors.onWarningContainer
                    else -> colors.onErrorContainer
                }
                Surface(
                    shape = DshShapeTokens.radiusMd,
                    color = bg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DshSpace.gutter)
                        .testTag(McpSettingsTags.Banner),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(message, style = MaterialTheme.typography.bodySmall, color = fg, modifier = Modifier.weight(1f))
                        if ((state.conflict || state.error != null) && state.page == McpPageMode.List) {
                            TextButton(onClick = onRefresh) { Text(strings.commonRetry) }
                        }
                        IconButton(onClick = onDismissBanner, modifier = Modifier.size(28.dp)) {
                            Icon(DshIcons.Close, contentDescription = strings.commonClose, tint = fg, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        if (runtime?.failed == true) {
            item(key = "runtime-retry") {
                DshSettingsSection {
                    DshSettingsRow(strings.commonRetry, subtitle = strings.connectorsFailed, onClick = runtime::load)
                }
            }
        }
        if (hosted != null && hosted.issue != null && state.page == McpPageMode.List) {
            item("host-retry") {
                DshSettingsSection {
                    DshSettingsRow(strings.commonRetry, subtitle = strings.connectorsFailed, onClick = hosted::refresh)
                }
            }
        }
        when (val page = state.page) {
            McpPageMode.List -> {
                if (accounts != null) item("accounts") {
                    val listing = accounts.rows.values.filterNot { official?.inCatalog(it.pkg) == true }
                    ConnectorSection(accounts, listing, strings, open = openPlugin)
                }
                val customNames = state.servers.mapTo(mutableSetOf()) { it.name }
                val hostRows = hosted?.snapshot?.rows.orEmpty()
                hostRows.mapTo(customNames) { it.name }
                val addHost = hosted?.snapshot?.revision != null
                val others = runtime?.rows?.values.orEmpty().filterNot { it.name in customNames }
                val empty = others.isEmpty() && state.servers.isEmpty() && hostRows.isEmpty()
                val canImport = onImport != null && state.available && (state.revision != null || state.canEnable)
                if (!state.available && empty && !addHost && runtime?.loading != true && runtime?.failed != true &&
                    hosted?.busy != true && hosted?.issue == null && accounts?.rows.isNullOrEmpty() && accounts?.failed != true &&
                    official?.version == null && official?.failed != true) {
                    item(key = "unsupported") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = DshSpace.gutter, vertical = DshSpace.xxl)
                                .testTag(McpSettingsTags.Unsupported),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(strings.mcpUnsupported, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                    }
                } else if ((state.loading || runtime?.loading == true || hosted?.busy == true) && empty) {
                    item(key = "loading") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = DshSpace.xxl)
                                .testTag(McpSettingsTags.Loading),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(strings.stateLoading, modifier = Modifier.padding(start = DshSpace.sm))
                        }
                    }
                } else if (empty && !canImport && !addHost && runtime?.failed != true && state.available && state.error == null) {
                    item(key = "empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = DshSpace.gutter, vertical = DshSpace.xxl),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(strings.mcpAddTitle, color = colors.onSurfaceVariant)
                        }
                    }
                } else if (!empty || canImport || addHost) {
                    item(key = "servers") {
                        DshSettingsSection(title = strings.connectorsServers) {
                            state.servers.forEachIndexed { index, server ->
                                if (index > 0) DshSettingsDivider()
                                McpServerRow(
                                    server = server,
                                    running = runtime?.rows?.get(server.name),
                                    busy = server.id in state.busyIds,
                                    canToggle = state.capabilities.canToggle && !state.loading && state.busyIds.isEmpty(),
                                    canEdit = state.capabilities.canSave && server.raw != null && !state.loading && state.busyIds.isEmpty(),
                                    canDelete = state.capabilities.canRemove && !server.inherited && !state.loading && state.busyIds.isEmpty(),
                                    strings = strings,
                                    onToggle = { enabled -> onToggle(server, enabled) },
                                    onEdit = { onStartEdit(server) },
                                    onDelete = { pendingDelete = server },
                                )
                            }
                            if (hosted != null) hostRows.forEachIndexed { index, server ->
                                if (index > 0 || state.servers.isNotEmpty()) DshSettingsDivider()
                                McpHostRow(hosted, server, runtime?.rows?.get(server.name), strings)
                            }
                            if (runtime != null) others.forEachIndexed { index, server ->
                                if (index > 0 || state.servers.isNotEmpty() || hostRows.isNotEmpty()) DshSettingsDivider()
                                McpRuntimeRow(runtime, server, strings)
                            }
                            if (canImport) {
                                if (!empty) DshSettingsDivider()
                                DshSettingsRow(strings.mcpImport, Modifier.testTag("mcp-import"), onClick = onImport,
                                    enabled = !state.loading && state.busyIds.isEmpty() && runtime?.busy.isNullOrEmpty())
                            }
                            if (hosted != null && addHost) {
                                if (!empty || canImport) DshSettingsDivider()
                                DshSettingsRow(strings.mcpHostAdd, Modifier.testTag("mcp-host-add"),
                                    subtitle = strings.mcpHostAddHint, enabled = !hosted.busy && !state.loading,
                                    onClick = { hosted.open(null) })
                            }
                        }
                    }
                }
                if (official != null && accounts != null && openPlugin != null) {
                    item("official-connectors") { OfficialConnectorSection(official, accounts, strings, openPlugin) }
                }
            }

            is McpPageMode.Edit -> {
                val draft = state.draft
                val isEditing = page.editingId != null
                val managed = page.editingName?.let { runtime?.rows?.get(it) }
                if (state.problems.isNotEmpty()) {
                    item(key = "problems") {
                        Surface(
                            shape = DshShapeTokens.radiusMd,
                            color = colors.errorContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = DshSpace.gutter)
                                .testTag(McpSettingsTags.Problems),
                        ) {
                            Column(modifier = Modifier.padding(DshSpace.md), verticalArrangement = Arrangement.spacedBy(DshSpace.xxs)) {
                                state.problems.forEach { problem ->
                                    Text(
                                        text = problemMessage(problem, strings),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onErrorContainer,
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "editor") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = DshSpace.gutter),
                        verticalArrangement = Arrangement.spacedBy(DshSpace.md),
                    ) {
                        FormGroupSection(title = strings.engineProviderBasicInfo, tag = "mcp-group-basic") {
                            OutlinedTextField(
                                value = draft.name,
                                onValueChange = { next -> onUpdateDraft { it.copy(name = next) } },
                                enabled = !isEditing,
                                singleLine = true,
                                label = { Text(if (isEditing) strings.mcpNameFixed else strings.mcpNameHint) },
                                modifier = Modifier.fillMaxWidth().testTag(McpSettingsTags.NameInput),
                            )

                            Text(strings.mcpTransport, style = MaterialTheme.typography.labelLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(DshSpace.sm)) {
                                FilterChip(
                                    selected = draft.transport == McpTransport.StreamableHttp,
                                    onClick = { onUpdateDraft { it.copy(transport = McpTransport.StreamableHttp) } },
                                    label = { Text(strings.mcpTransportHttp) },
                                    modifier = Modifier.testTag(McpSettingsTags.TransportHttp),
                                )
                                FilterChip(
                                    selected = draft.transport == McpTransport.Stdio,
                                    onClick = { onUpdateDraft { it.copy(transport = McpTransport.Stdio) } },
                                    label = { Text(strings.mcpTransportStdio) },
                                    modifier = Modifier.testTag(McpSettingsTags.TransportStdio),
                                )
                            }
                        }

                        if (draft.transport == McpTransport.StreamableHttp) {
                            FormGroupSection(title = null, tag = "mcp-group-remote") {
                                OutlinedTextField(
                                    value = draft.url,
                                    onValueChange = { next -> onUpdateDraft { it.copy(url = next) } },
                                    singleLine = true,
                                    label = { Text(strings.mcpUrl) },
                                    modifier = Modifier.fillMaxWidth().testTag(McpSettingsTags.UrlInput),
                                )
                            }
                            FormGroupSection(title = strings.mcpAuth, tag = "mcp-group-auth") {
                                Row(horizontalArrangement = Arrangement.spacedBy(DshSpace.sm)) {
                                    FilterChip(
                                        selected = draft.auth == McpAuthentication.None,
                                        onClick = { onUpdateDraft { it.copy(auth = McpAuthentication.None) } },
                                        label = { Text(strings.mcpAuthNone) },
                                        modifier = Modifier.testTag(McpSettingsTags.AuthNone),
                                    )
                                    FilterChip(
                                        selected = draft.auth == McpAuthentication.Token,
                                        onClick = { onUpdateDraft { it.copy(auth = McpAuthentication.Token) } },
                                        label = { Text(strings.mcpAuthToken) },
                                        modifier = Modifier.testTag(McpSettingsTags.AuthToken),
                                    )
                                    FilterChip(
                                        selected = draft.auth == McpAuthentication.OAuth,
                                        onClick = { onUpdateDraft { it.copy(auth = McpAuthentication.OAuth) } },
                                        label = { Text(strings.mcpUseOAuth) },
                                        modifier = Modifier.testTag(McpSettingsTags.AuthOAuth),
                                    )
                                }
                                if (draft.auth == McpAuthentication.Token) {
                                    OutlinedTextField(
                                        value = draft.token,
                                        onValueChange = { next -> onUpdateDraft { it.copy(token = next) } },
                                        singleLine = true,
                                        visualTransformation = PasswordVisualTransformation(),
                                        label = { Text(strings.mcpToken) },
                                        placeholder = if (draft.tokenRef != null) ({ Text(strings.mcpSecretKept) }) else null,
                                        modifier = Modifier.fillMaxWidth().testTag(McpSettingsTags.TokenInput),
                                    )
                                } else if (draft.auth == McpAuthentication.OAuth) {
                                    OutlinedTextField(
                                        value = draft.clientId,
                                        onValueChange = { next -> onUpdateDraft { it.copy(clientId = next) } },
                                        singleLine = true,
                                        label = { Text(strings.mcpClientId) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = draft.scope,
                                        onValueChange = { next -> onUpdateDraft { it.copy(scope = next) } },
                                        singleLine = true,
                                        label = { Text(strings.mcpScope) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                            FormGroupSection(title = null, tag = "mcp-group-headers") {
                                McpKeyValueEditor(
                                    title = strings.mcpHeaders,
                                    addLabel = strings.mcpHeaderAdd,
                                    rows = draft.headers,
                                    strings = strings,
                                    onChange = { rows -> onUpdateDraft { it.copy(headers = rows) } },
                                )
                            }
                        } else {
                            FormGroupSection(title = null, tag = "mcp-group-local") {
                                Surface(
                                    shape = DshShapeTokens.radiusMd,
                                    color = dshColors.warningContainer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(DshSpace.md),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                                    ) {
                                        Icon(DshIcons.Warning, contentDescription = null, tint = dshColors.warning)
                                        Text(strings.mcpCommandHelp, style = MaterialTheme.typography.bodySmall, color = dshColors.onWarningContainer)
                                    }
                                }
                                OutlinedTextField(
                                    value = draft.command,
                                    onValueChange = { next -> onUpdateDraft { it.copy(command = next) } },
                                    singleLine = true,
                                    label = { Text(strings.mcpCommand) },
                                    modifier = Modifier.fillMaxWidth().testTag(McpSettingsTags.CommandInput),
                                )
                                OutlinedTextField(
                                    value = draft.args.joinToString("\n"),
                                    onValueChange = { raw ->
                                        val list = if (raw.isEmpty()) emptyList() else raw.split("\n")
                                        onUpdateDraft { it.copy(args = list) }
                                    },
                                    label = { Text(strings.mcpArgs) },
                                    placeholder = { Text(strings.mcpArgLines) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = draft.cwd,
                                    onValueChange = { next -> onUpdateDraft { it.copy(cwd = next) } },
                                    singleLine = true,
                                    label = { Text(strings.mcpCwd) },
                                    placeholder = { Text(strings.mcpCwdHint) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            FormGroupSection(title = null, tag = "mcp-group-env") {
                                McpKeyValueEditor(
                                    title = strings.mcpEnv,
                                    addLabel = strings.mcpEnvAdd,
                                    rows = draft.env,
                                    strings = strings,
                                    onChange = { rows -> onUpdateDraft { it.copy(env = rows) } },
                                )
                            }
                        }

                        val existing = state.servers.singleOrNull { it.id == page.editingId && it.enabled }
                        FormGroupSection(title = null, tag = "mcp-group-account") {
                            if (accounts != null && existing != null && existing.editableDraft?.auth == McpAuthentication.OAuth) {
                                ConnectorSection(accounts, listOfNotNull(accounts.rows["mcp:${existing.name}"]), strings,
                                    hint = true, title = strings.mcpSignIn,
                                    showRetry = accounts.retryForMcp(existing.name, oauth = true))
                            }
                        }
                        FormGroupSection(title = null, tag = "mcp-group-advanced") {
                            if (onAdvanced != null && existing != null) {
                                DshSettingsSection {
                                    DshSettingsRow(strings.mcpAdvanced, Modifier.testTag("mcp-advanced"),
                                        subtitle = if (advancedStatus?.saving == true) strings.engineProviderSaving
                                            else advancedStatus?.error ?: strings.mcpAdvancedHint,
                                        onClick = { onAdvanced(existing) },
                                        enabled = state.acceptsRuntime(existing.name) && advancedStatus?.saving != true &&
                                            runtime?.busy.isNullOrEmpty())
                                }
                            }
                        }
                        FormGroupSection(title = null, tag = "mcp-group-probe") {
                            if (runtime != null && managed != null && existing != null) {
                                McpEditorActions(runtime, managed, strings,
                                    advancedStatus?.saving != true && state.acceptsRuntime(managed.name))
                            }
                        }
                        Button(
                            onClick = {
                                if (onValidate()) {
                                    if (draft.transport == McpTransport.Stdio) {
                                        pendingRiskConfirm = true
                                    } else {
                                        onSave()
                                    }
                                }
                            },
                            enabled = !state.saving && advancedStatus?.saving != true && runtime?.busy.isNullOrEmpty(),
                            modifier = Modifier.fillMaxWidth().testTag(McpSettingsTags.Save),
                        ) {
                            Text(strings.commonSave)
                        }
                    }
                }
            }
        }
    }

    if (pendingRiskConfirm) {
        AlertDialog(
            onDismissRequest = { pendingRiskConfirm = false },
            modifier = Modifier.testTag(McpSettingsTags.RiskDialog),
            title = { Text(strings.mcpTransportStdio) },
            text = { Text(strings.mcpCommandHelp) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRiskConfirm = false
                        onSave()
                    },
                    modifier = Modifier.testTag(McpSettingsTags.RiskConfirm),
                ) { Text(strings.commonConfirm) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRiskConfirm = false }) { Text(strings.commonCancel) }
            },
        )
    }

    pendingDelete?.let { server ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            modifier = Modifier.testTag(McpSettingsTags.DeleteDialog),
            title = { Text(strings.mcpDelete) },
            text = { Text(strings.mcpDeleteBody) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onDelete(server)
                    },
                    modifier = Modifier.testTag(McpSettingsTags.DeleteConfirm),
                ) { Text(strings.commonDelete, color = colors.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(strings.commonCancel) }
            },
        )
    }
}

@Composable
private fun McpServerRow(
    server: CustomMcpServer,
    running: McpManagedServer?,
    busy: Boolean,
    canToggle: Boolean,
    canEdit: Boolean,
    canDelete: Boolean,
    strings: L10n,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DshSpace.md, vertical = DshSpace.sm)
            .testTag(McpSettingsTags.serverRow(server.id)),
        verticalArrangement = Arrangement.spacedBy(DshSpace.xxs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DshSpace.sm)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = server.name,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val status = when {
                    server.state == "failed" || server.error != null -> strings.connectorsStateFailed
                    !server.enabled -> strings.mcpOff
                    running != null -> running.description(strings)
                    else -> strings.connectorsStateConnecting
                }
                val subtitle = when {
                    server.raw == null -> "$status · ${strings.mcpUnrecognized}"
                    server.inherited -> "$status · ${strings.mcpInheritedNote}"
                    else -> status
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (server.error != null || running?.state == "failed") colors.error else colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                DshSwitch(
                    checked = server.enabled,
                    onCheckedChange = onToggle,
                    enabled = canToggle,
                    modifier = Modifier.testTag(McpSettingsTags.serverToggle(server.id)),
                )
            }
        }
        if (canEdit || canDelete) {
            Row(horizontalArrangement = Arrangement.spacedBy(DshSpace.xs)) {
                if (canEdit) {
                    TextButton(
                        onClick = onEdit,
                        contentPadding = PaddingValues(horizontal = DshSpace.sm, vertical = 0.dp),
                        modifier = Modifier.testTag(McpSettingsTags.serverEdit(server.id)),
                    ) { Text(strings.commonEdit) }
                }
                if (canDelete) {
                    TextButton(
                        onClick = onDelete,
                        contentPadding = PaddingValues(horizontal = DshSpace.sm, vertical = 0.dp),
                        modifier = Modifier.testTag(McpSettingsTags.serverDelete(server.id)),
                    ) { Text(strings.commonDelete, color = colors.error) }
                }
            }
        }
    }
}

@Composable
private fun McpKeyValueEditor(
    title: String,
    addLabel: String,
    rows: List<McpDraftRow>,
    strings: L10n,
    onChange: (List<McpDraftRow>) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(DshSpace.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { onChange(rows + McpDraftRow(key = "")) }) { Text(addLabel) }
        }
        rows.forEachIndexed { index, row ->
            Column(verticalArrangement = Arrangement.spacedBy(DshSpace.xxs)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DshSpace.xs)) {
                    OutlinedTextField(
                        value = row.key,
                        onValueChange = { k -> onChange(rows.toMutableList().also { it[index] = row.copy(key = k) }) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = row.value,
                        onValueChange = { v -> onChange(rows.toMutableList().also { it[index] = row.copy(value = v) }) },
                        singleLine = true,
                        visualTransformation = if (row.secret) PasswordVisualTransformation() else VisualTransformation.None,
                        placeholder = if (row.ref != null) ({ Text(strings.mcpSecretKept) }) else ({ Text(strings.mcpRowValue) }),
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { onChange(rows.toMutableList().also { it.removeAt(index) }) }) {
                        Icon(DshIcons.Close, contentDescription = strings.commonDelete)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = row.secret,
                        onCheckedChange = { sec -> onChange(rows.toMutableList().also { it[index] = row.copy(secret = sec) }) },
                    )
                    Text(strings.mcpRowSecret, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

private fun problemMessage(problem: McpDraftProblem, strings: L10n): String = when (problem) {
    McpDraftProblem.NameRequired -> strings.mcpNameRequired
    McpDraftProblem.NameInvalid -> strings.mcpProblemNameInvalid
    McpDraftProblem.NameOAuthInvalid -> strings.mcpProblemNameOAuth
    McpDraftProblem.NameTaken -> strings.mcpProblemNameTaken
    McpDraftProblem.UrlRequired -> strings.mcpUrlRequired
    McpDraftProblem.UrlInvalid -> strings.mcpProblemUrlInvalid
    McpDraftProblem.CommandRequired -> strings.mcpCommandRequired
    McpDraftProblem.TokenRequired -> strings.mcpTokenRequired
    McpDraftProblem.AuthorizationHeaderConflict -> strings.mcpProblemAuthorizationHeader
    McpDraftProblem.RowKeyMissing -> strings.mcpProblemRowKeyMissing
    McpDraftProblem.RowKeyReserved -> strings.mcpProblemRowKeyReserved
    McpDraftProblem.RowKeyDuplicate -> strings.mcpProblemRowKeyDuplicate
    McpDraftProblem.RowSecretMissing -> strings.mcpProblemRowSecretMissing
}
