package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.settings.PluginHostPage
import io.github.kouzakiumi.dsh_pocket.settings.PluginHostPageContent
import io.github.kouzakiumi.dsh_pocket.settings.PluginHostTiles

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
    val web = remember(carrier, login) { model.pluginWeb(carrier) }
    var page by remember(login, carrier, owner) { mutableStateOf<PluginHostPage?>(null) }
    page?.let { selected ->
        Dialog(onDismissRequest = { page = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            PluginHostPageContent(selected, carrier, strings, { current() && selected === page },
                model.managedLocal, web, model.safeMode, owner, onBack = { page = null })
        }
    }
    return {
        PluginHostTiles(carrier, strings, ::current, model.managedLocal, web, model.safeMode, owner, features) {
            if (current() && page == null) page = it
        }
    }
}
