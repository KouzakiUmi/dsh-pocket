package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ConversationPluginsTest {
    @get:Rule val compose = createComposeRule()
    private val strings = L10n.forTag("en")
    private val chat = ConversationPanelEntry("tools", "chat", "Tools", "A", true, false, false)
    private val tab = ConversationPanelEntry("tools", "tab", "Usage", "A", true, true, false)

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
        compose.onNodeWithTag("pane-native|tools|tab").performClick()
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

    @Test fun detailWithSeveralPagesShowsRowsBeforeOpeningAScopedPanel() {
        val page = ConversationWebPage("conversation.view", "tools", "usage", "Usage")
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
