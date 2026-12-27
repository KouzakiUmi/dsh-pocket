package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WebHomePageTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.of(L10nLocale.En)

    @Test fun relayUsesTheLoginLauncherForHomeAndStandalonePagesWithoutAScriptTarget() {
        var standalone by mutableStateOf(true)
        compose.setContent {
            val launcher: @Composable (() -> Boolean, (() -> Unit)?) -> Unit = { current, close ->
                check(current())
                if (close == null) Text("Relay homepage")
                else TextButton(onClick = close) { Text("Close relay") }
            }
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalRelayWeb provides launcher) {
                    if (standalone) SessionWeb(null, "private-session", false, true, s,
                        current = { true }, onClose = { standalone = false }, cordis = true)
                    else WebHome(null, "private-session", false, false, true, true, s,
                        current = { true }, onSession = { error("No session script") }, onNative = {},
                        onSettings = {}, onHost = {}, onBack = {})
                }
            }
        }
        compose.onNodeWithText("Close relay").performClick()
        compose.onNodeWithText("Relay homepage").assertExists()
        compose.onNodeWithContentDescription(s.webChatsWorkspaces).assertDoesNotExist()
        compose.onNodeWithContentDescription(s.webNativeFeatures).performClick()
        compose.onNodeWithText(s.webSwitchToNative).assertExists()
    }

    @Test fun relayStaysOnTheUnavailablePageUntilAnExplicitNativeAction() {
        var native = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                WebHome(null, null, false, false, true, true, s, current = { true }, onSession = { error("No session") },
                    onNative = { native++ }, onSettings = {}, onHost = {}, onBack = {})
            }
        }
        compose.onNodeWithText(s.webRelayUnavailable).assertExists()
        compose.onNodeWithContentDescription(s.webNativeFeatures).performClick()
        compose.onNodeWithText(s.webAppSettings).assertExists()
        compose.onNodeWithText(s.webSwitchHost).assertExists()
        assertEquals(0, native)
        compose.onNodeWithText(s.webSwitchToNative).performClick()
        compose.runOnIdle { assertEquals(1, native) }
    }

    @Test fun directoryFailureOffersRetryWithoutResumingNativeChat() {
        var retries = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                WebHome(null, null, false, true, false, false, s, current = { true }, onSession = {},
                    onNative = { error("No implicit switch") }, onSettings = {}, onHost = {}, onBack = {},
                    retry = { retries++ })
            }
        }
        compose.onNodeWithText(s.webPageNotOpened).assertExists()
        compose.onNodeWithText(s.commonRetry).performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }
}
