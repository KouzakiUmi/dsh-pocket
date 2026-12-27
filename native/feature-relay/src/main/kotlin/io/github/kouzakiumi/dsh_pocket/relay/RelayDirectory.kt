package io.github.kouzakiumi.dsh_pocket.relay

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier

private const val PROJECT = "liguobao/ds-harness-remote"

/** Same ordering as remote_screen.dart. Preserve all remaining server ordering. */
internal fun orderedProviders(list: List<OAuthProvider>) = list.sortedBy { it.id != "github" }

class RelayDirectory internal constructor(internal val page: RelayPresenter) {
    val signedIn get() = page.user != null
    val busy get() = page.busy
    val hosts get() = page.hosts.map { RelayBookmark(it.id, it.name.display(), it.online) }
    fun refresh() = page.restoreHost(null, directory = true)
}

/** Keep the sign-in operation and secure prompts alive even when the account
 * card scrolls out of view. Connecting to a particular host stays with the picker. */
@Composable
fun rememberRelayDirectory(s: L10n, local: DshCarrier?, localOrigin: String?, visible: Boolean = true): RelayDirectory {
    val page = rememberRelayPresenter(s, local, localOrigin) { false }
    val directory = remember(page) { RelayDirectory(page) }
    LaunchedEffect(directory) { directory.refresh() }
    DisposableEffect(page) { onDispose { page.dispose() } }
    // A background directory refresh must not consume a return to the parent menu.
    BackHandler(visible && ((page.busy && page.operation != Operation.Load) || page.prompt != null)) { page.cancel() }
    if (visible) RelayDialogs(s, page)
    return directory
}

@Composable
private fun DirectoryIcon(code: Int) {
    val assets = LocalContext.current.assets
    val family = remember(assets) { DshBundledFontLoader.loadBundledFontFamily(assets, FontResolver.FAMILY_DSH_ICONS) }
    Text(code.toChar().toString(), fontFamily = family, fontSize = 18.sp)
}

@Composable
internal fun ProviderButtons(
    s: L10n, list: List<OAuthProvider>, enabled: Boolean, choose: (OAuthProvider?) -> Unit,
) {
    val buttons: List<OAuthProvider?> = if (list.isEmpty()) listOf(null) else orderedProviders(list)
    buttons.forEachIndexed { index, provider ->
        val modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
            .testTag("remote-auth-" + (provider?.id ?: "browser"))
        val label = provider?.let { s.remoteSignInWithProvider(it.name.display()) } ?: s.remoteBrowserSignIn
        val shape = RoundedCornerShape(14.dp)
        val content: @Composable RowScope.() -> Unit = {
            DirectoryIcon(0xe00a)
            Spacer(Modifier.width(8.dp))
            Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (index > 0) Spacer(Modifier.height(8.dp))
        if (index == 0) Button({ choose(provider) }, modifier, enabled = enabled, shape = shape, content = content)
        else FilledTonalButton({ choose(provider) }, modifier, enabled = enabled, shape = shape, content = content)
    }
}

@Composable
fun RelayDirectoryCard(s: L10n, directory: RelayDirectory, enabled: Boolean, manage: () -> Unit) {
    val page = directory.page
    val user = page.user
    var emailSheet by remember(page) { mutableStateOf(false) }
    val active = enabled && !page.busy && page.selected
    LaunchedEffect(user) { if (user != null) emailSheet = false }
    if (user == null) {
        DshSettingsSection(title = "DSH Remote") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                        contentAlignment = Alignment.Center) { DirectoryIcon(0xe073) }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(s.remoteRelaySignInTitle, style = MaterialTheme.typography.titleMedium)
                        Text(s.remoteRelaySignInHelp, style = MaterialTheme.typography.bodySmall,
                            color = DshThemeTokens.colors.textTertiary)
                    }
                }
                Spacer(Modifier.height(14.dp))
                if (page.operation == Operation.Browser) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(s.remoteBrowserSignInPending)
                    TextButton(page::cancel) { Text(s.commonCancel) }
                } else {
                    ProviderButtons(s, page.providers, active, page::browser)
                    TextButton({ emailSheet = true }, Modifier.align(Alignment.CenterHorizontally)
                        .testTag("remote-relay"), enabled = enabled && !page.busy) {
                        Text(s.remoteSelfHostedEmailSignIn, color = DshThemeTokens.colors.textTertiary,
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (page.operation == Operation.Load) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        val context = LocalContext.current
        val server = page.origin?.takeUnless { it == DEFAULT_SERVER }
        Text(if (server == null) s.remoteRelayProvider(PROJECT) else s.remoteRelayProviderServer(PROJECT, server),
            Modifier.clickable {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/" + PROJECT))
                    .addCategory(Intent.CATEGORY_BROWSABLE)) }.onFailure { page.error = "OAUTH_PROVIDER_UNAVAILABLE" }
            }.padding(horizontal = 24.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall,
            color = DshThemeTokens.colors.textTertiary)
        if (emailSheet) ServerLogin(s, page, manage) { emailSheet = false }
    } else {
        val provider = when (user.provider) {
            "github" -> "GitHub"
            "zhihu" -> "知乎"
            "google" -> "Google"
            "password" -> s.remoteEmail
            else -> user.provider?.display()
        }
        DshSettingsSection {
            DshSettingsRow(user.account.display(), Modifier.testTag("remote-relay"),
                subtitle = listOfNotNull("DSH Remote", provider).joinToString(" · "), onClick = manage,
                leading = {
                    Box(Modifier.size(52.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                        contentAlignment = Alignment.Center) { Text(user.account.display().take(1).uppercase()) }
                }, enabled = active, trailing = {
                    TextButton({ page.prompt = RelayPrompt.SignOut }, enabled = active) { Text(s.remoteSignOut) }
                })
        }
    }
    page.error?.let {
        DshSettingsSection {
            DshSettingsRow(s.commonRetry, subtitle = s.relayError(it), enabled = enabled && !page.busy,
                onClick = directory::refresh)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerLogin(s: L10n, page: RelayPresenter, manage: () -> Unit, close: () -> Unit) {
    var server by remember(page.origin) { mutableStateOf(page.server) }
    var email by remember(page.origin) { mutableStateOf("") }
    val selected = page.selected && server.trim() == page.origin
    DshBottomSheet(close, title = s.remoteSelfHostedServer) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(s.remoteSelfHostedSignInHelp)
            OutlinedTextField(server, { if (it.length <= 2048) server = it },
                Modifier.fillMaxWidth().testTag("remote-server"), enabled = !page.busy, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                label = { Text(s.remoteServerAddress) })
            if (!selected) Button({ page.selectServer(server) }, enabled = !page.busy && server.isNotBlank()) {
                Text(s.remoteUseServer)
            }
            if (server != DEFAULT_SERVER) TextButton({ page.selectServer(DEFAULT_SERVER); server = DEFAULT_SERVER },
                enabled = !page.busy) { Text(s.remoteRestoreServer) }
            OutlinedTextField(email, { if (it.length <= 320) email = it },
                Modifier.fillMaxWidth().testTag("remote-email"), enabled = !page.busy, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), label = { Text(s.remoteEmail) })
            Button({ page.prompt = RelayPrompt.Password(email.trim()) }, enabled = selected && !page.busy && email.isNotBlank()) {
                Text(s.commonSignIn)
            }
            TextButton({ close(); manage() }, enabled = !page.busy) { Text(s.remoteManageHosts) }
            page.error?.let { Text(s.relayError(it), color = MaterialTheme.colorScheme.error) }
        }
    }
}
