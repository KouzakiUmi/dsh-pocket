package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class EngineSettingsTest {
    @get:Rule val rule = createComposeRule()
    private val first = EngineHost()
    private val host = mutableStateOf(first, referentialEqualityPolicy())
    private val s = L10n.of(L10nLocale.En)
    private val routes = CopyOnWriteArrayList<String>()

    @Test fun generationChoicesApplyAtOnceAndShowTheirEstimate() {
        val data = Json.parseToJsonElement("""{"ratios":["1:1","3:2"], "qualities":["high"],
            "price":{"amount":0.3}}""").jsonObject
        val model = GenerationModel("one", "v1", "Light", false, data, 2, "ns")
        val state = mutableStateOf(model.selection("1:1", 1, null))
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column {
                    GenerationParameters(s, model, state.value) { state.value = it }
                }
            }
        }
        rule.onNodeWithText(s.mediaCostEstimate("¥0.30")).assertIsDisplayed()
        rule.onNodeWithText("2").performClick()
        rule.onNodeWithText(s.mediaCostEstimate("¥0.60")).assertIsDisplayed()
        rule.onNodeWithText("3:2").performClick()
        rule.onNodeWithText(s.mediaQualityLevelHigh).performClick()
        rule.runOnIdle { assertEquals("〔生成图像 · 3:2 · 2 张 · 质量=high · Light〈one/v1〉〕", state.value.header) }
        rule.onNodeWithText(s.mediaQualityAuto).performClick()
        rule.runOnIdle { assertTrue(state.value.detail == null) }
    }

    private fun show(page: String? = null, local: Boolean = false) {
        rule.setContent {
            val selected = host.value
            DshTheme(darkTheme = false) {
                EngineSettings(
                    selected, s, onBack = { routes += "back" }, onProviders = { routes += "providers" },
                    onMcp = { routes += "mcp" }, onPlugins = { routes += "plugins" }, initialNamespace = page,
                    current = { host.value === selected }, local = local,
                )
            }
        }
    }

    private fun visible(tag: String) {
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(tag: String) {
        val wanted = hasTestTag(tag) and isEnabled()
        rule.waitUntil(5_000) {
            runCatching { rule.onNode(hasScrollToNodeAction()).performScrollToNode(wanted) }.isSuccess
        }
        rule.onNode(wanted).performClick()
    }

    @Test fun localPrivacyNeverOffersLogUploadsAndRemotePrivacyCanOnlyStopAnExistingUpload() {
        first.showGeneral = true
        val privacy = mutableStateOf(false)
        val local = mutableStateOf(true)
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column {
                    InlineEngineSettings(first, s, local = local.value, privacy = privacy.value) { true }
                }
            }
        }
        val web = "engine.field.ui-settings.enabled"
        val logs = "engine.field.session-log-deepseek.enabled"
        visible(web)
        rule.onNodeWithTag(logs).assertDoesNotExist()
        rule.runOnIdle { privacy.value = true }
        rule.onNodeWithTag(web).assertDoesNotExist()
        rule.onNodeWithTag(logs).assertDoesNotExist()
        rule.onNodeWithTag("engine.remote-log-stop").assertDoesNotExist()
        rule.onNodeWithText(s.engineChatLogUpload).assertDoesNotExist()
        rule.runOnIdle { local.value = false }
        visible("engine.remote-log-stop")
        rule.onNodeWithTag(logs).assertDoesNotExist()
        rule.runOnIdle { assertTrue(first.writes.isEmpty()) }
        rule.onNodeWithTag("engine.remote-log-stop").performClick()
        visible("engine.saved")
        rule.onNodeWithTag("engine.remote-log-stop").assertDoesNotExist()
        rule.onNodeWithTag(logs).assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(SESSION_LOG_NS, first.writes.single().engineText("ns"))
            assertEquals(JsonPrimitive(false), first.writes.single()["ops"]!!.jsonArray.single().jsonObject["value"])
        }
    }

    @Test fun runtimeRejectedSaveRetainsDraftAndResetWaitsForConfirmation() {
        fun openLimit() {
            // This is the first and only field in this fixture. Let the asynchronous
            // describe finish before clicking, without polling a lazy-list scroll action.
            val field = "engine.field.agent-loop.maxParallelToolCalls"
            visible(field)
            rule.onNodeWithTag(field).assertIsDisplayed().assertIsEnabled().performClick()
            rule.onNodeWithTag("engine.input").assertIsDisplayed()
        }

        first.reject = true
        show("agent-loop")
        openLimit()
        rule.onNodeWithTag("engine.input").performTextReplacement("4")
        rule.onNodeWithTag("engine.apply").performClick()
        visible("engine.editor.error")
        assertEquals(1, first.writes.size)
        assertEquals(2, first.limit)
        rule.onNodeWithTag("engine.input").assertTextContains("4")
        rule.onNodeWithText("untrusted detail", substring = true).assertDoesNotExist()
        first.reject = false
        rule.onNodeWithTag("engine.apply").performClick()
        visible("engine.saved")
        assertEquals(4, first.limit)
        openLimit()
        rule.onNodeWithTag("engine.reset").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText(s.commonConfirm).assertIsDisplayed()
        assertEquals(2, first.writes.size)
        assertEquals(4, first.limit)
        rule.onNodeWithText(s.commonConfirm).performClick()
        visible("engine.saved")
        assertEquals(3, first.writes.size)
        assertEquals(2, first.limit)
        assertEquals("unset", first.writes.last().getValue("ops").jsonArray.single().jsonObject.engineText("op"))
    }

    @Test fun subagentConsentAndFirstSelectionAreOneMutationAndTheLastModelStays() {
        show("subagent")
        tap("engine.models.toggle")
        rule.onNodeWithTag("engine.models.default").assertDoesNotExist()
        rule.onNodeWithText(s.engineSubagentPickFirstModel).assertExists()
        assertTrue(first.writes.isEmpty())
        tap("engine.route.p.m")
        visible("engine.saved")
        assertEquals(2, first.writes.single().getValue("ops").jsonArray.size)
        tap("engine.route.p.m")
        visible("engine.error")
        rule.onNodeWithText(s.engineSubagentKeepOneModel).assertExists()
        assertEquals(1, first.writes.size)
    }

    @Test fun parentAccessAndProviderBatchDoNotAddTheLockedDefaultToTheManualList() {
        first.hasDefault = true
        first.supportsParent = true
        first.defaultRoute = EngineRoute("p", "m").json()
        show("subagent")
        tap("engine.models.toggle")
        visible("engine.saved")
        assertEquals(2, first.writes.single().getValue("ops").jsonArray.size)
        assertEquals(false, first.parent)
        val fixed = "engine.route.p.m"
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(fixed))
        rule.onNodeWithTag(fixed).assertIsOn().assertIsNotEnabled()
        tap("engine.models.parent")
        rule.waitUntil(5_000) { first.parent == true }
        tap("engine.models.provider.p")
        rule.waitUntil(5_000) { first.manual.size == 2 }
        assertEquals(listOf("other", "third"), first.manual.map { it.jsonObject.engineText("model") })
        tap("engine.models.provider.p")
        rule.waitUntil(5_000) { first.writes.size == 4 && first.manual.isEmpty() }
        visible("engine.saved")
        rule.onNodeWithTag(fixed).assertIsOn().assertIsNotEnabled()
        tap("engine.models.default")
        visible("engine-route-policy-0")
        rule.onNodeWithTag("engine-route-policy-0").performClick()
        rule.waitUntil(5_000) { first.defaultRoute == null }
        visible("engine.saved")
        rule.onNodeWithTag("engine.models.parent").assertIsOn().assertIsNotEnabled()
        rule.onNodeWithTag(fixed).assertIsOff().assertIsEnabled()
        assertTrue(first.manual.isEmpty())
    }

    @Test fun subagentDefaultPickerWorksWithChoiceOffAndDoesNotFollowAHandoffToAnotherHost() {
        first.hasDefault = true
        show("subagent")
        val field = "engine.models.default"
        val follow = "engine-route-policy-0"
        val model = "engine-route-p-m"
        tap(field)
        visible(follow)
        rule.onNodeWithTag(follow).assertIsSelected()
        rule.onNodeWithTag("engine-route-list").performScrollToNode(hasTestTag(model))
        rule.onNodeWithTag(model).performClick()
        visible("engine.saved")
        assertEquals(EngineRoute("p", "m").json(), first.defaultRoute)
        rule.onNodeWithTag("engine.models.toggle").assertIsOff()
        tap(field)
        visible(follow)
        rule.onNodeWithTag(follow).assertIsNotSelected().performClick()
        rule.waitUntil(5_000) { first.writes.size == 2 && first.defaultRoute == null }
        visible("engine.saved")
        rule.onNodeWithTag(field).assertTextContains(s.auxiliaryPrimary)
        assertEquals("unset", first.writes.last().getValue("ops").jsonArray.single().jsonObject.engineText("op"))
        tap(field)
        visible(follow)
        val next = EngineHost()
        rule.runOnIdle { host.value = next }
        visible("engine.models.toggle")
        rule.onNodeWithTag(follow).assertDoesNotExist()
        rule.onNodeWithTag(field).assertDoesNotExist()
        assertTrue(next.writes.isEmpty())
        assertEquals(2, first.writes.size)
    }

    @Test fun updatingWebProvidersTogetherAndRedirectingASharedLocalKey() {
        show("web", local = true)
        tap("engine.search.api")
        visible("engine.saved")
        val ops = first.writes.single().getValue("ops").jsonArray
        assertEquals(2, ops.size)
        assertEquals("deepseek-fetch-api", ops.last().jsonObject.engineText("value"))
        tap("engine.field.web-deepseek-api.apiKey")
        rule.onNodeWithText("untrusted detail", substring = true).assertDoesNotExist()
        assertEquals(listOf("providers"), routes)
    }

    @Test fun switchingHostsDropsSecretInputEvenIfHostsCompareEqual() {
        show("web")
        tap("engine.field.web-search-deepseek.apiKey")
        rule.onNodeWithTag("engine.input").performTextInput("synthetic")
        val second = EngineHost()
        rule.runOnIdle { host.value = second }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("engine.input")).fetchSemanticsNodes().isEmpty() }
        tap("engine.field.web-search-deepseek.apiKey")
        rule.onNodeWithTag("engine.apply").assertIsNotEnabled()
        assertTrue(first.writes.isEmpty() && second.writes.isEmpty())
    }

    @Test fun inventoryHasItsOwnReadOnlyPageAndPresetDetails() {
        show()
        tap("engine.inventory")
        visible("plugin-inventory")
        visible("inventory-tab-1")
        rule.onNodeWithTag("inventory-tab-1").performClick()
        tap("inventory-row-example")
        rule.onNodeWithText("FEATURE_FLAG").assertExists()
        assertTrue(routes.isEmpty())
        assertTrue(first.writes.isEmpty())
    }

    @Test fun inventorySearchOpensFoldedSystemRowsAndPreservesTheVoiceReturnPath() {
        first.roster = """{"entries":[{"entryId":"include:voice","moduleName":"dsh-voice-scribe",
            "enabled":true,"fiberPhase":"active"},{"entryId":"include:off","moduleName":"extra","enabled":false}]}"""
        show("plugin-inventory")
        visible("inventory-refresh")
        visible("inventory-system")
        rule.onNodeWithTag("inventory-component-count").assertTextContains(s.pluginsComponentCount(2L), substring = true)
        rule.onNodeWithTag("inventory-row-include:voice").assertDoesNotExist()
        rule.onNodeWithTag("inventory-search").performTextInput("scribe")
        rule.onNodeWithTag("inventory-component-count").assertTextContains(s.pluginsComponentCount(2L), substring = true)
        tap("inventory-row-include:voice")
        rule.onNodeWithTag("inventory-voice").performScrollTo().performClick()
        visible("voice-scribe-settings")
        rule.onNodeWithContentDescription(s.commonBack).performClick()
        visible("inventory-refresh")
        rule.onNodeWithTag("inventory-search").assertTextContains("scribe")
        rule.onNodeWithTag("inventory-search").performTextClearance()
        rule.onNodeWithTag("inventory-row-include:voice").assertDoesNotExist()
        assertTrue(first.writes.isEmpty())
    }

    @Test fun failedRefreshKeepsTheExpandedRosterReadOnlyUntilRetryAndDropsItOnHostSwitch() {
        first.roster = """{"entries":[{"entryId":"include:kept","moduleName":"kept"}]}"""
        show("plugin-inventory")
        visible("inventory-refresh")
        tap("inventory-system")
        val row = rule.onNodeWithTag("inventory-row-include:kept")
        row.assertIsEnabled()
        first.offline = true
        rule.onNodeWithTag("inventory-refresh").performClick()
        visible("inventory-retry")
        row.assertIsNotEnabled()
        first.offline = false
        rule.onNodeWithTag("inventory-retry").performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodes(hasTestTag("inventory-row-include:kept") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        rule.runOnIdle { host.value = EngineHost() }
        visible("inventory-tab-1")
        row.assertDoesNotExist()
        assertTrue(first.writes.isEmpty())
    }

    @Test fun refusedInventoryWithdrawsPreviouslyVisibleRowsInsteadOfKeepingAnOfflineCopy() {
        first.roster = """{"entries":[{"entryId":"include:private","moduleName":"private"}]}"""
        show("plugin-inventory")
        visible("inventory-refresh")
        tap("inventory-system")
        rule.onNodeWithTag("inventory-row-include:private").assertIsEnabled()
        first.refuseInventory = true
        rule.onNodeWithTag("inventory-refresh").performClick()
        visible("inventory-retry")
        rule.onNodeWithTag("inventory-row-include:private").assertDoesNotExist()
        rule.onNodeWithTag("inventory-search").assertDoesNotExist()
        assertTrue(first.writes.isEmpty())
    }

    @Test fun inventoryOffersBothConfigurationAndVoiceForOneRegisteredRow() {
        val data = inventoryOf(Json.parseToJsonElement("""{"entries":[
            {"entryId":"include:voice","moduleName":"dsh-voice-scribe"}]}""").jsonObject,
            emptyList(), listOf(PluginConfigEntrySummary("voice", configurable = true)), s)
        rule.setContent {
            DshTheme(darkTheme = false) {
                InventoryDetails(s, data, data.global.single(), dismiss = {},
                    onSettings = { routes += "settings" }, onVoice = { routes += "voice" })
            }
        }
        rule.onNodeWithTag("inventory-settings").performScrollTo().performClick()
        rule.onNodeWithTag("inventory-voice").performScrollTo().performClick()
        assertEquals(listOf("settings", "voice"), routes)
    }

    @Test fun refreshingAnExpandedLongInventoryKeepsTheVisibleRow() {
        first.roster = buildJsonObject {
            putJsonArray("entries") {
                repeat(80) { index ->
                    add(buildJsonObject { put("entryId", "item-" + index); put("moduleName", "module-" + index) })
                }
            }
        }.toString()
        show("plugin-inventory")
        visible("inventory-refresh")
        tap("inventory-system")
        val anchor = "inventory-row-item-52"
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag(anchor))
        val before = rule.onNodeWithTag(anchor).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        rule.onNodeWithTag("inventory-refresh").performClick()
        visible("inventory-refresh")
        assertEquals(before, rule.onNodeWithTag(anchor).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 1f)
    }

    @Test fun directoryOmitsProvidersMcpAndPluginsEntriesWhileKeepingInventory() {
        first.offline = true
        show()
        visible("engine.error")
        first.offline = false
        rule.onNodeWithTag("engine.error").performClick()
        // The plugin section is the second LazyColumn item. It may not be composed
        // until scrolled into view on a short display or after an offline retry.
        visible("engine.page.general")
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("engine.inventory"))
        rule.onNodeWithTag("engine.inventory").assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithTag("engine.providers").assertDoesNotExist()
        rule.onNodeWithTag("engine.mcp").assertDoesNotExist()
        rule.onNodeWithTag("engine.plugins").assertDoesNotExist()
        rule.onNodeWithText(s.engineProvidersTitle).assertDoesNotExist()
        assertTrue(routes.isEmpty())
        assertTrue(first.writes.isEmpty())
        tap("engine.inventory")
        visible("plugin-inventory")
        assertTrue(routes.isEmpty())
        assertTrue(first.writes.isEmpty())
    }
}

private class EngineHost : DshCarrier {
    override val kind = "synthetic"
    override fun equals(other: Any?) = other is EngineHost
    override fun hashCode() = 1
    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected watch")
    val writes = CopyOnWriteArrayList<JsonObject>()
    @Volatile var offline = false
    @Volatile var refuseInventory = false
    var roster = """{"entries":[],"agentPresets":[{"id":"standard","rows":[{"entryId":"example","moduleName":"example","enabled":"conditional","condition":"FEATURE_FLAG"}]}]}"""
    var showGeneral = false
    private var remoteLogging = true
    @Volatile var reject = false
    @Volatile var limit = 2
    private var allow = false
    var hasDefault = false
    var supportsParent = false
    @Volatile var parent: Boolean? = null
    @Volatile var manual = JsonArray(emptyList())
    @Volatile var defaultRoute: JsonElement? = null
    private var useApi = false

    private fun row(ns: String, dict: String, value: String, base: String = value): JsonObject =
        Json.parseToJsonElement(
            """{"ns":"$ns","revision":${writes.size},"schema":{"type":"object","dict":$dict},
                "value":$value,"base":$base,"user":${if (value == base) "{}" else value}}""",
        ).jsonObject

    private fun describe() = buildJsonObject {
        put("writable", true)
        putJsonArray("namespaces") {
            if (showGeneral) for (ns in listOf("ui-settings", SESSION_LOG_NS)) {
                add(row(ns, """{"enabled":{"type":"boolean"}}""", """{"enabled":${ns == SESSION_LOG_NS && remoteLogging}}"""))
            }
            add(row("agent-loop", """{"maxParallelToolCalls":{"type":"number","meta":{"min":1,"step":1}}}""",
                """{"maxParallelToolCalls":$limit}""", """{"maxParallelToolCalls":2}"""))
            val web = """{"searchProvider":"deepseek-official","fetchProvider":"http"}"""
            add(row("web", """{"searchProvider":{"type":"string"},"fetchProvider":{"type":"string"}}""",
                if (useApi) """{"searchProvider":"deepseek-search-api","fetchProvider":"deepseek-fetch-api"}""" else web, web))
            for (ns in listOf("web-search-deepseek", "web-deepseek-api")) add(row(
                ns, """{"apiKey":{"type":"string","meta":{"role":"secret"}},"apiKeyEnv":{"type":"string","meta":{"role":"credential-ref"}}}""",
                """{"apiKeyEnv":"DEEPSEEK_API_KEY","apiKey":"untrusted detail"}""",
            ))
            val initial = """{"enabled":false,"allowedModels":[]}"""
            val route = """{"type":"object","dict":{"provider":{"type":"string"},"model":{"type":"string"}}}"""
            val extra = if (hasDefault) ""","defaultModel":$route""" else ""
            val policy = if (supportsParent) ""","allowParentModel":{"type":"boolean"}""" else ""
            val current = buildJsonObject {
                put("enabled", allow)
                put("allowedModels", manual)
                defaultRoute?.let { put("defaultModel", it) }
                parent?.let { put("allowParentModel", it) }
            }
            add(row(SUBAGENT_MODELS, """{"enabled":{"type":"boolean"},
                "allowedModels":{"type":"array","inner":$route}$extra$policy}""", current.toString(), initial))
        }
    }

    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        if (offline) throw DshTransportException("offline")
        val value = when (endpoint) {
            "pluginInventory/list" -> if (refuseInventory) {
                return DshRpcResult.Error(DshRemoteException("forbidden", "denied"))
            } else Json.parseToJsonElement(roster)
            "pluginManager/listBundles" -> JsonArray(emptyList())
            "settings/describe" -> describe()
            "credentials/describe" -> Json.parseToJsonElement(
                """{"DEEPSEEK_API_KEY":{"configured":true,"writable":true,"source":"file"}}""",
            )
            "models/catalog" -> Json.parseToJsonElement(if (supportsParent)
                """{"groups":[{"id":"p","models":[{"id":"m"},{"id":"other"},{"id":"third"}]}]}"""
                else """{"groups":[{"id":"p","models":[{"id":"m"}]}]}""")
            "settings/mutate" -> {
                writes.add(args)
                if (reject) return DshRpcResult.Error(DshRemoteException("settings/rejected", "untrusted detail"))
                when (args.engineText("ns")) {
                    SESSION_LOG_NS -> remoteLogging = args.getValue("ops").jsonArray.single().jsonObject.getValue("value").jsonPrimitive.boolean
                    "agent-loop" -> limit = args.getValue("ops").jsonArray.single().jsonObject["value"]?.jsonPrimitive?.int ?: 2
                    "web" -> useApi = true
                    SUBAGENT_MODELS -> {
                        for (raw in args.getValue("ops").jsonArray) {
                            val op = raw.jsonObject
                            when (op.getValue("path").jsonArray.single().jsonPrimitive.content) {
                                "enabled" -> allow = op.getValue("value").jsonPrimitive.boolean
                                "allowedModels" -> manual = op.getValue("value").jsonArray
                                "allowParentModel" -> parent = op.getValue("value").jsonPrimitive.boolean
                                "defaultModel" -> defaultRoute = op["value"]
                                else -> error("Unexpected authorization change")
                            }
                        }
                    }
                    else -> error("Unexpected mutation")
                }
                JsonNull
            }
            else -> error("Unexpected endpoint")
        }
        return DshRpcResult.Ok(value)
    }
}
