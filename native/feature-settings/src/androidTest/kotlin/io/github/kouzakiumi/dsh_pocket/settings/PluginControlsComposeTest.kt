package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import androidx.compose.runtime.mutableStateOf
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PluginControlsComposeTest {
    @get:Rule val compose = createComposeRule()
    private val strings = L10n.forTag("en")

    @Test fun lastAllowedOptionIsSelectableButTheTwentyFifthNeverAppears() {
        val view = buildJsonObject {
            put("type", "options")
            put("id", "pick")
            putJsonArray("options") { for (i in 1..25) add("Option $i") }
        }
        val tree = pluginTree(view, strings)
        val sent = mutableListOf<PluginControlAction>()
        compose.setContent {
            val jobs = rememberCoroutineScope()
            val drafts = remember { PluginDrafts(JsonNull, strings, jobs) { action, _ -> sent.add(action) } }
            DshTheme(darkTheme = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) { PluginControl(tree, drafts) }
            }
        }
        compose.onNodeWithTag("plugin-option:view:23").performScrollTo().performClick().assertIsOn()
        compose.onNodeWithText("Option 25").assertDoesNotExist()
        compose.runOnIdle { assertEquals("Option 24", sent.single().args.field("value")) }
    }

    @Test fun retainedOfflineFormIsLockedUntilTheLatestReadAndKeepsUnsavedText() {
        val tree = pluginTree(Json.parseToJsonElement("""{"v":2,"type":"form","submit":"save","children":[
            {"type":"textField","label":"Name","bind":"data.name"},
            {"type":"actions","items":[{"label":"Refresh","action":"reload"}]},
            {"type":"options","id":"pick","options":["Choice"]}
        ]}""").jsonObject, strings)
        val state = PluginPanelState().apply { loaded(generation) }
        compose.setContent {
            val jobs = rememberCoroutineScope()
            val drafts = remember { PluginDrafts(JsonNull, strings, jobs, panel = state) { _, _ -> error("unexpected") } }
            DshTheme(darkTheme = false) { PluginControl(tree, drafts) }
        }
        compose.onNodeWithTag("input:data.name").performTextInput("unsaved")
        compose.runOnIdle { state.fail(state.generation, "no-stream") }
        compose.onNodeWithTag("input:data.name").assertIsNotEnabled().assertTextContains("unsaved")
        compose.onNodeWithTag("submit:view").assertIsNotEnabled()
        compose.onNodeWithText("Refresh").assertIsNotEnabled()
        compose.onNodeWithText("Choice").assertIsNotEnabled()
        compose.runOnIdle { state.refresh() }
        compose.onNodeWithTag("submit:view").assertIsNotEnabled()
        compose.runOnIdle { state.loaded(state.generation) }
        compose.onNodeWithTag("input:data.name").assertIsEnabled().assertTextContains("unsaved")
        compose.onNodeWithTag("submit:view").assertIsEnabled()
    }

    @Test fun pendingShowsTheBridgeLabelAndCancelTargetsOnlyItsOwnWork() {
        val frames = mutableListOf<JsonObject>()
        val work = PluginPending(buildJsonObject { put("id", "p1"); put("label", "Preparing") }) { frames.add(it) }
        compose.setContent { DshTheme(darkTheme = false) { PluginPendingNotice(work, strings) } }
        compose.onNodeWithText("Preparing").assertIsDisplayed()
        compose.onNodeWithText(strings.commonCancel).performClick()
        compose.runOnIdle {
            assertFalse(work.active)
            assertEquals(buildJsonObject { put("t", "cancel"); put("pending", "p1") }, frames.single())
        }
    }

    @Test fun toolResultKeepsAccessibleBodyAndSelectionsWithoutOfferingLivePluginActions() {
        val card = requireNotNull(pluginToolCard(Json.parseToJsonElement("""
            {"title":"Tokyo forecast","type":"stack","children":[
              {"type":"row","children":[{"type":"metric","label":"High","value":"21°"}]},
              {"type":"list","items":[{"title":"Tomorrow","action":{"id":"execute"}}]},
              {"type":"options","id":"execute","options":["Morning","Night"],"selected":"Night"},
              {"type":"actions","items":[{"label":"Buy","action":{"id":"buy"}}]}
            ]}
        """.trimIndent()), strings))
        compose.setContent { DshTheme(darkTheme = false) { card.content() } }
        compose.onNodeWithText("Tokyo forecast").assertIsDisplayed()
        compose.onNodeWithText("High").assertExists()
        compose.onNodeWithText("21°").assertExists()
        compose.onNodeWithText("Tomorrow").assertHasNoClickAction()
        compose.onNodeWithText("Night").assertIsNotEnabled()
        compose.onNodeWithText("Buy").assertDoesNotExist()
    }

    @Test fun unavailableMermaidRendererCanBeReopenedAndRetiresWithItsSession() {
        var open: (String) -> Unit = { error("not composed") }
        val live = mutableStateOf(true)
        compose.setContent {
            DshTheme(darkTheme = false) {
                open = rememberMermaidPreview(strings, current = { live.value }, platform = null)
            }
        }
        compose.runOnIdle { open("graph LR\nA-->B") }
        compose.onNodeWithText(strings.chatChartClosed).assertIsDisplayed()
        compose.onNodeWithText(strings.webReopen).performClick()
        compose.onNodeWithText(strings.chatChartClosed).assertIsDisplayed()
        compose.runOnIdle { live.value = false }
        compose.onNodeWithText(strings.chatChartPreview).assertDoesNotExist()
        compose.runOnIdle { live.value = true }
        compose.onNodeWithText(strings.chatChartPreview).assertDoesNotExist()
    }

    @Test fun disabledTeamCanOnlyBeEnabledByTapOutsideSafeMode() {
        var writes = 0
        var refreshes = 0
        val safe = mutableStateOf(true)
        val host = object : DshCarrier {
            override val kind = "test"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                return DshRpcResult.Ok(when (endpoint) {
                    "pluginManager/listBundles" -> buildJsonArray {
                        addJsonObject { put("name", TEAM_PROFILE); put("enabled", writes > 0) }
                    }
                    "pluginManager/setBundleEnabled" -> {
                        assertEquals(buildJsonObject { put("name", TEAM_PROFILE); put("enabled", true) }, args)
                        writes++
                        buildJsonObject { put("changed", true); put("application", "applied"); put("enabled", true) }
                    }
                    else -> error("unexpected endpoint")
                })
            }
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                TeamPlugin(host, strings, true, safe.value, false, { true }) { refreshes++ }
            }
        }
        compose.onNodeWithText(strings.botsTeamNotEnabled).assertExists()
        compose.onNodeWithTag("team-plugin-enable").assertDoesNotExist()
        compose.runOnIdle { safe.value = false }
        compose.onNodeWithTag("team-plugin-enable").assertHasClickAction()
        compose.runOnIdle { assertEquals(0, writes) }
        compose.onNodeWithTag("team-plugin-enable").performClick()
        compose.runOnIdle { assertEquals(1, writes); assertEquals(1, refreshes) }
    }

    @Test fun teamWithoutARosterDistinguishesEnabledRestartRequiredAndARealReadFailure() {
        val enabled = mutableStateOf(true)
        val failed = mutableStateOf(false)
        val local = mutableStateOf(true)
        var writes = 0
        var refreshes = 0
        val host = object : DshCarrier {
            override val kind = "test"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
                DshRpcResult.Ok(when (endpoint) {
                    "pluginManager/listBundles" -> buildJsonArray {
                        addJsonObject { put("name", TEAM_PROFILE); put("enabled", enabled.value) }
                    }
                    "pluginManager/setBundleEnabled" -> {
                        writes++
                        buildJsonObject { put("application", "restart-required"); put("enabled", true) }
                    }
                    else -> error("unexpected endpoint")
                })
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.runtime.key(enabled.value) {
                    TeamPlugin(host, strings, local.value, false, failed.value, { true }) { refreshes++ }
                }
            }
        }
        compose.onNodeWithText(strings.pluginsEnabled).assertExists()
        compose.onNodeWithText(strings.botsTeamCreateHint).assertExists()
        compose.onNodeWithTag("team-plugin-retry").assertDoesNotExist()
        compose.runOnIdle { failed.value = true }
        compose.onNodeWithText(strings.botsTeamReadFailed).assertExists()
        compose.onNodeWithTag("team-plugin-retry").performClick()
        compose.runOnIdle { enabled.value = false; failed.value = false }
        compose.onNodeWithTag("team-plugin-enable").performClick()
        compose.onNodeWithText(strings.pluginsEnabledRestartLocal).assertExists()
        compose.onNodeWithTag("team-plugin-enable").assertDoesNotExist()
        compose.onNodeWithTag("team-plugin-retry").assertDoesNotExist()
        compose.runOnIdle { local.value = false }
        compose.onNodeWithText(strings.pluginsEnabledRestartRemote(strings.commonRemoteHost)).assertExists()
        compose.runOnIdle { assertEquals(1, writes); assertEquals(1, refreshes) }
    }

    @Test fun listeningNamesThePluginAndDenialDoesNotImplyAGrant() {
        val answers = mutableListOf<Boolean?>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                PluginVoiceQuestion(strings, "Reader") { answers.add(it) }
            }
        }
        compose.onNodeWithText(strings.plugslotsVoiceAsk("Reader")).assertIsDisplayed()
        compose.onNodeWithText(strings.plugslotsVoiceWhen).assertExists()
        compose.onNodeWithText(strings.plugslotsAllow).assertHasClickAction()
        compose.onNodeWithText(strings.plugslotsVoiceDeny).performClick()
        compose.runOnIdle { assertEquals(listOf(false), answers) }
    }

    @Test fun sharedTabsDisplayBoundTextAndProgressWithoutInterpretingCodeAsAnAction() {
        val tree = pluginTree(Json.parseToJsonElement("""{"v":2,"type":"tabs","items":[
            {"label":"Progress","children":[{"type":"progress","value":{"$":"data.percent"}}]},
            {"label":"Code","children":[{"type":"codeBlock","language":"dsh-ui","code":{"$":"data.text"}}]}
        ]}""").jsonObject, strings)
        val model = buildJsonObject { put("percent", 75); put("text", """{"type":"confirm","id":"send"}""") }
        compose.setContent {
            val jobs = rememberCoroutineScope()
            val drafts = remember { PluginDrafts(model, strings, jobs) { _, _ -> error("Display cannot invoke actions") } }
            DshTheme(darkTheme = false) { PluginControl(tree, drafts) }
        }
        compose.onNodeWithText("75%").assertExists()
        compose.onNodeWithText("Code").performClick()
        compose.onNodeWithTag("markdown_code_copy").assertExists()
        compose.onNodeWithTag("chat-visual-reply").assertDoesNotExist()
        compose.onNodeWithText("Progress").performClick()
        compose.onNodeWithText("75%").assertExists()
    }

    @Test fun boundGalleryRowsCanPreviewButCannotInventPluginActions() {
        val view = Json.parseToJsonElement("""{"v":2,"type":"gallery","items":{"$":"data.rows"}}""").jsonObject
        val model = Json.parseToJsonElement("""{"rows":[{"src":"asset:a.png","action":"not-declared","alt":"Tiny"}]}""")
        val tree = pluginTree(view, strings)
        val sent = mutableListOf<PluginControlAction>()
        compose.setContent {
            val jobs = rememberCoroutineScope()
            val drafts = remember {
                PluginDrafts(model, strings, jobs, { _ -> java.util.Base64.getDecoder().decode(
                    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+sZJkAAAAASUVORK5CYII="
                ) }) { action, _ -> sent.add(action) }
            }
            DshTheme(darkTheme = false) { PluginControl(tree, drafts) }
        }
        compose.onNodeWithTag("plugin-image:view.0").performClick()
        compose.onNodeWithTag("attachment-gallery").assertIsDisplayed()
        compose.onNodeWithContentDescription(strings.commonBack).assertExists().performClick()
        compose.onNodeWithTag("attachment-gallery").assertDoesNotExist()
        compose.runOnIdle { assertTrue(sent.isEmpty()) }
    }

    @Test fun choicesReturnValuesInDeclarationOrderAndNeverUseDataAsTheActionId() {
        val tree = pluginTree(Json.parseToJsonElement("""{"type":"stack","children":[
            {"type":"options","multi":true,"id":"pick","selected":"b","options":[{"label":"A","value":"a"},"b"]},
            {"type":"confirm","id":"confirm","confirmLabel":"Yes"},
            {"type":"options","id":{"$":"data.action"},"options":["Read-only"]}
        ]}""").jsonObject, strings)
        val sent = mutableListOf<PluginControlAction>()
        compose.setContent {
            val jobs = rememberCoroutineScope()
            val drafts = remember { PluginDrafts(buildJsonObject { put("action", "unsafe") }, strings, jobs) { action, _ -> sent.add(action) } }
            DshTheme(darkTheme = false) { PluginControl(tree, drafts) }
        }
        compose.onNodeWithTag("plugin-option:view.0:0").performClick().assertIsOn()
        compose.onNodeWithTag("plugin-option:view.2:0").assertIsNotEnabled()
        compose.onNodeWithText("Yes").performClick()
        compose.runOnIdle {
            assertEquals(listOf("pick", "confirm"), sent.map { it.id })
            assertEquals(Json.parseToJsonElement("""{"values":["a","b"]}"""), sent.first().args)
            assertEquals(Json.parseToJsonElement("""{"confirmed":true}"""), sent.last().args)
        }
    }

    @Test fun formBlocksEmptyInputAndSubmitsOnlyTheChosenFields() {
        val raw = Json.parseToJsonElement("""{"v":2,"type":"form","submit":"save","children":[
            {"type":"textField","label":"Name","bind":"data.name","required":true},
            {"type":"toggle","label":"Enable","bind":"data.active"}
        ]}""").jsonObject
        val tree = pluginTree(raw, strings)
        val sent = mutableListOf<PluginControlAction>()
        compose.setContent {
            val jobs = rememberCoroutineScope()
            val drafts = remember { PluginDrafts(JsonNull, strings, jobs) { action, _ -> sent.add(action) } }
            DshTheme(darkTheme = false) { PluginControl(tree, drafts) }
        }
        compose.onNodeWithTag("submit:view").performClick()
        compose.onNodeWithText(strings.plugInputRequired).assertExists()
        compose.runOnIdle { assertTrue(sent.isEmpty()) }
        compose.onNodeWithTag("input:data.name").performTextInput("A")
        compose.onNodeWithTag("input:data.active").assertIsOff().performClick().assertIsOn()
        compose.onNodeWithTag("submit:view").performClick()
        compose.runOnIdle {
            assertEquals("save", sent.single().id)
            val values = sent.single().args.nested("values")
            assertEquals("A", values.field("data.name"))
            assertTrue(values.flag("data.active"))
        }
    }

    @Test fun dataBoundActionsAndListRowsInvokeDeclaredActionsOnlyWhenEditable() {
        val view = Json.parseToJsonElement("""{"v":2,"type":"stack","children":[
            {"type":"list","items":{"$":"data.rows"}},
            {"type":"actions","items":{"$":"data.actions"}}
        ]}""").jsonObject
        val model = Json.parseToJsonElement("""{
            "rows":[{"title":"Step Plan","trailing":"33.6%","action":{"id":"open","args":{"tab":"quota"}}}],
            "actions":[{"label":"Refresh","action":"reload","style":"primary"}]
        }""")
        val tree = pluginTree(view, strings)
        val sent = mutableListOf<PluginControlAction>()
        val readOnly = mutableStateOf(false)
        compose.setContent {
            val jobs = rememberCoroutineScope()
            val drafts = remember(readOnly.value) {
                PluginDrafts(model, strings, jobs, readOnly = readOnly.value) { action, _ -> sent.add(action) }
            }
            DshTheme(darkTheme = false) { PluginControl(tree, drafts) }
        }
        compose.onNodeWithText("33.6%").assertIsDisplayed()
        compose.onNodeWithText("Refresh").assertIsDisplayed().performClick()
        compose.onNodeWithText("Step Plan").assertHasClickAction().performClick()
        compose.runOnIdle {
            assertEquals(listOf("reload", "open"), sent.map { it.id })
            assertEquals("quota", sent.last().args.field("tab"))
            readOnly.value = true
        }
        compose.onNodeWithText("Refresh").assertDoesNotExist()
        compose.onNodeWithText("Step Plan").assertHasNoClickAction()
    }

    @Test fun quotaListReflowsAtSidebarWidthAndLargeFontWithoutLosingTheRowAction() {
        val amount = "5 小时 100% · 周 100%"
        val tree = pluginTree(Json.parseToJsonElement("""{"type":"list","items":[
            {"title":"MiniMax","subtitle":"M Plan Plus","trailing":"$amount","tone":"good",
                "action":{"id":"channel","args":{"provider":"minimax"}}},
            {"title":"Step","trailing":"30%","action":{"id":"channel","args":{"provider":"step"}}}
        ]}""").jsonObject, strings)
        val scale = mutableStateOf(1f)
        val width = mutableStateOf(200.dp)
        val sent = mutableListOf<PluginControlAction>()
        compose.setContent {
            val jobs = rememberCoroutineScope()
            val drafts = remember { PluginDrafts(JsonNull, strings, jobs) { action, _ -> sent.add(action) } }
            DshTheme(darkTheme = true) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                    Column(Modifier.width(width.value).verticalScroll(rememberScrollState())) { PluginControl(tree, drafts) }
                }
            }
        }
        fun bounds(text: String): androidx.compose.ui.geometry.Rect {
            val node = compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
            val results = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val result = results.single()
            // GetTextLayoutResult can lay out the paragraph at the parent's maximum
            // width. Compare actual line extents with the visible node instead.
            val visible = node.fetchSemanticsNode().boundsInRoot
            assertTrue(text, (0 until result.lineCount).all {
                result.getLineRight(it) - result.getLineLeft(it) <= visible.width + 1f &&
                    result.getLineBottom(it) <= visible.height + 1f
            })
            assertTrue(text, result.getLineEnd(result.lineCount - 1) == text.length)
            assertTrue(text, (0 until result.lineCount).none(result::isLineEllipsized))
            return visible
        }
        fun checkStacked() {
            val title = bounds("MiniMax")
            val plan = bounds("M Plan Plus")
            val value = bounds(amount)
            assertTrue(plan.top >= title.bottom)
            assertTrue(value.top > plan.bottom)
        }
        checkStacked()
        assertTrue(bounds("Step").right < bounds("30%").left)
        compose.runOnIdle { width.value = 320.dp }
        assertTrue(bounds("MiniMax").right < bounds(amount).left)
        assertTrue(bounds(amount).top < bounds("M Plan Plus").bottom)
        compose.runOnIdle { scale.value = 1.8f }
        checkStacked()
        compose.onNodeWithText(amount).assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals("minimax", sent.single().args.field("provider")) }
    }

    @Test fun unifiedRouterQuotaNavigatesLiveDataAndPostsTheSelectedProviderInTheCurrentSession() {
        fun json(text: String) = Json.parseToJsonElement(text).jsonObject
        val pkg = "dsh-unified-router"
        val panes = conversationPluginsFrom(listOf(PluginBundle(pkg, enabled = true, installed = true)), null,
            json("""{"v":1,"plugins":[{"pkg":"$pkg","title":"Unified Router","contributes":{"panels":[
                {"id":"quota","title":"统一额度","icon":"wallet","placement":["chat.panel","session.tab","features"],
                "ready":true,"live":true}]}}]}"""), "zh")
        val panel = panes.panels.single()
        assertEquals(panel, panes.detail().panels.single())
        assertEquals("wallet", panel.icon)
        val overview = json("""{"providerLabel":"全部渠道","summary":"1 个渠道有读数","tone":"info","caption":"概览",
            "body":[{"type":"text","text":"最早更新 11:42","tone":"muted"},{"type":"list","items":[
                {"title":"Raccoon","trailing":"59,103","tone":"good","subtitle":"Pro",
                "action":{"id":"channel","args":{"provider":"raccoon"}}}]}],
            "actions":[{"label":"重读快照","icon":"refresh","action":"refresh"},{"label":"复制摘要","icon":"copy","action":"copy"}]}""")
        val doc = panel.document(json("""{"v":1,"pkg":"$pkg","id":"quota","live":true,"rev":"a","data":$overview,
            "view":{"type":"stack","children":[
                {"type":"metric","label":{"$":"data.providerLabel"},"value":{"$":"data.summary"},
                    "caption":{"$":"data.caption"},"tone":{"$":"data.tone"}},
                {"type":"stack","children":{"$":"data.body"}},
                {"type":"actions","items":{"$":"data.actions"}}]}}"""))
        val scope = pluginScope("main-session".takeIf { panel.sessionScoped })
        val sub = PluginSubscription("q", panel.pkg, panel.id, scope, doc.data, doc.rev)
        val tree = pluginTree(doc.view, strings)
        val sent = mutableListOf<JsonObject>()
        lateinit var drafts: PluginDrafts
        compose.setContent {
            DshTheme(darkTheme = false) {
                ConversationPluginContent(panes, strings, null, {}, {}, {}) { selected ->
                    val jobs = rememberCoroutineScope()
                    drafts = remember {
                        PluginDrafts(doc.data, strings, jobs) { action, gesture ->
                            sent.add(PluginInvocation(selected.pkg, selected.id, "panel", scope, "zh", action.id,
                                action.args, gesture = gesture != null).body())
                        }
                    }
                    Column(Modifier.verticalScroll(rememberScrollState())) { PluginControl(tree, drafts) }
                }
            }
        }
        compose.onNodeWithText("1 个渠道有读数").assertIsDisplayed()
        compose.onNodeWithText("Raccoon").assertIsDisplayed().assertHasClickAction().performClick()
        compose.runOnIdle {
            val request = sent.single()
            assertEquals("main-session", request.nested("scope").field("sessionId"))
            assertEquals(sub.subscribe().nested("scope"), request.nested("scope"))
            assertEquals("channel", request.field("action"))
            assertEquals(json("""{"provider":"raccoon"}"""), request.nested("value"))
            assertTrue(request.flag("userGesture"))
            val patch = json("""{"t":"patch","sub":"q","base":"a","rev":"b","merge":{
                "providerLabel":"Raccoon","summary":"80.9%","caption":"Pro","tone":"good",
                "body":[{"type":"keyValue","items":[["剩余","59,103"],["方案","Pro"]]}],
                "actions":[{"label":"全部渠道","icon":"list","action":"overview"},
                    {"label":"跟随当前模型","icon":"model","action":"follow"},
                    {"label":"重读快照","icon":"refresh","action":"refresh"},
                    {"label":"复制摘要","icon":"copy","action":"copy"}]}}""")
            assertEquals(PluginSubscription.Update.Data, sub.receive(patch))
            drafts.receive(sub.data)
        }
        compose.onNodeWithText("80.9%").assertIsDisplayed()
        compose.onNodeWithText("剩余").assertIsDisplayed()
        compose.onNodeWithText("59,103").assertIsDisplayed()
        compose.onNodeWithText("最早更新 11:42").assertDoesNotExist()
        for (label in listOf("重读快照", "复制摘要", "跟随当前模型", "全部渠道")) {
            compose.onNodeWithText(label).assertIsDisplayed().assertIsEnabled().performClick()
        }
        compose.runOnIdle {
            assertEquals(listOf("channel", "refresh", "copy", "follow", "overview"), sent.map { it.field("action") })
            assertEquals(PluginSubscription.Update.Data,
                sub.receive(json("""{"t":"data","sub":"q","rev":"c","data":$overview}""")))
            drafts.receive(sub.data)
        }
        compose.onNodeWithText("Raccoon").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("跟随当前模型").assertDoesNotExist()
    }

    @Test fun dynamicBoundStackChildrenSwitchBetweenDetailMetricsAndChannelList() {
        val view = Json.parseToJsonElement("""{"type":"stack","children":{"$":"data.body"}}""").jsonObject
        val detail = Json.parseToJsonElement("""{
            "body":[
                {"type":"metric","label":"Step Plan","value":"50.1%","tone":"good","caption":"Token-Pro"},
                {"type":"text","text":"Updated 21:38","tone":"muted"},
                {"type":"keyValue","items":[{"label":"Remaining","value":"4,011,944,147"}]},
                {"type":"actions","items":[
                    {"label":"All Channels","icon":"list","action":"all"},
                    {"label":"Reload","icon":"refresh","action":"reload"},
                    {"label":"Copy","icon":"copy","action":"copy"}
                ]}
            ]
        }""")
        val channels = Json.parseToJsonElement("""{
            "body":[
                {"type":"list","items":[
                    {"title":"Raccoon","trailing":"59,103","tone":"info","action":{"id":"pick","args":{"id":"raccoon"}}},
                    {"title":"Step Plan","subtitle":"Token-Pro","trailing":"80.9%","tone":"good","action":{"id":"pick","args":{"id":"step"}}}
                ]}
            ]
        }""")
        val tree = pluginTree(view, strings)
        val sent = mutableListOf<PluginControlAction>()
        lateinit var drafts: PluginDrafts
        compose.setContent {
            val jobs = rememberCoroutineScope()
            drafts = remember { PluginDrafts(detail, strings, jobs) { action, _ -> sent.add(action) } }
            DshTheme(darkTheme = true) { PluginControl(tree, drafts) }
        }
        compose.onNodeWithText("Step Plan").assertIsDisplayed()
        compose.onNodeWithText("50.1%").assertIsDisplayed()
        compose.onNodeWithText("4,011,944,147").assertIsDisplayed()
        compose.onNodeWithText("All Channels").assertIsDisplayed().performClick()
        compose.onNodeWithText("Reload").assertIsDisplayed()
        compose.onNodeWithText("Copy").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("all", sent.single().id)
            drafts.receive(channels)
        }
        compose.onNodeWithText("Raccoon").assertIsDisplayed().performClick()
        compose.onNodeWithText("59,103").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("pick", sent.last().id)
            assertEquals("raccoon", sent.last().args.field("id"))
        }
    }
}
