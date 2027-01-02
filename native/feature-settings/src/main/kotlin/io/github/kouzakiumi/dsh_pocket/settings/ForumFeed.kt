package io.github.kouzakiumi.dsh_pocket.settings

import android.text.Html
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal fun String.forumPlain() = if ('<' in this || '&' in this) {
    Html.fromHtml(take(2048), Html.FROM_HTML_MODE_COMPACT).toString().trim()
} else take(2048)

internal fun JsonObject.forumTitle() = (field("title") ?: field("fancy_title")).orEmpty().forumPlain()

internal fun forumTime(raw: String?, s: L10n): String? = runCatching {
    val instant = Instant.parse(raw ?: return null)
    val minutes = (System.currentTimeMillis() - instant.toEpochMilli()) / 60_000L
    when {
        minutes < 1 -> s.remoteForumJustNow
        minutes < 60 -> s.remoteForumMinutesAgo(minutes)
        minutes < 1440 -> s.remoteForumHoursAgo(minutes / 60)
        minutes < 10080 -> s.remoteForumDaysAgo(minutes / 1440)
        else -> instant.atZone(ZoneId.systemDefault()).toLocalDate().toString()
    }
}.getOrNull()

private val notificationIds = mapOf(
    1L to "mentioned", 2L to "replied", 3L to "quoted", 4L to "edited", 5L to "liked", 6L to "private_message",
    7L to "invited_to_private_message", 9L to "posted", 10L to "moved_post", 11L to "linked", 12L to "granted_badge",
    13L to "invited_to_topic", 15L to "group_mentioned", 17L to "watching_first_post", 18L to "topic_reminder",
    19L to "liked_consolidated", 20L to "post_approved", 24L to "bookmark_reminder", 25L to "reaction",
)

internal fun JsonObject.notificationTitle(site: JsonObject, s: L10n): String {
    val data = nested("data")
    val who = data.field("display_username") ?: data.field("original_username") ?: data.field("username")
        ?: s.remoteForumSomeone
    val number = id("notification_type") ?: 0L
    val type = site.nested("notification_types").entries.firstOrNull { it.value.presetNumber() == number }?.key
        ?: notificationIds[number]
    val count = data.id("count") ?: 1L
    return when (type) {
        "mentioned" -> s.remoteForumNotificationMention(who)
        "group_mentioned" -> s.remoteForumNotificationGroupMention(who)
        "replied" -> s.remoteForumNotificationReply(who)
        "quoted" -> s.remoteForumNotificationQuote(who)
        "edited" -> s.remoteForumNotificationEdit(who)
        "liked" -> if (count > 1) s.remoteForumNotificationLikes(who, count) else s.remoteForumNotificationLike(who)
        "liked_consolidated" -> s.remoteForumNotificationLikedPosts(who, count)
        "reaction" -> s.remoteForumNotificationReaction(who)
        "private_message" -> s.remoteForumNotificationMessage(who)
        "invited_to_private_message" -> s.remoteForumNotificationMessageInvite(who)
        "invited_to_topic" -> s.remoteForumNotificationTopicInvite(who)
        "posted" -> s.remoteForumNotificationNewReply(who)
        "watching_first_post" -> s.remoteForumNotificationNewTopic(who)
        "linked" -> s.remoteForumNotificationLink(who)
        "granted_badge" -> s.remoteForumNotificationBadge(data.field("badge_name").orEmpty())
        "moved_post" -> s.remoteForumNotificationMoved(who)
        "bookmark_reminder" -> s.remoteForumBookmarkReminder
        "topic_reminder" -> s.remoteForumTopicReminder
        "post_approved" -> s.remoteForumPostApproved
        "admin_problems" -> s.remoteForumAdminProblems
        else -> s.remoteForumNewNotification
    }
}

/** Retain the user's filter and results while reading a topic. The entire value
 * belongs to one ForumApi instance and is dropped on account or site changes. */
internal class ForumFeedState(notifications: Boolean) {
    var filter by mutableStateOf(ForumFeed(notifications = notifications))
    var query by mutableStateOf("")
    var results by mutableStateOf<List<JsonObject>?>(null)
    var next by mutableStateOf<Int?>(null)
    var canPost by mutableStateOf<Boolean?>(null)
}

@Composable
internal fun ForumFeedPage(
    api: ForumApi, s: L10n, site: JsonObject, user: JsonObject?, state: ForumFeedState, notice: String?,
    onBack: () -> Unit, visit: (ForumLink) -> Unit, onAccount: () -> Unit, onAlerts: () -> Unit,
    onPost: (Long?) -> Unit, refreshUser: () -> Unit,
) {
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val route = state.filter
    val notifications = route.notifications
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pagingError by remember { mutableStateOf<String?>(null) }
    var markAll by remember { mutableStateOf(false) }
    val categories = remember(site) { site.categories() }

    fun perform(block: suspend () -> Unit) {
        if (loading) return
        loading = true
        error = null
        scope.launch {
            try { block() } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = e.forumMessage(s)
            } finally { loading = false }
        }
    }
    fun load(filter: ForumFeed = route, page: Int = 0) = perform {
        pagingError = null
        if (state.filter != filter) {
            state.results = null
            state.next = null
            state.filter = filter
            state.canPost = null
        }
        val result = try {
            api.feed(filter, page)
        } catch (e: Exception) {
            if (e is CancellationException || page == 0) throw e
            pagingError = e.forumMessage(s)
            return@perform
        }
        val previous = if (page == 0) emptyList() else state.results.orEmpty()
        val merged = (previous + result.rows).filter { it.id() != null }.distinctBy { it.id() to it.id("post_number") }
        state.next = if (result.more && merged.size > previous.size) page + if (notifications) result.rows.size else 1 else null
        state.results = merged
        if (page == 0) state.canPost = result.canPost
    }
    fun search() {
        focus.clearFocus()
        load(ForumFeed(search = state.query.trim().ifBlank { null }))
    }

    LaunchedEffect(state) { if (state.results == null || notifications) load() }
    DshSettingsScaffold(
        if (notifications) s.remoteForumNotifications else s.remoteForum,
        onNavigateBack = onBack, backContentDescription = s.commonBack, modifier = Modifier.testTag("forum-feed"),
        actions = {
            TextButton(enabled = !loading, onClick = { refreshUser(); load() }) { Text(s.engineAccountRefresh) }
        },
        bottomBar = {
            if (!notifications && user != null && state.canPost != false && user["can_create_topic"] != JsonPrimitive(false)) {
                Button(onClick = { onPost(route.category?.id()) }, enabled = !loading,
                    modifier = Modifier.navigationBarsPadding().padding(12.dp).fillMaxWidth().testTag("forum-new")) {
                    Text(s.remoteForumNewTopic)
                }
            }
        },
    ) {
        if (!notifications) {
            item {
                DshSettingsSection {
                    DshSettingsRow(user?.field("username") ?: if (api.signedIn) s.remoteForumAccount else s.remoteForumSignIn,
                        subtitle = api.base, onClick = onAccount, modifier = Modifier.testTag("forum-account"))
                    if (api.signedIn) DshSettingsRow(s.remoteForumNotifications, onClick = onAlerts,
                        modifier = Modifier.testTag("forum-notifications"),
                        value = user?.unread()?.takeIf { it > 0 }?.let { s.remoteForumUnreadCount(it) })
                }
            }
            item {
                Row(Modifier.padding(horizontal = 16.dp)) {
                    OutlinedTextField(state.query, { state.query = it.take(512) }, singleLine = true,
                        label = { Text(s.remoteForumSearchHint) }, modifier = Modifier.weight(1f).testTag("forum-search"),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { search() }))
                    TextButton(onClick = ::search, enabled = !loading, modifier = Modifier.align(androidx.compose.ui.Alignment.CenterVertically)) {
                        Text(s.remoteForumSearch)
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val filters = listOf(ForumFeed() to s.remoteForumLatest, ForumFeed(top = true) to s.remoteForumTop) +
                        categories.filter { it.id("parent_category_id") == null && it.field("slug") != null }
                            .map { ForumFeed(category = it) to it.field("name").orEmpty().forumPlain() }
                    for ((filter, label) in filters) FilterChip(selected = route == filter, enabled = !loading,
                        onClick = { state.query = ""; load(filter) }, label = { Text(label) })
                }
            }
        } else if (state.results.orEmpty().any { !it.flag("read") }) item {
            TextButton(onClick = { markAll = true }, enabled = !loading, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(s.remoteForumMarkAllRead)
            }
        }
        if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (notice != null) item { Text(notice, Modifier.padding(16.dp)) }
        error?.let { reason -> item {
            DshSettingsSection { DshSettingsRow(s.commonRetry, subtitle = reason, danger = true, onClick = { load() }) }
        } }
        val entries = state.results.orEmpty()
        if (!loading && error == null && state.results != null && entries.isEmpty()) item {
            Text(when {
                notifications -> s.remoteForumNoNotifications
                route.search != null -> s.remoteForumNoSearchResults(route.search)
                else -> s.remoteForumNoTopics
            }, Modifier.padding(16.dp))
        }
        items(entries.size) { i ->
            // Only the home and notification feeds page on approach. Search retains its manual pagination.
            if (route.search == null && i == (entries.size - 3).coerceAtLeast(0)) {
                val next = state.next
                LaunchedEffect(route, next, loading, pagingError) {
                    if (next != null && !loading && pagingError == null && error == null) load(page = next)
                }
            }
            val row = entries[i]
            val id = if (notifications) row.id("topic_id") else row.id()
            val unread = notifications && !row.flag("read")
            val subtitle = if (notifications) listOfNotNull(
                (row.field("fancy_title") ?: row.nested("data").field("topic_title"))?.forumPlain(),
                if (unread) s.remoteForumUnread else null, forumTime(row.field("created_at"), s),
            ) else listOfNotNull(
                (row.field("blurb") ?: row.field("excerpt"))?.forumPlain(),
                categories.firstOrNull { it.id() == row.id("category_id") }?.field("name"),
                row.field("username") ?: row.field("last_poster_username"),
                s.remoteForumReplyCount(row.id("posts_count")?.minus(1) ?: row.id("reply_count") ?: 0L),
                row.id("unread_posts")?.let { s.remoteForumNewReplyCount(it) },
                forumTime(row.field("last_posted_at") ?: row.field("bumped_at"), s),
            )
            DshSettingsSection {
                DshSettingsRow(if (notifications) row.notificationTitle(site, s) else row.forumTitle(),
                    subtitle = subtitle.joinToString(s.remoteForumSemanticsSeparator), enabled = !loading && (id != null || unread),
                    modifier = Modifier.testTag("forum-item-${row.id()}"), onClick = {
                        fun navigate() { if (id != null) visit(ForumLink(id, row.id("post_number"))) }
                        if (!unread) navigate()
                        else perform {
                            try {
                                api.mark(checkNotNull(row.id()))
                                state.results = entries.map { if (it === row) JsonObject(it + ("read" to JsonPrimitive(true))) else it }
                                refreshUser()
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                error = e.forumMessage(s)
                            }
                            navigate()
                        }
                    })
            }
        }
        state.next?.let { next -> item {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            else DshSettingsRow(if (pagingError != null) s.commonRetry else s.commonMore,
                subtitle = pagingError, onClick = { load(page = next) })
        } }
    }
    if (markAll) DshConfirmDialog(s.remoteForumMarkAllRead, api.base, s.commonConfirm, s.commonCancel,
        onDismiss = { markAll = false }, onConfirm = {
            markAll = false
            perform {
                api.mark(null)
                state.results = state.results?.map { JsonObject(it + ("read" to JsonPrimitive(true))) }
                refreshUser()
            }
        })
}
