package io.github.kouzakiumi.dsh_pocket.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.Html
import android.text.style.ImageSpan
import android.text.style.URLSpan
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceFilePayload
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceFileStat
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val SHARE_LANDING = "https://go.chimneys.ai/share/#"

/** Pass only recognized share links to the separate review/import page. */
internal fun forumShare(text: String): String? {
    if (text.length !in 1..1_048_576) return null
    val prefixes = listOf(SHARE_LANDING, "https://go.dshtui.com/share/#", "https://ccch1mneyyy.github.io/dsh-go/share/#",
        "dshgo://share/plugin?", "dshgo://share/profile?")
    val prefix = prefixes.firstOrNull { text.startsWith(it) } ?: return null
    val query = text.removePrefix(prefix)
    if (!query.matches(Regex("""(?:p=[A-Za-z0-9_.-]+\.[A-Za-z0-9_-]{8}|gist=[0-9a-f]{20,40}&c=[A-Za-z0-9_-]{8})"""))) return null
    return SHARE_LANDING + query
}

internal fun Context.copyForumLink(value: String) {
    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", value))
}

private class ForumBody(val text: String, val links: List<String>, val images: List<String>)

/** Never load cooked HTML in a WebView or let a link/asset inherit the forum's key. */
private fun forumBody(raw: String): ForumBody {
    val spans = Html.fromHtml(raw.take(200_000), Html.FROM_HTML_MODE_LEGACY)
    return ForumBody(
        spans.toString().replace("\uFFFC", "").trim(),
        spans.getSpans(0, spans.length, URLSpan::class.java).mapNotNull { it.url }.distinct().take(48),
        spans.getSpans(0, spans.length, ImageSpan::class.java).mapNotNull { it.source }.distinct().take(24),
    )
}

@Composable
private fun ForumBodyView(
    api: ForumApi, raw: String, s: L10n, navigate: (ForumLink) -> Unit, share: (String) -> Unit,
    image: (String) -> Unit, browser: (String) -> Unit,
) {
    val body by produceState<ForumBody?>(null, raw) {
        value = withContext(Dispatchers.Default) {
            try { forumBody(raw) } catch (_: Exception) { ForumBody(s.remoteForumEmbed, emptyList(), emptyList()) }
        }
    }
    val content = body
    if (content == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else {
        if (content.text.isNotBlank()) SelectionContainer {
            Column { for (chunk in content.text.chunked(4096)) Text(chunk) }
        }
        for (value in (content.images + content.links).distinct()) {
            val card = forumShare(value)
            if (card != null) {
                OutlinedButton(onClick = { share(card) }) { Text(s.stateShareCode) }
                continue
            }
            val internal = forumLink(value)?.takeIf { it.topic != null }
            if (internal != null) {
                TextButton(onClick = { navigate(internal) }) { Text("${s.remoteForumTopic} #${internal.topic}") }
                continue
            }
            val url = when {
                value.startsWith("//") -> "https:$value".toHttpUrlOrNull()
                value.startsWith("/") && !value.startsWith(api.root.encodedPath.trimEnd('/') + "/") ->
                    (api.base + value).toHttpUrlOrNull()
                else -> (api.base + "/").toHttpUrl().resolve(value)
            } ?: continue
            if (url.username.isNotEmpty() || url.password.isNotEmpty() || !url.isHttps && !url.toString().startsWith(api.base + "/")) continue
            val target = url.toString()
            val local = target.removePrefix(api.base)
            val topic = if (local.startsWith("/t/")) forumLink("dshgo://forum" + local.substringBefore('?').substringBefore('#')) else null
            when {
                topic != null -> TextButton(onClick = { navigate(topic) }) { Text("${s.remoteForumTopic} #${topic.topic}") }
                target.startsWith("${api.base}/uploads/") && value in content.images ->
                    OutlinedButton(onClick = { image(target) }) { Text(s.remoteForumImage) }
                else -> TextButton(onClick = { browser(target) }) { Text("${s.webOpenInBrowser} · ${url.host}") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForumTopicPage(
    api: ForumApi, s: L10n, route: ForumVisit, notice: String?, onBack: () -> Unit, visit: (ForumLink) -> Unit,
    share: (String) -> Unit, onLogin: () -> Unit, reply: (ForumDraft) -> Unit, refreshUser: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val target = route.target
    val id = checkNotNull(target.topic)
    var state by route.detail
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pagingError by remember { mutableStateOf<String?>(null) }
    var more by remember { mutableStateOf<Long?>(null) }
    var browser by remember { mutableStateOf<String?>(null) }
    var image by remember { mutableStateOf<WorkspacePage.Media?>(null) }
    var message by remember { mutableStateOf(notice) }
    var showEarlier by route.earlier

    fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        message = null
        scope.launch {
            try { block() } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = failure.forumMessage(s)
                if (failure is ForumError && failure.status in setOf(401, 403)) refreshUser()
            } finally { busy = false }
        }
    }
    fun reload() = perform {
        pagingError = null
        state = api.topic(id, target.post)
    }
    fun next(topic: ForumTopic) = perform {
        pagingError = null
        try {
            state = api.more(topic)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            pagingError = e.forumMessage(s)
            if (e is ForumError && e.status in setOf(401, 403)) refreshUser()
        }
    }
    fun showImage(url: String) = perform {
        val bytes = api.image(url)
        image = WorkspacePage.Media(WorkspaceFileKind.Image,
            WorkspaceFilePayload(bytes, WorkspaceFileStat(null, null, bytes.size.toLong())))
    }
    fun link(number: Long? = null): String {
        val slug = state?.info?.field("slug")?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]+")) } ?: "topic"
        return api.base + "/t/$slug/$id" + if (number != null && number > 1) "/$number" else ""
    }
    fun copy(number: Long?) {
        context.copyForumLink(link(number))
        message = s.remoteLinkCopied
    }

    LaunchedEffect(api, route) { if (state == null) reload() }
    val topic = state
    DshSettingsScaffold(
        s.remoteForumTopic, onNavigateBack = onBack, backContentDescription = s.commonBack,
        modifier = Modifier.testTag("forum-topic"),
        actions = {
            TextButton(onClick = ::reload, enabled = !busy) { Text(s.engineAccountRefresh) }
            TextButton(onClick = {
                try {
                    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link(target.post))
                    context.startActivity(Intent.createChooser(intent, s.commonShare))
                } catch (_: Exception) { error = s.remoteForumErrOpen }
            }) { Text(s.commonShare) }
        },
        bottomBar = {
            if (topic != null && !topic.closed) {
                Button(onClick = { if (api.signedIn) reply(ForumDraft(topic)) else onLogin() },
                    enabled = !busy && (!api.signedIn || topic.canReply),
                    modifier = Modifier.navigationBarsPadding().padding(12.dp).fillMaxWidth().testTag("forum-reply")) {
                    Text(if (api.signedIn) s.commonReply else s.remoteForumSignInToReply)
                }
            }
        },
    ) {
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        error?.let { reason -> item {
            DshSettingsSection { DshSettingsRow(s.commonRetry, subtitle = reason, enabled = !busy, onClick = ::reload) }
        } }
        message?.let { item { Text(it, Modifier.padding(16.dp)) } }
        if (topic == null) return@DshSettingsScaffold
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(topic.info.forumTitle(), style = MaterialTheme.typography.headlineSmall)
                if (topic.closed) Text(s.remoteForumTopicClosed)
                Row {
                    TextButton(onClick = { copy(null) }) { Text(s.commonCopyLink) }
                    TextButton(onClick = { browser = link(target.post) }) { Text(s.webOpenInBrowser) }
                }
            }
        }
        val floor = target.post
        val start = if (showEarlier || floor == null) 0 else
            topic.posts.indexOfFirst { (it.id("post_number") ?: 0L) >= floor }.coerceAtLeast(0)
        if (start > 0) item {
            TextButton(onClick = { showEarlier = true }, modifier = Modifier.fillMaxWidth()) {
                Text(s.commonMore + " · #1 – #" + (topic.posts[start - 1].id("post_number") ?: start))
            }
        }
        val ordered = topic.posts.drop(start)
        items(ordered.size, key = { index -> checkNotNull(ordered[index].id()) }) { index ->
            if (index == (ordered.size - 2).coerceAtLeast(0)) {
                LaunchedEffect(topic.missing.firstOrNull(), busy, pagingError) {
                    if (topic.missing.isNotEmpty() && !busy && pagingError == null && error == null) next(topic)
                }
            }
            val post = ordered[index]
            val postId = checkNotNull(post.id())
            val number = post.id("post_number")
            val deleted = post.flag("user_deleted") || post.field("deleted_at") != null
            val hidden = post.flag("hidden")
            val author = post.field("username") ?: s.remoteForumSomeone
            val summary = post.rows("actions_summary").firstOrNull { it.id() == 2L }
            val liked = post["liked"].presetFlag() ?: (summary?.flag("acted") == true || post.flag("current_user_used_main_reaction"))
            val count = post["like_count"].presetNumber() ?: summary?.id("count") ?: 0L
            val bookmark = topic.bookmark(post)
            val title = listOfNotNull(number?.let { "#$it" }, "@$author", forumTime(post.field("created_at"), s))
                .joinToString(s.remoteForumSemanticsSeparator)
            DshSettingsSection(title = title, modifier = Modifier.testTag("forum-post-$postId")) {
                Column(Modifier.padding(16.dp)) {
                    val response = post.nested("reply_to_user").field("username")
                    if (response != null) Text(s.remoteForumReplyTo(response), style = MaterialTheme.typography.labelMedium)
                    when {
                        deleted -> Text(s.remoteForumPostDeleted)
                        hidden -> Text(s.remoteForumPostHidden)
                        post.field("action_code") != null -> Text(post.action(s))
                        else -> ForumBodyView(api, post.field("cooked").orEmpty(), s, visit, share, ::showImage, { browser = it })
                    }
                }
                if (!deleted && !hidden) Row(Modifier.horizontalScroll(rememberScrollState())) {
                    val permitted = "liked" in post || summary?.get(if (liked) "can_undo" else "can_act").presetFlag() != false
                    TextButton(enabled = !busy && permitted && !post.flag("yours"), onClick = {
                        if (!api.signedIn) onLogin() else perform {
                            state = topic.replace(JsonObject(post + mapOf("liked" to JsonPrimitive(!liked),
                                "like_count" to JsonPrimitive((count + if (liked) -1L else 1L).coerceAtLeast(0L)))))
                            try { api.like(postId, liked) } catch (e: Exception) {
                                state = topic
                                throw e
                            }
                        }
                    }) { Text((if (liked) s.remoteForumUnlike else s.remoteForumLike) + " · $count") }
                    if ((topic.canReply || !api.signedIn && !topic.closed) && number != null) TextButton(enabled = !busy, onClick = {
                        if (!api.signedIn) onLogin() else reply(ForumDraft(topic, post))
                    }) { Text(s.commonReply) }
                    TextButton(enabled = !busy && (bookmark != null || !post.flag("bookmarked")), onClick = {
                        if (!api.signedIn) onLogin() else perform {
                            state = topic.replace(JsonObject(post + ("bookmarked" to JsonPrimitive(bookmark == null))))
                            val changed = try { api.bookmark(postId, bookmark) } catch (e: Exception) {
                                state = topic
                                throw e
                            }
                            state = topic.replace(JsonObject(post + mapOf("bookmark_id" to JsonPrimitive(changed),
                                "bookmarked" to JsonPrimitive(changed != null))))
                            message = if (changed != null) s.remoteForumBookmarkAdded else s.remoteForumBookmarkRemoved
                        }
                    }) {
                        val active = post["bookmarked"].presetFlag() ?: (bookmark != null)
                        Text(if (active) s.remoteForumRemoveBookmark else s.remoteForumBookmark)
                    }
                    if (number != null) TextButton(onClick = { more = number }) { Text(s.commonMore) }
                }
            }
        }
        if (topic.missing.isNotEmpty()) item {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            else DshSettingsRow(if (pagingError != null) s.commonRetry else s.commonMore,
                subtitle = pagingError, onClick = { next(topic) })
        }
    }
    more?.let { number ->
        DshBottomSheet({ more = null }, title = "#$number") {
            DshSettingsRow(s.commonCopyLink, onClick = { more = null; copy(number) })
            DshSettingsRow(s.commonOpenInWeb, onClick = { more = null; browser = link(number) })
        }
    }
    browser?.let { address ->
        DshConfirmDialog(s.webOpenInBrowser, address.substringBefore('#').take(600), s.commonConfirm, s.commonCancel,
            onDismiss = { browser = null }, onConfirm = {
                browser = null
                if (!context.forumBrowser(address)) error = s.stateBrowserOpenFailed
            })
    }
    image?.let { media ->
        Dialog(onDismissRequest = { image = null }) {
            Surface {
                LazyColumn {
                    workspaceFileMedia(media, s.remoteForumImage, s)
                    item { TextButton(onClick = { image = null }) { Text(s.commonClose) } }
                }
            }
        }
    }
}

private fun JsonObject.action(s: L10n) = when (field("action_code")) {
    "pinned", "pinned_globally" -> s.remoteForumActionPinned
    "unpinned", "unpinned_globally" -> s.remoteForumActionUnpinned
    "closed.enabled" -> s.remoteForumActionClosed
    "closed.disabled" -> s.remoteForumActionReopened
    "autoclosed.enabled" -> s.remoteForumActionAutoClosed
    "autoclosed.disabled" -> s.remoteForumActionAutoOpened
    "archived.enabled" -> s.remoteForumActionArchived
    "archived.disabled" -> s.remoteForumActionUnarchived
    "visible.enabled" -> s.remoteForumActionListed
    "visible.disabled" -> s.remoteForumActionUnlisted
    "split_topic" -> s.remoteForumActionSplit
    "banner.enabled" -> s.remoteForumActionBanner
    "banner.disabled" -> s.remoteForumActionRemoveBanner
    else -> s.remoteForumActionUpdated
}
