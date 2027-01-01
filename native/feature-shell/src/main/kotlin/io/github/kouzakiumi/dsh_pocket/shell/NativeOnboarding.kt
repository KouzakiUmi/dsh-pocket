package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Application

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.ChatViewPrefs
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.phoneui.Confirmation
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class SetupStep(val wire: String) {
    Slim("slim"), Appearance("appearance"), Access("access"), Connect("connect"), Finishing("finishing");

    companion object {
        fun parse(wire: String?) = entries.firstOrNull { it.wire == wire }
    }
}

internal enum class LaunchPage { Welcome, Channels, Runtime, Remote, Slim, Appearance, Access, Key, Finishing, Home }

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

internal fun savedRemote(raw: String): RemoteProfile? = runCatching {
    val ref = JSONObject(raw)
    RemoteProfile(ref.get("kind") as String, ref.get("id") as String)
}.getOrNull()

internal class OnboardingPrefs(private val store: PrefsStore) {
    private companion object {
        const val KEY_SKIPPED = "onboarding_key_skipped"
        const val ACCOUNT_COMPLETION = "onboarding_account_completion_v1"
    }

    fun read() = FirstRun(
        welcomeSeen = store.boolean("onboarding_welcome_seen") == true,
        channelsSeen = store.boolean("onboarding_official_channels_seen") == true,
        keySkipped = store.boolean(KEY_SKIPPED) == true,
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
    fun skipKey(value: Boolean): Boolean = synchronized(Companion) {
        (!store.contains(ACCOUNT_COMPLETION) || store.remove(ACCOUNT_COMPLETION)) && store.putBoolean(KEY_SKIPPED, value)
    }

    /** Flutter used one bit for both "later" and successful browser login. Never undo
     * that legacy choice or an explicit skip when a local account is signed out. */
    fun accountSetup(signedIn: Boolean): Boolean = synchronized(Companion) {
        if (signedIn) {
            store.boolean(KEY_SKIPPED) == true ||
                (store.putBoolean(ACCOUNT_COMPLETION, true) && store.putBoolean(KEY_SKIPPED, true))
        } else {
            store.boolean(ACCOUNT_COMPLETION) != true ||
                (store.putBoolean(KEY_SKIPPED, false) && store.remove(ACCOUNT_COMPLETION))
        }
    }

    fun resumeAccess(): AccessWalk? {
        val walk = AccessWalk.parse(store.string(AccessWalk.key)) ?: return null
        // A saved feature list alone is not proof of phone-control disclosure.
        if (AccessFeature.phone in walk.features && store.boolean("phone_disclosure_v1") != true) return null
        return walk
    }

    fun chooseAccess(walk: AccessWalk, mode: Confirmation?) {
        if (AccessFeature.phone in walk.features) {
            check(store.boolean("phone_disclosure_v1") == true)
            val choice = checkNotNull(mode)
            require(choice == Confirmation.Ask || choice == Confirmation.Always)
            check(store.putString("phone_confirm_pending", choice.wire))
        }
        check(store.putBoolean("onboarding_wants_voice", AccessFeature.voice in walk.features))
        check(store.putString(AccessWalk.key, walk.record()))
    }

    fun finishAccess() {
        // Persist the next page before removing the walk. A killed process must never return to
        // the unselected permission list after the user already applied the summary.
        check(saveStep(SetupStep.Connect))
        if (store.contains(AccessWalk.key)) check(store.remove(AccessWalk.key))
    }
    fun declineLocal(value: Boolean) = store.putBoolean("onboarding_local_declined", value)

    fun previousRemote(): RemoteProfile? {
        if (store.boolean("remote_auto_connect_on_startup") == false) return null
        val raw = store.string("active_host") ?: return null
        return savedRemote(raw)
    }

    fun rememberLogin(remote: RemoteProfile?, automatic: Boolean = false): Unit = synchronized(ChatViewPrefs) {
        val kind = remote?.kind ?: "local"
        val id = remote?.id ?: "local"
        val raw = store.string("active_host")
        // A local startup with remote restoration disabled never selected a different host.
        // Retain the whole Flutter record (including relay display name) for the next opt-in.
        if (automatic && remote == null && store.boolean("remote_auto_connect_on_startup") == false &&
            raw != null && savedRemote(raw) != null) return@synchronized
        val prior = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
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


/** Restoring the previous remote belongs to initial launch only. A normal local
 * process replacement gets one attempt, never an automatic engine start. */
internal class HomeLoginIntent {
    var first = true
        private set
    var local = true
        private set

    fun consume() {
        first = false
        local = false
    }

    fun retired(run: ManagedEngineRun, switching: Boolean = false) {
        first = false
        local = !run.safeMode && !switching
    }
}

internal enum class SignedOutPage { InitialEngine, Picker, Engine }

/** The signed-out engine is rendered inside Conversations, not on the navigation
 * stack. Return to settings once, then expose a connection choice so a second
 * Back from settings does not bounce straight into the same engine page. */
@Composable
internal fun SignedOutEngine(
    strings: L10n, page: MutableState<SignedOutPage>, report: EngineReport?, connecting: Boolean,
    loginFailed: Boolean, readFailed: Boolean, remoteLost: Boolean,
    settings: () -> Unit, remote: () -> Unit, signIn: () -> Unit,
    controls: @Composable (() -> Unit) -> Unit,
) {
    // Keep the outgoing page intact during the transition to settings.
    var leaving by remember { mutableStateOf(false) }
    if (page.value != SignedOutPage.Picker || leaving) {
        fun back() {
            val first = page.value == SignedOutPage.InitialEngine
            leaving = first
            page.value = SignedOutPage.Picker
            if (first) settings()
        }
        androidx.activity.compose.BackHandler(onBack = ::back)
        controls(::back)
        return
    }
    val ready = report?.phase == "running" && !report.safe && !report.maintenance && report.rootProgress == null
    OnboardingScaffold {
        Text(strings.desktopWindowTrayTip, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(when {
            connecting -> strings.chatConnecting
            loginFailed -> strings.remoteErrSignIn
            report != null -> report.statusLabel(strings)
            readFailed -> strings.engineSettingsReadFailed
            else -> strings.stateLoading
        }, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
        if (ready) {
            SetupButton(strings.commonSignIn, "home-local-login", !connecting, signIn)
            TextButton({ page.value = SignedOutPage.Engine }, enabled = !connecting, modifier = Modifier.testTag("home-local-controls")) {
                Text(strings.phoneEngineTitle)
            }
        } else SetupButton(strings.phoneEngineTitle, "home-local-controls", !connecting) { page.value = SignedOutPage.Engine }
        TextButton(onClick = remote, enabled = !connecting, modifier = Modifier.testTag("home-remote-host")) {
            Text(if (remoteLost) strings.commonRemoteHost + " · " + strings.chatDisconnected else strings.commonRemoteHost)
        }
        TextButton(onClick = settings, modifier = Modifier.testTag("home-settings")) { Text(strings.commonSettings) }
    }
}

/** Home already observes the managed runtime through SetupRuntime. Do not open the settings
 * screen (and its separate repair, log and capability readers) to start a normal login. */
@Composable
internal fun ManagedHomeLogin(
    strings: L10n, firstLaunch: Boolean, report: EngineReport?, active: Boolean, failed: Boolean,
    connecting: Boolean, loginFailed: Boolean, connect: () -> Unit, chooseControls: () -> Unit,
    controls: @Composable () -> Unit,
) {
    // beginLogin consumes firstLogin immediately. Keep this attempt through authentication and
    // rotation, but never replace manual controls while their own command is running.
    var manual by rememberSaveable { mutableStateOf(!firstLaunch) }
    val needsControls = failed || report?.safe == true || report?.maintenance == true || report?.rootProgress != null ||
        (!active && report != null && report.phase != "starting" && report.phase != "running")
    if (manual || needsControls) {
        if (!manual) SideEffect { manual = true }
        controls()
        return
    }

    val ready = !active && report?.phase == "running"
    if (ready && !connecting && !loginFailed) {
        // The login owner becomes visible at START. A cancelled background attempt can resume
        // here, while a rejected login always waits for an explicit retry.
        LifecycleResumeEffect(report?.generation) {
            connect()
            onPauseOrDispose {}
        }
    }
    OnboardingScaffold {
        if (ready && loginFailed) {
            Text(strings.remoteErrSignIn, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(16.dp))
            SetupButton(strings.commonRetry, "home-login-retry", !connecting, connect)
        } else {
            CircularProgressIndicator(Modifier.testTag("home-login-progress"))
            Spacer(Modifier.height(16.dp))
            Text(if (ready || connecting) strings.chatConnecting else strings.phoneEngineStarting)
        }
        if (!connecting && (!ready || loginFailed)) {
            TextButton(onClick = { chooseControls(); manual = true }, modifier = Modifier.testTag("home-login-controls")) {
                Text(strings.phoneEngineTitle)
            }
        }
    }
}

private val accountSetupWrites = Mutex()

/** Serialize confirmed account events across page dismissal and locale changes. */
internal fun ShellModel.rememberCompletedAccountLogin(signedIn: Boolean) {
    val app = getApplication<Application>()
    viewModelScope.launch {
        accountSetupWrites.withLock {
            withContext(Dispatchers.IO) {
                runCatching { check(OnboardingPrefs(FlutterSharedPrefsStore(app)).accountSetup(signedIn)) }
                    .onFailure { android.util.Log.w("Onboarding", "Could not save account setup state") }
            }
        }
    }
}

@Composable
internal fun BeforeLocalLogin(
    strings: L10n, model: ChatHostModel, shell: ShellModel, config: ShellConfiguration,
    onSimple: (Boolean) -> Unit, onOpen: (ShellPage) -> Unit,
    login: @Composable (page: LaunchPage, remote: RemoteProfile?, refresh: () -> Unit, skipKey: () -> Unit) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { OnboardingPrefs(FlutterSharedPrefsStore(context)) }
    val scope = rememberCoroutineScope()
    val runtime = model.engine?.let { model.setupRuntime }
    var page by remember { mutableStateOf<LaunchPage?>(null) }
    var remote by remember { mutableStateOf<RemoteProfile?>(null) }
    var beside by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // The remote page replaces RuntimeChoice. Keep the user's choice across that round trip
    // without committing an engine preference until they actually continue.
    var useRemote by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var target by rememberSaveable { mutableStateOf<SetupConnection?>(null) }
    var requested by remember { mutableStateOf(false) }
    val options = config.options
    if (runtime != null) LifecycleStartEffect(runtime) {
        val observer = scope.launch { runtime.watch() }
        onStopOrDispose { observer.cancel() }
    }
    val report = runtime?.report
    val footprint by produceState<SetupFootprint?>(null, page == LaunchPage.Runtime || page == LaunchPage.Appearance) {
        if (page == LaunchPage.Runtime || page == LaunchPage.Appearance) {
            value = withContext(Dispatchers.IO) {
                runCatching { shell.device?.diagnostics()?.let { SetupFootprint.from(it.info) } }.getOrNull()
            }
        }
    }

    fun advance(from: LaunchPage?, choice: SetupConnection? = null, secret: String? = null) {
        if (page != from || busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                val (state, snapshot, connected) = withContext(Dispatchers.IO) {
                    when (from) {
                        LaunchPage.Welcome, LaunchPage.Channels -> check(prefs.acknowledge(from))
                        LaunchPage.Runtime -> if (choosing) model.beginSetup(true)
                        LaunchPage.Slim -> check(prefs.saveStep(SetupStep.Appearance))
                        LaunchPage.Appearance -> check(prefs.saveStep(SetupStep.Access))
                        LaunchPage.Access -> prefs.finishAccess()
                        LaunchPage.Key -> when (choice) {
                            SetupConnection.Skip -> check(prefs.skipKey(true))
                            SetupConnection.ApiKey -> {
                                val key = checkNotNull(secret).also { require(it.isNotBlank()) }
                                val storage = FlutterSecureSecretStore(context)
                                storage.write("deepseek_api_key", key)
                                check(storage.read("deepseek_api_key") == key)
                                check(prefs.skipKey(false))
                            }
                            else -> Unit
                        }
                        else -> Unit
                    }
                    val updated = prefs.read()
                    val fresh = model.engine?.read()
                    val hasAccess = fresh != null && (updated.keySkipped || FlutterSecureSecretStore(context).hasModelCredential())
                    Triple(updated, fresh, hasAccess)
                }
                if (runtime == null || snapshot == null) {
                    page = state.beforeLogin()
                    return@launch
                }
                val next = state.initialPage(snapshot, connected, model.workOnly)
                val asks = next == LaunchPage.Runtime && snapshot.installed == null && snapshot.phase != "installing"
                val besideNow = state.step != null && !state.localDeclined &&
                    (snapshot.installed == null || snapshot.installed == snapshot.bundled)
                val previous = withContext(Dispatchers.IO) {
                    if (next == LaunchPage.Home && state.step != null) check(prefs.saveStep(null))
                    if (model.firstLogin && next == LaunchPage.Home) prefs.previousRemote() else null
                }
                remote = previous
                choosing = asks
                beside = besideNow
                page = next
                runtime.resumeSetup(snapshot, next, asks, besideNow, state.localDeclined, options.autoStart)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(model) { advance(null) }
    val current = page
    if (current == null || (failed && current != LaunchPage.Key)) {
        OnboardingScaffold {
            if (failed) {
                SetupHeader(
                    0xe085,
                    if (current == null) strings.commonFailedTryAgain else strings.commonSaveFailedRetry,
                    if (current == null) strings.engineSettingsReadFailed else strings.shellSaveTryAgain,
                    warning = true,
                )
                SetupButton(strings.commonRetry, "notice-retry", !busy) { advance(current) }
            } else CircularProgressIndicator()
        }
        return
    }
    if (current == LaunchPage.Home || current == LaunchPage.Remote) {
        login(current, remote, { advance(current) }, { advance(current, SetupConnection.Skip) })
        return
    }
    val enabled = !busy
    if (runtime == null && current != LaunchPage.Welcome && current != LaunchPage.Channels) return
    val rt = runtime
    val issue = rt?.let { it.failed || (!it.active && (report?.maintenance == true || report?.phase == "error")) } ?: false
    val locked = report?.maintenance == true || report?.rootProgress != null
    val done = report?.finishedSetup == true
    val waiting = current == LaunchPage.Finishing || current == LaunchPage.Runtime && !choosing
    if (rt != null) LaunchedEffect(report, waiting, enabled, rt.active, issue, target, requested, model.connecting) {
        if (busy || issue || locked) return@LaunchedEffect
        if (done && (beside || (waiting && options.autoStart))) rt.resumeAfterInstall()
        if (waiting && done && !rt.active) advance(current)
        val pending = target
        if (current == LaunchPage.Key && pending != null && report?.phase == "running" && !report.safe &&
            !model.connecting && !requested) {
            requested = true
            model.connectManaged(configure = pending == SetupConnection.Provider, account = pending == SetupConnection.Account)
        }
    }
    fun chooseRemote() {
        useRemote = true
        model.askRemoteSlim = choosing && !model.workOnly
        target = null
        page = LaunchPage.Remote
    }
    fun retry() {
        requested = false
        rt?.ensure(retry = true)
    }
    fun capsuleFor(waitingPage: Boolean): (@Composable () -> Unit)? = if (!beside || waitingPage) null else ({
        Surface(Modifier.padding(horizontal = 24.dp, vertical = 12.dp).testTag("setup-capsule"),
            shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!done && !issue) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(when {
                    issue -> strings.setupCapsuleFailed
                    done -> strings.setupCapsuleReady
                    else -> strings.setupCapsulePreparing
                }, Modifier.padding(horizontal = 8.dp))
                if (issue) {
                    if (!locked) TextButton(onClick = ::retry) { Text(strings.commonRetry) }
                    TextButton(onClick = ::chooseRemote) { Text(strings.commonRemoteHost) }
                }
            }
        }
    })
    val motionEnabled = options.animations && !options.lightweight
    val driftPx = with(LocalDensity.current) { 24.dp.roundToPx() }
    AnimatedContent(
        targetState = current, modifier = Modifier.fillMaxSize(),
        transitionSpec = { onboardingContentTransform(initialState, targetState, motionEnabled, driftPx) },
        label = "onboarding-step-switch",
    ) { shown ->
        val paneWaiting = shown == LaunchPage.Finishing || shown == LaunchPage.Runtime && !choosing
        when (shown) {
            LaunchPage.Welcome -> WelcomeNotice(strings, motionEnabled, enabled) { advance(shown) }
            LaunchPage.Channels -> ChannelsNotice(strings, enabled) { advance(shown) }
            else -> OnboardingScaffold(
                setupStepIndex(shown, beside, choosing), capsule = capsuleFor(paneWaiting),
                animate = motionEnabled,
            ) {
                val setup = rt ?: return@OnboardingScaffold
                val maintenance = model.engine as? RootMaintenanceHost
                if (report != null && report.rootProgress != null) {
                    Text(report.rootProgress.hint(strings), Modifier.testTag("setup-root-progress"))
                    if (EngineAction.RECHECK in report.actions()) {
                        SetupButton(strings.rootRestartCheck, "setup-root-recheck", !busy && !setup.active && !model.connecting) {
                            if (report == setup.report && !setup.active && !model.connecting) {
                                target = null
                                requested = false
                                setup.ensure(retry = true, start = false, recheck = report)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (maintenance != null && report != null && report.maintenance) {
                    RootMaintenanceBanner(maintenance, strings, busy || setup.active || model.connecting, setup.failed) { start ->
                        if (!busy && !setup.active && !model.connecting && report == setup.report) {
                            requested = false
                            setup.ensure(retry = true, start = start, release = report)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                when {
                    shown == LaunchPage.Runtime && choosing -> RuntimeChoice(strings, footprint, options.lightweight,
                        enabled, chosen = useRemote, onChoose = { useRemote = it },
                        local = { advance(shown) }, remote = ::chooseRemote)
                    paneWaiting -> {
                        val updating = report?.installed != null && !done
                        SetupHeader(0xe085, when {
                            issue -> strings.shellRuntimeIncomplete
                            updating -> strings.shellRuntimeUpdating
                            else -> strings.shellRuntimePreparing
                        }, if (updating) strings.shellRuntimeFilesKept else strings.shellRuntimeFirstSetup)
                        if (!issue) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 16.dp))
                        else {
                            if (!locked) SetupButton(strings.commonRetry, "setup-retry", !setup.active, ::retry)
                            TextButton(onClick = ::chooseRemote) { Text(strings.commonRemoteHost) }
                            TextButton(onClick = { onOpen(ShellPage.Diagnostics) }) { Text(strings.phoneEngineDiagnostics) }
                        }
                    }
                    shown == LaunchPage.Slim -> SlimOptions(strings, enabled) { onSimple(it); advance(shown) }
                    shown == LaunchPage.Appearance -> SetupAppearance(strings, shell, config, footprint?.lowMemory == true) {
                        advance(shown)
                    }
                    shown == LaunchPage.Access -> SetupAccess(strings, enabled) { advance(shown) }
                    shown == LaunchPage.Key && target == null -> SetupConnect(strings, busy, failed) { choice, secret ->
                        if (choice == SetupConnection.Skip || choice == SetupConnection.ApiKey) advance(shown, choice, secret)
                        else {
                            target = choice
                            requested = false
                            if (report?.phase != "installing" && !setup.active) setup.ensure(retry = true)
                        }
                    }
                    shown == LaunchPage.Key -> {
                        val failure = issue || requested && model.localLoginFailed || report?.safe == true
                        SetupHeader(0xe0b9, when {
                            failure -> strings.remoteErrSignIn
                            report?.phase == "running" -> strings.chatConnecting
                            else -> strings.shellRuntimePreparing
                        }, if (target == SetupConnection.Account) strings.setupAwaitSignIn else strings.setupWaitingBody)
                        if (!failure) CircularProgressIndicator()
                        else if (!locked) SetupButton(strings.commonRetry, "setup-retry", !setup.active && !model.connecting, ::retry)
                        TextButton(onClick = { target = null; requested = false }, enabled = !model.connecting) {
                            Text(strings.commonCancel)
                        }
                    }
                }
            }
        }
    }
}
