package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.settings.PluginHostPage
import io.github.kouzakiumi.dsh_pocket.settings.PluginHostDirectory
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

/** A workspace grant can change without replacing the login or carrier. Drop the Web
 * wrapper and both catalogues together so a late reply can only reach the old grant. */
internal class PluginEntrySession {
    class Grant {
        val web = StablePluginWeb()
        val directory = PluginHostDirectory()
    }
    private var active by mutableStateOf<Grant?>(Grant())

    fun grant(status: ChatHomeStatus): Grant? =
        active?.takeUnless { status == ChatHomeStatus.SignInRequired }

    fun renew() {
        // A late workspace update cannot restore a refused login. Signing in creates a new Host.
        if (active != null) active = Grant()
    }

    fun retire() { active = null }
}

/** Share the first authenticated bridge between all entry points for this workspace grant.
 * A suspended login probe must not bind replacement credentials to an old menu. */
@Composable
internal fun rememberStablePluginWeb(
    model: ChatHostModel, carrier: io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier,
    grant: PluginEntrySession.Grant?,
): PluginWebHost? {
    if (grant == null || model.pluginEntryGrant !== grant || model.carrier !== carrier) return null
    val holder = grant.web
    var web by remember(holder) { mutableStateOf(holder.locked ?: holder.accept(model.pluginWeb(carrier))) }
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
            if (model.pluginEntryGrant !== grant || model.carrier !== carrier) break
            (holder.locked ?: holder.accept(model.pluginWeb(carrier)))?.let {
                web = it
                break
            }
        }
    }
    return web ?: holder.locked
}

internal class PluginEntries(
    val page: (@Composable () -> Unit)?,
    private val content: @Composable ((@Composable (Int?) -> Unit)?) -> Unit,
) {
    @Composable
    fun tiles(management: (@Composable (Int?) -> Unit)? = null) = content(management)
}

/** Full-page plugin forms share the Activity surface with the catalogue. There must be no
 * second application window for Home to dismiss, or an interactive list beneath the form. */
@Composable
internal fun PluginEntryHost(page: (@Composable () -> Unit)?, catalogue: @Composable () -> Unit) {
    if (page == null) catalogue() else Surface(Modifier.fillMaxSize().testTag("shell-plugin-page")) { page() }
}

/** Keep the open page outside the lazy row so recycling a tile cannot
 * close a form, and never restore it against a replacement login. */
@Composable
internal fun rememberPluginEntries(
    model: ChatHostModel?, strings: L10n, features: Boolean,
): PluginEntries? {
    val carrier = model?.carrier ?: return null
    val login = model.loginIdentity ?: return null
    val grant = model.pluginEntryGrant ?: return null
    val owner = model.pluginPreferenceHost ?: return null
    if (model.agentOnly || model.safeMode) return null
    fun current() = model.pluginEntryGrant === grant && model.loginIdentity === login && model.owns(carrier) &&
        model.pluginPreferenceHost == owner && !model.safeMode && !model.agentOnly
    val activeWeb = rememberStablePluginWeb(model, carrier, grant)
    var page by remember(login, carrier, owner, grant) { mutableStateOf<PluginHostPage?>(null) }
    val selected = page
    val destination: (@Composable () -> Unit)? = if (selected == null) null else ({
        key(login, carrier, owner, grant, selected) {
            PluginHostPageContent(selected, carrier, strings, { current() && selected === page },
                model.managedLocal, activeWeb, model.safeMode, owner,
                directory = grant.directory,
                onBack = { if (selected === page) page = null })
        }
    })
    return PluginEntries(destination) { management ->
        PluginHostTiles(carrier, strings, ::current, model.managedLocal, activeWeb, model.safeMode, owner, features,
            management, grant.directory) {
            if (current() && page == null) page = it
        }
    }
}
