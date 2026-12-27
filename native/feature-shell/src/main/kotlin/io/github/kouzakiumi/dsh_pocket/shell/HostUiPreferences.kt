package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.DshAccent
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun hostAccent(value: String): DshAccent = if (value.startsWith("#")) {
    DshAccent.derive((0xff000000L or value.drop(1).toLong(16)).toInt())
} else DshAccent.preset(value)

private const val IGNORES = "ui_config.ignored"

internal class HostUiPreferences(private val app: Application, private val scope: CoroutineScope) {
    private val store = FlutterSharedPrefsStore(app)
    private val edit = Mutex()
    var active by mutableStateOf(HostUiConfig())
        private set
    var latest by mutableStateOf<HostUiConfig?>(null)
        private set
    private var owner: Any? = null
    private var good = false
    var restored by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    fun bind(login: Any?, host: String?) {
        if (owner === login && host.orEmpty() == active.host) return
        owner = login
        latest = null
        failed = false
        good = false
        restored = false
        active = HostUiConfig(host.orEmpty())
    }

    suspend fun restore(login: Any, host: String, strings: L10n) {
        try {
            loadCache(login, host, strings)
        } finally {
            currentCoroutineContext().ensureActive()
            if (login === owner && host == active.host) restored = true
        }
    }

    private suspend fun loadCache(login: Any, host: String, strings: L10n) {
        val parsed = withContext(Dispatchers.IO) {
            val raw = store.string("ui_config.cache.$host") ?: return@withContext null
            parseHostUiConfig(raw, host, store.string(IGNORES), strings)
        }
        if (login === owner && !good && parsed != null && !parsed.fatal) {
            good = true
            active = parsed
            latest = parsed
        }
    }

    suspend fun apply(login: Any, host: String, value: UiRead, local: LocalUiSource?, strings: L10n) = edit.withLock {
        if (login !== owner || value == UiRead.Unavailable) return@withLock
        val usingPrevious = good
        val parsed = withContext(Dispatchers.IO) {
            val cache = "ui_config.cache.$host"
            val ignored = store.string(IGNORES)
            val config = when (value) {
                is UiRead.Text -> parseHostUiConfig(value.value, host, ignored, strings)
                UiRead.Invalid, UiRead.TooLarge -> HostUiConfig(host, issues = listOf(HostUiIssue("", "fatal",
                    if (value == UiRead.TooLarge) strings.shellConfigFileTooLarge else strings.shellConfigNotTextFile)))
                else -> HostUiConfig(host)
            }
            currentCoroutineContext().ensureActive()
            if (!config.fatal) {
                if (value == UiRead.Missing) store.remove(cache)
                else if (value is UiRead.Text) {
                    if (store.string(cache) != value.value) store.putString(cache, value.value)
                    val pruned = config.updatedIgnores(ignored)
                    if (ignored != null && ignored != pruned) store.putString(IGNORES, pruned)
                }
            }
            if (value != UiRead.Missing) runCatching { local?.status(config, config.fatal && usingPrevious) }
            config
        }
        if (login === owner) {
            latest = parsed.takeUnless { value == UiRead.Missing }
            if (!parsed.fatal) {
                good = value != UiRead.Missing
                active = parsed
            }
        }
    }

    fun toggle(key: String) {
        val shown = active
        val login = owner ?: return
        if (key !in shown.entries) return
        scope.launch {
            edit.withLock {
                if (owner !== login || shown !== active) return@withLock
                val raw = withContext(Dispatchers.IO) {
                    runCatching {
                        val value = shown.updatedIgnores(store.string(IGNORES), key, key !in shown.ignored)
                        value.takeIf { store.putString(IGNORES, it) }
                    }.getOrNull()
                }
                if (owner !== login || shown !== active) return@withLock
                failed = raw == null
                if (raw != null) {
                    active = shown.withIgnores(raw)
                    if (latest?.fatal != true) latest = active
                }
            }
        }
    }

    fun local() = LocalUiSource(app.filesDir)
}

@Composable
internal fun ObserveHostUi(prefs: HostUiPreferences, model: ChatHostModel, strings: L10n) {
    val login = model.loginIdentity
    val carrier = model.carrier
    val local = model.managedLocal
    val host = model.pluginPreferenceHost.takeUnless { model.safeMode || model.agentOnly }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val session = model.selection?.session
    val home = if (session != null && !local) session.hostWork.collectAsState().value.userHome else null
    val id = if (local) null else remember(model.hostSessions) { uiSession(model.hostSessions) }
    SideEffect { prefs.bind(login, host) }
    LaunchedEffect(login, host, strings, id, home, lifecycle) {
        if (login == null || carrier == null || host == null) return@LaunchedEffect
        try { prefs.restore(login, host, strings) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* A bad cached entry must not prevent reading the file. */ }
        val source = if (local) withContext(Dispatchers.IO) { runCatching { prefs.local() }.getOrNull() } else null
        if (source == null && id == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val remote = if (source == null && id != null) RemoteUiSource(carrier, id, home) else null
            val refresh = flow {
                while (currentCoroutineContext().isActive) {
                    emit(Unit)
                    delay(60_000L)
                }
            }
            val events = if (source != null) merge(refresh, source.changes().catch { emit(Unit) }) else refresh
            var previous: UiRead? = null
            events.conflate().collect {
                if (previous != null && source != null) delay(300)
                if (!model.owns(carrier)) return@collect
                val read = try { withContext(Dispatchers.IO) { source?.read() ?: remote!!.read() } }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { UiRead.Unavailable }
                if (model.owns(carrier) && previous != read) {
                    try {
                        prefs.apply(login, host, read, source, strings)
                        previous = read
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { /* Retry at the next file event or resume. */ }
                }
            }
        }
    }
}

@Composable
internal fun HostUiBox(ui: HostUiConfig, restored: Boolean, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    CompositionLocalProvider(LocalHostUiConfig provides ui, LocalHostUiReady provides restored) {
        androidx.compose.foundation.layout.Box(content = content)
    }
}
