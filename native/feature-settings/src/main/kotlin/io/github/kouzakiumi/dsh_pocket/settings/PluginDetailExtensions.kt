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
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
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
    NewChat, Elsewhere;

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
    }
}

private val detailSlots = setOf("plugins.detail.section", "plugins.bundle.config", "plugins.row.config")

internal fun JsonObject.pluginWebPlaces(pkg: String): List<PluginWebPlace> {
    val seated = setOf("main", "sidebar.panellist", "sidebar.right.pane.tab", "sidebar.right.pane.tab.title",
        "tool.view.cordis", "dsh-go.panel", "conversation.view") + chatSlots + detailSlots
    return keys.filter { slot ->
        slot !in seated && rows(slot).any { it.field("package") == pkg && !it.flag("official") }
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

@Composable
internal fun PluginDetailExtensions(
    carrier: DshCarrier, bundle: PluginBundle, strings: L10n, local: Boolean, preferenceHost: String?,
    web: PluginWebHost, current: () -> Boolean, open: (PluginWebPlace) -> Unit,
) {
    val scope = paneScope(carrier, "", strings.locale.tag, local, preferenceHost)
    val context = LocalContext.current
    val prefs = remember(context) { FlutterSharedPrefsStore(context) }
    val pkg = bundle.name
    key(scope, web, bundle) {
        val host = rememberPaneHost(carrier, current)
        var retry by remember { mutableIntStateOf(0) }
        var failed by remember { mutableStateOf(false) }
        var catalog by remember { mutableStateOf<ConversationPlugins?>(null) }
        var hidden by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(retry, pluginSurfaceRevision.longValue) {
            failed = false
            try {
                host.verify()
                hidden = withContext(Dispatchers.IO) { prefs.string(SURFACE_KEY) }
                catalog = web.conversationPlugins(local, scope.locale, listOf(bundle), scope.version, true, host::live)
                host.verify()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (host.live()) failed = true
            }
        }
        if (failed) DshSettingsRow(strings.pluginsListReadFailed, value = strings.commonRetry, onClick = { retry++ })
        catalog?.let { all ->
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
            val runtime = rememberPluginRuntime(host, scope, web, strings, all)
            val jobs = rememberCoroutineScope()
            var saving by remember { mutableStateOf(false) }
            val voice = all.media[pkg]?.features?.contains("voice") == true
            if (voice && owner != null) LaunchedEffect(runtime, pkg) {
                try { runtime.voice.read(pkg) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { runtime.notice(strings.pluginsListReadFailed) }
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if ((surfaces.isNotEmpty() || voice) && owner != null) DshSettingsSection(title = strings.plugslotsNativeUi) {
                    for ((surface, title) in surfaces) {
                        val enabled = pkg !in hiddenConversationPanels(hidden, owner, surface)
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
                                        hidden = next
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
                if (pkg !in hiddenConversationPanels(hidden, owner)) {
                    all.pluginPanels.forEach { panel ->
                        key(panel.key) { NativeConversationPanel(panel, runtime, inline = true) }
                    }
                }
                val views = PluginWebHost.views
                val slots = all.webSlots
                if (views != null && slots != null) {
                    val seats = LocalHostUiConfig.current.pluginSeats(owner)
                    val places = slots.pluginWebPlaces(pkg)
                    if (places.isNotEmpty()) DshSettingsSection(title = strings.plugslotsWebPlacesTitle) {
                        places.forEach { place ->
                            DshSettingsRow(place.title(strings), value = strings.commonWeb,
                                onClick = { if (host.live()) open(place) })
                        }
                    }
                    val entries = detailSlots.filterNot { seats[it, pkg] == "hidden" }.flatMap { slot ->
                        slots.rows(slot).filter { it.field("package") == pkg && !it.flag("official") && !it.flag("masked") }
                            .map { PluginIsland(slot, pkg, it.field("cell").orEmpty(), null) }
                    }.distinct()
                    for (entry in entries) key(entry, seats[entry.slot, pkg]) {
                        if (!seats.embed(entry.slot, pkg)) {
                            val label = if (entry.slot == "plugins.row.config") entry.cell.substringAfter('#') else strings.commonSettings
                            DshSettingsRow(label, value = strings.commonWeb,
                                onClick = { if (host.live()) open(PluginWebPlace.Plugins) })
                        } else if (entry.slot == "plugins.detail.section") {
                            Box(Modifier.fillMaxWidth().height(320.dp).padding(horizontal = 16.dp)) {
                                PluginWebFrame(web, views, null, null, local, strings, host::live, island = entry)
                            }
                        } else {
                            var expanded by remember { mutableStateOf(false) }
                            val label = if (entry.slot == "plugins.row.config") entry.cell.substringAfter('#') else strings.commonSettings
                            DshSettingsRow(label, onClick = { expanded = !expanded })
                            if (expanded) Box(Modifier.fillMaxWidth().height(360.dp).padding(horizontal = 16.dp)) {
                                PluginWebFrame(web, views, null, null, local, strings, host::live, island = entry)
                            }
                        }
                    }
                }
            }
        }
    }
}
