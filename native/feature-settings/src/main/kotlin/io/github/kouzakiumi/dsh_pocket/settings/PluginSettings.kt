package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.design.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsGlyphSearch
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClear
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClose
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSave
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hostCardUnconfirmed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigApplied
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigDiscard
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigFixedNote
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigNone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigReset
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigSecretSet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigSecretUnbound
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigUnknown
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigUnsaved
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigUnsupported
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsAfterRestart
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsDetailsTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsHostPluginsReadFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsInstalledVersion
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsNoMatchingPlugins
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsNoPlugins
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsNoThirdParty
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsPluginsDescription
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsBrowseMarket
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsReadingPlugins
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsRefresh
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsSettingsReadOnly
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsSource
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonInstall
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hubPluginInstallCommand
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hubPluginRemoveCommand
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsRestartNow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonOpenInWeb
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsHostInstallBlocked
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsListReadFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsSettingsReadFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsMarketTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsSafeModeInstallBlocked
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsUninstall
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsWriteFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateLoading
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

// The bundled panel localizes its title but sends the same action label in every locale.
private const val RouterFollowAction = "跟随当前模型"

private val L10n.routerQuotaHelp: String
    get() = when (locale) {
        L10nLocale.Zh -> "在 DSH 主会话侧栏打开「$hubPlugins」中的「统一额度」。使用 UR 模型时，可在「全部渠道」点「$RouterFollowAction」。手动安装或通过 SSH 连接时，请在宿主上更新 UR 插件。"
        L10nLocale.En -> "In the main DSH chat sidebar, open “$hubPlugins” → “Unified Quota”. To follow the current UR model, tap “$RouterFollowAction” in the overview. For manual installs or SSH connections, update UR on the host."
        L10nLocale.Ja -> "DSH のメインチャットのサイドバーで「$hubPlugins」→「Unified Quota」を開きます。現在の UR モデルに追従するには、一覧で「$RouterFollowAction」をタップします。手動インストールまたは SSH 接続の場合は、ホスト側で UR を更新してください。"
        L10nLocale.Ko -> "DSH 기본 채팅의 사이드바에서 ‘$hubPlugins’ → ‘Unified Quota’를 여세요. 현재 UR 모델을 따라가려면 개요에서 ‘$RouterFollowAction’을 누르세요. 수동 설치 또는 SSH 연결 시 호스트에서 UR을 업데이트하세요."
        L10nLocale.Ru -> "На боковой панели основного чата DSH откройте «$hubPlugins» → «Unified Quota». Чтобы отслеживать текущую модель UR, нажмите «$RouterFollowAction» в обзоре. При ручной установке или подключении по SSH обновите UR на хосте."
        L10nLocale.Es -> "En la barra lateral del chat principal de DSH, abre «$hubPlugins» → «Unified Quota». Para seguir el modelo actual de UR, toca «$RouterFollowAction» en el resumen. Si instalaste UR manualmente o usas SSH, actualiza UR en el servidor."
    }

/** Stable test tags for [PluginSettings] Compose UI regressions. */
object PluginSettingsTags {
    const val Root = "plugin-settings"
    const val Search = "plugin-settings-search"
    const val SearchClear = "plugin-settings-search-clear"
    const val Unsupported = "plugin-settings-unsupported"
    const val Loading = "plugin-settings-loading"
    const val Error = "plugin-settings-error"
    const val Retry = "plugin-settings-retry"
    const val Notice = "plugin-settings-notice"
    const val Empty = "plugin-settings-empty"
    const val Refresh = "plugin-settings-refresh"
    const val Save = "plugin-settings-config-save"
    const val Discard = "plugin-settings-config-discard"
    const val ReadOnlyBanner = "plugin-settings-readonly"

    fun bundleRow(name: String): String = "plugin-bundle:$name"
    fun bundleToggle(name: String): String = "plugin-bundle-toggle:$name"
    fun pluginRow(entryId: String): String = "plugin-entry:$entryId"
    fun pluginToggle(entryId: String): String = "plugin-entry-toggle:$entryId"
    fun configureButton(entryId: String): String = "plugin-configure:$entryId"
    fun configField(key: String): String = "plugin-config-field:$key"
    fun secretRow(key: String): String = "plugin-secret:$key"
}

@Composable
internal fun PluginListRetry(
    strings: L10n, failure: PluginLoadFailure?, modifier: Modifier = Modifier,
    entriesFailed: Boolean = false, retry: () -> Unit,
) {
    val hint = failure.description(strings, "")
    if (hint.isNotEmpty()) {
        // The subtitle can use the entire row width for the recovery step.
        DshSettingsRow(strings.commonRetry, modifier, subtitle = hint, onClick = retry)
    } else {
        val label = if (entriesFailed) strings.pluginsHostPluginsReadFailed else strings.pluginsListReadFailed
        DshSettingsRow(label, modifier, value = strings.commonRetry, onClick = retry)
    }
}

/**
 * Pure Compose plugin list, detail, and configuration screen built on [DshSettingsScaffold].
 *
 * - Checks host endpoint support before issuing any call.
 * - Re-reads host state after every toggle or config write.
 * - Secret values are never logged, persisted, edited in-memory as plain text, or rendered.
 */
@Composable
fun PluginSettings(
    carrier: DshCarrier,
    strings: L10n,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    current: () -> Boolean = { true },
    local: Boolean = false,
    web: PluginWebHost? = null,
    safeMode: Boolean = false,
    linked: String? = null,
    preferenceHost: String? = if (local) "local:local" else null,
    sessionId: String? = null,
    initialBundle: String? = null,
    initialConfig: String? = null,
    localDirect: Boolean? = null,
    onConnectors: (() -> Unit)? = null,
    relay: Boolean = false,
    restart: (suspend () -> Unit)? = null,
) = key(PresetOwnerKey(carrier), safeMode, linked, preferenceHost, initialBundle, initialConfig, localDirect) {
    val scope = rememberCoroutineScope()
    val gateway = remember { CarrierPluginSettingsGateway(carrier, current) }
    val controller = remember { PluginSettingsController(gateway, scope, initialBundle, initialConfig) }
    var market by remember { mutableStateOf(false) }
    val marketState = remember { PluginMarketUiState() }
    var change by remember { mutableStateOf<PluginChange?>(null) }
    var island by remember { mutableStateOf<String?>(null) }
    var seam by remember { mutableStateOf<PluginSeam?>(null) }
    // Only the contextual Web destination depends on chat selection, not the host catalog.
    var webPlace by remember(sessionId) { mutableStateOf<PluginWebPlace?>(null) }
    val state by controller.state.collectAsState()
    val rejected = state.error ?: state.configReadFailure
    if (web != null && rejected != null && rejected != PluginLoadFailure.Other) {
        LaunchedEffect(web, rejected) { web.clearPanelAccess(rejected) }
    }
    val pageScroll = rememberPluginScroll(state.page)
    val accounts = rememberConnectorAccounts(carrier, current, safeMode)

    LaunchedEffect(controller) {
        controller.load()
        if (!dshUploadModule(initialBundle)) initialConfig?.let(controller::openConfig)
    }
    DisposableEffect(controller) {
        onDispose { controller.cancel() }
    }

    val blocked = when {
        safeMode -> strings.pluginsSafeModeInstallBlocked
        !gateway.canInstall() -> strings.pluginsHostInstallBlocked
        state.error != null -> state.error.description(strings, strings.pluginsListReadFailed)
        state.loading || state.busyKeys.isNotEmpty() -> strings.stateLoading
        else -> null
    }
    val pickArchive = if (local && localDirect != null && !safeMode && gateway.canInstall()) {
        rememberPluginImport(strings, localDirect, { current() && gateway.canInstall() }, { change = it })
    } else null
    val views = PluginWebHost.views
    // The declarations belong to this detail visit, including a child form or Web page.
    // Only the visible item below mounts controls and starts live subscriptions.
    val detail = state.page.detailPage
    val extensions = if (detail != null && web != null && !safeMode) {
        state.bundles.firstOrNull { it.name == detail.bundleName && it.canOpenInPane() }?.let { bundle ->
            val pane = paneScope(carrier, "", strings.locale.tag, local, preferenceHost)
            rememberPluginDetailCatalog(pane, bundle, web, current)
        }
    } else null
    val page = island
    val selected = seam
    val place = webPlace
    val commandOnly = relay && !local && !safeMode && current() && !gateway.canInstall()
    val restartLocal = restart?.takeIf { local && !safeMode && current() }
    var confirmRestart by remember { mutableStateOf(false) }
    if (confirmRestart && restartLocal != null) {
        PluginRestartDialog(strings, strings.pluginsAfterRestart, restartLocal) {
            confirmRestart = false
            controller.dismissNotice()
        }
    }
    change?.let { selection -> key(selection) {
        selection.imported?.let { ReleasePluginImport(it) }
        if (commandOnly) {
            PluginCommandSheet(strings, selection, current) { change = null }
        } else PluginChangeDialog(selection, strings, local, blocked, gateway, controller::load, restart = restartLocal) {
            if (selection.removing && state.bundles.none { it.name == selection.name }) controller.navigateBack()
            change = null
        }
    } }
    if (web != null && views != null && place != null && !safeMode) {
        AuthenticatedWeb(web, views, null, sessionId.takeIf { place.scoped }, local, strings, current,
            onClose = { webPlace = null }, sidebar = place == PluginWebPlace.Sidebar, place = place)
    } else if (web != null && views != null && page != null) {
        PluginWeb(web, views, page, local, strings, current) { island = null; controller.load() }
    } else if (web != null && views != null && selected != null && !safeMode) {
        val available = state.bundles.any { it.name == selected.spec.pkg && it.canOpenInPane() }
        PluginSeamPage(selected, preferenceHost, available, web, views, local, strings, current,
            onBack = { seam = null }, webSelected = selected.webOnly) { close ->
            val target = selected.place
            if (target == PluginWebPlace.Plugins) {
                PluginWeb(web, views, selected.spec.pkg, local, strings, current) { close(); controller.load() }
            } else {
                AuthenticatedWeb(web, views, null, sessionId.takeIf { target.scoped }, local, strings, current,
                    onClose = close, sidebar = target == PluginWebPlace.Sidebar, place = target)
            }
        }
    } else if (market || linked != null) {
        PluginMarket(strings, state, onBack = onBack, onInstalled = { market = false },
            reload = controller::load, linked = linked, commandOnly = commandOnly, uiState = marketState) {
            if (change == null && current()) change = it
        }
    } else {
        val closeDetail = (initialBundle != null && state.page is PluginScreenPage.Detail) ||
            (initialConfig != null && state.page is PluginScreenPage.Config && !state.configSaving)
        BackHandler(enabled = state.page != PluginScreenPage.List) {
            if (closeDetail) onBack() else controller.navigateBack()
        }
        PluginSettingsContent(
            state = state,
            onMarket = { market = true },
            localImport = if (pickArchive == null) null else {
                { PluginImportButton(strings, pickArchive, enabled = blocked == null && change == null) }
            },
            onConnectors = onConnectors?.takeIf {
                carrier.allowsEndpoint("connectorAccounts/watch") || carrier.allowsEndpoint("mcpManager/watch")
            },
            commandOnly = commandOnly,
            onRestart = restartLocal?.let { { confirmRestart = true } },
            onChange = if ((blocked == null || commandOnly) && change == null) {
                next -> if (current()) change = next
            } else null,
            onWeb = if (web != null && views != null && !safeMode) { name -> island = name } else null,
            pluginDetails = { bundle ->
                ConnectorSection(accounts, accounts.rows.values.filter { it.pkg == bundle.name }, strings, hint = true,
                    showRetry = accounts.retryForPlugin(bundle.name))
                if (extensions != null && extensions.bundle == bundle) PluginDetailExtensions(extensions, strings, current, { seam = it }) {
                    if (it == PluginWebPlace.Plugins) island = bundle.name else webPlace = it
                }
            },
            strings = strings,
            onBack = {
                if (closeDetail || !controller.navigateBack()) onBack()
            },
            onRefresh = controller::load,
            onQueryChange = controller::updateQuery,
            onOpenDetail = controller::openDetail,
            onOpenConfig = controller::openConfig,
            onToggleBundle = controller::toggleBundle,
            onTogglePlugin = controller::togglePlugin,
            onDraftChange = controller::setDraftValue,
            onDraftUnset = controller::unsetDraftValue,
            onDiscardDraft = controller::discardDraft,
            onSaveConfig = controller::saveConfig,
            onDismissNotice = controller::dismissNotice,
            modifier = modifier,
            listState = pageScroll,
        )
    }
}

// Remember the active detail while its configuration or browser is open. The
// enclosing login key and leaving the bundle both end this visit.
@Composable
private fun rememberPluginScroll(page: PluginScreenPage): LazyListState {
    val inventory = rememberLazyListState()
    val detail = page.detailPage?.let { key(it) { rememberLazyListState() } }
    return if (page is PluginScreenPage.Config) key(page) { rememberLazyListState() }
        else detail ?: inventory
}

@Composable
internal fun PluginSettingsContent(
    state: PluginSettingsState,
    strings: L10n,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onQueryChange: (String) -> Unit,
    onOpenDetail: (String) -> Unit,
    onOpenConfig: (String) -> Unit,
    onToggleBundle: (String, Boolean) -> Unit,
    onTogglePlugin: (String, Boolean) -> Unit,
    onDraftChange: (List<String>, JsonElement) -> Unit,
    onDraftUnset: (List<String>) -> Unit,
    onDiscardDraft: () -> Unit,
    onSaveConfig: () -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
    onMarket: (() -> Unit)? = null,
    onConnectors: (() -> Unit)? = null,
    localImport: (@Composable () -> Unit)? = null,
    onChange: ((PluginChange) -> Unit)? = null,
    onWeb: ((String) -> Unit)? = null,
    pluginDetails: (@Composable (PluginBundle) -> Unit)? = null,
    commandOnly: Boolean = false,
    onRestart: (() -> Unit)? = null,
    listState: LazyListState? = null,
) {
    val locale = strings.locale.tag
    val scroll = listState ?: rememberPluginScroll(state.page)
    val pageTitle = when (val page = state.page) {
        PluginScreenPage.List -> strings.pluginsTitle
        is PluginScreenPage.Detail -> state.bundles.firstOrNull { it.name == page.bundleName }?.title(locale)
            ?: strings.pluginsDetailsTitle
        is PluginScreenPage.Config -> state.configSummaries[page.entryId]?.label?.resolve(locale) ?: page.entryId
    }

    val body: LazyListScope.() -> Unit = {
        if (state.noticeKind != PluginNoticeKind.None) {
            item(key = "notice") {
                PluginNoticeBanner(
                    kind = state.noticeKind,
                    message = if (state.noticeKind == PluginNoticeKind.ConfigFailed && state.configReadFailure != null)
                        state.configReadFailure.description(strings, strings.pluginsSettingsReadFailed) else state.noticeMessage,
                    strings = strings,
                    onDismiss = onDismissNotice,
                    onRestart = onRestart?.takeIf { state.noticeKind == PluginNoticeKind.RestartRequired && !state.loading &&
                        state.busyKeys.isEmpty() && !state.configSaving },
                )
            }
        }

        when (val page = state.page) {
            PluginScreenPage.List -> {
                if (onMarket != null) item(key = "market") {
                    PluginTabs(strings, market = false, onMarket)
                }
                if (localImport != null) item(key = "local-import") { localImport() }
                if (!state.capabilities.canManagePlugins) {
                    item(key = "unsupported") {
                        PluginStatusBox(
                            text = strings.pluginConfigUnsupported,
                            tag = PluginSettingsTags.Unsupported,
                        )
                    }
                } else {
                    item(key = "search") {
                        OutlinedTextField(
                            value = state.query,
                            onValueChange = onQueryChange,
                            singleLine = true,
                            placeholder = { Text(strings.botsGlyphSearch, maxLines = 1) },
                            trailingIcon = if (state.query.isNotEmpty()) {
                                {
                                    IconButton(
                                        onClick = { onQueryChange("") },
                                        modifier = Modifier.testTag(PluginSettingsTags.SearchClear),
                                    ) {
                                        Icon(DshIcons.Close, contentDescription = strings.commonClear)
                                    }
                                }
                            } else {
                                null
                            },
                            leadingIcon = { DshGlyph(0xe03a, size = 20) },
                            shape = DshThemeTokens.style.cardShape(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = DshSpace.gutter, vertical = DshSpace.sm)
                                .testTag(PluginSettingsTags.Search),
                        )
                    }

                    when {
                        state.loading && state.bundles.isEmpty() && state.plugins.isEmpty() -> item(key = "loading") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = DshSpace.xxl)
                                    .testTag(PluginSettingsTags.Loading),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(
                                    text = strings.pluginsReadingPlugins,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = DshSpace.sm),
                                )
                            }
                        }

                        state.error != null && state.bundles.isEmpty() && state.plugins.isEmpty() -> item(key = "error") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = DshSpace.gutter, vertical = DshSpace.xxl)
                                    .testTag(PluginSettingsTags.Error),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
                            ) {
                                Text(
                                    text = state.error.description(strings, strings.pluginsHostPluginsReadFailed),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                TextButton(
                                    onClick = onRefresh,
                                    modifier = Modifier.testTag(PluginSettingsTags.Retry),
                                ) {
                                    Text(strings.commonRetry)
                                }
                            }
                        }

                        else -> {
                            val bundles = state.filteredBundles(locale)
                            val plugins = if (state.showStandaloneEntries) state.filteredPlugins(locale) else emptyList()
                            if (state.bundlesFailed || state.entriesFailed || state.error != null) item(key = "partial-read-error") {
                                PluginListRetry(strings, state.error, Modifier.testTag(PluginSettingsTags.Retry),
                                    state.entriesFailed, onRefresh)
                            }
                            if (state.query.isBlank() && onConnectors != null) {
                                item(key = "connectors") {
                                    DshSettingsRow(strings.connectorsTitle, Modifier.testTag("plugins-connectors"),
                                        subtitle = strings.connectorsEntrySubtitle, leading = { DshGlyph(0xe0a0) },
                                        onClick = onConnectors)
                                }
                            }
                            val showBrowse = onMarket != null && state.showEmptyInstalled()
                            if (showBrowse && onMarket != null) item(key = "third-party-empty") {
                                FeatureEmptyView(FeatureKind.plugins, strings.pluginsNoThirdParty,
                                    Modifier.padding(top = 24.dp, bottom = 8.dp).testTag(PluginSettingsTags.Empty),
                                    message = strings.pluginsPluginsDescription,
                                    action = strings.pluginsBrowseMarket to onMarket, enabled = state.busyKeys.isEmpty())
                            }
                            if (bundles.isEmpty() && plugins.isEmpty()) {
                                if (!showBrowse && !state.loading) item(key = "empty") {
                                    PluginStatusBox(
                                        text = if (state.query.isNotBlank()) {
                                            strings.pluginsNoMatchingPlugins
                                        } else {
                                            strings.pluginsNoPlugins
                                        },
                                        tag = PluginSettingsTags.Empty,
                                    )
                                }
                            } else {
                                for ((installed, rows) in bundles.groupBy { it.group == BundleGroup.Installed }) {
                                    pluginGroup(if (installed) "installed" else "official",
                                        if (installed) strings.commonInstalled else strings.pluginsDshOfficial,
                                        rows, { it.name }) { bundle ->
                                        BundleListRow(
                                            bundle = bundle,
                                            locale = locale,
                                            canToggle = state.canChangeBundle &&
                                                bundle.readOnlyReason == null && bundle.availability != "missing",
                                            busy = "bundle:${bundle.name}" in state.busyKeys,
                                            onClick = { onOpenDetail(bundle.name) },
                                            onToggle = { enabled -> onToggleBundle(bundle.name, enabled) },
                                        )
                                    }
                                }
                                if (plugins.isNotEmpty()) {
                                    pluginGroup("plugins", strings.pluginsDetailsTitle, plugins, { it.entryId }) { entry ->
                                        val cfg = state.configSummaryFor(PluginBundleRow(entry.entryId, entry.moduleName))
                                        PluginEntryListRow(
                                            entry = entry,
                                            locale = locale,
                                            canToggle = state.canChangeEntry && entry.readOnlyReason == null,
                                            canConfigure = state.capabilities.canConfigure && cfg?.configurable == true,
                                            busy = "plugin:${entry.entryId}" in state.busyKeys,
                                            strings = strings,
                                            onToggle = { enabled -> onTogglePlugin(entry.entryId, enabled) },
                                            onConfigure = { cfg?.let { onOpenConfig(it.entryId) } },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            is PluginScreenPage.Detail -> {
                val bundle = state.bundles.firstOrNull { it.name == page.bundleName }
                if (state.error != null || state.entriesFailed) item(key = "read-error") {
                    PluginListRetry(strings, state.error, entriesFailed = state.entriesFailed, retry = onRefresh)
                }
                if (bundle == null) {
                    if (state.loading) item(key = "detail-loading") {
                        PluginStatusBox(text = strings.pluginsReadingPlugins, tag = PluginSettingsTags.Loading)
                    } else if (state.error == null) item(key = "missing") {
                        PluginStatusBox(text = strings.pluginsNoPlugins, tag = PluginSettingsTags.Empty)
                    }
                } else {
                    val canToggleDetail = state.capabilities.canToggleBundles &&
                        bundle.readOnlyReason == null && bundle.availability != "missing"
                    if (canToggleDetail) {
                        item(key = "detail-enable") {
                            DshSettingsSection {
                                DshSettingsSwitchRow(
                                    title = strings.commonEnable,
                                    subtitle = bundle.summary(locale),
                                    leading = { PluginAvatar(bundle.name, bundle.title(locale), bundle.meta?.icon, 40) },
                                    checked = bundle.enabled,
                                    onCheckedChange = { enabled -> onToggleBundle(bundle.name, enabled) },
                                    enabled = state.canChangeBundle,
                                    modifier = Modifier.testTag("plugin-detail-toggle:${bundle.name}"),
                                )
                            }
                        }
                    }
                    item(key = "detail-info") {
                        DshSettingsSection(
                            Modifier.padding(vertical = DshSpace.sm),
                            title = strings.pluginsDetailsTitle,
                            footer = if (bundle.name == "dsh-unified-router") strings.routerQuotaHelp else null,
                        ) {
                            if (canToggleDetail) DetailRow(strings.pluginsInstalledVersion, bundle.version ?: "—")
                            else DshSettingsRow(strings.pluginsInstalledVersion, subtitle = bundle.summary(locale),
                                value = bundle.version ?: "—",
                                leading = { PluginAvatar(bundle.name, bundle.title(locale), bundle.meta?.icon) })
                            DshSettingsDivider()
                            DetailRow(strings.pluginsSource, bundle.source ?: bundle.availability)
                            if (bundle.readOnlyReason != null) {
                                DshSettingsDivider()
                                DetailRow(strings.pluginsSettingsReadOnly, bundle.readOnlyReason)
                            }
                            bundle.error?.let { err ->
                                DshSettingsDivider()
                                DetailRow(err.code, err.diagnostic ?: err.code)
                            }
                        }
                    }
                    if (pluginDetails != null && bundle.canOpenInPane()) {
                        item(key = "native-extensions") { pluginDetails(bundle) }
                    }
                    val showOpenWeb = onWeb != null && bundle.enabled && (bundle.installed || bundle.optional) &&
                        validPluginName(bundle.name) && state.error == null && !state.loading && state.busyKeys.isEmpty()
                    val installTarget = if (onChange != null) bundle.onDemand()?.takeIf { it.allowsInstall(bundle) } else null
                    val showUninstall = onChange != null && bundle.canRemove && validPluginName(bundle.name)
                    if (showOpenWeb || installTarget != null || showUninstall) {
                        item(key = "detail-actions") {
                            DshSettingsSection {
                                var hasPrev = false
                                if (showOpenWeb && onWeb != null) {
                                    DshSettingsRow(strings.commonOpenInWeb, onClick = { onWeb(bundle.name) })
                                    hasPrev = true
                                }
                                if (installTarget != null && onChange != null) {
                                    if (hasPrev) DshSettingsDivider()
                                    DshSettingsRow(if (commandOnly) strings.hubPluginInstallCommand else strings.commonInstall,
                                        value = installTarget.version, onClick = {
                                        onChange(PluginChange(bundle, installTarget))
                                    })
                                    hasPrev = true
                                }
                                if (showUninstall && onChange != null) {
                                    if (hasPrev) DshSettingsDivider()
                                    DshSettingsRow(if (commandOnly) strings.hubPluginRemoveCommand else strings.pluginsUninstall,
                                        danger = !commandOnly, onClick = {
                                        onChange(PluginChange(bundle, null))
                                    })
                                }
                            }
                        }
                    }
                    if (bundle.rows.isNotEmpty()) {
                        pluginGroup("detail-rows", strings.pluginsTitle, bundle.rows, { it.rowId }) { row ->
                            val cfg = state.configSummaryFor(row, bundle.name)
                            val targetId = cfg?.entryId ?: row.entryId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = row.meta?.title?.resolve(locale) ?: row.moduleName.ifBlank { row.rowId },
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    row.meta?.description?.resolve(locale)?.let { desc ->
                                        Text(
                                            text = desc,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (targetId != null && state.capabilities.canConfigure && cfg?.configurable == true) {
                                    TextButton(
                                        onClick = { onOpenConfig(targetId) },
                                        modifier = Modifier.testTag(PluginSettingsTags.configureButton(targetId)),
                                    ) {
                                        Text(strings.pluginsDetailsTitle)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            is PluginScreenPage.Config -> {
                val detail = state.configDetail
                when {
                    state.configLoading -> item(key = "cfg-loading") {
                        PluginStatusBox(text = strings.stateLoading, tag = PluginSettingsTags.Loading)
                    }
                    detail == null -> item(key = "cfg-empty") {
                        DshSettingsRow(strings.commonRetry, Modifier.testTag(PluginSettingsTags.Empty),
                            subtitle = strings.pluginConfigNone.takeIf { state.configReadFailure == null },
                            onClick = { onOpenConfig(page.entryId) })
                    }
                    else -> {
                        val schema = pluginSchemaFields(detail, locale)
                        val fields = schema.map { it.field }
                        if (!detail.writable) {
                            item(key = "cfg-readonly") {
                                PluginStatusBox(
                                    text = strings.pluginConfigFixedNote,
                                    tag = PluginSettingsTags.ReadOnlyBanner,
                                )
                            }
                        }
                        if (state.configDraft.isNotEmpty() && detail.writable) {
                            item(key = "cfg-actions") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = DshSpace.gutter),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                                ) {
                                    Text(
                                        text = strings.pluginConfigUnsaved,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = DshThemeTokens.colors.warning,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = onDiscardDraft,
                                        enabled = !state.configSaving,
                                        modifier = Modifier.testTag(PluginSettingsTags.Discard),
                                    ) {
                                        Text(strings.pluginConfigDiscard)
                                    }
                                    Button(
                                        onClick = onSaveConfig,
                                        enabled = !state.configSaving,
                                        modifier = Modifier.testTag(PluginSettingsTags.Save),
                                    ) {
                                        Text(strings.commonSave)
                                    }
                                }
                            }
                        }
                        if (fields.isEmpty()) {
                            item(key = "cfg-none") {
                                PluginStatusBox(text = strings.pluginConfigNone, tag = PluginSettingsTags.Empty)
                            }
                        } else {
                            item(key = "cfg-fields") {
                                DshSettingsSection {
                                    fields.forEachIndexed { index, field ->
                                        if (index > 0) DshSettingsDivider()
                                        val secretFact = detail.secrets.firstOrNull { it.path == field.path }
                                        if (field.isSecret || secretFact != null) {
                                            SecretFactRow(
                                                field = field,
                                                fact = secretFact,
                                                strings = strings,
                                            )
                                        } else {
                                            val current = if (state.configDraft.containsKey(field.path)) {
                                                state.configDraft[field.path]
                                            } else {
                                                readJsonAtPath(detail.value, field.path)
                                            }
                                            val enabled = detail.writable && !state.configSaving && !field.disabled
                                            if (field.kind == PluginFieldKind.NumberField || field.kind == PluginFieldKind.StructuredField) {
                                                var edit by remember(detail.entryId, detail.revision, field.path) {
                                                    mutableStateOf<EngineField?>(null)
                                                }
                                                val inherited = detail.base.atEnginePath(field.path) ?: schema[index].spec.default
                                                val target = EngineField(field.path, schema[index].spec, current, inherited, current)
                                                DshSettingsRow(field.label, Modifier.testTag(PluginSettingsTags.configField(field.key)),
                                                    subtitle = field.description, enabled = enabled,
                                                    value = if (field.disabled) strings.pluginConfigFixedNote else strings.engineValue(target),
                                                    onClick = { edit = target })
                                                edit?.let { selected ->
                                                    EngineValueEditor(strings, selected, field.label, !enabled,
                                                        onDismiss = { edit = null }, onSubmit = { next ->
                                                            if (next != null) onDraftChange(field.path, next) else onDraftUnset(field.path)
                                                            edit = null
                                                        })
                                                }
                                            } else ConfigFieldRow(
                                                field = field,
                                                value = current ?: detail.base.atEnginePath(field.path) ?: schema[index].spec.default,
                                                enabled = enabled,
                                                strings = strings,
                                                onChange = { next -> onDraftChange(field.path, next) },
                                                onReset = { onDraftUnset(field.path) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    // The app bar and lazy slot table belong to a single page. Keep the list state outside
    // this key so Back restores its scroll offset while a new detail starts at its title.
    key(scroll) {
        DshSettingsScaffold(
            title = pageTitle,
            modifier = modifier.testTag(PluginSettingsTags.Root),
            onNavigateBack = onBack,
            backContentDescription = strings.commonBack,
            actions = {
                if (state.page == PluginScreenPage.List) AskGuideButton(GuideTopic.Plugins,
                    strings.askAiTooltip, enabled = state.busyKeys.isEmpty())
                if (state.page == PluginScreenPage.List && state.capabilities.canManagePlugins) {
                    TextButton(
                        onClick = onRefresh,
                        enabled = !state.loading && state.busyKeys.isEmpty(),
                        modifier = Modifier.testTag(PluginSettingsTags.Refresh),
                    ) {
                        Text(strings.pluginsRefresh)
                    }
                }
            },
            contentPadding = PaddingValues(top = DshSpace.sm, bottom = DshSpace.xxxl),
            listState = scroll,
            itemSpacing = if (state.page is PluginScreenPage.Config) DshSettingsMetrics.groupGap else 0.dp,
            content = body,
        )
    }
}

// A single lazy item containing the entire installed catalogue both preloads every icon and
// makes the last row a descendant of a much taller scroll target. Keep the grouped outline.
private fun <T> LazyListScope.pluginGroup(
    group: String, title: String, rows: List<T>, id: (T) -> String, row: @Composable (T) -> Unit,
) {
    val counts = rows.groupingBy(id).eachCount()
    item("heading:$group") {
        Text(title, Modifier.padding(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            style = MaterialTheme.typography.labelLarge, color = DshThemeTokens.colors.textTertiary)
    }
    itemsIndexed(rows, key = { index, entry ->
        val name = id(entry)
        "$group|${if (counts[name] == 1) -1 else index}|$name"
    }, contentType = { _, _ -> group }) { index, entry ->
        val style = DshThemeTokens.style
        val surfaces = DshThemeTokens.surfaces
        val top = if (index == 0) style.groupRadius else 0f
        val bottom = if (index == rows.lastIndex) style.groupRadius else 0f
        Surface(Modifier.fillMaxWidth().padding(horizontal = DshSettingsMetrics.inset),
            color = surfaces.card.effectiveFill(surfaces.blurEnabled),
            shape = DshShapeTokens.cornerShape(top, top, bottom, bottom, style.shapes.cornerStyle)) {
            Column {
                if (index > 0) DshSettingsDivider()
                row(entry)
            }
        }
    }
}

@Composable
private fun BundleListRow(
    bundle: PluginBundle,
    locale: String,
    canToggle: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = DshSpace.md, vertical = DshSpace.sm)
            .testTag(PluginSettingsTags.bundleRow(bundle.name)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        PluginAvatar(bundle.name, bundle.title(locale), bundle.meta?.icon, 40)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = bundle.title(locale),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            bundle.summary(locale)?.let { summary ->
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (bundle.error != null) {
                Text(
                    text = bundle.error.diagnostic ?: bundle.error.code,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            DshSwitch(
                checked = bundle.enabled,
                onCheckedChange = onToggle,
                enabled = canToggle,
                modifier = Modifier.testTag(PluginSettingsTags.bundleToggle(bundle.name)),
            )
        }
    }
}

@Composable
private fun PluginEntryListRow(
    entry: PluginEntry,
    locale: String,
    canToggle: Boolean,
    canConfigure: Boolean,
    busy: Boolean,
    strings: L10n,
    onToggle: (Boolean) -> Unit,
    onConfigure: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DshSpace.md, vertical = DshSpace.sm)
            .testTag(PluginSettingsTags.pluginRow(entry.entryId)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        PluginAvatar(entry.moduleName.ifBlank { entry.entryId }, entry.title(locale), entry.meta?.icon)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title(locale),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!entry.fiberPhase.isNullOrBlank()) {
                Text(
                    text = entry.fiberPhase,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        if (canConfigure) {
            TextButton(
                onClick = onConfigure,
                contentPadding = PaddingValues(horizontal = DshSpace.xs, vertical = 0.dp),
                modifier = Modifier.testTag(PluginSettingsTags.configureButton(entry.entryId)),
            ) {
                Text(strings.pluginsDetailsTitle)
            }
        }
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            DshSwitch(
                checked = entry.enabled,
                onCheckedChange = onToggle,
                enabled = canToggle,
                modifier = Modifier.testTag(PluginSettingsTags.pluginToggle(entry.entryId)),
            )
        }
    }
}

@Composable
private fun SecretFactRow(
    field: PluginConfigField,
    fact: PluginConfigSecretFact?,
    strings: L10n,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DshSpace.md, vertical = DshSpace.md)
            .testTag(PluginSettingsTags.secretRow(field.key)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = field.label, style = MaterialTheme.typography.titleSmall)
            if (!field.description.isNullOrBlank()) {
                Text(
                    text = field.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            text = when {
                fact?.configured == true -> strings.pluginConfigSecretSet
                else -> strings.pluginConfigSecretUnbound
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ConfigFieldRow(
    field: PluginConfigField,
    value: JsonElement?,
    enabled: Boolean,
    strings: L10n,
    onChange: (JsonElement) -> Unit,
    onReset: () -> Unit,
) {
    if (field.kind == PluginFieldKind.BooleanField) {
        DshSettingsSwitchRow(
            title = field.label, subtitle = field.description,
            checked = (value as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true,
            onCheckedChange = { onChange(JsonPrimitive(it)) },
            enabled = enabled, modifier = Modifier.testTag(PluginSettingsTags.configField(field.key)),
        )
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DshSpace.md, vertical = DshSpace.sm)
            .testTag(PluginSettingsTags.configField(field.key)),
        verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = field.label, style = MaterialTheme.typography.titleSmall)
                if (!field.description.isNullOrBlank()) {
                    Text(
                        text = field.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (enabled) {
                TextButton(
                    onClick = onReset,
                    contentPadding = PaddingValues(horizontal = DshSpace.xs, vertical = 0.dp),
                ) {
                    Text(strings.pluginConfigReset)
                }
            }
        }
        when (field.kind) {
            PluginFieldKind.EnumField -> Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
            ) {
                val current = (value as? JsonPrimitive)?.contentOrNull
                for (opt in field.options) {
                    FilterChip(
                        selected = opt == current,
                        onClick = { onChange(JsonPrimitive(opt)) },
                        enabled = enabled,
                        label = { Text(opt, maxLines = 1) },
                    )
                }
            }
            PluginFieldKind.StringField -> OutlinedTextField(
                value = (value as? JsonPrimitive)?.contentOrNull.orEmpty(),
                onValueChange = { raw -> onChange(JsonPrimitive(raw)) },
                enabled = enabled,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            PluginFieldKind.BooleanField, PluginFieldKind.NumberField, PluginFieldKind.StructuredField -> Unit
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DshSpace.md, vertical = DshSpace.md),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = DshSpace.md),
        )
    }
}

@Composable
private fun PluginNoticeBanner(
    kind: PluginNoticeKind,
    message: String?,
    strings: L10n,
    onDismiss: () -> Unit,
    onRestart: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val dshColors = DshThemeTokens.colors
    val text = message?.takeIf { it.isNotBlank() } ?: when (kind) {
        PluginNoticeKind.RestartRequired -> strings.pluginsAfterRestart
        PluginNoticeKind.Saved -> strings.pluginConfigApplied
        PluginNoticeKind.ConfigUnknownReloaded -> strings.pluginConfigUnknown
        PluginNoticeKind.ConfigUnconfirmed -> strings.hostCardUnconfirmed
        PluginNoticeKind.ToggleFailed -> strings.pluginsWriteFailed
        PluginNoticeKind.ConfigFailed -> strings.pluginConfigFailed
        PluginNoticeKind.None -> ""
    }
    val container = when (kind) {
        PluginNoticeKind.Saved -> dshColors.successContainer
        PluginNoticeKind.RestartRequired, PluginNoticeKind.ConfigUnknownReloaded -> dshColors.warningContainer
        else -> colors.errorContainer
    }
    val content = when (kind) {
        PluginNoticeKind.Saved -> dshColors.onSuccessContainer
        PluginNoticeKind.RestartRequired, PluginNoticeKind.ConfigUnknownReloaded -> dshColors.onWarningContainer
        else -> colors.onErrorContainer
    }
    Surface(
        shape = DshThemeTokens.style.cardShape(),
        color = container,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DshSpace.gutter)
            .testTag(PluginSettingsTags.Notice),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = content,
                modifier = Modifier.weight(1f),
            )
            if (onRestart != null) {
                TextButton(onClick = onRestart, modifier = Modifier.testTag("plugins-restart")) {
                    Text(strings.pluginsRestartNow)
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = DshIcons.Close,
                    contentDescription = strings.commonClose,
                    tint = content,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun PluginStatusBox(text: String, tag: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DshSpace.gutter, vertical = DshSpace.xxl)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
