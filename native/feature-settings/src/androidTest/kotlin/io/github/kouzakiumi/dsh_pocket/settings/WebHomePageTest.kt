package io.github.kouzakiumi.dsh_pocket.settings

import android.annotation.SuppressLint
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.compose.ui.viewinterop.AndroidView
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

    @Test fun unsupportedProfilesOfferAnUpdateAndExplicitRetry() {
        var retries = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                PluginWebError(s, unavailable = true, plugin = false) { retries++ }
            }
        }
        compose.onNodeWithText(s.webPageNotOpened).assertIsDisplayed()
        compose.onNodeWithText("Android System WebView", substring = true).assertIsDisplayed()
        compose.onNodeWithText(s.commonRetry).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Test fun actualWebViewExecutesTheBootModuleWithoutPermittingStringCompilation() {
        // A local, inert module only. No login, bridge, storage or network requests.
        val module = deferWebEvaluator("""const Wl=new Function("ctx","expr",`
  with (ctx) {
    return eval(expr)
  }
`);
            let blocked=false;
            try { Wl({}, "1") } catch(e) { blocked=e.name==="EvalError" }
            const blank=!$WEB_MOUNTED;
            document.getElementById("root").appendChild(document.createElement("div"));
            document.title=blocked && blank && $WEB_MOUNTED ? "booted" : "unsafe";
        """)
        val tag = """<script type="module">$module</script>"""
        val hashes = PluginPage(tag.encodeToByteArray(), "", "dsh-auth-test=unused").bootHashes
        val html = """<!doctype html><meta http-equiv="Content-Security-Policy"
            content="default-src 'none'; script-src 'self' $hashes"><div id="root"></div>$tag"""
        val result = java.util.concurrent.atomic.AtomicReference<String>()
        compose.setContent {
            AndroidView(factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.blockNetworkLoads = true
                    webChromeClient = object : WebChromeClient() {
                        override fun onReceivedTitle(view: WebView, title: String?) {
                            if (title == "booted" || title == "unsafe") result.set(title)
                        }
                    }
                    loadDataWithBaseURL("https://web.invalid/", html, "text/html", "UTF-8", null)
                }
            }, onReset = null, onRelease = { it.destroy() })
        }
        compose.waitUntil(15_000) { result.get() != null }
        assertEquals("booted", result.get())
    }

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
