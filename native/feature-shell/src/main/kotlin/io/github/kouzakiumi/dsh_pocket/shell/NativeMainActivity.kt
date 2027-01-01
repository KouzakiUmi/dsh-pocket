package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.design.*
import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatPreferences
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsValueRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.design.LocalFeatureTileStyle
import io.github.kouzakiumi.dsh_pocket.core.design.FontConfig
import io.github.kouzakiumi.dsh_pocket.core.design.MonoFontChoice
import io.github.kouzakiumi.dsh_pocket.core.design.UiFontChoice
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShare
import io.github.kouzakiumi.dsh_pocket.settings.FixedPageBackdrops
import io.github.kouzakiumi.dsh_pocket.settings.LaunchScreenOverlay
import io.github.kouzakiumi.dsh_pocket.settings.QuickPanelPreferences
import io.github.kouzakiumi.dsh_pocket.settings.ThemeWindowBars
import io.github.kouzakiumi.dsh_pocket.settings.share.ShareScreen
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.AppearancePrefs
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.ThemeModePreference as Mode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

internal fun android.content.Context.nativeLauncher(): Class<out NativeMainActivity> =
    (applicationContext as? StandaloneChatHost)?.launcher ?: NativeMainActivity::class.java

/** Shared by the standalone application, the smoke harness and Pocket's private debug preview. */
open class NativeMainActivity : ComponentActivity() {
    protected open val engineSettings: EngineSettingsHost?
        get() = (application as? StandaloneChatHost)?.managedEngine
    private val shell by viewModels<ShellModel>()

    // Clear extras before ComponentActivity constructs default ViewModel arguments. Even an
    // explicit launch cannot supply navigation state, credentials, a session ID or a draft.
    private fun sanitized(source: Intent?): Intent = Intent(this, javaClass).apply {
        when (source?.action) {
            Intent.ACTION_MAIN -> {
                action = Intent.ACTION_MAIN
                if (source.hasCategory(Intent.CATEGORY_LAUNCHER)) addCategory(Intent.CATEGORY_LAUNCHER)
            }
            ShellNotificationPublisherPolicy.RESUME_ACTION -> action = ShellNotificationPublisherPolicy.RESUME_ACTION
        }
        flags = (source?.flags ?: 0) and ShellNotificationPublisherPolicy.RESUME_INTENT_FLAGS
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val source = intent
        setIntent(sanitized(source))
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && source != null) shell.receive(source)
        enableEdgeToEdge()
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        setContent {
            ShellFeedback(shell) { NativeShell(window, engine = engineSettings, model = shell) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        // This is a one-time delivery. Keep the task's original, sanitized launch identity
        // so returning from a notification or a share never changes its recreation request.
        super.onNewIntent(sanitized(intent))
        shell.receive(intent)
    }
}

@Serializable internal object Home
@Serializable internal object Appearance
@Serializable internal object Conversations
@Serializable internal data class EnginePage(val focus: String? = null)
@Serializable internal object SharePreview
@Serializable internal data class ConnectedPreferences(val destination: ShellPage, val focus: String? = null)
@Serializable internal data class PreferencesPage(val destination: ShellPage, val focus: String? = null)

private fun Mode.label(strings: L10n) = when (this) {
    Mode.SYSTEM -> strings.commonFollowSystem
    Mode.LIGHT -> strings.commonLight
    Mode.DARK -> strings.commonDark
}

internal class ShellSaveRetry {
    @Volatile private var pending: Pair<Boolean, () -> Boolean>? = null
    fun clear() { pending = null }
    fun record(publishColor: Boolean, write: () -> Boolean) { pending = publishColor to write }
    fun take(): Pair<Boolean, () -> Boolean>? = pending
}

// A preview may survive recreation, but must never overwrite Pocket's settings.
internal class ShellModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    val inbox = ShellInbox()
    val hostUi = HostUiPreferences(app, viewModelScope)

    fun receive(source: Intent) {
        val app = getApplication<Application>()
        sessionPublisher?.consumeTap(source)
        if (app is StandaloneChatHost) inbox.receive(app, source, viewModelScope)
    }
    val localGit = (app as? StandaloneChatHost)?.localGit
    val device = (app as? StandaloneChatHost)?.deviceSettings
    val launcherIcons = (app as? StandaloneChatHost)?.launcherIcons
    private val store = FlutterSharedPrefsStore(app)
    val visits = VisitJournal(store)
    val quickPanel = QuickPanelPreferences(store, viewModelScope)
    val updates = PocketUpdates(app, store, viewModelScope)
    private val prefs = AppearancePrefs(store)
    private val choices = ShellPreferences(store, device)
    private val themes by lazy { LocalThemeLibrary(getApplication<Application>().filesDir) }

    private fun snapshot(publishColor: Boolean = false): ShellConfiguration {
        var appearance = prefs.snapshot()
        val pack = themes.selected(appearance.themePackId)
        val accent = shellAccent(getApplication<Application>(), appearance, pack)
        if (publishColor) {
            // Only a committed appearance change updates the notification accent.
            val color = accent.seed.toArgb().toLong() and 0xffffffffL
            if (color != appearance.notifyColor) {
                check(prefs.setNotifyColor(color))
                appearance = appearance.copy(notifyColor = color)
            }
        }
        return ShellConfiguration(appearance, choices.read(), accent, pack)
    }
    private val load = MutableStateFlow<Result<ShellConfiguration>?>(null)
    val configuration = load.asStateFlow()
    val overrideMode = saved.getStateFlow<String?>("preview", null)

    private val writing = MutableStateFlow(false)
    private val failed = MutableStateFlow(false)
    private val lastWrite = ShellSaveRetry()
    val saving = writing.asStateFlow()
    val saveFailed = failed.asStateFlow()

    // Clear the previous process's request and turn notifications on a fresh launch even if
    // the user stays on Home or sign-in fails. Rotation retains this Activity's ViewModel.
    val sessionPublisher = if (app is StandaloneChatHost) {
        ShellNotificationPublisher(app).also { it.clear() }
    } else null

    init { reload() }

    fun installedThemes() = themes.installed()

    val localThemes get() = themes

    fun discardTheme(work: LocalThemeLibrary.Stage) {
        viewModelScope.launch(Dispatchers.IO) { work.close() }
    }

    /** Keep the appearance snapshot, preference and installed files in the same transaction. */
    suspend fun editThemes(edit: LocalThemeLibrary.(active: String?, choose: (String?) -> Boolean) -> Unit) {
        check(getApplication<Application>() is StandaloneChatHost && writing.compareAndSet(false, true))
        lastWrite.clear()
        failed.value = false
        try {
            kotlinx.coroutines.withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                val before = prefs.snapshot().themePackId
                edit(themes, before) { id ->
                    try {
                        check(prefs.setThemePack(id))
                        val next = snapshot(publishColor = true)
                        check(next.pack?.id == id)
                        load.value = Result.success(next)
                        true
                    } catch (error: Exception) {
                        prefs.setThemePack(before)
                        throw error
                    }
                }
            }
        } finally { writing.value = false }
    }

    fun save(write: AppearancePrefs.() -> Boolean) = persist(publishColor = true) { prefs.write() }

    fun change(write: ShellPreferences.() -> Boolean) = persist { choices.write() }

    fun retrySave() {
        val action = lastWrite.take() ?: return
        persist(publishColor = action.first, write = action.second)
    }

    private fun persist(publishColor: Boolean = false, write: () -> Boolean) {
        if (getApplication<Application>() !is StandaloneChatHost || !writing.compareAndSet(false, true)) return
        lastWrite.clear()
        failed.value = false
        viewModelScope.launch(Dispatchers.IO) {
            try {
                check(write())
                load.value = Result.success(snapshot(publishColor))
            } catch (_: Exception) {
                lastWrite.record(publishColor, write)
                failed.value = true
            } finally {
                writing.value = false
            }
        }
    }

    fun reload() {
        load.value = null
        viewModelScope.launch(Dispatchers.IO) {
            load.value = runCatching { snapshot() }
        }
    }

    fun applyMode(mode: Mode) {
        if (hostUi.active.themeMode != null || saving.value) return
        saved["preview"] = null as String?
        save { setThemeMode(mode) }
    }

    fun preview(mode: Mode) {
        saved["preview"] = mode.wireValue
    }

    fun clearPreview() {
        saved["preview"] = null as String?
    }

    override fun onCleared() = updates.cancel()
}

@Composable
private fun NativeShell(window: android.view.Window, engine: EngineSettingsHost?, model: ShellModel) {
    RecordVisits(model.visits)
    val result by model.configuration.collectAsStateWithLifecycle()
    val overrideMode by model.overrideMode.collectAsStateWithLifecycle()
    val config = result?.getOrNull()
    val settings = config?.appearance
    val locales = LocalConfiguration.current.locales
    val strings = L10n.of(L10nLocale.resolve(settings?.language?.wireValue, List(locales.size()) { locales[it].language }))
    val systemDark = isSystemInDarkTheme()
    if (settings == null) {
        DshTheme(darkTheme = systemDark) {
            ThemeWindowBars(window)
            DshSettingsScaffold(title = strings.commonSettings) {
                item {
                    DshSettingsSection {
                        if (result == null) {
                            androidx.compose.material3.LinearProgressIndicator()
                        } else {
                            DshSettingsRow(title = strings.commonRetry, subtitle = strings.engineSettingsReadFailed,
                                onClick = model::reload, showChevron = false)
                        }
                    }
                }
            }
        }
        return
    }
    model.localGit?.Observe()
    val ui = model.hostUi.active
    val mode = (overrideMode ?: ui.themeMode)?.let { Mode.parse(it) } ?: settings.themeMode
    val options = config.options
    LaunchedEffect(model.device, options.alerts.liveEnabled) {
        model.device?.liveEnabled(options.alerts.liveEnabled)
    }
    val dark = mode == Mode.DARK || (mode == Mode.SYSTEM && systemDark)
    val pack = config.pack
    DshTheme(
        darkTheme = dark,
        blurEnabled = options.blur,
        accent = ui.accent?.let { hostAccent(it) } ?: config.accent,
        themePack = pack,
        fontConfig = FontConfig(
            UiFontChoice.fromPref(settings.uiFont.wireValue),
            MonoFontChoice.fromPref(settings.monoFont.wireValue),
        ),
    ) {
        ThemeWindowBars(window)
        val nav = rememberNavController()
        val standalone = model.getApplication<Application>() is StandaloneChatHost
        if (standalone) ShellRefreshRate(options.refresh)
        if (standalone) LaunchedEffect(strings) {
            ShellShortcuts.prepare(model.getApplication<Application>(), strings)
        }
        fun showChat() {
            if (nav.currentDestination?.hasRoute<Conversations>() == true) return
            if (!nav.popBackStack<Conversations>(inclusive = false)) {
                nav.navigate(Conversations) { launchSingleTop = true }
            }
        }
        val managed = standalone && engine is ManagedEngineHost
        var lastWeb by rememberSaveable { mutableStateOf(options.webHome) }
        LaunchedEffect(options.webHome) {
            if (managed && lastWeb != options.webHome) showChat()
            lastWeb = options.webHome
        }
        var editor by rememberSaveable { mutableStateOf<ShellPage?>(null) }
        fun openPage(page: ShellPage, focus: String? = null) {
            when {
                page == ShellPage.ChatTextSize || page == ShellPage.Language -> editor = page
                page == ShellPage.Theme -> if (managed) {
                    nav.navigate(PreferencesPage(ShellPage.Appearance)) { launchSingleTop = true }
                } else {
                    nav.navigate(Appearance) { launchSingleTop = true }
                }
                page == ShellPage.Settings -> nav.navigate(Home) { launchSingleTop = true }
                page == ShellPage.Engine && engine != null -> nav.navigate(EnginePage(focus)) { launchSingleTop = true }
                page == ShellPage.SharedLinks -> model.inbox.offer(ShellEntry.Share(hostedOnly = true))
                page in devicePages -> {
                    // A search result and its parent share the PreferencesPage route. SingleTop
                    // would replace the search entry, losing the query and scroll position.
                    val current = nav.currentBackStackEntry
                    if (current?.destination?.hasRoute<PreferencesPage>() != true ||
                        current?.toRoute<PreferencesPage>()?.destination != page
                    ) nav.navigate(PreferencesPage(page))
                }
                // A settings row is a child of the current menu. Sending it to the
                // deep-link inbox would pop all the way to Conversations first.
                page.menuRoute() != null &&
                    nav.currentDestination?.hasRoute<Conversations>() != true &&
                    (page.availableBeforeLogin || runCatching { nav.getBackStackEntry<Conversations>() }.isSuccess) -> {
                    nav.navigate(ConnectedPreferences(page, focus))
                }
                else -> {
                    // A cold remote picker still goes through the first-run notices and
                    // uses the real login owner. Cancel it back to the original search.
                    val fromSettings = page == ShellPage.Remote &&
                        nav.currentDestination?.hasRoute<PreferencesPage>() == true
                    model.inbox.offer(ShellEntry.Page(page, fromSettings = fromSettings, focus = focus))
                    showChat()
                }
            }
        }
        val guide = remember(model, strings, managed, options.webHome) {
            if (!managed || options.webHome) null else AskGuide { topic, query ->
                val question = query?.trim()?.takeIf(String::isNotEmpty) ?: topic.question(strings)
                if (model.inbox.current == null) model.inbox.offer(ShellEntry.Guide(topic, question))
            }
        }
        val motion = remember(options.animations, options.chat.motion.fluid) {
            ShellPageMotion(options.animations, options.chat.motion.fluid)
        }
        val backdropOverlay: (@Composable () -> Unit)? = if (hasThemeBackdrop()) {
            { ThemePackBackdrop(reducedMotion = !options.animations, lightweight = options.lightweight) }
        } else null
        CompositionLocalProvider(LocalAskGuide provides guide, LocalFeatureTileStyle provides options.tiles,
            LocalPageMotion provides motion) {
        FixedPageBackdrops(!options.animations, options.lightweight, backdropOverlay) {
        HostUiBox(ui, model.hostUi.restored) {
            SettingsMenuScope(nav, model, engine.takeIf { managed }, strings) {
            NavHost(navController = nav, startDestination = if (managed) Conversations else Home,
                enterTransition = { motion.enter(pop = false) },
                exitTransition = { motion.exit(pop = false) },
                popEnterTransition = { motion.enter(pop = true) },
                popExitTransition = { motion.exit(pop = true) },
            ) {
                composable<Home> { entry ->
                    fun leave() {
                        if (nav.currentBackStackEntry !== entry) return
                        if (nav.previousBackStackEntry != null) {
                            nav.popBackStack()
                        } else if (standalone) {
                            // An unmanaged launch starts at settings. Replace that sole entry so
                            // Back from the login or chat cannot cycle straight back into settings.
                            nav.navigate(Conversations) { popUpTo<Home> { inclusive = true } }
                        }
                    }
                    // Let NavHost handle normal pops (including predictive back). It has no
                    // callback for a single entry, and the private preview has no chat host.
                    val current by nav.currentBackStackEntryAsState()
                    BackHandler(enabled = standalone && current === entry && nav.previousBackStackEntry == null) {
                        leave()
                    }
                    if (managed) {
                        val owner = remember(entry) { runCatching { nav.getBackStackEntry<Conversations>() }.getOrNull() }
                        val host = if (owner != null) viewModel<ChatHostModel>(viewModelStoreOwner = owner) else null
                        SettingsHome(
                            strings, model, config, mode.label(strings),
                            remote = host?.remoteHost == true, host = host,
                            navigate = { if (nav.currentBackStackEntry === entry) openPage(it) },
                            back = ::leave,
                        )
                        return@composable
                    }
                    // The preview and smoke applications have no managed login. Keep their
                    // direct chat and theme controls available before any host is connected.
                    DshSettingsScaffold(
                        title = strings.commonSettings,
                        modifier = Modifier.testTag("settings-home"),
                        onNavigateBack = if (standalone) ::leave else null,
                        backContentDescription = strings.commonBack,
                    ) {
                        item {
                            DshSettingsSection {
                                DshSettingsValueRow(
                                    title = strings.shellThemeMode,
                                    value = mode.label(strings),
                                    modifier = Modifier.testTag("theme-mode"),
                                    onClick = { nav.navigate(Appearance) { launchSingleTop = true } },
                                )
                                if (engine != null) DshSettingsRow(
                                    title = strings.phoneEngineTitle, modifier = Modifier.testTag("open-engine"),
                                    onClick = { nav.navigate(EnginePage()) { launchSingleTop = true } },
                                )
                                if (standalone) DshSettingsRow(
                                    title = strings.shellChatList,
                                    modifier = Modifier.testTag("open-chats"),
                                    onClick = ::showChat,
                                )
                                if (standalone) DshSettingsRow(
                                    strings.searchSettingsHint, Modifier.testTag("settings-search"),
                                    onClick = { openPage(ShellPage.Search) },
                                )
                            }
                        }
                        if (standalone) item {
                            DshSettingsSection(title = strings.hubSettingsAppearance) {
                                AppearanceChoices(model, settings, pack, strings)
                                DshSettingsRow(strings.wallpaperTitle, onClick = { openPage(ShellPage.Wallpaper) })
                                DshSettingsRow(strings.launchScreenTitle, onClick = { openPage(ShellPage.LaunchScreen) })
                            if (model.launcherIcons != null) DshSettingsRow(strings.pluginsAppIcon,
                                onClick = { openPage(ShellPage.Launcher) })
                            }
                        }
                        if (standalone) item { DeviceSettingsLinks(strings, model.device, options.simple, ::openPage) }
                    }
                }
                composable<PreferencesPage> { entry ->
                    val page = entry.toRoute<PreferencesPage>()
                    val destination = page.destination
                    fun go(page: ShellPage) {
                        if (nav.currentBackStackEntry === entry) openPage(page)
                    }
                    fun leave() {
                        if (nav.currentBackStackEntry === entry) nav.popBackStack()
                    }
                    if (standalone && destination == ShellPage.Community) {
                        if (options.simple) LaunchedEffect(entry) { leave() }
                        else CommunityPage(
                            strings, back = ::leave, forum = { go(ShellPage.Forum) },
                            onOpen = { request ->
                                if (nav.currentBackStackEntry !== entry || model.inbox.current != null ||
                                    model.inbox.offer(request) == null
                                ) false else {
                                    showChat()
                                    true
                                }
                            },
                        )
                    } else if (standalone && destination == ShellPage.Appearance) {
                        CompositionLocalProvider(LocalSettingFocus provides rememberSettingFocus(page.focus)) {
                            SettingsAppearance(strings, model, config, mode, ::go, ::leave)
                        }
                    } else if (standalone && destination == ShellPage.Search) {
                        SettingsSearch(
                            strings, model, options.recentSearches,
                            SettingsAvailability(engine != null, model.device != null, model.launcherIcons != null, options.simple),
                            navigate = ::go,
                            openSetting = { target, focus ->
                                if (nav.currentBackStackEntry === entry) {
                                    if (target == ShellPage.Remote || target == ShellPage.Engine) openPage(target, focus)
                                    else nav.navigate(PreferencesPage(target, focus))
                                }
                            },
                            back = ::leave,
                        )
                    } else if (standalone && destination in devicePages) {
                        CompositionLocalProvider(LocalSettingFocus provides rememberSettingFocus(page.focus)) {
                            val chat = if (managed && destination in setOf(ShellPage.Diagnostics, ShellPage.Interface,
                                ShellPage.Privacy)) remember(entry) {
                                runCatching { nav.getBackStackEntry<Conversations>() }.getOrNull()
                            } else null
                            DeviceSettingsPage(destination, strings, model, options, engine != null, ::go, ::leave,
                                settingsChat = if (chat != null) viewModel<ChatHostModel>(viewModelStoreOwner = chat) else null,
                                returnHome = { if (nav.currentBackStackEntry === entry) showChat() })
                        }
                    }
                }
                composable<SharePreview> { route ->
                    // The payload never enters the back stack. Process recreation cannot reopen a file or a key.
                    val request = remember(route) { model.inbox.current }
                    val share = request?.entry as? ShellEntry.Share
                    val previous = remember(route) {
                        if (share?.profileOnly == true && managed) {
                            runCatching { nav.getBackStackEntry<Conversations>() }.getOrNull()
                        } else nav.previousBackStackEntry
                    }
                    val host = if (previous?.destination?.hasRoute<Conversations>() == true)
                        viewModel<ChatHostModel>(viewModelStoreOwner = previous) else null
                    fun close() {
                        if (nav.currentBackStackEntry !== route) return
                        if (request != null && share != null) model.inbox.finish(request)
                        nav.popBackStack()
                    }
                    BackHandler { close() }
                    if (request == null || share == null) {
                        LaunchedEffect(route) { close() }
                    } else {
                        val chat = share.conversation
                        val carrier = remember(route) { host?.carrier }
                        val selected = remember(route) { host?.selection }
                        val profileCarrier = remember(route) {
                            carrier?.takeIf { host != null && host.owns(it) && !host.agentOnly &&
                                !host.safeMode && host.status != ChatHomeStatus.SignInRequired }
                        }
                        fun current() = model.inbox.current === request &&
                            (!share.profileOnly || profileCarrier != null && profileCarrier === share.source) &&
                            (carrier == null ||
                            (host?.owns(carrier) == true && host.selection === selected)) &&
                            (profileCarrier == null || host != null && !host.safeMode && !host.agentOnly &&
                                host.status != ChatHomeStatus.SignInRequired) &&
                            (chat == null || (carrier != null && chat === selected &&
                                host?.status != ChatHomeStatus.SignInRequired)) &&
                            (share.sessionId == null || (share.source != null && share.source === carrier &&
                                host != null && !host.agentOnly && host.status != ChatHomeStatus.SignInRequired &&
                                (chat == null || chat.id == share.sessionId)))
                        val frame = remember(route) { chat?.session?.state?.value }
                        val profile = remember(route) {
                            if (profileCarrier != null && host?.managedLocal == true && !host.safeMode)
                                (model.getApplication<Application>() as? StandaloneChatHost)?.personalization() else null
                        }
                        if (!current()) EntryProblem(strings.stateLinkOpenFailed, strings, ::close)
                        else strings.ShareScreen(
                            ::close, frame?.items.orEmpty(), frame?.title.orEmpty(), share.link, share.file,
                            session = chat?.session, replyKey = share.replyKey,
                            sourceCarrier = if (chat == null) share.source else null,
                            sourceSession = if (chat == null) share.sessionId else null,
                            publish = { document, mime ->
                                model.getApplication<Application>().publishDownload(document, mime, ::current)
                            },
                            personalization = profile,
                            profileCarrier = profileCarrier,
                            gist = profileCarrier?.let { host?.gistSession(it) },
                            hostedOnly = share.hostedOnly, profileOnly = share.profileOnly, current = ::current, onContinue = { text, attachment ->
                                if (current() && nav.currentBackStackEntry === route) {
                                    // A replay always becomes a new editable draft. The existing chat
                                    // and its draft stay intact, and the Markdown never leaves memory.
                                    request.entry = ShellEntry.Compose(
                                        IncomingShare(text, emptyList(), 0), replay = attachment,
                                    )
                                    request.routed = false
                                    nav.popBackStack()
                                }
                            },
                        )
                    }
                }
                composable<EnginePage> { entry ->
                    val route = entry.toRoute<EnginePage>()
                    val chat = if (managed) remember(entry) {
                        runCatching { nav.getBackStackEntry<Conversations>() }.getOrNull()
                    } else null
                    if (engine != null) CompositionLocalProvider(
                        LocalSettingFocus provides rememberSettingFocus(route.focus),
                        LocalChatPreferences provides options.chat,
                    ) {
                        EngineStatus(engine, strings,
                            sessionOwner = if (chat != null) viewModel<ChatHostModel>(viewModelStoreOwner = chat) else null,
                            onReset = ::showChat,
                            onRepairDraft = if (options.webHome || model.inbox.current != null) null else ({ draft ->
                                if (model.inbox.current == null) model.inbox.offer(draft)
                            }),
                            onDiagnostics = if (model.device != null) ({ openPage(ShellPage.Diagnostics) }) else null,
                        ) { if (nav.currentBackStackEntry === entry) nav.popBackStack() }
                    }
                }
                composable<ConnectedPreferences> { entry ->
                    val target = entry.toRoute<ConnectedPreferences>()
                    val page = target.destination
                    val owner = remember(entry) {
                        // The standalone hub can open local voice and phone pages before
                        // Conversations exists. Keep their state scoped to this menu visit.
                        runCatching { nav.getBackStackEntry<Conversations>() }.getOrNull()
                            ?: entry.takeIf { page.availableBeforeLogin }
                    }
                    fun leave() {
                        if (nav.currentBackStackEntry === entry) nav.popBackStack()
                    }
                    if (owner == null || !standalone) {
                        LaunchedEffect(entry) { leave() }
                        return@composable
                    }
                    val chat = viewModel<ChatHostModel>(viewModelStoreOwner = owner)
                    val source = remember(entry) { chat.carrier }
                    if (source !== chat.carrier) {
                        // An accepted host switch must retire the old editor, including any nested routes.
                        LaunchedEffect(entry) { if (nav.currentBackStackEntry === entry) showChat() }
                        return@composable
                    }
                    // Clearing a temporary pre-login model must not cancel unrelated
                    // shares or deep links queued for the activity while this page is open.
                    val inbox = if (owner === entry) remember(entry) { ShellInbox() } else model.inbox
                    CompositionLocalProvider(LocalChatPreferences provides options.chat) {
                        NativeConversations(
                            strings, checkNotNull(model.sessionPublisher), inbox,
                            options = options, shell = model, config = config,
                            onVisualReplies = { value -> model.change { set(SwitchKey.VisualReplies, value) } },
                            onSimple = { value -> model.change { simple(value) } },
                            onSetupPage = ::openPage, quickPanel = model.quickPanel,
                            onSettingsSearch = { openPage(ShellPage.Search) },
                            onEngine = { openPage(ShellPage.Engine) },
                            onSettings = { openPage(ShellPage.Settings) },
                            model = chat, menu = SettingsVisit(page, ::leave, ::showChat, target.focus),
                        )
                    }
                }
                composable<Conversations> { entry ->
                    if (standalone) CompositionLocalProvider(LocalChatPreferences provides options.chat) {
                        NativeConversations(
                            strings, checkNotNull(model.sessionPublisher), model.inbox,
                            options = options, shell = model, config = config,
                            onVisualReplies = { value -> model.change { set(SwitchKey.VisualReplies, value) } },
                            onSimple = { value -> model.change { simple(value) } },
                            onSetupPage = ::openPage,
                            onSettingsSearch = { openPage(ShellPage.Search) },
                            quickPanel = model.quickPanel,
                            onEngine = { openPage(ShellPage.Engine) },
                            onSettings = { openPage(ShellPage.Settings) },
                            onCloseRemoteMenu = {
                                if (nav.currentBackStackEntry === entry &&
                                    nav.previousBackStackEntry?.destination?.hasRoute<PreferencesPage>() == true
                                ) nav.popBackStack()
                            },
                        )
                    }
                }
                composable<Appearance> { entry ->
                    fun leave() {
                        model.clearPreview()
                        if (nav.currentBackStackEntry === entry) nav.popBackStack()
                    }
                    BackHandler { leave() }
                    DshSettingsScaffold(
                        title = strings.shellThemeMode,
                        onNavigateBack = ::leave,
                        backContentDescription = strings.commonBack,
                    ) {
                        item {
                            DshSettingsSection(modifier = Modifier.selectableGroup()) {
                                Mode.entries.forEach { option ->
                                    val selected = mode == option
                                    DshSettingsRow(
                                        title = option.label(strings),
                                        modifier = Modifier.testTag("mode-${option.wireValue}").selectable(
                                            selected = selected,
                                            role = Role.RadioButton,
                                            onClick = { model.preview(option) },
                                        ),
                                        trailing = { RadioButton(selected = selected, onClick = null) },
                                    )
                                }
                                if (standalone && mode != settings.themeMode) {
                                    DshSettingsRow(title = strings.commonSave, showChevron = false,
                                        modifier = Modifier.testTag("save-theme-mode"),
                                        onClick = { model.applyMode(mode) })
                                }
                                val appearanceSaving by model.saving.collectAsStateWithLifecycle()
                                if (model.saveFailed.collectAsStateWithLifecycle().value) {
                                    ShellSaveErrorBanner(strings, appearanceSaving, model::retrySave)
                                }
                            }
                        }
                    }
                }
            }
            }
            if (managed) LaunchScreenOverlay(strings, !options.animations, options.lightweight)
            if (standalone) editor?.let { target ->
                SettingsEditor(target, strings, model, config) { editor = null }
            }
        }
        }
        }
        val delivery = model.inbox.current
        val entry = delivery?.entry
        if (standalone && delivery != null) {
            if (entry == ShellEntry.Invalid) {
                EntryProblem(strings.stateLinkOpenFailed, strings) { model.inbox.finish(delivery) }
            } else LaunchedEffect(nav, delivery, entry) {
                if (model.inbox.current !== delivery || delivery.routed || entry == ShellEntry.Loading) return@LaunchedEffect
                editor = null
                val page = (entry as? ShellEntry.Page)?.page
                if (entry is ShellEntry.Page && page == ShellPage.About && entry.checkUpdates) model.updates.checkNow()
                if (options.simple && (entry is ShellEntry.Forum || page?.communityDestination == true)) {
                    delivery.entry = ShellEntry.Invalid
                    return@LaunchedEffect
                }
                if (entry is ShellEntry.Forum) {
                    delivery.routed = true
                    if (nav.currentDestination?.hasRoute<PreferencesPage>() != true ||
                        nav.currentBackStackEntry?.toRoute<PreferencesPage>()?.destination != ShellPage.Forum
                    ) openPage(ShellPage.Forum)
                    return@LaunchedEffect
                }
                if (entry is ShellEntry.Share || page == ShellPage.SharedLinks) {
                    if (entry !is ShellEntry.Share) delivery.entry = ShellEntry.Share(hostedOnly = true)
                    delivery.routed = true
                    nav.navigate(SharePreview) { launchSingleTop = true }
                    return@LaunchedEffect
                }
                if ((page == ShellPage.Diagnostics && model.device == null) ||
                    (page == ShellPage.Launcher && model.launcherIcons == null)) {
                    delivery.entry = ShellEntry.Invalid
                    return@LaunchedEffect
                }
                when (page) {
                    in devicePages -> openPage(checkNotNull(page))
                    ShellPage.Settings -> openPage(ShellPage.Settings)
                    ShellPage.Theme -> if (managed) {
                        nav.navigate(PreferencesPage(ShellPage.Appearance)) { launchSingleTop = true }
                    } else {
                        nav.navigate(Appearance) { launchSingleTop = true }
                    }
                    ShellPage.Engine -> if (engine != null) nav.navigate(EnginePage((entry as? ShellEntry.Page)?.focus)) { launchSingleTop = true }
                        else {
                            delivery.entry = ShellEntry.Invalid
                            return@LaunchedEffect
                        }
                    else -> {
                        showChat()
                        if (entry != ShellEntry.Resume) {
                            delivery.routed = true
                            return@LaunchedEffect
                        }
                    }
                }
                model.inbox.finish(delivery)
            }
        }
    }
}
