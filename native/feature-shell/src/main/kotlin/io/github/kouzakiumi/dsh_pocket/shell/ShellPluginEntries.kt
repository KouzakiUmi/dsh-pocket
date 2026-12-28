package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.settings.PluginHostPage
import io.github.kouzakiumi.dsh_pocket.settings.PluginHostPageContent
import io.github.kouzakiumi.dsh_pocket.settings.PluginHostTiles
import io.github.kouzakiumi.dsh_pocket.settings.PluginWebHost
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** pluginWeb() constructs a fresh HTTP wrapper per call and can be null before the
 * HTTP login is live. Lock the first non-null wrapper for one login, never replace it. */
internal class StablePluginWeb {
    var locked: PluginWebHost? = null
        private set

    fun accept(candidate: PluginWebHost?): PluginWebHost? {
        locked?.let { return it }
        if (candidate != null) locked = candidate
        return locked
    }
}

/** Keep one PluginWebHost per login: callers that key composition on web identity must not
 * rebuild their catalog or page midway when a second wrapper is constructed. */
@Composable
internal fun rememberStablePluginWeb(model: ChatHostModel, carrier: io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier): PluginWebHost? {
    val login = model.loginIdentity
    val holder = remember(carrier, login) { StablePluginWeb() }
    var web by remember(holder) { mutableStateOf(holder.locked) }
    // model.pluginWeb reads ChatHostModel.host snapshot state, so composition resubscribes when
    // the host connection is replaced. Stop allocating wrappers once locked.
    val candidate = if (web == null) model.pluginWeb(carrier) else null
    LaunchedEffect(holder, candidate, model.status) {
        if (web != null) return@LaunchedEffect
        holder.accept(candidate)?.let {
            web = it
            return@LaunchedEffect
        }
        // current() and HTTP login readiness are not all snapshot-backed; poll briefly until locked.
        while (isActive && web == null) {
            delay(1_000L)
            holder.accept(model.pluginWeb(carrier))?.let {
                web = it
                break
            }
        }
    }
    return web ?: holder.locked
}

/** Keep the open page outside the lazy row so recycling a tile cannot
 * close a form, and never restore it against a replacement login. */
@Composable
internal fun rememberPluginEntries(
    model: ChatHostModel?, strings: L10n, features: Boolean,
): (@Composable () -> Unit)? {
    val carrier = model?.carrier ?: return null
    val login = model.loginIdentity ?: return null
    val owner = model.pluginPreferenceHost ?: return null
    if (model.agentOnly || model.safeMode) return null
    fun current() = model.loginIdentity === login && model.owns(carrier) &&
        model.pluginPreferenceHost == owner && !model.safeMode && !model.agentOnly
    val activeWeb = rememberStablePluginWeb(model, carrier)
    var page by remember(login, carrier, owner) { mutableStateOf<PluginHostPage?>(null) }
    page?.let { selected ->
        Dialog(onDismissRequest = { page = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            PluginHostPageContent(selected, carrier, strings, { current() && selected === page },
                model.managedLocal, activeWeb, model.safeMode, owner, onBack = { page = null })
        }
    }
    return {
        PluginHostTiles(carrier, strings, ::current, model.managedLocal, activeWeb, model.safeMode, owner, features) {
            if (current() && page == null) page = it
        }
    }
}
