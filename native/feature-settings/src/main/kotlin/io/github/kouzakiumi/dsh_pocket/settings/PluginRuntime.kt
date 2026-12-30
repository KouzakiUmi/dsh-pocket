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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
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

/** A pushed panel retains its placement and scope while registrations change. */
internal fun ConversationPlugins.openedPanel(
    pkg: String, id: String, hasSession: Boolean, scoped: Boolean? = null,
): ConversationPanelEntry? {
    val panel = (panels + pluginPanels).firstOrNull {
        it.pkg == pkg && it.id == id && (scoped == null || scoped == (hasSession && it.sessionScoped))
    } ?: return null
    return if (hasSession) panel else panel.copy(sessionScoped = false)
}

internal fun ConversationPlugins?.effectPanel(
    pkg: String, effect: PluginEffect, fallback: ConversationPanelEntry?, hasSession: Boolean = true,
): ConversationPanelEntry? {
    val source = fallback?.takeIf { it.pkg == pkg }
    val requested = effect.panel ?: return source
    // A panel may also be mounted at a global placement, with the same package and id.
    if (requested == source?.id) return source
    if (this == null) return null
    val candidates = (panels + pluginPanels).filter { it.pkg == pkg && it.id == requested }
    val panel = candidates.firstOrNull { it.sessionScoped == source?.sessionScoped } ?: candidates.firstOrNull() ?: return null
    return if (hasSession) panel else panel.copy(sessionScoped = false)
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
    val pending = mutableStateListOf<PluginPending>()
    var openPanel by mutableStateOf<ConversationPanelEntry?>(null)
    private val notices = mutableMapOf<String, Long>()
    private val grants = mutableSetOf<String>()
    private val listeners = mutableMapOf<ConversationPanelEntry, MutableSet<(PluginEffect) -> Unit>>()

    fun declares(panel: ConversationPanelEntry) = panes.value?.let { catalog ->
        catalog.panels.any { it.key == panel.key } || catalog.pluginPanels.any { it.key == panel.key }
    } == true

    fun permits(panel: ConversationPanelEntry) =
        host.live() && panes.value?.revision == pluginSurfaceRevision.longValue && declares(panel)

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
        val panel = catalog.openedPanel(pkg, id, scope.session.isNotBlank())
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
        fun current() = host.live() && panes.value?.let {
            it.revision == pluginSurfaceRevision.longValue && spec in it.actions
        } == true
        if (!current() || !spec.tappable) return
        if (spec.panel != null) {
            panes.value?.openedPanel(spec.pkg, spec.panel, scope.session.isNotBlank())?.let { openPanel = it }
            return
        }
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
        val target = if (spec.surface == "message.actions") scope.target(messageId, turnId) else scope.target()
        val call = PluginInvocation(spec.pkg, spec.id, spec.surface, target, scope.locale,
            context = pluginContext(spec.surface, wants, draft, clip, message))
        try {
            invoke(call, System.nanoTime(), null, current = ::current)
        } catch (failure: PluginFailure) {
            if (current()) notice(strings.plugslotsIssueInvoke(strings.pluginIssue(failure.code)))
        }
    }

    suspend fun invoke(
        call: PluginInvocation, tapped: Long?, panel: ConversationPanelEntry?, guard: PluginPanelGuard? = null,
        current: () -> Boolean,
    ) {
        fun fresh() = tapped != null && System.nanoTime() - tapped in 0L..3_000_000_000L
        val catalog = panes.value
        val foreground = media.foreground
        val job = currentCoroutineContext().job
        fun visible() = job.isActive && current() && catalog != null &&
            panes.value === catalog && catalog.revision == pluginSurfaceRevision.longValue &&
            (panel == null || (catalog.panels + catalog.pluginPanels).any { it.key == panel.key })
        fun report(result: JsonObject) {
            val issues = result.pluginIssues()
            if (issues.isNotEmpty() && current()) notice(issues.joinToString(" · ") { strings.pluginIssue(it) })
        }
        suspend fun ordinary(effect: PluginEffect) {
            currentCoroutineContext().ensureActive()
            if (!current()) throw CancellationException()
            apply(call.pkg, effect, panel, guard)
        }
        fun showPending(work: PluginPending): () -> Unit {
            pending.add(work)
            return { pending.remove(work) }
        }
        lateinit var ack: PluginAcknowledgement
        val response = stream.invoke(current, post = { connection ->
            val gesture = fresh()
            val result = web.pluginInvoke(scope.local, call.copy(stream = connection, gesture = gesture), current)
            ack = PluginAcknowledgement(gesture, tapped, System.nanoTime())
            result
        }, acknowledge = { connection, result ->
            report(result)
            val connected = stream.fileOwner(connection)
            val sameWelcome = stream.owner(connection)
            ack.dispatch(result, ::ordinary, files = pick@{ picks ->
                if (connection == null || !connected()) return@pick
                fun owner() = connected() && visible() && catalog != null && call.pkg in catalog.filePlugins
                for ((index, pick) in picks.withIndex()) {
                    val answer = files.run(pick, ::owner, {
                        index == 0 && ack.authorised && fresh()
                    }, transfer = { status, file ->
                        web.picked(scope.local, pick.request, connection, status, file) {
                            if (status == "error" || status == "cancelled") connected() && host.live() else owner()
                        }
                    }, notice = ::notice)
                    if (answer != null && owner()) report(answer)
                    for (effect in answer?.get("effects").pluginEffects()) {
                        if (!owner()) break
                        effect.fileCallbackEffect()?.let { ordinary(it) }
                    }
                }
            }, media = { requested ->
                val caps = catalog?.media?.get(call.pkg)
                if (caps != null && sameWelcome() && visible()) {
                    media.execute(call, caps, requested, sameWelcome) { media.foreground === foreground && visible() }
                }
            })
        }, pending = ::showPending) ?: return
        report(response)
        ack.dispatch(response, ::ordinary, files = {}, media = {})
    }

    private suspend fun apply(
        pkg: String, effect: PluginEffect, target: ConversationPanelEntry?, guard: PluginPanelGuard? = null,
    ) {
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
                if (ask(PluginPrompt(title, null, strings.commonOpen)) && guard?.current() != false) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(effect.text)))
                }
            }
            "patch", "refresh" -> {
                val resolved = panes.value.effectPanel(pkg, effect, target, scope.session.isNotBlank()) ?: return
                listeners.keys.filter { it.pkg == pkg && it.id == resolved.id && it.sessionScoped == resolved.sessionScoped }.forEach { key ->
                    listeners[key]?.toList()?.forEach { it(effect) }
                }
                if (effect.type == "refresh" && resolved.key == target?.key) guard?.acceptRefresh()
            }
        }
    }
}

@Composable
internal fun PluginPendingNotice(work: PluginPending, strings: L10n) {
    Snackbar(modifier = Modifier.testTag("plugin-pending"), action = {
        TextButton(onClick = work::cancel) { Text(strings.commonCancel, color = MaterialTheme.colorScheme.inversePrimary) }
    }) { Text(work.label ?: strings.plugslotsWorking) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberPluginRuntime(
    host: PresetHost, scope: PaneScope, web: PluginWebHost, strings: L10n, panes: ConversationPlugins?,
    handlers: PluginHandlers? = null, recheckPanels: (() -> Unit)? = null,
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
    if (runtime.pending.isNotEmpty()) Popup(PluginNoticePosition, properties = PopupProperties(
        focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false,
    )) {
        Column(Modifier.navigationBarsPadding().imePadding().padding(12.dp).widthIn(max = 600.dp).fillMaxWidth()) {
            for (work in runtime.pending) key(work) { PluginPendingNotice(work, strings) }
        }
    }
    runtime.openPanel?.let { opened ->
        val panel = panes?.openedPanel(opened.pkg, opened.id, scope.session.isNotBlank(), opened.sessionScoped)
        if (panel == null) {
            LaunchedEffect(runtime, opened) { if (runtime.openPanel === opened) runtime.openPanel = null }
            return@let
        }
        key(opened) {
            val close = { runtime.openPanel = null }
            if (panel.sheet) {
                DshBottomSheet(onDismissRequest = close) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(.86f).imePadding()) {
                        NativeConversationPanel(panel, runtime, recheckPanels = recheckPanels)
                    }
                }
            } else Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().imePadding()) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            TextButton(onClick = close) { Text(strings.commonBack) }
                            Text(panel.title, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleMedium)
                        }
                        NativeConversationPanel(panel, runtime, recheckPanels = recheckPanels)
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
