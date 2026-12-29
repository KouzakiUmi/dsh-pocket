package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatModelOptions
import io.github.kouzakiumi.dsh_pocket.chat.LocalHostUiConfig
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.isActive

/** The owning session supplies both the menu control and its pane. A pane alone
 * cannot supply the host's openPane key and must not become an independent action. */
internal class PluginModelOptions(
    private val runtime: PluginRuntime, private val panes: ConversationPlugins,
) : ChatModelOptions {
    private val scope = runtime.scope

    private fun current(sessionId: String) = sessionId.isNotBlank() && sessionId == scope.session &&
        runtime.host.live() && panes.revision == pluginSurfaceRevision.longValue

    @Composable
    override fun Rows(sessionId: String, enabled: Boolean, open: (String) -> Unit) {
        if (!current(sessionId) || PluginWebHost.views == null) return
        val seats = LocalHostUiConfig.current.pluginSeats(scope.preferenceHost)
        val rows = panes.modelOptions.filter { seats.embed(MODEL_OPTIONS, it.pkg) }
        if (rows.isEmpty()) return
        val active by rememberUpdatedState(enabled)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in rows) key(runtime, row.key) {
                val visit = rememberCoroutineScope()
                OutlinedButton(
                    enabled = enabled,
                    modifier = Modifier.testTag("plugin-model:" + row.key),
                    shape = DshThemeTokens.style.pillShape(40f),
                    onClick = { if (visit.isActive && active && current(sessionId)) open(row.key) },
                ) {
                    PluginAvatar(row.pkg, row.title, row.icon, 20)
                    Spacer(Modifier.width(6.dp))
                    Text(row.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
                }
            }
        }
    }

    @Composable
    override fun Page(sessionId: String, key: String, close: () -> Unit) {
        val views = PluginWebHost.views
        val seats = LocalHostUiConfig.current.pluginSeats(scope.preferenceHost)
        val page = panes.modelOptions.singleOrNull { it.key == key && seats.embed(MODEL_OPTIONS, it.pkg) }
        if (page == null || views == null || !current(sessionId)) {
            LaunchedEffect(key) { close() }
            return
        }
        BackHandler(onBack = close)
        val strings = runtime.strings
        var failure by remember(runtime, page) { mutableStateOf<PluginLoadFailure?>(null) }
        Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = close) { Text(strings.commonBack) }
                Text(page.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (failure != null) {
                Text(failure.description(strings, strings.pluginsIslandFailed), Modifier.padding(horizontal = 16.dp))
                TextButton(onClick = { failure = null }) { Text(strings.commonRetry) }
            } else Box(Modifier.fillMaxWidth().weight(1f)) {
                // PluginWebHost.prepare checks the selected package and cell against a fresh inventory.
                PluginWebFrame(runtime.web, views, null, sessionId, scope.local, strings,
                    current = { current(sessionId) }, island = page.island(sessionId),
                    onIslandFailure = { failure = it })
            }
        }
    }
}
