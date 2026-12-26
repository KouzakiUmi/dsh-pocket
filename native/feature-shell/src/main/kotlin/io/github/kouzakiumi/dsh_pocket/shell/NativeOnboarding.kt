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
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.ChatViewPrefs
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import org.json.JSONObject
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

    // The smoke host has no local installer. It owns only the notices.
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

    fun previousRemote(): String? {
        if (store.boolean("remote_auto_connect_on_startup") == false) return null
        val raw = store.string("active_host") ?: return null
        return runCatching {
            val ref = JSONObject(raw)
            if (ref.getString("id").isBlank()) null
            else ref.getString("kind").takeIf { it in setOf("ssh", "computer", "relay") }
        }.getOrNull()
    }

    fun rememberLogin(remote: RemoteProfile?) {
        val kind = remote?.kind ?: "local"
        val id = remote?.id ?: "local"
        val prior = runCatching { JSONObject(store.string("active_host").orEmpty()) }.getOrNull()
        if (prior == null || prior.optString("kind") != kind || prior.optString("id") != id) {
            // An unfinished migration still needs the original host to establish draft ownership.
            check(ChatViewPrefs.canReplaceActiveHost(store))
            check(store.putString("active_host", JSONObject().put("kind", kind).put("id", id).toString()))
        }
        if (remote == null || store.string("onboarding_setup_step") != null ||
            !store.contains("onboarding_local_declined")) check(declineLocal(remote != null))
        if (store.contains("onboarding_setup_step")) check(saveStep(null))
    }
}

@Composable
internal fun BeforeLocalLogin(
    strings: L10n, model: ChatHostModel, onSimple: (Boolean) -> Unit, onOpen: (ShellPage) -> Unit,
    login: @Composable (page: LaunchPage, remote: String?, refresh: () -> Unit, skipKey: () -> Unit) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { OnboardingPrefs(FlutterSharedPrefsStore(context)) }
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf<LaunchPage?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var linkFailed by remember { mutableStateOf(false) }
    var remote by remember { mutableStateOf<String?>(null) }
    fun advance(current: LaunchPage?, skipKey: Boolean = false) {
        if (busy || page != current) return
        busy = true
        failed = false
        scope.launch {
            try {
                val (next, previous) = withContext(Dispatchers.IO) {
                    when (current) {
                        LaunchPage.Welcome, LaunchPage.Channels -> check(prefs.acknowledge(current))
                        LaunchPage.Slim -> check(prefs.saveStep(SetupStep.Appearance))
                        LaunchPage.Appearance -> check(prefs.saveStep(SetupStep.Access))
                        LaunchPage.Access -> check(prefs.saveStep(SetupStep.Connect))
                        LaunchPage.Key -> if (skipKey) check(prefs.skipKey(true))
                        else -> Unit
                    }
                    val state = prefs.read()
                    val engine = model.engine ?: return@withContext (state.beforeLogin() to null)
                    val report = engine.read()
                    val stored = if (model.firstLogin) prefs.previousRemote() else null
                    val access = state.keySkipped || FlutterSecureSecretStore(context).hasModelCredential()
                    val target = state.initialPage(report, access, model.workOnly)
                    if (target == LaunchPage.Home && state.step != null) check(prefs.saveStep(null))
                    target to stored
                }
                remote = previous
                page = next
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
    if (!failed && current != null && current in listOf(
        LaunchPage.Home, LaunchPage.Runtime, LaunchPage.Finishing, LaunchPage.Key,
    )) {
        login(current, remote, { advance(current) }, { advance(current, skipKey = true) })
        return
    }
    val uri = LocalUriHandler.current
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        if (current == LaunchPage.Slim) {
            Text(strings.slimStepTitle, style = MaterialTheme.typography.headlineMedium)
            Text(strings.slimStepMessage)
            Button(onClick = { onSimple(true); advance(current) }, enabled = !busy) { Text(strings.slimTitle) }
        } else if (current == LaunchPage.Appearance || current == LaunchPage.Access) {
            val appearance = current == LaunchPage.Appearance
            Text(if (appearance) strings.setupAppearanceTitle else strings.accessPageTitle,
                style = MaterialTheme.typography.headlineMedium)
            if (appearance) Text(strings.setupAppearanceMessage)
            OutlinedButton(onClick = { onOpen(if (appearance) ShellPage.Appearance else ShellPage.SystemAccess) },
                enabled = !busy) { Text(if (appearance) strings.hubSettingsAppearance else strings.accessPageTitle) }
        } else if (current == LaunchPage.Welcome) {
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
            enabled = !busy, onClick = {
                if (current == LaunchPage.Slim) onSimple(false)
                advance(current)
            },
            modifier = Modifier.fillMaxWidth().testTag("notice-" + (current?.name ?: "retry")),
        ) {
            Text(when {
                failed -> strings.commonRetry
                current == LaunchPage.Welcome -> strings.shellGetStarted
                current == LaunchPage.Channels -> strings.shellOfficialChannelsContinue
                current == LaunchPage.Slim -> strings.slimStepFull
                else -> strings.commonContinue
            })
        }
    }
}
