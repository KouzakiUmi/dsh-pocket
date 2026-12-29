package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull

private class SignOutCheck(val view: AccountView, val profileId: String?, val running: Boolean?)

/** Only the display text and composable escape the settings module, never the account ID or URL. */
class SettingsAccountOverview internal constructor(internal val profile: AccountProfile) {
    val label get() = profile.name ?: profile.contact
    @Composable fun Avatar() = AccountAvatar(profile, DshSettingsMetrics.iconSlot.value.toInt())
}

/** One settings-menu visit, scoped to the actual transport and credential revision.
 * The account detail can borrow this watch, but never its owner's permission to write. */
class SettingsAccountSession internal constructor(
    private val host: PresetHost, private val origin: String,
) {
    internal var observing by mutableStateOf(host.allows("account/watch"))
    internal var snapshot by mutableStateOf<AccountView?>(null)
        private set
    internal var identity by mutableStateOf<AccountView?>(null)
        private set
    internal var reading by mutableStateOf(false)
        private set
    var overview by mutableStateOf<SettingsAccountOverview?>(null)
        private set

    internal fun matches(carrier: DshCarrier, localOrigin: String) =
        host.carrier === carrier && origin == localOrigin && host.live()

    internal fun update(next: AccountView?) {
        snapshot = next
        if (next?.signedIn != true || next.changed || identity == null) {
            overview = null
            identity = next?.takeIf { it.signedIn }
            reading = identity != null
        }
    }

    internal fun publish(owner: AccountView, profile: AccountProfile?) {
        if (identity !== owner || !host.live()) return
        overview = profile?.let(::SettingsAccountOverview)
        reading = false
    }
}

val LocalSettingsAccount = compositionLocalOf<SettingsAccountSession?> { null }

@Composable
fun rememberSettingsAccountSession(
    carrier: DshCarrier, localOrigin: String, version: String, locale: String,
    revision: Int, visible: Boolean, current: () -> Boolean,
): SettingsAccountSession? = key(PresetOwnerKey(carrier), localOrigin, revision) {
    val valid by rememberUpdatedState(current)
    val started = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)
    if (!started || !valid()) null else LiveAccountOverview(carrier, localOrigin, version, locale, visible, valid)
}

@Composable
private fun LiveAccountOverview(
    carrier: DshCarrier, localOrigin: String, version: String, locale: String, visible: Boolean, current: () -> Boolean,
): SettingsAccountSession? {
    val valid by rememberUpdatedState(current)
    val host = remember { PresetHost(carrier) { valid() } }
    val api = remember { AccountService(host, localOrigin, version.substringBefore('+'), locale) }
    DisposableEffect(host) { onDispose { host.retire() } }
    if (!api.supported || !host.allows("account/getProfile")) return null
    val session = remember(host) { SettingsAccountSession(host, localOrigin) }
    if (session.observing) {
        // account/watch starts with an authoritative snapshot. Racing it with getState
        // would trigger two profile reads and momentarily display the earlier user.
        LaunchedEffect(api) {
            try { api.watch(session::update) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* A disconnected observer cannot certify the last user. */ }
            session.observing = false
            session.update(null)
        }
    } else {
        // A legacy host cannot invalidate a cached portrait while another page covers us.
        if (!visible) return null
        LaunchedEffect(api) {
            try { session.update(api.state()) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* The account page still owns sign-in and explicit retry. */ }
        }
        DisposableEffect(session) { onDispose { session.update(null) } }
    }
    val identity = session.identity
    LaunchedEffect(identity) {
        if (identity == null) return@LaunchedEffect
        try {
            session.publish(identity, api.profile())
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { session.publish(identity, null) }
    }
    return session
}

private fun AccountView.failure(s: L10n): String? = when {
    signedIn -> null
    phase == "expired" || error == "expired" -> s.stateAuthorizationExpired
    phase != "failed" -> null
    error == "storage" -> s.stateSignInSaveFailed
    error == "no-response" -> s.stateAccountUnreachable
    error == "network" -> s.stateAccountUnavailable
    else -> s.stateAuthorizationFailed
}

/** This entry belongs exclusively to the authenticated managed engine. The containing
 * shell verifies the daemon and login, since a forwarded connection also uses loopback. */
@Composable
fun AccountSettings(
    carrier: DshCarrier,
    localOrigin: String,
    strings: L10n,
    isCurrent: () -> Boolean,
    onProviders: () -> Unit,
    onCredentialsChanged: () -> Unit,
    onBack: () -> Unit,
    onAccountSetup: (Boolean) -> Unit = {},
) = key(PresetOwnerKey(carrier), localOrigin) {
    val context = LocalContext.current
    val current by rememberUpdatedState(isCurrent)
    val credentialsChanged by rememberUpdatedState(onCredentialsChanged)
    val accountSetup by rememberUpdatedState(onAccountSetup)
    val host = remember { PresetHost(carrier) { current() } }
    val api = remember(strings.locale) {
        @Suppress("DEPRECATION")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
            ?.substringBefore('+').orEmpty()
        AccountService(host, localOrigin, version, strings.locale.tag)
    }
    val scope = rememberCoroutineScope()
    val dark = DshThemeTokens.isDark
    val s = strings
    val menu = LocalSettingsAccount.current?.takeIf { it.observing && it.matches(carrier, localOrigin) }
    var view by remember(menu) { mutableStateOf(menu?.snapshot) }
    var profile by remember(view) { mutableStateOf<AccountProfile?>(null) }
    val shared = menu?.takeIf { it.snapshot === view }
    val displayed = profile ?: shared?.overview?.profile
    var wallets by remember(view) { mutableStateOf<AccountWallets?>(null) }
    var fetching by remember(view) { mutableStateOf(true) }
    val loading = fetching || shared?.reading == true
    var check by remember(menu) { mutableStateOf<SignOutCheck?>(null) }
    var busy by remember { mutableStateOf(false) }
    var operation by remember { mutableStateOf<Job?>(null) }
    var starting by remember { mutableStateOf(false) }
    var cancelRequested by remember { mutableStateOf(false) }
    var owned by remember { mutableStateOf<String?>(null) }
    var openOnce by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    var returning by remember { mutableStateOf(false) }
    var watching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val ready = host.live() && !busy

    fun adopt(next: AccountView, directStart: Boolean = false, initial: Boolean = false) {
        if (!host.live()) return
        val previous = view
        view = next
        check = null
        message = next.failure(s)
        val completion = next.setupResult(owned, directStart)
        completion?.let(accountSetup)
        val initialize = completion == true
        if (!initialize && (!initial && next.changed || previous != null && previous.signedIn != next.signedIn)) credentialsChanged()
        if (next.signedIn || !next.active || next.attempt != owned) {
            owned = null
            openOnce = false
            if (initialize) scope.launch {
                // DSH chooses a default only when no API key is configured.
                try {
                    if (view === next) api.initializeModel()
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    // Signing in still works when only manual model selection is available.
                }
                if (host.live() && view?.signedIn == true) credentialsChanged()
            }
        }
    }

    fun action(failure: String, perform: suspend () -> Unit) {
        if (busy || !host.live()) return
        busy = true
        message = null
        operation = scope.launch {
            try {
                host.verify()
                perform()
            } catch (error: Exception) {
                message = when {
                    error is DshHttpException && error.statusCode == 404 -> s.engineAccountUnsupported
                    else -> when (error.presetIssue()) {
                        PresetIssue.Unavailable -> s.engineAccountUnsupported
                        PresetIssue.Changed -> s.engineSettingsHostChanged
                        PresetIssue.Conflict -> {
                            val latest = try { api.state() } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                null
                            }
                            if (latest == null) failure else {
                                adopt(latest)
                                s.stateSettingsRefreshed
                            }
                        }
                        PresetIssue.Unconfirmed -> s.hostCardUnconfirmed
                        else -> failure
                    }
                }
            } finally {
                busy = false
                starting = false
            }
        }
    }

    fun refresh() = action(s.stateAccountUnreachable) {
        val before = view
        val next = api.state()
        if (view === before) adopt(next)
    }

    fun start() = action(s.stateSignInStartFailed) {
        starting = true
        cancelRequested = false
        val initial = api.start()
        if (cancelRequested && initial.active) {
            adopt(api.cancel(initial))
        } else {
            owned = initial.attempt
            openOnce = initial.active
            // A newer watch event can precede the start reply. Recheck before opening a browser.
            val latest = if (initial.active) api.state() else initial
            if (cancelRequested && latest.active && initial.attempt == latest.attempt) {
                openOnce = false
                adopt(api.cancel(latest))
            } else {
                adopt(latest, directStart = latest === initial)
                if (!latest.active && !latest.signedIn && latest.phase == null) message = s.stateSignInIncomplete
            }
        }
    }

    fun openPlatform(url: String?) {
        if (url == null || !host.live() || !resumed) return
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
            returning = true
        } catch (_: Exception) {
            message = s.engineAccountBrowserFailed
        }
    }

    val status = view
    fun authorize() {
        if (status !== view || status?.active != true) return
        val url = status.authorize ?: return
        if ((status.expires ?: Long.MAX_VALUE) <= System.currentTimeMillis()) {
            message = s.stateAuthorizationExpired
            return
        }
        val uri = Uri.parse(url)
        openPlatform(if (uri.getQueryParameter("theme") != null) url else
            uri.buildUpon().appendQueryParameter("theme", if (dark) "dark" else "light").build().toString())
    }

    DisposableEffect(host) { onDispose { host.retire() } }
    LifecycleResumeEffect(host) {
        resumed = true
        if (returning) {
            returning = false
            refresh()
        }
        onPauseOrDispose { resumed = false }
    }
    // Relocalizing the page must not create another watch or detach a pending browser attempt.
    LaunchedEffect(host, menu) {
        if (!api.supported) return@LaunchedEffect
        if (menu != null) {
            watching = true
            var initial = true
            try {
                snapshotFlow { menu.snapshot }.filterNotNull().collect { next ->
                    adopt(next, initial = initial)
                    initial = false
                }
            } finally { watching = false }
            return@LaunchedEffect
        }
        refresh()
        while (host.live() && host.allows("account/watch")) {
            try {
                api.watch {
                    watching = true
                    adopt(it)
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
            }
            if (!host.live() || !watching) break
            watching = false
            // A lost subscription invalidates consent, even for a replacement with the same ID.
            check = null
            openOnce = false
            owned = null
            view = null
            operation?.cancelAndJoin()
            refresh()
            delay(2_000)
        }
    }
    LaunchedEffect(status) {
        if (status?.signedIn != true) return@LaunchedEffect
        try {
            coroutineScope {
                if (shared == null) launch {
                    // A manual refresh also updates the menu, but a credential switch
                    // while this request was in flight must win over the old reply.
                    val identity = menu?.identity
                    val refreshed = api.profile()
                    if (view === status) {
                        profile = refreshed
                        if (menu != null && identity != null) menu.publish(identity, refreshed)
                    }
                }
                launch { wallets = api.balance() }
            }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            message = s.engineSettingsHostChanged
        } finally { fetching = false }
    }
    LaunchedEffect(status?.attempt, status?.active, status?.expires) {
        if (status?.active != true) return@LaunchedEffect
        val now = System.currentTimeMillis()
        val deadline = (status.expires ?: now + 660_000L).coerceIn(now, now + 660_000L) + 15_000L
        while (host.live() && view?.active == true && status.attempt == view?.attempt) {
            delay(2_000)
            if (System.currentTimeMillis() >= deadline) {
                openOnce = false
                if (!busy && owned == status.attempt) action(s.stateSignInTimeout) {
                    val latest = api.state()
                    if (latest.active && latest.attempt == owned) {
                        adopt(api.cancel(latest))
                        if (view?.signedIn != true) message = s.stateSignInTimeout
                    } else adopt(latest)
                }
                break
            }
            if (!watching && resumed && !busy) refresh()
        }
    }
    LaunchedEffect(status, openOnce, resumed, busy) {
        if (openOnce && resumed && !busy && status?.phase == "waiting-browser" && status.attempt == owned) {
            openOnce = false
            authorize()
        }
    }

    DshSettingsScaffold(
        title = s.engineAccountTitle, onNavigateBack = onBack, backContentDescription = s.commonBack,
        actions = {
            TextButton(onClick = ::refresh, enabled = api.supported && ready,
                modifier = Modifier.testTag("account-refresh")) { Text(s.engineAccountRefresh) }
        },
        modifier = Modifier.testTag("account-screen"),
    ) {
        if (!host.live()) {
            item { Text(s.engineSettingsHostChanged, Modifier.padding(16.dp)) }
            return@DshSettingsScaffold
        }
        if (busy || status?.signedIn == true && loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        message?.let { item { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) } }
        when {
            !api.supported -> item { Text(s.engineAccountUnsupported, Modifier.padding(16.dp)) }
            starting || status?.active == true -> item {
                val waiting = status?.phase == "waiting-browser"
                DshSettingsSection {
                    DshSettingsRow(
                        when {
                            waiting -> s.engineAccountFinishInBrowser
                            starting || status?.phase == "initializing" -> s.engineAccountPreparingSignIn
                            else -> s.engineAccountFinishingSignIn
                        },
                        subtitle = if (waiting) s.engineAccountReturnToDsh else s.engineAccountAwaitingResult,
                    )
                    if (waiting) DshSettingsRow(s.engineAccountReopenSignIn, enabled = ready && status?.authorize != null,
                        subtitle = if (status?.authorize == null) s.engineAccountBrowserFailed else null,
                        onClick = ::authorize, modifier = Modifier.testTag("account-reopen"))
                    DshSettingsRow(s.engineAccountCancelSignIn, enabled = starting && !cancelRequested || ready,
                        modifier = Modifier.testTag("account-cancel"), onClick = {
                            openOnce = false
                            if (starting) cancelRequested = true
                            else if (status != null && view === status) action(s.stateSignInInterrupted) {
                                adopt(api.cancel(status))
                            }
                        })
                }
            }
            status?.signedIn == true -> {
                item {
                    val name = displayed?.name ?: displayed?.contact ?: s.engineAccountDeepSeek
                    DshSettingsSection {
                        DshSettingsRow(name, subtitle = if (!loading && displayed == null) s.engineAccountProfileUnavailable
                            else displayed?.contact?.takeUnless { it == name } ?: s.commonSignedIn,
                            leading = { AccountAvatar(displayed, DshSettingsMetrics.iconSlot.value.toInt()) },
                            modifier = Modifier.testTag("account-profile"))
                    }
                }
                item {
                    DshSettingsSection(title = s.engineAccountBalance, footer = s.engineAccountBalanceHint) {
                        val amounts = wallets
                        if (amounts != null) {
                            for ((title, lines) in listOf(s.engineAccountToppedUpBalance to amounts.recharge,
                                s.engineAccountGrantedBalance to amounts.bonus)) {
                                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                    Text(title, style = MaterialTheme.typography.bodySmall)
                                    for (line in lines) Text(line, style = MaterialTheme.typography.titleLarge)
                                }
                            }
                        } else if (!loading) DshSettingsRow(s.commonRetry, subtitle = s.engineAccountBalanceUnavailable,
                            enabled = ready, onClick = ::refresh)
                        DshSettingsRow(s.engineAccountUsageDetails, enabled = ready && status.usage != null,
                            onClick = { if (view === status) openPlatform(status.usage) }, modifier = Modifier.testTag("account-usage"))
                        DshSettingsRow(s.engineAccountTopUp, enabled = ready && status.topUp != null,
                            onClick = { if (view === status) openPlatform(status.topUp) }, modifier = Modifier.testTag("account-top-up"))
                    }
                }
                item {
                    DshSettingsSection {
                        DshSettingsRow(s.commonSignOut, enabled = ready && !loading && host.allows("account/signOut"),
                            danger = true, modifier = Modifier.testTag("account-sign-out"), onClick = {
                                action(s.engineAccountSignOutFailed) {
                                    val running = api.running()
                                    if (view === status) check = SignOutCheck(status, displayed?.id, running)
                                }
                            })
                    }
                }
            }
            status != null -> item {
                DshSettingsSection(title = s.engineAccountDeepSeek, footer = s.engineAccountNoKeyNeeded) {
                    DshSettingsRow(s.engineAccountBrowserFact, subtitle = s.engineAccountCredentialsFact)
                    DshSettingsRow(s.engineAccountUsageFact)
                    Button(onClick = ::start, enabled = ready && host.allows("account/startSignIn"),
                        modifier = Modifier.padding(16.dp).fillMaxWidth().testTag("account-sign-in")) {
                        Text(s.engineAccountSignInDeepSeek)
                    }
                }
            }
            !busy -> item { TextButton(onClick = ::refresh) { Text(s.commonRetry) } }
        }
        item {
            DshSettingsSection {
                DshSettingsRow(s.searchApiKey, subtitle = s.engineProvidersTitle, enabled = ready,
                    onClick = onProviders, modifier = Modifier.testTag("account-providers"))
                BalanceSettingsLine(s)
            }
        }
    }
    val request = check
    if (request != null && request.view === view && ready) {
        DshConfirmDialog(s.engineAccountSignOutTitle, when (request.running) {
            true -> s.engineAccountSignOutBusy
            false -> s.engineAccountSignOutBody
            null -> s.engineAccountSignOutUnknown
        }, s.commonSignOut, s.commonCancel, onConfirm = {
            if (check === request) action(s.engineAccountSignOutFailed) {
                check = null
                adopt(api.signOut(request.profileId, request.running) { request.view === view })
            }
        }, onDismiss = { check = null }, destructive = true)
    }
    Unit
}
