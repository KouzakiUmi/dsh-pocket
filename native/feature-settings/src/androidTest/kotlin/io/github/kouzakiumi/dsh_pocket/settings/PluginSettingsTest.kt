package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.catalogPlugins
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsListReadFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsHostForbidden
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.catalogSeatGone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsMarketTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsNoMatchingPlugins
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClose
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonLater
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsRestartEngine
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSafeRestartIncomplete
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxFrameHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLossHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PluginSettingsTest {

    @get:Rule
    val rule = createComposeRule()

    private val en = L10n.of(L10nLocale.En)

    @Test fun embeddedPluginRowsKeepManagementThroughLoadingFailureAndEmptyCatalog() {
        var catalog by mutableStateOf<PluginHostCatalog?>(null)
        var embedded by mutableStateOf(true)
        var retries = 0
        val opened = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val management: (@Composable (Int?) -> Unit)? = if (embedded) {
                        @Composable { count -> Text(if (count == null) "Manage" else "Manage $count") }
                    } else null
                    val rows = if (catalog?.installed == 4) listOf(PluginHostRow("form", "Settings form")) else emptyList()
                    PluginHostRows(en, catalog, rows, management, retry = { retries++ }) { opened.add(it.id) }
                }
            }
        }
        rule.onNodeWithText("Manage").assertExists()
        rule.runOnIdle { catalog = PluginHostCatalog(installed = 0) }
        rule.onNodeWithText("Manage").assertExists()
        rule.runOnIdle { catalog = PluginHostCatalog(failure = PluginLoadFailure.Other) }
        rule.onNodeWithText("Manage").assertExists()
        rule.onNodeWithText(en.pluginsListReadFailed).performClick()
        rule.runOnIdle {
            assertEquals(1, retries)
            catalog = PluginHostCatalog(failure = PluginLoadFailure.Forbidden)
        }
        rule.onNodeWithText(en.pluginsHostForbidden).assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(2, retries)
            catalog = PluginHostCatalog(installed = 4)
        }
        rule.onNodeWithText(en.pluginsListReadFailed).assertDoesNotExist()
        rule.onNodeWithText(en.catalogPlugins).assertDoesNotExist()
        rule.onNodeWithText("Manage 4").assertExists()
        val top = rule.onNodeWithTag("plugin-seat:form").getUnclippedBoundsInRoot().top
        rule.runOnIdle { catalog = catalog?.copy(failure = PluginLoadFailure.Other) }
        rule.onNodeWithText(en.pluginsListReadFailed).assertExists()
        assertEquals(top, rule.onNodeWithTag("plugin-seat:form").getUnclippedBoundsInRoot().top)
        rule.onNodeWithTag("plugin-seat:form").performClick()
        rule.runOnIdle {
            assertEquals(listOf("form"), opened)
            embedded = false
        }
        rule.onNodeWithText("Manage 4").assertDoesNotExist()
        rule.onNodeWithText(en.catalogPlugins).assertExists()
        rule.onNodeWithTag("plugin-seat:form").assertExists()
    }

    @Test fun restartIsExplicitAndARejectedRestartIsNeverRetried() {
        var visible by mutableStateOf(true)
        var actions = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (visible) PluginRestartDialog(en, "Test plugin", restart = {
                    actions++
                    error("refused")
                }) { visible = false }
            }
        }
        rule.onNodeWithText(en.commonLater).performClick()
        rule.runOnIdle {
            assertEquals(false, visible)
            assertEquals(0, actions)
            visible = true
        }
        rule.onNodeWithText(en.pluginsRestartEngine).performClick()
        rule.onNodeWithText(en.phoneSafeRestartIncomplete).assertIsDisplayed()
        rule.onNodeWithText(en.pluginsRestartEngine).assertDoesNotExist()
        rule.onNodeWithText(en.commonClose).performClick()
        rule.runOnIdle { assertEquals(1, actions) }
    }

    @Test fun relayRemovalOffersOnlyTheComputerCommand() {
        var visible by mutableStateOf(true)
        val bundle = PluginBundle(name = "fixture", installed = true, removable = true)
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (visible) PluginCommandSheet(en, PluginChange(bundle, null), { true }) { visible = false }
            }
        }
        rule.onNodeWithText("dsh plugin --profile web remove fixture").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("plugins-computer-copy").assertExists()
        rule.onNodeWithText(en.commonClose).performScrollTo().performClick()
        rule.runOnIdle { assertEquals(false, visible) }
    }

    private class UnsupportedCarrier : DshCarrier {
        override val kind: String = "unsupported"
        override fun allowsEndpoint(endpoint: String): Boolean = false
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
            DshRpcResult.Ok(JsonArray(emptyList()))
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = object : DshMuxLink {
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) = Unit
            override fun open(streamId: String, endpoint: String, payload: JsonObject) = Unit
            override fun sendItem(streamId: String, value: JsonElement?) = Unit
            override fun endUplink(streamId: String) = Unit
            override fun cancel(streamId: String) = Unit
            override suspend fun close(code: Int, reason: String) = Unit
        }
    }

    @Test
    fun waitingForPluginRegistrationDoesNotCreateAnExtraScrollablePage() {
        val gate = CompletableDeferred<JsonArray>()
        val carrier = object : DshCarrier by UnsupportedCarrier() {
            override fun allowsEndpoint(endpoint: String) = endpoint == "pluginManager/listBundles"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?) = DshRpcResult.Ok(gate.await())
        }
        val page = PluginHostPage(PresetOwnerKey(carrier), "test", features = false, id = "config|tools|search", title = "Search settings")
        var backs = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                PluginHostPageContent(page, carrier, en, { true }, local = false, web = null,
                    safeMode = false, preferenceHost = "test", onBack = { backs++ })
            }
        }
        rule.onNodeWithTag(PluginSettingsTags.Loading).assertIsDisplayed()
        rule.onNode(hasScrollToIndexAction()).assertDoesNotExist()
        val title = rule.onNodeWithText("Search settings")
        val before = title.getUnclippedBoundsInRoot()
        rule.onNodeWithTag("plugin-island-viewport").performTouchInput { swipeUp() }
        assertEquals(before, title.getUnclippedBoundsInRoot())
        rule.onNodeWithContentDescription(en.commonBack).assertIsDisplayed()
        rule.runOnIdle { gate.complete(JsonArray(emptyList())) }
        rule.onNodeWithTag(PluginSettingsTags.Loading).assertDoesNotExist()
        rule.onNodeWithText(en.catalogSeatGone).assertIsDisplayed()
        rule.onNodeWithContentDescription(en.commonBack).performClick()
        rule.runOnIdle { assertEquals(1, backs) }
    }

    @Test fun capabilityRowsSurviveRecyclingButOpeningAPageRechecksTheLogin() {
        val reads = AtomicInteger()
        val carrier = object : DshCarrier by UnsupportedCarrier() {
            override fun allowsEndpoint(endpoint: String) = endpoint == "pluginManager/listBundles"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                check(endpoint == "pluginManager/listBundles")
                val count = reads.incrementAndGet()
                return DshRpcResult.Ok(JsonArray((1..count).map {
                    JsonObject(mapOf("name" to JsonPrimitive("p$it"), "installed" to JsonPrimitive(true)))
                }))
            }
        }
        val page = PluginHostPage(PresetOwnerKey(carrier), "test", false, "gone")
        var session by mutableStateOf(PluginHostDirectory())
        var tile by mutableStateOf(true)
        var detail by mutableStateOf(false)
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (detail) PluginHostPageContent(page, carrier, en, { true }, false, null, false, "test",
                    directory = session) { detail = false }
                else if (tile) PluginHostTiles(carrier, en, { true }, false, null, false, "test", false,
                    management = { Text("Installed $it") }, directory = session) { detail = true }
            }
        }
        rule.onNodeWithText("Installed 1").assertExists()
        rule.runOnIdle { tile = false }
        rule.runOnIdle { tile = true }
        rule.onNodeWithText("Installed 1").assertExists()
        rule.runOnIdle { detail = true }
        rule.onNodeWithText(en.catalogSeatGone).assertExists()
        rule.onNodeWithContentDescription(en.commonBack).performClick()
        rule.onNodeWithText("Installed 2").assertExists()
        rule.runOnIdle { pluginSurfaceRevision.longValue++ }
        rule.onNodeWithText("Installed 3").assertExists()
        rule.runOnIdle { session = PluginHostDirectory() }
        rule.onNodeWithText("Installed 4").assertExists()
        rule.runOnIdle { assertEquals(4, reads.get()) }
    }

    @Test fun replacingAGrantDropsOldActionsWithoutClampingTheSettingsScrollDuringRefresh() {
        val pending = CompletableDeferred<JsonElement>()
        val carrier = object : DshCarrier by UnsupportedCarrier() {
            override fun allowsEndpoint(endpoint: String) = endpoint == "pluginManager/listBundles"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                check(endpoint == "pluginManager/listBundles")
                return DshRpcResult.Ok(pending.await())
            }
        }
        val bundles = (1..6).map { PluginBundle("cap-$it", enabled = true, installed = true) }
        val catalog = PluginHostCatalog(bundles, configs = bundles.map {
            PluginConfigEntrySummary(it.name, it.name, configurable = true)
        })
        var generation by mutableStateOf(0)
        var opens = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                val scope = paneScope(carrier, "", en.locale.tag, false, "test")
                val directory = remember(generation) {
                    PluginHostDirectory().also {
                        if (generation != 1) it.publish(scope, null, false, pluginSurfaceRevision.longValue, catalog)
                    }
                }
                LazyColumn(Modifier.height(180.dp)) {
                    item("capabilities") {
                        PluginHostTiles(carrier, en, { true }, false, null, false, "test", false,
                            management = { Text("Manage") }, directory = directory) { opens++ }
                    }
                    item("next") { Text("Next group", Modifier.height(48.dp)) }
                }
            }
        }
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        val tail = rule.onNodeWithText("Next group")
        val before = tail.assertIsDisplayed().getUnclippedBoundsInRoot()
        val row = rule.onNodeWithTag("plugin-seat:config|cap-6|cap-6")
        val revoked = checkNotNull(row.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        rule.runOnIdle { generation = 1 }
        row.assertDoesNotExist()
        assertEquals(before, tail.getUnclippedBoundsInRoot())
        rule.runOnIdle { generation = 2 }
        row.assertIsDisplayed()
        rule.runOnIdle {
            revoked()
            assertEquals(0, opens)
            pending.complete(JsonArray(emptyList()))
        }
        assertEquals(before, tail.getUnclippedBoundsInRoot())
        row.performClick()
        rule.runOnIdle { assertEquals(1, opens) }
    }

    @Test fun directorySeparatesHostWebLanguageAndSurfaceAndDoesNotReuseFailures() {
        val directory = PluginHostDirectory()
        val scope = PaneScope(PresetOwnerKey(UnsupportedCarrier()), "", "en", true, "local", "1")
        val web = PluginWebHost(1234, "fixture")
        val revision = pluginSurfaceRevision.longValue
        val shown = PluginHostCatalog(installed = 2)
        directory.publish(scope, web, false, revision, shown)
        assertEquals(shown, directory.read(scope, web, false, revision))
        assertEquals(null, directory.read(scope, null, false, revision))
        assertEquals(null, directory.read(scope, PluginWebHost(1234, "fixture"), false, revision))
        assertEquals(null, directory.read(scope, web, true, revision))
        assertEquals(null, directory.read(scope.copy(locale = "ja"), web, false, revision))
        assertEquals(null, directory.read(scope.copy(owner = PresetOwnerKey(UnsupportedCarrier())), web, false, revision))
        assertEquals(null, directory.read(scope.copy(preferenceHost = "other"), web, false, revision))
        assertEquals(null, directory.read(scope, web, false, revision + 1))
        directory.publish(scope, web, false, revision - 1, PluginHostCatalog(installed = 0))
        assertEquals(shown, directory.read(scope, web, false, revision))
        val pending = shown.copy(plugins = ConversationPlugins(probeBoot = "pending"))
        directory.publish(scope, web, false, revision, pending)
        assertEquals(null, directory.read(scope, web, false, revision))
        directory.publish(scope, web, false, revision, shown)
        assertEquals(shown, directory.read(scope, web, false, revision))
        directory.publish(scope, web, false, revision, PluginHostCatalog(failure = PluginLoadFailure.Other))
        assertEquals(null, directory.read(scope, web, false, revision))
    }

    @Test
    fun directBundleDoesNotReportMissingWhileTheHostIsStillReading() {
        val gate = CompletableDeferred<JsonArray>()
        val carrier = object : DshCarrier by UnsupportedCarrier() {
            override fun allowsEndpoint(endpoint: String) = endpoint == "pluginManager/listBundles"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?) = DshRpcResult.Ok(gate.await())
        }
        rule.setContent { DshTheme(darkTheme = false) { PluginSettings(carrier, en, {}, initialBundle = "tools") } }
        rule.onNodeWithTag(PluginSettingsTags.Loading).assertIsDisplayed()
        rule.onNodeWithTag(PluginSettingsTags.Empty).assertDoesNotExist()
        rule.runOnIdle { gate.complete(JsonArray(emptyList())) }
        rule.onNodeWithTag(PluginSettingsTags.Empty).assertIsDisplayed()
    }

    @Test
    fun aVerifiedBundleCanOpenBeforeTheLoaderReturnsAndStaysOnItsDetail() {
        val gate = CompletableDeferred<JsonArray>()
        var reads = 0
        val carrier = object : DshCarrier by UnsupportedCarrier() {
            override fun allowsEndpoint(endpoint: String) = endpoint in setOf("pluginManager/listBundles", "pluginManager/listPlugins")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                if (endpoint == "pluginManager/listPlugins") return DshRpcResult.Ok(gate.await())
                reads++
                return DshRpcResult.Ok(JsonArray(listOf(JsonObject(mapOf(
                    "name" to JsonPrimitive("tools"), "installed" to JsonPrimitive(true), "version" to JsonPrimitive("3.2.1"),
                )))))
            }
        }
        rule.setContent { DshTheme(darkTheme = false) { PluginSettings(carrier, en, {}) } }
        rule.onNodeWithTag(PluginSettingsTags.bundleRow("tools")).performScrollTo().performClick()
        rule.onNodeWithText("3.2.1").assertIsDisplayed()
        rule.runOnIdle { gate.complete(JsonArray(emptyList())) }
        rule.onNodeWithText("3.2.1").assertIsDisplayed()
        rule.onNodeWithTag(PluginSettingsTags.bundleRow("tools")).assertDoesNotExist()
        rule.runOnIdle { assertEquals(1, reads) }
    }

    @Test
    fun partialLoaderFailureKeepsLongBundleListScrollableAcrossSessionSelection() {
        var session by mutableStateOf<String?>(null)
        var loads = 0
        val carrier = object : DshCarrier by UnsupportedCarrier() {
            override fun allowsEndpoint(endpoint: String) = endpoint in setOf("pluginManager/listBundles", "pluginManager/listPlugins")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                if (endpoint == "pluginManager/listPlugins") {
                    if (loads == 1) error("loader unavailable")
                    return DshRpcResult.Ok(JsonArray(emptyList()))
                }
                loads++
                return DshRpcResult.Ok(JsonArray((1..40).map { index ->
                    JsonObject(mapOf("name" to JsonPrimitive("bundle-$index"), "installed" to JsonPrimitive(true)))
                }))
            }
        }
        rule.setContent { DshTheme(darkTheme = false) { PluginSettings(carrier, en, {}, sessionId = session) } }
        rule.onNodeWithTag(PluginSettingsTags.Error).assertDoesNotExist()
        val list = rule.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasTestTag(PluginSettingsTags.Retry))
        list.performScrollToNode(hasTestTag(PluginSettingsTags.bundleRow("bundle-40")))
        rule.runOnIdle { session = "restored" }
        rule.onNodeWithTag(PluginSettingsTags.bundleRow("bundle-40")).assertIsDisplayed()
        rule.runOnIdle { assertEquals(1, loads) }
        // Refresh is pinned even after the first list item was recycled.
        rule.onNodeWithTag(PluginSettingsTags.Refresh).performClick()
        rule.runOnIdle { assertEquals(2, loads) }
        rule.onNodeWithTag(PluginSettingsTags.Retry).assertDoesNotExist()
    }

    @Test
    fun bundleDetailsStartAtTheTitleAndBackRestoresTheInstalledListPosition() {
        val carrier = object : DshCarrier by UnsupportedCarrier() {
            override fun allowsEndpoint(endpoint: String) = endpoint == "pluginManager/listBundles"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?) =
                DshRpcResult.Ok(JsonArray((1..40).map { index ->
                    JsonObject(mapOf("name" to JsonPrimitive("bundle-$index"), "installed" to JsonPrimitive(true)))
                }))
        }
        rule.setContent { DshTheme(darkTheme = false) { PluginSettings(carrier, en, {}) } }
        val lastBundle = PluginSettingsTags.bundleRow("bundle-40")
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag(lastBundle))
        val row = rule.onNodeWithTag(lastBundle).performScrollTo().assertIsDisplayed()
        val before = row.getUnclippedBoundsInRoot()
        rule.onNodeWithTag(PluginSettingsTags.bundleRow("bundle-1")).assertDoesNotExist()
        row.performClick()
        rule.onNodeWithTag(lastBundle).assertDoesNotExist()
        rule.onNodeWithTag("dsh-settings-large-title").assertIsDisplayed()
        rule.onNodeWithText("bundle-40").assertIsDisplayed()
        rule.onNodeWithContentDescription(en.commonBack).performClick()
        assertEquals(before, rule.onNodeWithTag(lastBundle).assertIsDisplayed().getUnclippedBoundsInRoot())
    }

    @Test
    fun delayedConfigReturnsToTheSameDetailRowAndAnotherBundleStartsAtItsTitle() {
        val config = CompletableDeferred<PluginConfigEntryDetail>()
        val rows = (1..40).map { PluginBundleRow("row-$it", "Module $it", entryId = if (it == 40) "search" else null) }
        val gateway = object : PluginSettingsGateway by CarrierPluginSettingsGateway(UnsupportedCarrier()) {
            override fun capabilities() = PluginHostCapabilities(canListBundles = true, canConfigure = true)
            override suspend fun listBundles() = listOf("tools", "other").map {
                PluginBundle(it, installed = true, rows = rows)
            }
            override suspend fun listPluginConfig() = listOf(PluginConfigEntrySummary("search", configurable = true))
            override suspend fun readPluginConfig(entryId: String) = config.await()
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                val scope = rememberCoroutineScope()
                val controller = remember { PluginSettingsController(gateway, scope) }
                val state by controller.state.collectAsState()
                LaunchedEffect(controller) { controller.load() }
                PluginSettingsContent(
                    state, en, onBack = { controller.navigateBack() }, onRefresh = controller::load,
                    onQueryChange = controller::updateQuery, onOpenDetail = controller::openDetail,
                    onOpenConfig = controller::openConfig, onToggleBundle = controller::toggleBundle,
                    onTogglePlugin = controller::togglePlugin, onDraftChange = controller::setDraftValue,
                    onDraftUnset = controller::unsetDraftValue, onDiscardDraft = controller::discardDraft,
                    onSaveConfig = controller::saveConfig, onDismissNotice = controller::dismissNotice,
                )
            }
        }
        rule.onNodeWithTag(PluginSettingsTags.bundleRow("tools")).performClick()
        val configure = PluginSettingsTags.configureButton("search")
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag(configure))
        val action = rule.onNodeWithTag(configure).performScrollTo().assertIsDisplayed()
        val before = action.getUnclippedBoundsInRoot()
        action.performClick()
        rule.onNodeWithTag(PluginSettingsTags.Loading).assertIsDisplayed()
        rule.onNodeWithTag("dsh-settings-large-title").assertIsDisplayed()
        rule.runOnIdle {
            config.complete(PluginConfigEntryDetail("search", "r1", Json.parseToJsonElement(
                """{"uid":"root","refs":{"root":{"type":"object","dict":{"enabled":"f"}},"f":{"type":"boolean"}}}""",
            ) as JsonObject))
        }
        rule.onNodeWithTag(PluginSettingsTags.configField("enabled")).assertIsDisplayed()
        rule.onNodeWithContentDescription(en.commonBack).performClick()
        assertEquals(before, rule.onNodeWithTag(configure).assertIsDisplayed().getUnclippedBoundsInRoot())
        rule.onNodeWithContentDescription(en.commonBack).performClick()
        rule.onNodeWithTag(PluginSettingsTags.bundleRow("other")).performClick()
        rule.onNodeWithTag("dsh-settings-large-title").assertIsDisplayed()
        rule.onNodeWithText("Module 1").assertIsDisplayed()
    }

    @Test
    fun extensionCatalogCanFinishOffscreenAndIsRetiredWhenTheLoginChanges() {
        var carrier by mutableStateOf<DshCarrier>(UnsupportedCarrier())
        val web = PluginWebHost(0, "unused")
        val bundle = PluginBundle("tools", enabled = true, installed = true)
        var first: PresetHost? = null
        val gate = CompletableDeferred<ConversationPlugins>()
        val reads = AtomicInteger()
        rule.setContent {
            DshTheme(darkTheme = false) {
                val scope = paneScope(carrier, "", "en", false, "same-host")
                val catalog = rememberPluginDetailCatalog(scope, bundle, web, { true }) { host ->
                    if (reads.incrementAndGet() == 1) {
                        first = host
                        gate.await()
                    } else ConversationPlugins()
                }
                LazyColumn {
                    item(key = "native-extensions") {
                        Column {
                            Text("Extensions")
                            PluginDetailExtensions(catalog, en, { true }, {}, {})
                        }
                    }
                    items(60) { Text("Entry $it", Modifier.height(64.dp)) }
                }
            }
        }
        rule.waitUntil(5_000) { reads.get() > 0 }
        val list = rule.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(60)
        rule.onNodeWithText("Extensions").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(true, first?.live())
            gate.complete(ConversationPlugins(turnNotes = mapOf("tools" to "summary")))
        }
        list.performScrollToIndex(0)
        rule.onNodeWithTag("native-switch-$TURN_NOTE").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(1, reads.get())
            carrier = UnsupportedCarrier()
        }
        rule.waitUntil(5_000) { reads.get() >= 2 }
        rule.onNodeWithTag("native-switch-$TURN_NOTE").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(false, first?.live())
            assertEquals(2, reads.get())
        }
    }

    @Test
    fun sameBundleOnAnotherLoginStartsAtTheTop() {
        fun carrier(label: String) = object : DshCarrier by UnsupportedCarrier() {
            override fun allowsEndpoint(endpoint: String) = endpoint == "pluginManager/listBundles"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?) = DshRpcResult.Ok(
                JsonArray(listOf(JsonObject(mapOf(
                    "name" to JsonPrimitive("tools"), "installed" to JsonPrimitive(true),
                    "rows" to JsonArray((1..40).map { JsonObject(mapOf("moduleName" to JsonPrimitive("$label $it"))) }),
                )))),
            )
        }
        var login by mutableStateOf<DshCarrier>(carrier("First"))
        rule.setContent { DshTheme(darkTheme = false) { PluginSettings(login, en, {}, initialBundle = "tools") } }
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("First 40"))
        rule.onNodeWithText("First 40").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { login = carrier("Second") }
        rule.onNodeWithText("Second 1").assertIsDisplayed()
        rule.onNodeWithTag("dsh-settings-large-title").assertIsDisplayed()
    }

    @Test
    fun pluginViewportLeavesScrollingToItsBodyAndKeepsTheTitleAndBackButton() {
        var backs = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                PluginIslandViewport("Plugin settings", en, { backs++ }) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        repeat(100) { Text("Setting $it") }
                    }
                }
            }
        }
        rule.onNodeWithTag("plugin-island-viewport").assertIsDisplayed().performTouchInput { swipeUp() }
        rule.onNodeWithText("Setting 0").assertIsNotDisplayed()
        rule.onNodeWithText("Setting 99").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Plugin settings").assertIsDisplayed()
        rule.onNodeWithContentDescription(en.commonBack).performClick()
        rule.runOnIdle { assertEquals(1, backs) }
    }

    @Test
    fun unsupportedCarrierDisplaysUnsupportedState() {
        rule.setContent {
            DshTheme(darkTheme = false) {
                PluginSettings(
                    carrier = UnsupportedCarrier(),
                    strings = en,
                    onBack = {},
                )
            }
        }
        rule.onNodeWithTag(PluginSettingsTags.Root).assertIsDisplayed()
        rule.onNodeWithTag(PluginSettingsTags.Unsupported).assertIsDisplayed()
        rule.onNodeWithText(en.pluginsMarketTitle).assertIsDisplayed()
    }

    @Test
    fun installedTabOpensManagerOnlyConnectorsAndLimitsFileImportsToLocalRuntime() {
        val carrier = object : DshCarrier by UnsupportedCarrier() {
            override fun allowsEndpoint(endpoint: String) = endpoint in setOf(
                "mcpManager/watch", "pluginManager/listBundles", "pluginManager/installBundle", "pluginManager/removeBundle",
            )
        }
        var opened = 0
        var local by mutableStateOf(true)
        rule.setContent {
            DshTheme(darkTheme = false) {
                PluginSettings(carrier, en, {}, local = local, localDirect = if (local) false else null,
                    onConnectors = { opened++ })
            }
        }
        rule.onNodeWithTag("plugins-installed").assertIsSelected()
        rule.onNodeWithTag("plugins-import-local").assertIsDisplayed()
        rule.onNodeWithTag("plugins-connectors").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(1, opened); local = false }
        rule.onNodeWithTag("plugins-import-local").assertDoesNotExist()
        rule.onNodeWithTag("plugins-connectors").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun listSearchToggleDetailAndRedactedConfigFlow() {
        val toggles = mutableListOf<Pair<String, Boolean>>()
        var saved = 0
        var connectors = 0
        val detail = PluginConfigEntryDetail.fromJson(
            Json.parseToJsonElement(
                """
                {
                  "v": 1,
                  "entryId": "search",
                  "revision": "r1",
                  "writable": true,
                  "schema": {
                    "uid": "root",
                    "refs": {
                      "root": {"type": "object", "dict": {"enabled": "f1", "apiKey": "f2"}},
                      "f1": {"type": "boolean"},
                      "f2": {"type": "string", "meta": {"role": "secret"}}
                    }
                  },
                  "value": {"enabled": true, "apiKey": "NEVER-SHOW-ME"},
                  "secrets": [{"path": ["apiKey"], "configured": true, "credentialRef": "KEY", "writable": true}]
                }
                """.trimIndent(),
            ),
        )!!
        var state by mutableStateOf(
            PluginSettingsState(
                capabilities = PluginHostCapabilities(
                    canListBundles = true,
                    canListPlugins = true,
                    canToggleBundles = true,
                    canTogglePlugins = true,
                    canConfigure = true,
                ),
                bundles = listOf(
                    PluginBundle(name = "bundle-a", installed = true, version = "1.0.0", enabled = true),
                    PluginBundle(name = "bundle-b", installed = true, version = "2.0.0", enabled = false),
                ),
                plugins = listOf(
                    PluginEntry(entryId = "search", moduleName = "search", enabled = true),
                ),
                configSummaries = mapOf(
                    "search" to PluginConfigEntrySummary(entryId = "search", configurable = true),
                ),
            ),
        )

        rule.setContent {
            DshTheme(darkTheme = false) {
                PluginSettingsContent(
                    state = state,
                    strings = en,
                    onBack = { state = state.copy(page = PluginScreenPage.List) },
                    onRefresh = {},
                    onConnectors = { connectors++ },
                    onQueryChange = { q -> state = state.copy(query = q) },
                    onOpenDetail = { name -> state = state.copy(page = PluginScreenPage.Detail(name)) },
                    onOpenConfig = { id ->
                        state = state.copy(page = PluginScreenPage.Config(id), configDetail = detail)
                    },
                    onToggleBundle = { name, enb -> toggles.add(name to enb) },
                    onTogglePlugin = { id, enb -> toggles.add(id to enb) },
                    onDraftChange = { path, value -> state = state.copy(configDraft = state.configDraft + (path to value)) },
                    onDraftUnset = {},
                    onDiscardDraft = { state = state.copy(configDraft = emptyMap()) },
                    onSaveConfig = { saved += 1 },
                    onDismissNotice = {},
                )
            }
        }

        rule.onNodeWithTag("plugins-connectors").assertIsDisplayed().performClick()
        assertEquals(1, connectors)
        rule.onNodeWithTag(PluginSettingsTags.bundleRow("bundle-a")).assertIsDisplayed()
        rule.onNodeWithTag(PluginSettingsTags.bundleToggle("bundle-a")).assertIsOn().performClick()
        assertEquals(listOf("bundle-a" to false), toggles)

        // A search miss must not turn a bundle host into a loader-only host.
        rule.onNodeWithTag(PluginSettingsTags.Search).performTextInput("search")
        rule.waitForIdle()
        rule.onNodeWithTag("plugins-connectors").assertDoesNotExist()
        rule.onNodeWithTag(PluginSettingsTags.pluginRow("search")).assertDoesNotExist()
        rule.onNodeWithTag(PluginSettingsTags.configureButton("search")).assertDoesNotExist()
        rule.onNodeWithText(en.pluginsNoMatchingPlugins).assertExists()

        rule.runOnIdle {
            state = state.copy(bundles = emptyList(), capabilities = state.capabilities.copy(canListBundles = false))
        }
        rule.onNodeWithTag(PluginSettingsTags.pluginRow("search")).assertIsDisplayed()
        rule.onNodeWithTag(PluginSettingsTags.bundleRow("bundle-a")).assertDoesNotExist()
        rule.onNodeWithTag(PluginSettingsTags.pluginToggle("search")).assertIsOn().performClick()
        assertEquals("search" to false, toggles.last())

        // Open redacted config -> secret value never displayed!
        rule.onNodeWithTag(PluginSettingsTags.configureButton("search")).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(PluginSettingsTags.secretRow("apiKey")).assertIsDisplayed()
        rule.onNodeWithText("NEVER-SHOW-ME").assertDoesNotExist()

        // Stage non-secret edit and save.
        rule.onNodeWithTag(PluginSettingsTags.configField("enabled")).assertIsOn().performClick().assertIsOff()
        rule.runOnIdle { assertEquals(JsonPrimitive(false), state.configDraft[listOf("enabled")]) }
        rule.waitForIdle()
        rule.onNodeWithTag(PluginSettingsTags.Save).performClick()
        assertEquals(1, saved)
    }

    @Test
    fun onlyRouterDetailsExplainTheSessionPanelAcrossLocalesAndHostVersions() {
        val router = PluginBundle("dsh-unified-router", enabled = true, installed = true, version = "0.10.20")
        var bundle by mutableStateOf(router)
        var strings by mutableStateOf(en)
        rule.setContent {
            DshTheme(darkTheme = false) {
                PluginSettingsContent(
                    state = PluginSettingsState(
                        loading = false, capabilities = PluginHostCapabilities(canListBundles = true),
                        bundles = listOf(bundle), page = PluginScreenPage.Detail(bundle.name),
                    ),
                    strings = strings, onBack = {}, onRefresh = {}, onQueryChange = {}, onOpenDetail = {},
                    onOpenConfig = {}, onToggleBundle = { _, _ -> }, onTogglePlugin = { _, _ -> },
                    onDraftChange = { _, _ -> }, onDraftUnset = {}, onDiscardDraft = {}, onSaveConfig = {},
                    onDismissNotice = {},
                )
            }
        }
        val follow = hasText("跟随当前模型", substring = true) and hasText("SSH", substring = true)
        rule.onNode(follow and hasText("“Plugins” → “Unified Quota”", substring = true))
            .performScrollTo().assertIsDisplayed()
        rule.runOnIdle {
            strings = L10n.of(L10nLocale.Zh)
            bundle = router.copy(version = null)
        }
        rule.onNode(follow and hasText("主会话侧栏", substring = true) and hasText("全部渠道", substring = true))
            .performScrollTo().assertIsDisplayed()
        rule.runOnIdle { bundle = router.copy(name = "dsh-unified-router-extra") }
        rule.onNodeWithText("跟随当前模型", substring = true).assertDoesNotExist()
    }

    @Test
    fun detailPageShowsEnableToggleAndGroupedActions() {
        val bundle = PluginBundle(
            name = "bundle-a",
            enabled = true,
            installed = true,
            version = "1.2.3",
        )
        val toggles = mutableListOf<Pair<String, Boolean>>()
        val state = PluginSettingsState(
            loading = false,
            capabilities = PluginHostCapabilities(
                canListBundles = true,
                canListPlugins = true,
                canToggleBundles = true,
                canTogglePlugins = true,
                canConfigure = true,
            ),
            bundles = listOf(bundle),
            page = PluginScreenPage.Detail("bundle-a"),
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                PluginSettingsContent(
                    state = state,
                    strings = L10n.forTag("en"),
                    onBack = {},
                    onRefresh = {},
                    onQueryChange = {},
                    onOpenDetail = {},
                    onOpenConfig = {},
                    onToggleBundle = { name, enb -> toggles.add(name to enb) },
                    onTogglePlugin = { _, _ -> },
                    onDraftChange = { _, _ -> },
                    onDraftUnset = {},
                    onDiscardDraft = {},
                    onSaveConfig = {},
                    onDismissNotice = {},
                )
            }
        }
        rule.onNodeWithTag("plugin-detail-toggle:bundle-a").assertIsDisplayed().performClick()
        assertEquals(listOf("bundle-a" to false), toggles)
    }
}
