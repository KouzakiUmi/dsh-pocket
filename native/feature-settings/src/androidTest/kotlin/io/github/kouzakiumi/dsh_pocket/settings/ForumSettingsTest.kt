package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.runtime.mutableStateOf
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ForumSettingsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun returningFromAReplyRetainsTheLoadedPostsAndTheirActions() {
        val reads = AtomicInteger()
        val mock = OkHttpClient.Builder().addInterceptor { chain ->
            reads.incrementAndGet()
            Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request()).code(500).message("Fixture")
                .body("{}".toResponseBody()).build()
        }.build()
        val api = ForumApi("https://forum.example.test", ForumGrant("test", "fixture"), mock)
        val strings = L10n.forTag("en")
        val route = ForumVisit(ForumLink(38L))
        val info = Json.parseToJsonElement("""{"id":38,"title":"Test","details":{"can_create_post":true}}""").jsonObject
        val first = Json.parseToJsonElement("""{"id":20,"topic_id":38,"post_number":1,"cooked":"First"}""").jsonObject
        val reply = Json.parseToJsonElement("""{"id":21,"topic_id":38,"post_number":2,"cooked":"Reply"}""").jsonObject
        route.detail.value = ForumTopic(info, listOf(first), emptyList())
        val visible = mutableStateOf(true)
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (visible.value) ForumTopicPage(api, strings, route, null, {}, {}, {}, {}, { visible.value = false }, {})
            }
        }
        rule.onNodeWithTag("forum-post-20").assertExists()
        rule.onNodeWithTag("forum-reply").performClick()
        rule.onNodeWithTag("forum-topic").assertDoesNotExist()
        rule.runOnIdle {
            route.detail.value = checkNotNull(route.detail.value).withReply(reply)
            visible.value = true
        }
        rule.onNodeWithTag("forum-post-20").assertExists()
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("forum-post-21"))
        rule.onNodeWithTag("forum-post-21").assertExists()
        assertEquals(0, reads.get())
    }

    @Test fun returningToTheForumComposerRestoresTheUnsentTitleAndMessage() {
        val api = ForumApi("https://forum.example.test", ForumGrant("draft-login", "owner"))
        val open = mutableStateOf(true)
        val strings = L10n.forTag("en")
        val draft = ForumDraft()
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (open.value) ForumComposer(api, strings, JsonObject(emptyMap()), draft, { open.value = false }) {
                    error("unexpected post")
                }
            }
        }
        rule.onNodeWithTag("forum-title").performTextInput("Editing")
        rule.onNodeWithTag("forum-body").performTextInput("Later")
        rule.runOnIdle { open.value = false }
        rule.onNodeWithTag("forum-composer").assertDoesNotExist()
        rule.runOnIdle { open.value = true }
        rule.onNodeWithTag("forum-title").assertTextContains("Editing")
        rule.onNodeWithTag("forum-body").assertTextContains("Later")
        rule.runOnIdle { forumDrafts.retire(api) }
    }

    @Test fun publicationWaitsForConfirmationAndCancellationLeavesTheDraft() {
        val writes = AtomicInteger()
        val sent = AtomicInteger()
        val mock = OkHttpClient.Builder().addInterceptor { chain ->
            writes.incrementAndGet()
            Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request()).code(200).message("Fixture")
                .body("""{"topic_id":38}""".toResponseBody()).build()
        }.build()
        val api = ForumApi("https://forum.example.test", ForumGrant("test", "fixture"), mock)
        val strings = L10n.forTag("en")
        val draft = ForumDraft()
        rule.setContent {
            DshTheme(darkTheme = false) {
                ForumComposer(api, strings, JsonObject(emptyMap()), draft, {}) { sent.set(it?.toInt() ?: -1) }
            }
        }
        rule.onNodeWithTag("forum-title").performTextInput("Sample topic")
        rule.onNodeWithTag("forum-body").performTextInput("Body")
        rule.onNodeWithTag("forum-send").performClick()
        rule.onNodeWithText(strings.commonCancel).performClick()
        rule.onNodeWithTag("forum-body").assertTextContains("Body")
        assertEquals(0, writes.get())
        rule.onNodeWithTag("forum-send").performClick()
        rule.onNode(hasAnyAncestor(isDialog()) and hasText(strings.remoteForumPublish) and hasClickAction()).performClick()
        rule.waitUntil(5_000L) { sent.get() == 38 }
        assertEquals(1, writes.get())
    }
}
