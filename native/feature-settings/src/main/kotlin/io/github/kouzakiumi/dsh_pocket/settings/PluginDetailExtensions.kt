package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.LocalHostUiConfig
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal val pluginSurfaceRevision = mutableLongStateOf(0L)
private const val SURFACE_KEY = "native_plugins.off"

internal fun updatePluginSurface(raw: String?, host: String, pkg: String, surface: String, enabled: Boolean): String {
    require(host.isNotBlank() && validPluginName(pkg) &&
        (surface in extensionSurfaces || surface == "panels" || surface == TURN_NOTE))
    val existing = if (raw.isNullOrBlank()) emptyMap() else Json.parseToJsonElement(raw).jsonObject
    val key = "$host|$pkg"
    val hidden = existing[key]?.jsonArray.orEmpty().toMutableSet()
    if (enabled) hidden.remove(JsonPrimitive(surface)) else hidden.add(JsonPrimitive(surface))
    val updated = if (hidden.isEmpty()) existing - key else existing + (key to JsonArray(hidden.toList()))
    return JsonObject(updated).toString()
}

internal enum class PluginWebPlace(val scoped: Boolean = false) {
    Composer(true), Header(true), Messages(true), Overlay, Sidebar, RightBar(true), Files(true), Settings, Plugins,
    NewChat, Elsewhere, SettingsPlugins, VoiceInput;

    fun title(s: L10n) = when (this) {
        Composer -> s.plugslotsPlaceBesideComposer
        Header -> s.plugslotsPlaceHeader
        Messages -> s.plugslotsPlaceMessages
        Overlay -> s.plugslotsPlaceOverlay
        Sidebar -> s.plugslotsPlaceSidebar
        RightBar -> s.plugslotsPlaceRightbar
        Files -> s.plugslotsPlaceFiles
        Settings -> s.plugslotsPlaceSettings
        Plugins -> s.plugslotsPlacePlugins
        NewChat -> s.plugslotsPlaceNewChat
        Elsewhere -> s.plugslotsPlaceElsewhere
        SettingsPlugins -> s.seamsSettingsPage
        VoiceInput -> s.catalogVoiceInput
    }
}

internal val configSlots = listOf("plugins.bundle.config", "plugins.row.config")

internal fun JsonObject.pluginWebPlaces(pkg: String, overlaySeated: Boolean = false): List<PluginWebPlace> {
    val seated = setOf("main", "sidebar.panellist", "sidebar.right.pane.tab", "sidebar.right.pane.tab.title",
        "tool.view.cordis", "dsh-go.panel", "conversation.view", SETTINGS_SECTION, GENERAL_ITEM) +
        chatSlots + isolatedPluginPages + configSlots
    return keys.filter { slot ->
        slot !in seated && !(overlaySeated && slot == OVERLAY) &&
            rows(slot).any { it.field("package") == pkg && !it.flag("official") }
    }.map { slot ->
        when {
            slot.startsWith("conversation.input.") || slot.startsWith("conversation.composer") -> PluginWebPlace.Composer
            slot.startsWith("conversation.session.header") || slot == "conversation.header.leading" -> PluginWebPlace.Header
            slot.startsWith("conversation.chat.") || slot == "conversation.user.text.node" ||
                slot.startsWith("tool.call.") || slot == "conversation.plan-review.actions" -> PluginWebPlace.Messages
            slot.startsWith("shell.") -> PluginWebPlace.Overlay
            slot.startsWith("sidebar.right.tab.document") || slot.startsWith("deliverables.") -> PluginWebPlace.Files
            slot.startsWith("sidebar.right.") -> PluginWebPlace.RightBar
            slot.startsWith("sidebar") -> PluginWebPlace.Sidebar
            slot.startsWith("settings") -> PluginWebPlace.Settings
            slot.startsWith("plugins.") -> PluginWebPlace.Plugins
            slot.startsWith("conversation.hero.") -> PluginWebPlace.NewChat
            else -> PluginWebPlace.Elsewhere
        }
    }.distinct().sorted()
}

internal class PluginDetailCatalog(
    val scope: PaneScope, val bundle: PluginBundle, val web: PluginWebHost, val prefs: FlutterSharedPrefsStore,
) {
    var retry by mutableIntStateOf(0)
    var failed by mutableStateOf(false)
    var plugins by mutableStateOf<ConversationPlugins?>(null)
    var hidden by mutableStateOf<String?>(null)
}

// The catalog belongs to the open detail, even when its lazy item is recycled.
// Keep action handlers and live panel streams scoped to the mounted item below.
@Composable
internal fun rememberPluginDetailCatalog(
    scope: PaneScope, bundle: PluginBundle, web: PluginWebHost, current: () -> Boolean,
    read: suspend (PresetHost) -> ConversationPlugins = { host ->
        web.conversationPlugins(scope.local, scope.locale, listOf(bundle), scope.version, true, scope.backend, host::live)
    },
): PluginDetailCatalog {
    val context = LocalContext.current
    return key(scope, web, bundle, context) {
        val host = rememberPaneHost(scope.owner.carrier, current)
        val catalog = remember { PluginDetailCatalog(scope, bundle, web, FlutterSharedPrefsStore(context)) }
        val revision = pluginSurfaceRevision.longValue
        val access = remember(catalog.retry, revision) { web.panelAccess }
        LaunchedEffect(catalog.retry, revision, web.panelAccess) {
            if (access !== web.panelAccess) {
                catalog.plugins = null
                catalog.failed = true
                return@LaunchedEffect
            }
            catalog.failed = false
            try {
                host.verify()
                val hidden = withContext(Dispatchers.IO) { catalog.prefs.string(SURFACE_KEY) }
                host.verify()
                catalog.hidden = hidden
                val plugins = read(host)
                host.verify()
                if (access === web.panelAccess && revision == pluginSurfaceRevision.longValue) catalog.plugins = plugins
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (host.live() && access === web.panelAccess && revision == pluginSurfaceRevision.longValue) {
                    if (error.revokesPluginAccess()) web.clearPanelAccess(error.pluginLoadFailure())
                    if (error.revokesPluginAccess() || catalog.plugins?.revision != revision) catalog.plugins = null
                    catalog.failed = true
                }
            }
        }
        catalog
    }
}

@Composable
internal fun PluginDetailExtensions(
    catalog: PluginDetailCatalog, strings: L10n, current: () -> Boolean,
    page: (PluginSeam) -> Unit, open: (PluginWebPlace) -> Unit,
) {
    val scope = catalog.scope
    val bundle = catalog.bundle
    val prefs = catalog.prefs
    val pkg = bundle.name
    key(catalog) {
        val host = rememberPaneHost(scope.owner.carrier, current)
        if (catalog.failed) DshSettingsRow(strings.pluginsListReadFailed, value = strings.commonRetry, onClick = { catalog.retry++ })
        catalog.plugins?.let { all ->
            val surfaces = linkedMapOf(
                "composer.actions" to strings.plugslotsSurfaceComposerActions,
                "message.actions" to strings.plugslotsSurfaceMessageActions,
                "composer.strip" to strings.plugslotsSurfaceComposerStrip,
                "panels" to strings.plugslotsSurfacePanel,
                "composer.tools" to strings.plugslotsSurfaceComposerTools,
                "session.actions" to strings.plugslotsSurfaceSessionActions,
                TURN_NOTE to strings.plugslotsSurfaceTurnNote,
            ).filterKeys { name ->
                if (name == "panels") all.panels.isNotEmpty() || all.pluginPanels.isNotEmpty()
                else if (name == TURN_NOTE) pkg in all.turnNotes
                else all.actions.any { it.surface == name }
            }
            val owner = scope.preferenceHost
            val runtime = rememberPluginRuntime(host, scope, catalog.web, strings, all)
            val jobs = rememberCoroutineScope()
            var saving by remember { mutableStateOf(false) }
            val voice = all.media[pkg]?.features?.contains("voice") == true
            if (voice && owner != null) LaunchedEffect(runtime, pkg) {
                try { runtime.voice.read(pkg) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { runtime.notice(strings.pluginsListReadFailed) }
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                all.issues[pkg]?.let { codes ->
                    DshSettingsSection(title = strings.plugslotsProblems) {
                        for (code in codes) DshSettingsRow(strings.pluginIssue(code))
                    }
                }
                if ((surfaces.isNotEmpty() || voice) && owner != null) DshSettingsSection(title = strings.plugslotsNativeUi) {
                    for ((surface, title) in surfaces) {
                        val enabled = pkg !in hiddenConversationPanels(catalog.hidden, owner, surface)
                        DshSettingsSwitchRow(title, enabled, { on ->
                            if (!saving && host.live()) {
                                saving = true
                                jobs.launch {
                                    try {
                                        val next = withContext(Dispatchers.IO) {
                                            val next = updatePluginSurface(prefs.string(SURFACE_KEY), owner, pkg, surface, on)
                                            host.verify()
                                            check(prefs.putString(SURFACE_KEY, next))
                                            next
                                        }
                                        catalog.hidden = next
                                        pluginSurfaceRevision.longValue++
                                    } catch (cancel: CancellationException) {
                                        throw cancel
                                    } catch (_: Exception) {
                                        runtime.notice(strings.pluginsWriteFailed)
                                    } finally { saving = false }
                                }
                            }
                        }, Modifier.testTag("native-switch-$surface"), enabled = !saving)
                    }
                    if (voice) DshSettingsSwitchRow(strings.plugslotsVoiceSwitch, runtime.voice.allowed(pkg), { on ->
                        if (!saving && host.live()) {
                            saving = true
                            jobs.launch {
                                try { runtime.voice.save(pkg, on, host::live) }
                                catch (cancel: CancellationException) { throw cancel }
                                catch (_: Exception) { runtime.notice(strings.pluginsWriteFailed) }
                                finally { saving = false }
                            }
                        }
                    }, Modifier.testTag("native-switch-voice"), enabled = !saving)
                }
                if (pkg !in hiddenConversationPanels(catalog.hidden, owner)) {
                    all.pluginPanels.forEach { panel ->
                        key(panel.key) { NativeConversationPanel(panel, runtime, inline = true) }
                    }
                }
                val views = PluginWebHost.views
                val slots = all.webSlots
                if (views != null && slots != null) {
                    val seats = LocalHostUiConfig.current.pluginSeats(owner)
                    val enabled = PluginSeamControls(all, bundle, runtime, prefs, seats, page)
                    val places = slots.pluginWebPlaces(pkg, overlaySeated = enabled)
                    if (places.isNotEmpty()) DshSettingsSection(title = strings.plugslotsWebPlacesTitle) {
                        places.forEach { place ->
                            DshSettingsRow(place.title(strings), value = strings.commonWeb,
                                onClick = { if (host.live()) open(place) })
                        }
                    }
                }
            }
        }
    }
}
