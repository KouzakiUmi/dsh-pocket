package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class SetupStep(val wire: String) {
    Slim("slim"), Appearance("appearance"), Access("access"), Connect("connect"), Finishing("finishing");

    companion object {
        fun parse(wire: String?) = entries.firstOrNull { it.wire == wire }
    }
}

internal enum class LaunchPage { Welcome, Channels, Runtime, Slim, Appearance, Access, Key, Finishing, Home }

internal data class FirstRun(
    val welcomeSeen: Boolean = false,
    val channelsSeen: Boolean = false,
    val keySkipped: Boolean = false,
    val localDeclined: Boolean = false,
    val step: SetupStep? = null,
) {
    /** Mirrors root_gate.dart. Only a boolean for configured model access crosses this boundary. */
    fun initialPage(engine: EngineReport, modelAccess: Boolean, workOnly: Boolean): LaunchPage {
        val installed = engine.installed != null && engine.installed == engine.bundled
        val installing = engine.phase == "installing"
        val needsInstall = installing || engine.phase == "notInstalled" || (engine.phase == "error" && !installed)
        if (needsInstall && !installing && engine.installed == null && !localDeclined && step == null && !welcomeSeen) {
            return LaunchPage.Welcome
        }
        if (!channelsSeen && !installing) return LaunchPage.Channels
        val connected = modelAccess || keySkipped
        if (step != null && !localDeclined && (installed || engine.installed == null)) {
            return when {
                step == SetupStep.Slim && !workOnly -> LaunchPage.Slim
                step == SetupStep.Appearance || step == SetupStep.Slim -> LaunchPage.Appearance
                step == SetupStep.Access -> LaunchPage.Access
                step == SetupStep.Connect && !connected -> LaunchPage.Key
                needsInstall -> LaunchPage.Finishing
                else -> LaunchPage.Home
            }
        }
        return when {
            needsInstall && (installing || !localDeclined) -> LaunchPage.Runtime
            needsInstall || connected -> LaunchPage.Home
            else -> LaunchPage.Key
        }
    }

    // The standalone shell connects to a separately managed runtime. It only owns
    // the two notices and never records a simulated install, key or permission.
    fun beforeLogin() = when {
        !welcomeSeen && !localDeclined && step == null -> LaunchPage.Welcome
        !channelsSeen -> LaunchPage.Channels
        else -> LaunchPage.Home
    }
}

internal class OnboardingPrefs(private val store: PrefsStore) {
    fun read() = FirstRun(
        welcomeSeen = store.boolean("onboarding_welcome_seen") == true,
        channelsSeen = store.boolean("onboarding_official_channels_seen") == true,
        keySkipped = store.boolean("onboarding_key_skipped") == true,
        localDeclined = store.boolean("onboarding_local_declined") == true,
        step = SetupStep.parse(store.string("onboarding_setup_step")),
    )

    fun acknowledge(page: LaunchPage) = when (page) {
        LaunchPage.Welcome -> store.putBoolean("onboarding_welcome_seen", true)
        LaunchPage.Channels -> store.putBoolean("onboarding_official_channels_seen", true)
        else -> error("Expected a first-run notice")
    }

    fun saveStep(step: SetupStep?) = if (step == null) store.remove("onboarding_setup_step")
        else store.putString("onboarding_setup_step", step.wire)
    fun skipKey(value: Boolean) = store.putBoolean("onboarding_key_skipped", value)
    fun declineLocal(value: Boolean) = store.putBoolean("onboarding_local_declined", value)
}

@Composable
internal fun BeforeLocalLogin(strings: L10n, login: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { OnboardingPrefs(FlutterSharedPrefsStore(context)) }
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf<LaunchPage?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var linkFailed by remember { mutableStateOf(false) }
    fun advance(current: LaunchPage?) {
        if (busy || page != current) return
        busy = true
        failed = false
        scope.launch {
            try {
                page = withContext(Dispatchers.IO) {
                    if (current != null) check(prefs.acknowledge(current))
                    prefs.read().beforeLogin()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(prefs) { advance(null) }
    val current = page
    if (current == LaunchPage.Home) {
        login()
        return
    }
    val uri = LocalUriHandler.current
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        if (current == LaunchPage.Welcome) {
            Text("DSH Pocket", style = MaterialTheme.typography.titleLarge)
            Text(strings.shellWelcomeMessage, style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center)
            Text(strings.stateAppDisclaimer, style = MaterialTheme.typography.bodyMedium)
        } else if (current == LaunchPage.Channels) {
            Text(strings.shellOfficialChannelsTitle, style = MaterialTheme.typography.headlineMedium)
            Text(strings.shellOfficialChannelsMessage)
            val links = listOf(
                strings.shellOfficialGithubRepo to "github.com/KouzakiUmi/dsh-pocket",
                strings.shellOfficialWebsite to "github.com/KouzakiUmi/dsh-pocket/releases/latest",
                strings.hubAboutGithub to "github.com/KouzakiUmi",
                strings.hubAboutBilibili to "space.bilibili.com/3044708",
                strings.hubAboutUpstreamRepo to "github.com/ccch1mneyyy/dsh-go",
                strings.hubAboutPersonalSite to "chimneys.ai",
            )
            for ((title, address) in links) {
                TextButton(onClick = {
                    linkFailed = runCatching { uri.openUri("https://" + address) }.isFailure
                }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(title)
                        Text(address, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (linkFailed) Text(strings.commonFailed, color = MaterialTheme.colorScheme.error)
        }
        if (busy) LinearProgressIndicator()
        if (failed) Text(strings.commonFailed, color = MaterialTheme.colorScheme.error)
        if (current != null || failed) Button(
            enabled = !busy, onClick = { advance(current) },
            modifier = Modifier.fillMaxWidth().testTag("notice-" + (current?.name ?: "retry")),
        ) {
            Text(when {
                failed -> strings.commonRetry
                current == LaunchPage.Welcome -> strings.shellGetStarted
                else -> strings.shellOfficialChannelsContinue
            })
        }
    }
}
