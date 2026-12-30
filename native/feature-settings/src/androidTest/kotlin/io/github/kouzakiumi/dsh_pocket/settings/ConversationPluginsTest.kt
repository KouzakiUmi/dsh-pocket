package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ConversationPluginsTest {
    @get:Rule val compose = createComposeRule()
    private val strings = L10n.forTag("en")
    private val chat = ConversationPanelEntry("tools", "chat", "Tools", "A", true, false, false)
    private val tab = ConversationPanelEntry("tools", "tab", "Usage", "A", true, true, false)

    @Test fun briefDisconnectNeverMovesTheQuotaAndPersistentLossOffersAnInPlaceRetry() {
        val panel = PluginPanelState().apply { loaded(generation) }
        val retry = "panel-reconnect-" + tab.key
        compose.setContent {
            DshTheme(darkTheme = true) {
                Column(Modifier.size(240.dp)) {
                    PluginPanelHeader(tab, panel, true, strings) { panel.refresh() }
                    Text("Step Plan 75%")
                }
            }
        }
        fun top() = compose.onNodeWithText("Step Plan 75%").fetchSemanticsNode().boundsInRoot.top
        val before = top()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { panel.lost(panel.generation) }
            compose.mainClock.advanceTimeBy(1_150)
            compose.onNodeWithTag(retry).assertDoesNotExist()
            assertEquals(before, top(), 0f)
            compose.runOnIdle { panel.synced(panel.generation) }
            compose.mainClock.advanceTimeBy(1_050)
            compose.onNodeWithTag(retry).assertDoesNotExist()
            compose.runOnIdle { panel.lost(panel.generation) }
            compose.mainClock.advanceTimeBy(2_100)
            compose.onNodeWithTag(retry).assertIsDisplayed()
            assertEquals(before, top(), 0f)
            compose.onNodeWithTag(retry).performClick()
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithTag(retry).assertDoesNotExist()
            assertEquals(before, top(), 0f)
            compose.runOnIdle { assertFalse(panel.ready) }
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun aPluginPictureNeverLingersWhenTheRowIsReusedForAGlyphOrMissingIcon() {
        val icon = mutableStateOf<String?>("data:image/png;base64," +
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")
        compose.setContent { DshTheme(darkTheme = true) { PluginAvatar("tools", "Tools", icon.value) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("plugin-avatar-image").fetchSemanticsNodes().isNotEmpty() }
        val original = icon.value
        compose.runOnIdle { icon.value = "chart" }
        compose.onNodeWithTag("plugin-avatar-image").assertDoesNotExist()
        compose.onNodeWithTag("plugin-avatar-glyph").assertIsDisplayed()
        compose.runOnIdle { icon.value = null }
        compose.onNodeWithTag("plugin-avatar-initial").assertIsDisplayed()
        // Re-enter the loaded row after recycling. Even the first frame must use its pixels.
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { icon.value = original }
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithTag("plugin-avatar-image").assertExists()
            compose.onNodeWithTag("plugin-avatar-initial").assertDoesNotExist()
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun transparentOverlayLeavesAllTapsOutsideItsReportedControlsToTheChat() {
        val native = AtomicInteger()
        val web = AtomicInteger()
        compose.setContent {
            Box(Modifier.size(180.dp).testTag("chat")) {
                Box(Modifier.matchParentSize().clickable { native.incrementAndGet() })
                AndroidView(
                    factory = { context ->
                        PluginOverlayView(context).apply {
                            regions = listOf(Rect(0f, 0f, 50f, 50f))
                            setOnTouchListener { _, event ->
                                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) web.incrementAndGet()
                                true
                            }
                        }
                    },
                    modifier = Modifier.matchParentSize(),
                    onReset = null,
                    onRelease = { it.destroy() },
                    update = {},
                )
            }
        }
        compose.onNodeWithTag("chat").performTouchInput { click(center) }
        compose.onNodeWithTag("chat").performTouchInput { click(center * .25f) }
        compose.runOnIdle {
            assertEquals(1, native.get())
            assertEquals(1, web.get())
        }
    }

    @Test fun emptySafeModeAndMissingHostHaveOnlyTheExistingPluginManagementEntry() {
        val clicks = AtomicInteger()
        val calls = AtomicInteger()
        val safe = mutableStateOf(true)
        val carrier = object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected follow")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls.incrementAndGet()
                error("blocked")
            }
        }
        val host = PluginWebHost(1, "dsh-auth-fixture=test")
        compose.setContent {
            DshTheme(darkTheme = false) {
                val web = if (safe.value) host else null
                check(!hasSessionPlugins(carrier, "s", { true }, true, web, safe.value, null, strings))
                check(rememberAgentPluginPane(carrier, "codex", "s", strings, { true }, true, web,
                    safe.value, "local:local") == null)
                for ((backend, session) in listOf("dsh" to "s", "" to "s", "codex" to "", "acp:agy" to "a\nb")) {
                    check(rememberAgentPluginPane(carrier, backend, session, strings, { true }, true, host,
                        false, "local:local") == null)
                }
                check(rememberAgentPluginPane(carrier, "claude", "s", strings, { false }, true, host,
                    false, "local:local") == null)
                ConversationPluginsPane(carrier, "s", strings, { true }, { clicks.incrementAndGet() },
                    local = true, web = web, safeMode = safe.value)
            }
        }
        compose.onNodeWithText(strings.shellPanelNoPlugins).assertExists()
        compose.onNodeWithTag("pane-find-plugins").performClick()
        compose.runOnIdle { safe.value = false }
        compose.onNodeWithTag("pane-find-plugins").performClick()
        assertEquals(2, clicks.get())
        assertEquals(0, calls.get())
    }

    @Test fun agentSidebarCanRetryAFailedDirectoryWithoutReloadingOnEveryFrame() {
        val calls = AtomicInteger()
        val frame = mutableStateOf(0)
        val carrier = object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected follow")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                check(endpoint == CarrierPluginSettingsGateway.EP_LIST_BUNDLES)
                if (calls.incrementAndGet() == 1) error("directory unavailable")
                return DshRpcResult.Ok(JsonArray(emptyList()))
            }
        }
        val web = PluginWebHost(1, "dsh-auth-fixture=test")
        compose.setContent {
            DshTheme(darkTheme = false) {
                Column {
                    Text(frame.value.toString())
                    rememberAgentPluginPane(carrier, "codex", "s", strings, { true }, true, web,
                        false, "local:local")?.invoke()
                }
            }
        }
        compose.onNodeWithText(strings.pluginsListReadFailed).assertExists()
        repeat(3) { compose.runOnIdle { frame.value++ } }
        assertEquals(1, calls.get())
        compose.onNodeWithText(strings.commonRetry).performClick()
        compose.onNodeWithText(strings.shellPanelNoPlugins).assertExists()
        compose.onNodeWithText(strings.pluginsListReadFailed).assertDoesNotExist()
        assertEquals(2, calls.get())
    }

    @Test fun onePanelFillsThePaneAndMultiplePanelsSwitchByStableId() {
        val panes = mutableStateOf(ConversationPlugins(listOf(chat)))
        val picked = mutableStateOf<String?>(null)
        compose.setContent {
            DshTheme(darkTheme = false) {
                ConversationPluginContent(panes.value, strings, picked.value, { picked.value = it }, {}, {}) {
                    Text("body-${it.id}")
                }
            }
        }
        compose.onNodeWithTag("pane-native|tools|chat").assertDoesNotExist()
        compose.onNodeWithText("body-chat").assertExists()
        compose.runOnIdle { panes.value = ConversationPlugins(listOf(chat, tab)) }
        compose.onNodeWithTag("pane-native|tools|chat").assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertHeightIsAtLeast(36.dp)
        compose.onNodeWithTag("pane-native|tools|tab").performClick()
        compose.onNodeWithTag("pane-native|tools|tab").assertIsSelected()
        compose.onNodeWithText("body-tab").assertExists()
        compose.onNodeWithText("body-chat").assertDoesNotExist()
        compose.runOnIdle { panes.value = ConversationPlugins(listOf(chat)) }
        compose.onNodeWithText("body-chat").assertExists()
    }

    @Test fun webPluginSettingsOpenOnlyTheirOwnBundleWhileConversationLinksKeepSessionScope() {
        val sources = listOf(PluginBundle("tools", enabled = true, installed = true))
        val page = ConversationWebPage("conversation.view", "tools", "usage", "Usage")
        val opens = mutableListOf<String?>()
        val picked = mutableStateOf<String?>(null)
        compose.setContent {
            DshTheme(darkTheme = false) {
                ConversationPluginContent(ConversationPlugins(listOf(chat), sources, listOf(page)), strings, picked.value,
                    { picked.value = it }, {}, { opens.add(it) }) { Text("native") }
            }
        }
        compose.onNodeWithTag("pane-plugins").performClick()
        compose.onNodeWithTag("chat-plugins-sources").assertExists()
        compose.onNodeWithTag("conversation.view|tools|usage").performClick()
        compose.onNodeWithTag("chat-plugins-settings|tools").performScrollTo().performClick()
        compose.onNodeWithTag("chat-plugins-web-link").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(null, "tools", null), opens) }
    }

    @Test fun aLiveDeclarationKeepsTheChosenDetailAndUnsubmittedInputUntilThePanelIsRemoved() {
        val page = ConversationWebPage(TAB, "tools", "usage", "Usage")
        val panes = mutableStateOf(ConversationPlugins(listOf(tab), pages = listOf(page)))
        val tree = pluginTree(Json.parseToJsonElement("""{"v":2,"type":"form","submit":"save","children":[
            {"type":"textField","label":"Name","bind":"data.name"}]}""").jsonObject, strings)
        compose.setContent {
            DshTheme(darkTheme = false) {
                ConversationPluginDetails(panes.value.detail(), strings, {}) { panel ->
                    val jobs = rememberCoroutineScope()
                    val drafts = remember { PluginDrafts(JsonNull, strings, jobs) { _, _ -> error("unexpected submit") } }
                    Column {
                        Text(if (panel.live) "live view" else "static view")
                        PluginControl(tree, drafts)
                    }
                }
            }
        }
        compose.onNodeWithTag(tab.key).performClick()
        compose.onNodeWithText("static view").assertExists()
        compose.onNodeWithTag("input:data.name").performTextInput("unsaved")
        compose.runOnIdle { panes.value = panes.value.copy(panels = listOf(tab.copy(live = true)), revision = 42) }
        compose.onNodeWithText("live view").assertExists()
        compose.onNodeWithTag("input:data.name").assertTextContains("unsaved")
        compose.runOnIdle { panes.value = panes.value.copy(panels = emptyList()) }
        compose.onNodeWithTag("input:data.name").assertDoesNotExist()
        compose.onNodeWithTag(page.key).assertExists()
    }

    @Test fun detailWithSeveralPagesShowsRowsBeforeOpeningAScopedPanel() {
        val page = ConversationWebPage(TAB, "tools", "usage", "Usage")
        compose.setContent {
            DshTheme(darkTheme = false) {
                ConversationPluginDetails(ConversationPlugins(listOf(chat, tab), pages = listOf(page)).detail(),
                    strings, {}) { Text("detail-${it.id}") }
            }
        }
        compose.onNodeWithTag(chat.key).assertDoesNotExist()
        compose.onNodeWithTag(page.key).assertExists()
        compose.onNodeWithTag(tab.key).performClick()
        compose.onNodeWithText("detail-tab").assertExists()
        compose.onNodeWithText(strings.commonBack).performClick()
        compose.onNodeWithTag(tab.key).assertExists()
    }
}
