package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.LocalHostUiConfig
import io.github.kouzakiumi.dsh_pocket.chat.LocalHostUiReady
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

internal data class PluginSeam(
    val spec: PluginIsland, val title: String, val subtitle: String? = null, val webOnly: Boolean = false,
) {
    val id = spec.slot + "|" + spec.pkg + "|" + spec.cell
    val place get() = when (spec.slot) {
        SIDEBAR_FOOTER, MAIN -> PluginWebPlace.Sidebar
        SETTINGS_TAB -> PluginWebPlace.SettingsPlugins
        "settings.general.item", "settings.section" -> PluginWebPlace.Settings
        else -> PluginWebPlace.Plugins
    }
}

internal fun JsonObject.detailPages(bundle: PluginBundle, seats: PluginSeats, strings: L10n): List<PluginSeam> {
    if (!bundle.canOpenInPane()) return emptyList()
    val pkg = bundle.name
    val locale = strings.locale.tag
    return (configSlots + isolatedPluginPages).flatMap { slot ->
        if (seats[slot, pkg] == "hidden") return@flatMap emptyList()
        seatOccupants(slot, setOf(pkg)).filterNot { it.flag("inferred") }.map { item ->
            val cell = item.field("cell").orEmpty()
            val label = LocalizedPluginText.fromJson(item["label"])?.resolve(locale)?.caption(80)?.takeIf { it.isNotBlank() }
            val kind = when (slot) {
                SIDEBAR_FOOTER -> strings.seamsSidebarPage
                SETTINGS_TAB -> strings.seamsSettingsPage
                DETAIL_SECTION -> strings.seamsDetailPage
                else -> strings.commonSettings
            }
            val row = if (slot == "plugins.row.config") bundle.rows.firstOrNull {
                it.rowId == cell.substringAfterLast('#')
            }?.meta?.title?.resolve(locale) else null
            val config = slot in configSlots
            PluginSeam(PluginIsland(slot, pkg, cell, null),
                if (config) row ?: kind else label ?: kind,
                kind.takeIf { !config && label != null && label != kind },
                webOnly = !seats.embed(slot, pkg) || !config && cell.isBlank())
        }
    }
}

@Composable
internal fun PluginSeamControls(
    all: ConversationPlugins, bundle: PluginBundle, runtime: PluginRuntime, prefs: FlutterSharedPrefsStore,
    seats: PluginSeats, open: (PluginSeam) -> Unit,
): Boolean {
    val pkg = bundle.name
    val s = runtime.strings
    val owner = runtime.scope.preferenceHost
    val pages = all.webSlots?.detailPages(bundle, seats, s).orEmpty()
    val overlay = owner != null && all.overlays.any { it.pkg == pkg }
    val saved = if (overlay && owner != null) localOverlays(owner) else null
    val restored = LocalHostUiReady.current
    val configured = seats[OVERLAY, pkg] != null
    val enabled = overlay && seats.overlayEnabled(pkg, saved.orEmpty(), restored)
    val sections = pages.filter { it.spec.slot in isolatedPluginPages }
    val forms = pages.filter { it.spec.slot in configSlots }
    val jobs = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val go: (PluginSeam) -> Unit = { if (runtime.host.live()) open(it) }
    if (forms.isNotEmpty()) DshSettingsSection {
        for (entry in forms) PluginSeamRow(entry, s, go)
    }
    if (overlay || sections.isNotEmpty()) DshSettingsSection(
        Modifier.testTag("plugin-seam-controls"), title = s.seamsTitle,
    ) {
        if (overlay && owner != null) DshSettingsSwitchRow(s.seamsOverlay, enabled, { next ->
            if (!configured && !saving && runtime.host.live()) {
                saving = true
                jobs.launch {
                    try { saveOverlay(prefs, owner, pkg, next, runtime.host::live) }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { runtime.notice(s.commonSaveFailedRetry) }
                    finally { saving = false }
                }
            }
        }, Modifier.testTag("plugin-overlay-switch"), enabled = !configured && !saving && saved != null && restored,
            subtitle = if (configured) s.seamsOverlayNote + "\n" + s.shellFromUiJson else s.seamsOverlayNote,
            leading = { PluginIcon(20) })
        for (entry in sections) PluginSeamRow(entry, s, go)
    }
    return enabled
}

@Composable
internal fun PluginSeamRow(entry: PluginSeam, strings: L10n, onOpen: (PluginSeam) -> Unit) {
    val spec = entry.spec
    DshSettingsRow(entry.title, Modifier.testTag("seam-page-" + spec.slot + "-" + spec.pkg + "-" + spec.cell),
        subtitle = entry.subtitle, value = if (entry.webOnly) strings.commonWeb else null,
        leading = {
            when (spec.slot) {
                SIDEBAR_FOOTER -> ChatGlyph(0xe0e4, size = 20)
                SETTINGS_TAB -> ChatGlyph(0xe03c, size = 20)
                else -> PluginIcon(20)
            }
        }, onClick = { onOpen(entry) })
}

@Composable
internal fun PluginSeamPage(
    page: PluginSeam, owner: String?, available: Boolean, host: PluginWebHost, views: PluginWebViews,
    local: Boolean, strings: L10n, live: () -> Boolean, onBack: () -> Unit, onWeb: (PluginWebPlace) -> Unit,
) {
    val spec = page.spec
    val seats = LocalHostUiConfig.current.pluginSeats(owner)
    val mode = seats[spec.slot, spec.pkg]
    BackHandler(onBack = onBack)
    DshSettingsScaffold(page.title, onNavigateBack = onBack, backContentDescription = strings.commonBack,
        contentPadding = PaddingValues(0.dp)) {
        item(key = page.id) {
            var failed by remember(mode) { mutableStateOf(false) }
            Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                when {
                    !available || !live() || mode == "hidden" -> Text(strings.catalogSeatGone)
                    failed || page.webOnly || mode == "web" -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PluginIcon(28)
                        Text(page.title, style = MaterialTheme.typography.titleMedium)
                        if (failed) {
                            Text(strings.pluginsIslandFailed)
                            Button(onClick = { failed = false }) { Text(strings.commonRetry) }
                        }
                        OutlinedButton(onClick = { if (live()) onWeb(page.place) }) { Text(strings.commonOpenInWeb) }
                    }
                    else -> PluginWebFrame(host, views, null, null, local, strings, live,
                        island = spec, onIslandFailure = { failed = true })
                }
            }
        }
    }
}
