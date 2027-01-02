package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.size
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal enum class OfficialConnector(val id: String) {
    Feishu("feishu"), Wecom("wecom"), DingTalk("dingtalk"), Meeting("tencent-meeting"),
    Notion("notion"), Docs("tencent-docs"), Linear("linear");

    val pkg = "@deepseek-ai/dsh-$id"
    fun labels(s: L10n) = when (this) {
        Feishu -> s.connectorFeishu to s.connectorFeishuHint
        Wecom -> s.connectorWecom to s.connectorWecomHint
        DingTalk -> s.connectorDingtalk to s.connectorDingtalkHint
        Meeting -> s.connectorTencentMeeting to s.connectorTencentMeetingHint
        Notion -> "Notion" to s.connectorNotionHint
        Docs -> s.connectorTencentDocs to s.connectorTencentDocsHint
        Linear -> "Linear" to s.connectorLinearHint
    }

    fun install(bundles: List<PluginBundle>, s: L10n): PluginChange? {
        val version = connectorVersion(bundles) ?: return null
        val before = bundles.singleOrNull { it.name == pkg }
        if (before?.installed == true) return null
        val (title, summary) = labels(s)
        val entry = MarketEntry(pkg, title, summary, title, MarketTarget(version, "$pkg@$version"),
            false, null, emptyList(), null, null, emptyList(), true)
        return PluginChange(before, entry).takeIf { it.allowed }
    }
}

internal fun connectorVersion(rows: List<PluginBundle>): String? = rows.singleOrNull {
    it.name == CarrierMcpSettingsGateway.CONNECTORS && it.availability != "missing"
}?.version?.takeIf(::isMarketVersion)

internal class OfficialConnectors(
    val gateway: CarrierPluginSettingsGateway, private val scope: CoroutineScope, val local: Boolean,
    val safeMode: Boolean, private val current: () -> Boolean,
) {
    var bundles by mutableStateOf<List<PluginBundle>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var restart by mutableStateOf(false)
        private set
    var offer by mutableStateOf<String?>(null)
        private set
    val version get() = connectorVersion(bundles)
    val canToggle get() = !safeMode && gateway.capabilities().canToggleBundles
    fun inCatalog(pkg: String?) = version != null && OfficialConnector.entries.any { it.pkg == pkg } &&
        bundles.any { it.installed && it.name == pkg }
    fun clearOffer() { offer = null }

    fun load(activated: String? = null) = update(null, false, activated)

    fun toggle(row: PluginBundle, enabled: Boolean) {
        if (!canToggle || !inCatalog(row.name) || row.enabled == enabled || row.readOnlyReason != null ||
            bundles.none { it === row }) return
        update(row, enabled, row.name.takeIf { enabled })
    }

    private fun update(before: PluginBundle?, enabled: Boolean, activated: String?) {
        if (busy || !scope.isActive || !current() || !gateway.capabilities().canListBundles) return
        busy = true
        failed = false
        restart = false
        offer = null
        scope.launch {
            try {
                if (before != null) {
                    val fresh = gateway.listBundles()
                    check(current() && connectorVersion(fresh) == version && fresh.singleOrNull { it.name == before.name } == before)
                    val result = gateway.setBundleEnabled(before.name, enabled)
                    check(result.succeeded)
                    restart = result.needsRestart
                }
                val rows = if (before == null) readWhenReady(current) { gateway.listBundles() } else gateway.listBundles()
                ensureActive()
                if (!current()) return@launch
                bundles = rows
                if (before != null && !restart) check(rows.any { it.name == before.name && it.enabled == enabled })
                if (!restart && activated != null && rows.any { it.name == activated && it.enabled && it.installed })
                    offer = activated
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (current()) failed = true }
            finally { busy = false }
        }
    }
}

@Composable
internal fun OfficialConnectorSection(
    catalog: OfficialConnectors, accounts: ConnectorAccounts, s: L10n, open: (String) -> Unit,
) {
    val version = catalog.version
    if (version == null && !catalog.failed) return
    var change by remember { mutableStateOf<PluginChange?>(null) }
    var prompt by remember { mutableStateOf<ConnectorAccount?>(null) }
    val offer = catalog.offer
    LaunchedEffect(offer) {
        if (offer != null) {
            val row = withTimeoutOrNull(20_000) {
                snapshotFlow { accounts.rows.values.firstOrNull { it.pkg == offer } }
                    .first { it != null && it.phase !in setOf("checking", "connecting") }
            }
            if (offer == catalog.offer) {
                catalog.clearOffer()
                if (row?.activation != null) prompt = row
            }
        }
    }
    prompt?.let { row ->
        if (accounts.rows[row.key] === row && row.activation != null) {
            ConnectorConfirm(row, row.activation, s, accounts) { prompt = null }
        }
    }
    change?.let { selection ->
        PluginChangeDialog(selection, s, catalog.local,
            if (catalog.safeMode) s.pluginsSafeModeInstallBlocked else null, catalog.gateway,
            reload = {}, beforeChange = {
                check(selection.entry?.version == connectorVersion(catalog.gateway.listBundles()))
            }) {
            change = null
            catalog.load(selection.name)
        }
    }
    DshSettingsSection(title = s.connectorsOfficial) {
        if (catalog.failed) DshSettingsRow(s.commonRetry, subtitle = s.connectorsFailed, onClick = { catalog.load() })
        if (catalog.restart) DshSettingsRow(s.pluginsRestartRequired)
        if (version != null) OfficialConnector.entries.forEachIndexed { index, connector ->
            if (index > 0) DshSettingsDivider()
            val bundle = catalog.bundles.singleOrNull { it.name == connector.pkg && it.installed }
            val (title, summary) = connector.labels(s)
            val account = accounts.rows.values.firstOrNull { it.pkg == connector.pkg }
            val state = account?.status(s)?.takeIf { it.isNotBlank() }
            val install = if (bundle == null) connector.install(catalog.bundles, s) else null
            DshSettingsRow(title, Modifier.testTag("connector-${connector.id}"),
                subtitle = if (state == null) summary else "$state · $summary",
                leading = { AsyncImage("file:///android_asset/connectors/${connector.id}.png", null, Modifier.size(30.dp)) },
                enabled = !catalog.busy,
                onClick = if (bundle != null) ({ open(connector.pkg) }) else null,
                trailing = {
                    if (bundle != null) DshSwitch(bundle.enabled, { catalog.toggle(bundle, it) },
                        enabled = catalog.canToggle && !catalog.busy && bundle.readOnlyReason == null)
                    else TextButton({ if (change == null && install != null) change = install },
                        enabled = !catalog.safeMode && !catalog.busy && install != null && catalog.gateway.canInstall()) {
                        Text(s.commonInstall)
                    }
                })
        }
    }
}
