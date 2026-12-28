package io.github.kouzakiumi.dsh_pocket.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import java.net.URI
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal data class PluginPrompt(val title: String, val message: String?, val confirm: String) {
    val answer = CompletableDeferred<Boolean>()
}

internal data class PluginHandlers(
    val insert: (String) -> Unit, val command: (String) -> Unit, val open: (String) -> Unit,
)

internal fun ConversationPlugins?.effectPanel(
    pkg: String, effect: PluginEffect, fallback: ConversationPanelEntry?,
): ConversationPanelEntry? {
    val requested = effect.panel ?: return fallback
    return this?.let { catalog ->
        (catalog.panels + catalog.pluginPanels).firstOrNull { it.pkg == pkg && it.id == requested }
    }
}

/** Owned by one login, chat and locale. No callbacks survive a change of owner. */
internal class PluginRuntime(
    val host: PresetHost, val scope: PaneScope, val web: PluginWebHost, val strings: L10n,
    private val context: Context, private val panes: State<ConversationPlugins?>,
    private val handlers: State<PluginHandlers?>, activity: android.app.Activity?, jobs: CoroutineScope,
) {
    val stream = web.stream(scope.local, scope.locale)
    val files = PluginFiles(context.contentResolver, strings)
    val voice = PluginVoiceConsent(context, scope.preferenceHost)
    val media = PluginMediaRuntime(this, activity, jobs) { panes.value }
    var prompt by mutableStateOf<PluginPrompt?>(null)
    var openPanel by mutableStateOf<ConversationPanelEntry?>(null)
    private val notices = mutableMapOf<String, Long>()
    private val grants = mutableSetOf<String>()
    private val listeners = mutableMapOf<ConversationPanelEntry, MutableSet<(PluginEffect) -> Unit>>()

    fun observe(panel: ConversationPanelEntry, listen: (PluginEffect) -> Unit): () -> Unit {
        val set = listeners.getOrPut(panel) { mutableSetOf() }
        set.add(listen)
        return { if (set.remove(listen) && set.isEmpty()) listeners.remove(panel) }
    }

    fun notice(text: String) {
        if (host.live()) Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    fun open(pkg: String, id: String) {
        val catalog = panes.value ?: return
        if (!host.live()) return
        val panel = (catalog.panels + catalog.pluginPanels).firstOrNull { it.pkg == pkg && it.id == id }
            ?.let { if (scope.session.isBlank()) it.copy(sessionScoped = false) else it }
        if (panel == null) notice(strings.plugslotsIssueUnknownPage("panel:$id")) else openPanel = panel
    }

    private suspend fun ask(question: PluginPrompt): Boolean {
        if (prompt != null || !host.live()) return false
        prompt = question
        return try { question.answer.await() && host.live() }
        finally { if (prompt === question) prompt = null }
    }

    private suspend fun confirm(spec: PluginActionSpec, wants: Set<String>): Boolean {
        if (wants.isEmpty()) return true
        val id = scope.preferenceHost?.let { it + "|" + spec.pkg + "|" + wants.sorted().joinToString("+") }
        val prefs = FlutterSharedPrefsStore(context)
        val key = "native_plugins.wants"
        if (id != null && (id in grants || withContext(Dispatchers.IO) { id in prefs.stringList(key).orEmpty() })) return true
        val title = when {
            "message" in wants -> strings.plugslotsWantsMessage(spec.source)
            wants.size == 2 -> strings.plugslotsWantsBoth(spec.source)
            "draft" in wants -> strings.plugslotsWantsDraft(spec.source)
            else -> strings.plugslotsWantsClipboard(spec.source)
        }
        if (!ask(PluginPrompt(title, strings.plugslotsWantsWhen, strings.plugslotsAllow))) return false
        if (id != null) {
            grants.add(id)
            withContext(Dispatchers.IO) {
                if (host.live()) prefs.putStringList(key, (prefs.stringList(key).orEmpty() + id).distinct())
            }
        }
        return host.live()
    }

    private fun clipboard() = checkNotNull(context.getSystemService(ClipboardManager::class.java))

    suspend fun tap(spec: PluginActionSpec, draft: String?, message: String?, messageId: String?, turnId: String?) {
        fun current() = host.live() && panes.value?.actions?.contains(spec) == true
        if (!current() || !spec.tappable) return
        if (spec.panel != null) return open(spec.pkg, spec.panel)
        if (spec.effects.isNotEmpty()) {
            for (raw in spec.effects) {
                if (!current()) return
                val effect = raw.asPluginEffect(gesture = true, static = true) ?: continue
                apply(spec.pkg, effect, null)
            }
            return
        }
        val wants = if (message == null) spec.wants - "message" else spec.wants
        if (!confirm(spec, wants) || !current()) return
        val clip = if ("clipboard" in wants) clipboard().primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.text?.toString() else null
        if (!current()) return
        val target = if (spec.surface == "message.actions") pluginScope(scope.session, messageId, turnId)
            else pluginScope(scope.session)
        val call = PluginInvocation(spec.pkg, spec.id, spec.surface, target, scope.locale,
            context = pluginContext(spec.surface, wants, draft, clip, message))
        invoke(call, System.nanoTime(), null, ::current)
    }

    suspend fun invoke(
        call: PluginInvocation, tapped: Long?, panel: ConversationPanelEntry?, current: () -> Boolean,
    ) {
        fun fresh() = tapped != null && System.nanoTime() - tapped in 0L..3_000_000_000L
        var authorised = false
        var deferred = false
        val catalog = panes.value
        val foreground = media.foreground
        val response = stream.invoke(current) { connection ->
            authorised = fresh()
            val connected = stream.fileOwner(connection)
            val sameWelcome = stream.owner(connection)
            val result = web.pluginInvoke(scope.local, call.copy(stream = connection, gesture = authorised), current)
            authorised = authorised && fresh()
            deferred = result["pending"] != null
            val effects = result["effects"].pluginEffects()
            val job = currentCoroutineContext().job
            fun visible() = job.isActive && current() && catalog != null &&
                panes.value === catalog && catalog.revision == pluginSurfaceRevision.longValue &&
                (panel == null || (catalog.panels + catalog.pluginPanels).any { it.key == panel.key })
            for (raw in effects) {
                currentCoroutineContext().ensureActive()
                if (!current()) throw CancellationException()
                val effect = raw.asPluginEffect(authorised) ?: continue
                apply(call.pkg, effect, panel)
            }
            // Keep this exact socket subscribed throughout the OS picker, including when the
            // last UI observer stops in the background. A deferred or static action has no picker.
            if (connection != null && connected()) {
                val picks = effects.mapNotNull { it.pluginPick() }.distinctBy { it.request }
                fun owner() = connected() && visible() && catalog != null && call.pkg in catalog.filePlugins
                for ((index, pick) in picks.withIndex()) {
                    val answer = files.run(pick, ::owner, {
                        index == 0 && authorised && fresh() && result["pending"] == null && result.field("t") != "done"
                    }, transfer = { status, file ->
                        web.picked(scope.local, pick.request, connection, status, file) {
                            if (status == "error" || status == "cancelled") connected() && host.live() else owner()
                        }
                    }, notice = ::notice)
                    for (effect in answer?.get("effects").pluginEffects()) {
                        if (!owner()) break
                        effect.fileCallbackEffect()?.let { apply(call.pkg, it, panel) }
                    }
                }
            }
            val caps = catalog?.media?.get(call.pkg)
            if (authorised && caps != null && sameWelcome() && visible() && result["pending"] == null &&
                result.field("t") != "done") {
                val requested = effects.mapNotNull { it.pluginMediaEffect() }
                if (requested.isNotEmpty()) media.execute(call, caps, requested, sameWelcome) {
                    media.foreground === foreground && visible()
                }
            }
            result
        }
        if (deferred) for (raw in response["effects"].pluginEffects()) {
            currentCoroutineContext().ensureActive()
            if (!current()) return
            val effect = raw.asPluginEffect(authorised, deferred = true) ?: continue
            apply(call.pkg, effect, panel)
        }
    }

    private suspend fun apply(pkg: String, effect: PluginEffect, target: ConversationPanelEntry?) {
        host.verify()
        fun route(block: (PluginHandlers) -> Unit) {
            val ui = handlers.value
            if (ui == null) notice(strings.plugslotsNeedsChat) else {
                openPanel = null
                block(ui)
            }
        }
        when (effect.type) {
            "insert" -> route { it.insert(effect.text) }
            "command" -> if (target == null || target.sessionScoped) route { it.command(effect.text) }
                else notice(strings.plugslotsNeedsChat)
            "open" -> if (effect.panel != null) open(pkg, effect.panel) else route { it.open(effect.text) }
            "toast" -> {
                val now = System.nanoTime()
                if (notices[pkg]?.let { now - it >= 2_000_000_000L } != false) {
                    notices[pkg] = now
                    notice(effect.text)
                }
            }
            "copy" -> clipboard().setPrimaryClip(ClipData.newPlainText("", effect.text))
            "link" -> {
                val title = strings.pluginsOpenBrowserHost(URI(effect.text).host)
                if (ask(PluginPrompt(title, null, strings.commonOpen))) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(effect.text)))
                }
            }
            "patch", "refresh" -> {
                val resolved = effectPanel(panes.value, pkg, effect, target) ?: return
                listeners.keys.filter { it.pkg == pkg && it.id == resolved.id && it.sessionScoped == resolved.sessionScoped }.forEach { key ->
                    listeners[key]?.toList()?.forEach { it(effect) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberPluginRuntime(
    host: PresetHost, scope: PaneScope, web: PluginWebHost, strings: L10n, panes: ConversationPlugins?,
    handlers: PluginHandlers? = null,
): PluginRuntime {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val latest = rememberUpdatedState(panes)
    val callbacks = rememberUpdatedState(handlers)
    val jobs = rememberCoroutineScope()
    val runtime = remember(host, scope, web, context, activity) {
        PluginRuntime(host, scope, web, strings, context, latest, callbacks, activity, jobs)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    SideEffect { runtime.stream.declare(runtime, panes?.offered) }
    DisposableEffect(runtime, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) runtime.media.dispose()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            runtime.media.dispose()
            runtime.stream.declare(runtime, null)
        }
    }
    if (panes?.media?.isNotEmpty() == true) {
        val density = LocalDensity.current
        val top = WindowInsets.statusBars.getTop(density) / density.density +
            maxOf(44f, density.fontScale * (15f * 1.3f + 11f * 1.25f) + 8f) + 20f
        SideEffect { runtime.media.topDp = top }
        runtime.voice.Dialogs(strings)
    }
    // Observe both the latest catalog and per-package opt-outs while the runtime survives navigation.
    LaunchedEffect(runtime) {
        snapshotFlow { pluginSurfaceRevision.longValue to latest.value?.media?.keys?.filter(runtime.voice::allowed) }
            .collect { runtime.media.revalidate() }
    }
    SideEffect { runtime.media.revalidate() }
    PluginSelectionLauncher(runtime.files)
    runtime.openPanel?.let { panel ->
        key(panel) {
            val close = { runtime.openPanel = null }
            if (panel.sheet) {
                ModalBottomSheet(onDismissRequest = close) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(.86f).imePadding()) { NativeConversationPanel(panel, runtime) }
                }
            } else Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().imePadding()) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            TextButton(onClick = close) { Text(strings.commonBack) }
                            Text(panel.title, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleMedium)
                        }
                        NativeConversationPanel(panel, runtime)
                    }
                }
            }
        }
    }
    runtime.prompt?.let { question ->
        AlertDialog(
            onDismissRequest = { question.answer.complete(false) },
            title = { Text(question.title) },
            text = question.message?.let { { Text(it) } },
            confirmButton = { Button(onClick = { question.answer.complete(true) }) { Text(question.confirm) } },
            dismissButton = { TextButton(onClick = { question.answer.complete(false) }) { Text(strings.commonCancel) } },
        )
    }
    return runtime
}
