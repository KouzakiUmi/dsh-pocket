package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal fun Context.forumBrowser(url: String): Boolean = try {
    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    true
} catch (_: Exception) { false }

internal fun JsonObject.categories(): List<JsonObject> =
    rows("categories").filter { it.id() != null && it.id() != id("uncategorized_category_id") }
        .sortedBy { it["position"].presetNumber() ?: 0L }

internal fun JsonObject.writableCategories() = categories().filter { "permission" !in it ||
    it["permission"] == JsonNull || it.id("permission") == 1L }

internal class ForumDraft(val topic: ForumTopic? = null, val reply: JsonObject? = null, val category: Long? = null)

/** Keep the reading position while a sheet, another topic or a reply editor is open. */
internal class ForumVisit(val target: ForumLink) {
    val key = java.util.UUID.randomUUID().toString()
    val detail = mutableStateOf<ForumTopic?>(null)
    val earlier = mutableStateOf(false)
}

private enum class ForumConfirm { Login, Accept, Logout, Address }

/** The shell only holds incoming links in memory. An encrypted browser result
 * is consumed once, never put in route arguments or saved instance state. */
@Composable
fun ForumSettings(
    strings: L10n,
    onBack: () -> Unit,
    link: String? = null,
    onLinkHandled: () -> Unit = {},
    onShare: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val auth = remember { ForumAuth(FlutterSecureSecretStore(app)) }
    val prefs = remember { FlutterSharedPrefsStore(app) }
    val scope = rememberCoroutineScope()
    val s = strings
    var api by remember { mutableStateOf<ForumApi?>(null) }
    var welcome by remember { mutableStateOf<String?>(null) }
    var incoming by remember { mutableStateOf<ForumLink?>(null) }
    var account by remember { mutableStateOf(false) }
    var returnAfterLogin by remember { mutableStateOf<Pair<String, ForumLink>?>(null) }
    var waiting by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var restored by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<ForumConfirm?>(null) }
    var address by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    val host = api
    var site by remember(host) { mutableStateOf(JsonObject(emptyMap())) }
    var user by remember(host) { mutableStateOf<JsonObject?>(null) }
    var draft by remember(host) { mutableStateOf<ForumDraft?>(null) }
    val topics = remember(host) { mutableStateListOf<ForumVisit>() }
    val reading = key(host) { rememberSaveableStateHolder() }
    val home = remember(host) { ForumFeedState(false) }
    val alerts = remember(host) { ForumFeedState(true) }
    var notifications by remember(host) { mutableStateOf(false) }

    LaunchedEffect(host) {
        val destination = returnAfterLogin
        if (host?.signedIn == true && destination != null) {
            returnAfterLogin = null
            if (destination.first == host.base && topics.isEmpty()) topics.add(ForumVisit(destination.second))
        }
    }

    suspend fun restore() {
        val base = withContext(Dispatchers.IO) { prefs.string(FORUM_ADDRESS)?.let(::forumBase) ?: FORUM_DEFAULT }
        address = base
        // Never leave the previous site's login active if a new vault entry is unreadable.
        api = null
        api = ForumApi(base, if (forumTransportAllowed(base)) auth.session(base) else null)
        restored = true
    }

    fun execute(error: String, block: suspend () -> Unit) {
        if (busy || host !== api) return
        busy = true
        confirm = null
        welcome = null
        scope.launch {
            try { block() } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                welcome = if (failure is SecretStoreException) s.harmonyCredentialsUnreadableHint else error
            } finally { busy = false }
        }
    }
    LaunchedEffect(Unit) { execute(s.remoteForumErrOpen) { restore() } }
    LaunchedEffect(link) {
        if (link != null) {
            incoming = forumLink(link)
            onLinkHandled()
        }
    }
    LaunchedEffect(incoming, host, busy, draft) {
        val destination = incoming ?: return@LaunchedEffect
        if (host == null || busy || draft != null) return@LaunchedEffect
        if (destination.payload != null) {
            if (host.signedIn) {
                incoming = null
                welcome = s.stateSignInIncompleteRetry
            } else {
                account = true
                confirm = ForumConfirm.Accept
            }
        } else {
            account = false
            returnAfterLogin = null
            notifications = false
            topics.forEach { reading.removeState(it.key) }
            topics.clear()
            if (destination.topic != null) topics.add(ForumVisit(destination))
            incoming = null
        }
    }
    LaunchedEffect(host, refresh) {
        if (host == null) return@LaunchedEffect
        launch {
            try {
                val latest = host.site()
                if (api === host) site = latest
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                if (api === host) welcome = failure.forumMessage(s)
            }
        }
        val grant = host.grant ?: return@LaunchedEffect
        try {
            val latest = host.user()
            if (api === host) user = latest
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            if (api !== host) return@LaunchedEffect
            if (failure is ForumError && failure.status in setOf(401, 403, 404)) {
                try { auth.clear(host.base, grant) } catch (e: Exception) {
                    if (e is CancellationException) throw e
                }
                if (api === host) {
                    forumDrafts.retire(host)
                    api = ForumApi(host.base, null)
                    confirm = null
                    welcome = s.stateSignInExpired
                }
            } else welcome = failure.forumMessage(s)
        }
    }

    if (host == null) {
        DshSettingsScaffold(s.remoteForum, onNavigateBack = onBack, backContentDescription = s.commonBack) {
            item {
                if (busy || (!restored && welcome == null)) LinearProgressIndicator(Modifier.fillMaxWidth())
                else DshSettingsSection {
                    DshSettingsRow(s.commonRetry, subtitle = welcome,
                        onClick = { execute(s.remoteForumErrOpen) { restore() } })
                }
            }
        }
        return
    }

    fun back() {
        when {
            account -> { account = false; address = host.base; if (!waiting) returnAfterLogin = null }
            topics.isNotEmpty() -> reading.removeState(topics.removeAt(topics.lastIndex).key)
            notifications -> notifications = false
            else -> onBack()
        }
    }

    fun visit(target: ForumLink) {
        if (target.topic == null) return
        if (topics.size >= 16) reading.removeState(topics.removeAt(0).key)
        topics.add(ForumVisit(target))
    }

    BackHandler(enabled = draft == null) { back() }
    key(host) {
        val composing = draft
        val topic = topics.lastOrNull()
        when {
            composing != null -> ForumComposer(host, s, site, composing, onBack = { draft = null },
                onPublishedReply = { post ->
                    if (topic != null && topic.target.topic == post.id("topic_id")) {
                        val before = topic.detail.value
                        topic.detail.value = if (post.id() == null) null else before?.withReply(post)
                    }
                }) { published ->
                draft = null
                home.results = null
                welcome = null
                if (published != null) {
                    if (topic?.target?.topic != published) visit(ForumLink(published))
                } else welcome = s.remoteForumPendingApproval
                refresh++
            }
            account -> ForumAccountPage(host, user, s, welcome, address, busy, waiting, ::back,
                edit = { address = it }, login = { confirm = ForumConfirm.Login },
                cancel = { execute(s.stateSignInIncompleteRetry) { auth.cancel(host.base); waiting = false } },
                logout = { confirm = ForumConfirm.Logout }, update = {
                    val next = forumBase(address.ifBlank { FORUM_DEFAULT })
                    when {
                        next == null -> welcome = s.remoteForumErrAddress
                        !forumTransportAllowed(next) -> welcome = s.speechInsecure
                        else -> confirm = ForumConfirm.Address
                    }
                }, reload = { welcome = null; refresh++ })
            topic != null -> reading.SaveableStateProvider(topic.key) {
                ForumTopicPage(host, s, topic, welcome, ::back, ::visit, onShare,
                    onLogin = { returnAfterLogin = host.base to topic.target; account = true },
                    reply = { draft = it }, refreshUser = { refresh++ })
            }
            else -> reading.SaveableStateProvider(if (notifications) "notifications" else "feed") {
                ForumFeedPage(host, s, site, user, if (notifications) alerts else home, welcome, ::back, ::visit,
                    onAccount = { account = true }, onAlerts = { notifications = true },
                    onPost = { draft = ForumDraft(category = it) }, refreshUser = { welcome = null; refresh++ })
            }
        }
    }

    val action = confirm ?: return
    val accepted = incoming
    val base = forumBase(address.ifBlank { FORUM_DEFAULT }) ?: host.base
    val title = when (action) {
        ForumConfirm.Login, ForumConfirm.Accept -> s.remoteForumSignIn
        ForumConfirm.Logout -> s.commonSignOut
        ForumConfirm.Address -> s.remoteForumAddress
    }
    val body = when (action) {
        ForumConfirm.Login, ForumConfirm.Accept -> "${host.base}\n\n${s.remoteForumSignInBenefits}"
        ForumConfirm.Logout -> "${host.base}\n${user?.field("username").orEmpty()}"
        ForumConfirm.Address -> base
    }
    DshConfirmDialog(title, body, s.commonConfirm, s.commonCancel, onConfirm = {
        if (action == confirm && host === api) when (action) {
            ForumConfirm.Login -> execute(s.stateSignInStartFailed) {
                val url = auth.begin(host.base)
                currentCoroutineContext().ensureActive()
                waiting = context.forumBrowser(url)
                if (!waiting) {
                    auth.cancel(host.base)
                    welcome = s.stateBrowserOpenFailed
                }
            }
            ForumConfirm.Accept -> execute(s.stateSignInIncompleteRetry) {
                check(accepted === incoming)
                val payload = checkNotNull(accepted?.payload)
                incoming = null
                auth.accept(host.base, payload)
                restore()
                waiting = false
                account = false
                welcome = s.remoteForumSignedIn
            }
            ForumConfirm.Logout -> execute(s.stateForumServerError) {
                auth.clear(host.base, checkNotNull(host.grant))
                forumDrafts.retire(host)
                api = ForumApi(host.base, null)
                // Forget locally even when best-effort revocation is offline.
                try { host.revoke() } catch (e: Exception) { if (e is CancellationException) throw e }
            }
            ForumConfirm.Address -> execute(s.remoteForumErrAddress) {
                auth.cancel(host.base)
                returnAfterLogin = null
                withContext(Dispatchers.IO) {
                    check(if (base == FORUM_DEFAULT) prefs.remove(FORUM_ADDRESS) else prefs.putString(FORUM_ADDRESS, base))
                }
                waiting = false
                restore()
            }
        }
    }, onDismiss = {
        if (action == ForumConfirm.Accept) {
            incoming = null
            execute(s.stateSignInIncompleteRetry) { auth.cancel(host.base); waiting = false }
        }
        confirm = null
    }, destructive = action == ForumConfirm.Logout)
}

@Composable
private fun ForumAccountPage(
    api: ForumApi, user: JsonObject?, s: L10n, message: String?, address: String, busy: Boolean, waiting: Boolean,
    onBack: () -> Unit, edit: (String) -> Unit, login: () -> Unit, cancel: () -> Unit, logout: () -> Unit,
    update: () -> Unit, reload: () -> Unit,
) {
    val username = user?.field("username")
    val summary by produceState<JsonObject?>(null, api, username) {
        if (username != null) try { value = api.summary(username) } catch (e: Exception) {
            if (e is CancellationException) throw e
        }
    }
    DshSettingsScaffold(s.remoteForumSettings, onNavigateBack = onBack, backContentDescription = s.commonBack,
        actions = { TextButton(onClick = reload, enabled = !busy) { Text(s.engineAccountRefresh) } }) {
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (message != null) item { Text(message, Modifier.padding(16.dp)) }
        item {
            DshSettingsSection(title = s.remoteForumAccount) {
                if (api.signedIn) {
                    DshSettingsRow(user?.field("name") ?: username ?: s.commonSignedIn,
                        subtitle = username?.let { "@$it" })
                    summary?.let { stats ->
                        DshSettingsRow(s.remoteForumTopic, value = (stats.id("topic_count") ?: 0).toString())
                        DshSettingsRow(s.remoteForumPost, value = (stats.id("post_count") ?: 0).toString())
                        DshSettingsRow(s.remoteForumLikesReceived, value = (stats.id("likes_received") ?: 0).toString())
                        DshSettingsRow(s.remoteForumDaysVisited, value = (stats.id("days_visited") ?: 0).toString())
                    }
                    DshSettingsRow(s.commonSignOut, enabled = !busy, danger = true, onClick = logout)
                } else {
                    DshSettingsRow(if (waiting) s.remoteReopenBrowser else s.remoteForumSignIn,
                        subtitle = if (waiting) s.remoteForumFinishSignIn else s.remoteForumSignInBenefits,
                        enabled = !busy && api.secure, onClick = login, modifier = Modifier.testTag("forum-login"))
                    if (waiting) DshSettingsRow(s.commonCancel, enabled = !busy, onClick = cancel)
                }
            }
        }
        item {
            DshSettingsSection(title = s.remoteForumAddress, footer = s.remoteForumDefaultAddress(FORUM_DEFAULT)) {
                OutlinedTextField(address, { if (it.length <= 1024) edit(it) }, singleLine = true, enabled = !busy,
                    modifier = Modifier.padding(16.dp).fillMaxWidth().testTag("forum-address"))
                DshSettingsRow(s.commonSave, enabled = !busy && address != api.base, onClick = update)
                DshSettingsRow(s.remoteRestoreDefault, enabled = !busy, onClick = { edit(FORUM_DEFAULT) })
            }
        }
    }
}
