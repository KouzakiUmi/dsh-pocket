package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.ChatModelOptions
import io.github.kouzakiumi.dsh_pocket.core.design.DshGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonElement

val LocalConversationExtensions = staticCompositionLocalOf<ConversationExtensions?> { null }

internal data class PluginStripLine(val text: String, val glyph: Int?)

internal fun pluginStripLine(spec: PluginActionSpec, data: JsonElement?): PluginStripLine {
    val live = data as? JsonObject
    val raw = if (live == null) spec.label else live.field("text").orEmpty().caption(25)
    val text = if (raw.codePointCount(0, raw.length) > 24) raw.pluginCut(23) + "…" else raw
    // Live messages can only choose a declared glyph. Only bundle metadata can supply an image.
    return PluginStripLine(text, pluginGlyph(live?.field("icon")) ?: pluginGlyph(spec.icon))
}

internal fun pluginTurnNote(data: JsonElement?, turn: Int): Pair<String, String?>? {
    val entry = (data as? JsonObject)?.get(turn.toString()) as? JsonObject ?: return null
    val text = entry.field("text") ?: return null
    return text to entry.field("tone")
}

private class TurnFeed(val pkg: String, val id: String) {
    var data by mutableStateOf<JsonElement?>(null)
    var readers = 0
    var job: Job? = null
}

class ConversationExtensionAction internal constructor(
    private val spec: PluginActionSpec, private val runtime: PluginRuntime, private val jobs: CoroutineScope,
) {
    val key = spec.key
    val pkg = spec.pkg
    val source = spec.source
    val label = spec.label
    val glyph = pluginGlyph(spec.icon)
    var busy by mutableStateOf(false)
        private set

    fun invoke(draft: String? = null, message: String? = null, messageId: String? = null, turnId: String? = null) {
        if (busy || !runtime.host.live() || !jobs.isActive) return
        busy = true
        jobs.launch {
            try {
                runtime.tap(spec, draft, message, messageId, turnId)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                runtime.notice(runtime.strings.plugslotsFailed(source))
            } finally { busy = false }
        }
    }
}

class ConversationExtensions internal constructor(
    internal val runtime: PluginRuntime,
    panes: ConversationPlugins,
    private val jobs: CoroutineScope,
    private val refresh: () -> Unit,
) {
    private val actions = panes.actions
    val modelOptions: ChatModelOptions? = if (runtime.scope.session.isNotBlank() && panes.modelOptions.isNotEmpty())
        PluginModelOptions(runtime, panes) else null
    internal val overlays = panes.overlays
    private fun buttons(surface: String) = actions.filter { it.surface == surface }
        .map { ConversationExtensionAction(it, runtime, jobs) }

    val composerActions = buttons("composer.actions").take(8)
    val composerTools = buttons("composer.tools").take(8)
    val messageActions = buttons("message.actions")
    val sessionActions = buttons("session.actions")
    private val strips = actions.filter { it.surface == "composer.strip" }.take(4)
    private val stripActions = strips.associateWith { ConversationExtensionAction(it, runtime, jobs) }
    private val feeds = panes.turnNotes.entries.take(8).map { TurnFeed(it.key, it.value) }

    /** All visible turns share the same per-package subscription, scoped only to this conversation. */
    @Composable
    fun turnNotes(turn: Int): List<Pair<String, String?>> {
        if (feeds.isEmpty()) return emptyList()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val notes = mutableListOf<Pair<String, String?>>()
        for (feed in feeds) {
            if (notes.size == 2) break
            DisposableEffect(feed, lifecycle) {
                if (++feed.readers == 1) feed.job = jobs.launch {
                    val updates = PluginFeed(feed.pkg, feed.id, runtime.scope.target())
                    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        runtime.stream.watch(updates, runtime.host::live,
                            onData = { feed.data = it }, onStale = { ended -> if (ended) feed.data = null })
                    }
                }
                onDispose {
                    if (--feed.readers == 0) {
                        feed.job?.cancel()
                        feed.job = null
                        feed.data = null
                    }
                }
            }
            pluginTurnNote(feed.data, turn)?.let { notes.add(it) }
        }
        return notes
    }

    @Composable
    fun Strip(modifier: Modifier = Modifier) {
        if (strips.isEmpty()) return
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val lines = remember(this) { mutableStateMapOf<String, PluginStripLine>() }
        for (strip in strips) {
            if (strip.live) LaunchedEffect(this, lifecycle, strip.key) {
                val updates = PluginFeed(strip.pkg, strip.id, runtime.scope.target())
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    runtime.stream.watch(updates, runtime.host::live,
                        onData = { data -> lines[strip.key] = pluginStripLine(strip, data) },
                        onStale = { ended -> if (ended) lines.remove(strip.key) },
                        onChanged = refresh)
                }
            }
        }
        val visible = strips.filter { (lines[it.key]?.text ?: it.label).isNotBlank() }
        if (visible.isEmpty()) return
        var index by remember(this) { mutableIntStateOf(0) }
        LaunchedEffect(this, visible.size, lifecycle) {
            if (visible.size > 1) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) { delay(6000); index = (index + 1) % visible.size }
            }
        }
        val strip = visible[index % visible.size]
        val line = lines[strip.key] ?: pluginStripLine(strip, null)
        val label = line.text
        val action = stripActions.getValue(strip)
        val tap = if (strip.tappable) Modifier.clickable(enabled = !action.busy) { action.invoke() } else Modifier
        Row(modifier.fillMaxWidth().padding(bottom = 6.dp).height(36.dp).testTag(strip.key)
            .semantics(mergeDescendants = true) { contentDescription = strip.source + " " + label }
            .then(tap).padding(start = 8.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (line.glyph != null) DshGlyph(line.glyph, size = 16, color = DshThemeTokens.colors.textTertiary)
            else key(this@ConversationExtensions, strip.pkg) { PluginAvatar(strip.pkg, strip.source, strip.stripAvatar, 20) }
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Unsent drafts have no message, turn or session surfaces. Keep the live plugin catalog
 * for panels the composer tools can open, without manufacturing a placeholder session id. */
internal fun ConversationPlugins.newComposerOnly() = copy(
    actions = actions.filter { it.surface == "composer.actions" || it.surface == "composer.strip" || it.surface == "composer.tools" },
    turnNotes = emptyMap(), overlays = emptyList(), modelOptions = emptyList(),
)

@Composable
fun rememberConversationExtensions(
    carrier: DshCarrier, sessionId: String?, strings: L10n, current: () -> Boolean,
    local: Boolean, web: PluginWebHost?, safeMode: Boolean, preferenceHost: String?,
    onInsert: (String) -> Unit, onCommand: (String) -> Unit, onOpenPage: (String) -> Unit,
    backend: String? = null,
): ConversationExtensions? {
    if (safeMode || web == null || !validPluginSession(sessionId, backend) || !current()) return null
    val scope = paneScope(carrier, sessionId.orEmpty(), strings.locale.tag, local, preferenceHost, backend)
    return key(scope, web) {
        val host = rememberPaneHost(carrier, current)
        var revision by remember { mutableIntStateOf(0) }
        val catalog = loadPanes(scope, host, web, publish = false, retry = revision).panes
        val panes = remember(catalog, sessionId) { if (sessionId == null) catalog?.newComposerOnly() else catalog }
        val runtime = rememberPluginRuntime(host, scope, web, strings, panes,
            PluginHandlers(onInsert, onCommand, onOpenPage), recheckPanels = { revision++ })
        val jobs = rememberCoroutineScope()
        if (panes == null) null else remember(runtime, panes) {
            ConversationExtensions(runtime, panes, jobs) { if (host.live()) revision++ }
        }
    }
}
