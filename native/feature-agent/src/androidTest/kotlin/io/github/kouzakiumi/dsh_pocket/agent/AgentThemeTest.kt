package io.github.kouzakiumi.dsh_pocket.agent

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCapabilities
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AgentThemeTest {
    @get:Rule val compose = createComposeRule()
    private val host = AgentTestHost()
    @After fun close() = host.close()

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    // Optional local previews use synthetic conversations and stay inside the test app.
    private fun preview(name: String) {
        if (InstrumentationRegistry.getArguments().getString("pocketFixtures") != "true") return
        val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val bitmap = node("theme-scene").captureToImage().asAndroidBitmap()
        File(folder, "agent-$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun assertSheet(tag: String, expected: Color) {
        val pixels = node(tag).assertIsDisplayed().captureToImage().toPixelMap()
        // The empty side gutter must not show the dimmed transcript, even with blur enabled.
        val sample = pixels[pixels.width / 60, pixels.height / 2]
        assertEquals(tag, expected.red, sample.red, .01f)
        assertEquals(tag, expected.green, sample.green, .01f)
        assertEquals(tag, expected.blue, sample.blue, .01f)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun agentMenusFollowTheThemeOverChat() {
        val strings = L10n.forTag("zh")
        val rows = listOf(
            AgentSessionSummary("one", "调整移动端首页", "/projects/pocket"),
            AgentSessionSummary("two", "分析启动耗时", "/projects/tools"),
            AgentSessionSummary("three", "补齐深色模式测试", "/projects/pocket"),
        )
        val history = ChatAgentDrawerSource(Any(), "claude", null, strings, { true }, { rows }, {}, {},
            current = rows.first(), snapshot = rows)
        val backend = AgentBackendInfo("claude", "Claude", acp = false, installed = true, auth = "ok")
        var chat by mutableStateOf(AgentChat("claude", connection = AgentConnection.Connected, cwd = rows.first().cwd,
            capabilities = AgentSessionCapabilities(
                model = "sonnet", models = listOf(AgentOption("sonnet", "Sonnet")),
                mode = "default", modes = listOf(AgentOption("default", "按需确认")),
            )))
        var pack by mutableStateOf<ThemePack?>(null)
        var sheet = Color.Unspecified
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(400.dp, 800.dp))) {
                DshTheme(darkTheme = pack == ThemePack.TERMINAL_NOIR, themePack = pack) {
                    val base = DshThemeTokens.surfaces
                    val surfaces = if (pack?.id == "custom") base.forWallpaper(darkTheme = false) else base
                    SideEffect { sheet = surfaces.sheet.fallbackFill }
                    CompositionLocalProvider(LocalChatPreferences provides ChatPreferences(animations = false),
                        LocalDshSurfaces provides surfaces) {
                        Box(Modifier.fillMaxSize().background(Color(0xffd5f0e4)).testTag("theme-scene")) {
                            ChatHomeShell(emptyList(), ChatHomeLabels.from(strings), {}, {}, {},
                                onOpenLibrary = {}, hostLabel = "本机", onManageEngines = {},
                                engineOptions = listOf(ChatEngineOption(null, "dsh", "DSH"),
                                    ChatEngineOption("claude", "claude", "Claude"), ChatEngineOption("codex", "codex", "Codex")),
                                engineChosenId = "claude", agentSessions = history) { openDrawer ->
                                AgentScreen(AgentUiState(backends = listOf(backend), chat = chat), strings,
                                    AgentScreenActions(AgentControlActions(), host.controller.activity,
                                        onOpenDrawer = openDrawer, onPickEngine = {}, hostLabel = "本机",
                                        onWorkspace = { _, _ -> }, workspacePicker = { _, _, _ -> },
                                        quickLinks = listOf(AgentQuickLink("settings", "设置", 0xe03c) {},
                                            AgentQuickLink("plugins", "插件", 0xe0a0) {}, AgentQuickLink("engine", "引擎", 0xe077) {})),
                                    Modifier.testTag("theme-chat"))
                            }
                        }
                    }
                }
            }
        }
        node(AgentTags.PickEngine).assertIsDisplayed()
        preview("welcome")
        node("open-session-list").performClick()
        node("home-agent-session-one").assertIsSelected()
        assertSheet("session-drawer-panel", sheet)
        preview("drawer")
        node("home-agent-session-one").performClick()
        compose.runOnIdle {
            chat = chat.copy(title = rows.first().title, key = "claude/one",
                timeline = AgentTimelineSnapshot(items = listOf(
                    UserChatItem(1, 0, "首页有哪些地方可以精简？", emptyList(), emptyList()),
                    AssistantChatItem("reply", "把高频操作放在首屏，把低频设置收进侧栏。", "", seq = 2)),
                    usage = AgentUsage(used = 5600L, max = 20000L),
                    plans = listOf(AgentPlan("layout", "整理首页布局", null))))
        }
        preview("chat")
        node("theme-chat").performTouchInput {
            swipe(Offset(width * .85f, height * .45f), Offset(width * .1f, height * .45f), durationMillis = 320)
        }
        node("agent-pane-info").assertIsSelected()
        assertSheet("agent-quick-panel", sheet)
        preview("panel")
        compose.runOnIdle { pack = ThemePack.TERMINAL_NOIR }
        node("agent-link-settings").assertIsDisplayed()
        assertSheet("agent-quick-panel", sheet)
        preview("terminal")
        compose.runOnIdle {
            pack = ThemePack.BAMBOO_CELADON.let {
                it.copy(id = "custom", palette = it.palette.copy(light = it.palette.light.copy(sheetFill = 0x88CCEEDD.toInt())))
            }
        }
        node("agent-pane-info").assertIsSelected()
        assertSheet("agent-quick-panel", sheet)
        preview("custom")
        node("agent-pane-progress").performClick().assertIsSelected()
        node("agent-plan-layout").assertIsDisplayed()
    }
}
