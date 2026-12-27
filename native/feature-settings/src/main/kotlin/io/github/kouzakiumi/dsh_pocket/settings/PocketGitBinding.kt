package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsIconBadge
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Owned by the phone application. No host or PR panel can provide this callback. */
class PocketGitBinding internal constructor(
    private val account: PullAccount, private val bind: (String?) -> Boolean,
) {
    constructor(context: Context, bind: (String?) -> Boolean) : this(
        PullAccount(FlutterSecureSecretStore(context.applicationContext), binding = GithubBinding.Tools), bind,
    )
    init { require(account.binding == GithubBinding.Tools) }

    private val operations = Mutex()
    private var checking by mutableStateOf(false)
    private var failed by mutableStateOf(false)
    private var request by mutableIntStateOf(0)
    private var lastSession: Any? = null
    private var nextCheck = 0L
    private var completedRequest = -1

    internal suspend fun sync(force: Boolean) = operations.withLock {
        if (!force && completedRequest == request && account.restored && account.grant?.session === lastSession &&
            System.currentTimeMillis() < nextCheck) return@withLock
        checking = true
        try {
            val attempt = request
            failed = try {
                !account.syncTools(bind)
            } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) {
                // A transient network failure must not erase the last verified binding.
                true
            }
            lastSession = account.grant?.session
            completedRequest = attempt
            val now = System.currentTimeMillis()
            val due = account.grant?.refreshAt?.takeIf { it > now } ?: Long.MAX_VALUE
            nextCheck = if (failed) now + 60_000L else minOf(now + 900_000L, due)
        } finally {
            checking = false
        }
    }

    internal suspend fun forget(expected: PullGrant): Boolean = operations.withLock {
        if (expected.session !== account.grant?.session) return@withLock false
        withContext(NonCancellable) {
            account.signOut(expected)
            failed = !runCatching { bind(null) }.getOrDefault(false)
            lastSession = null
            !failed
        }
    }

    @Composable
    fun Observe() {
        var visible by remember { mutableStateOf(false) }
        LifecycleStartEffect(this) {
            visible = true
            onStopOrDispose { visible = false }
        }
        val session = account.grant?.session
        LaunchedEffect(this, visible, request, session) {
            if (!visible) return@LaunchedEffect
            while (isActive) {
                sync(false)
                if (account.grant == null && !failed) break
                delay((nextCheck - System.currentTimeMillis()).coerceIn(1000L, 900_000L))
            }
        }
    }

    @Composable
    fun Banner(s: L10n) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val grant = account.grant
        var prompt by remember { mutableStateOf(false) }
        var logout by remember { mutableStateOf<PullGrant?>(null) }
        val detail = when {
            !account.restored -> s.pocketGitRestoring
            prompt -> s.githubSignInWaiting
            checking -> s.pocketGitSyncing
            grant == null -> if (failed) s.pocketGitClearFailed else s.pocketGitConnect
            else -> "@" + grant.login + " · " + if (failed) s.pocketGitSyncFailed else s.pocketGitConnected
        }
        DshSettingsSection {
            DshSettingsRow(s.pocketGitLogin, Modifier.testTag("settings-github-account"),
                leading = { DshSettingsIconBadge(tintIndex = 2) { ChatGlyph(0xe07b, color = LocalContentColor.current) } },
                subtitle = detail, enabled = account.restored && !checking, showChevron = false,
                onClick = { if (grant == null) prompt = true else logout = grant },
                trailing = {
                    if (!checking && (grant != null || failed)) TextButton(onClick = { request++ }) {
                        Text(if (failed) s.commonRetry else s.agentCheckAgain)
                    }
                })
        }
        if (prompt) PullSignIn(account, s, { prompt }, s.pocketGitLogin, s.pocketGitDetails) { prompt = false }
        logout?.let { owner ->
            AlertDialog(onDismissRequest = { logout = null }, title = { Text(s.githubAccountLine(owner.login)) },
                text = { Text(s.pocketGitDisconnect) },
                dismissButton = { TextButton(onClick = { logout = null }) { Text(s.commonCancel) } },
                confirmButton = {
                    Button(onClick = {
                        logout = null
                        scope.launch {
                            val message = try {
                                if (forget(owner)) s.githubAccountSignedOut else s.pocketGitClearFailed
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) { s.githubAccountSignOutFailed }
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        }
                    }) { Text(s.githubAccountSignOut) }
                })
        }
    }
}
