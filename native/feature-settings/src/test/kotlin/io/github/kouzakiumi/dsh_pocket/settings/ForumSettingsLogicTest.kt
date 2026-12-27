package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import java.io.File
import java.net.URLEncoder
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class ForumSettingsLogicTest {
    @Test fun replyUsesItsFloorAndOnlyTheSameTopicsConfirmedPostIsInserted(): Unit = runBlocking {
        val responses = ArrayDeque(listOf(
            """{"post":{"id":88,"topic_id":12,"post_number":4,"cooked":"<p>sent</p>"}}""",
            """{"action":"enqueued"}""",
            """{"id":89,"topic_id":55,"post_number":4}""",
        ))
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("/board/posts.json", request.url.encodedPath)
            assertEquals("POST", request.method)
            val body = request.body as FormBody
            assertEquals(mapOf("raw" to "hello", "topic_id" to "12", "reply_to_post_number" to "2"),
                (0 until body.size).associate { body.name(it) to body.value(it) })
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body(responses.removeFirst().toResponseBody()).build()
        }.build()
        val api = ForumApi("https://forum.example.test/board", ForumGrant("unused", "fixture"), http)
        suspend fun reply() = api.publish("", "hello", null, 12L, 2L)
        val post = checkNotNull(reply())
        val first = Json.parseToJsonElement("""{"id":84,"topic_id":12,"post_number":2}""").jsonObject
        val topic = ForumTopic(Json.parseToJsonElement("""{"id":12,"posts_count":3}""").jsonObject, listOf(first), listOf(86L))
        val updated = topic.withReply(post)
        assertEquals(listOf(first, post), updated.posts)
        assertEquals(4L, updated.info.id("posts_count"))
        assertEquals(topic.missing, updated.missing)
        assertSame(updated, updated.withReply(post))
        assertSame(updated, updated.withReply(Json.parseToJsonElement("""{"topic_id":51,"id":89}""").jsonObject))
        assertNull(reply())
        assertTrue(runCatching { reply() }.isFailure)
        assertTrue(responses.isEmpty())
    }

    @Test fun lateSuccessCannotDeleteAnEditedOrDifferentOwnersDraft() {
        val first = ForumApi("https://forum.example.test", ForumGrant("a", "one"))
        val other = ForumApi(first.base, ForumGrant("b", "two"))
        val elsewhere = ForumApi("https://elsewhere.example.test", first.grant)
        val sent = ForumTextDraft("subject", "message", null)
        val drafts = ForumDraftBook()
        drafts.save(first, 53, sent)
        assertNull(drafts.saved(other, 53))
        assertNull(drafts.saved(elsewhere, 53))
        assertNull(drafts.saved(first, 54))
        assertNull(drafts.saved(first, null))
        for (newer in listOf(sent.copy(category = 7), sent.copy(title = "new"), sent.copy(body = "edit"))) {
            drafts.save(first, 53, newer)
            drafts.clearSent(first, 53, sent)
            assertEquals(newer, drafts.saved(first, 53))
        }
        drafts.save(first, null, sent)
        drafts.clearSent(first, null, sent)
        assertNull(drafts.saved(first, null))
        drafts.retire(first)
        assertNull(drafts.saved(first, 53))
    }

    @Test fun attachmentReplacesTheSelectionAtTheCaretWithOneMarkdownBlock() {
        val editor = androidx.compose.ui.text.input.TextFieldValue("before selected after", androidx.compose.ui.text.TextRange(15, 7))
        val next = editor.insertForumBlock("[link]")
        assertEquals("before \n[link]\n after", next.text)
        assertEquals(15, next.selection.start)
        assertEquals(15, next.selection.end)
    }

    private fun fixture(name: String) = File(checkNotNull(System.getProperty("forum.fixtures")), name).readText()

    @Test fun forumRoutesAndAccountBoundaries() {
        assertTrue(isForumLink("dshgo://forum"))
        val topic = checkNotNull(forumLink("dshgo://forum/t/example/23/4"))
        assertEquals(23L, topic.topic)
        assertEquals(4L, topic.post)
        assertFalse(isForumLink("dshgo://forum@wrong/t/23"))
        assertFalse(isForumLink("dshgo://forum/t/-2"))
        assertFalse(isForumLink("dshgo://forum/auth?payload=a&payload=b"))
        assertEquals("https://example.test/community", forumBase("example.test/community/"))
        assertNull(forumBase("https://user:secret@example.test"))
        assertEquals("http://10.0.0.2:4200", forumBase("http://10.0.0.2:4200/"))
        assertFalse(forumTransportAllowed("http://10.0.0.2:4200"))
    }

    @Test fun discourseRedirectMatchesExistingOpenSslFixturesAndCannotBeReused(): Unit = runBlocking {
        val base = "https://forum.example.test"
        for (format in listOf("oaep", "pkcs1")) {
            val payload = URLEncoder.encode(fixture("rsa_$format.b64"), "UTF-8")
            val code = checkNotNull(forumLink("dshgo://forum/auth?payload=$payload")?.payload)
            val storage = object : SecretStore {
                val data = mutableMapOf(
                    "forum.rsa" to fixture("rsa_key.json"),
                    "forum.client" to "test-client",
                    "forum.pending" to """{"base":"$base","nonce":"c0ffee00c0ffee00c0ffee00c0ffee00"}""",
                )
                override suspend fun read(key: String) = data[key]
                override suspend fun contains(key: String) = key in data
                override suspend fun write(key: String, value: String) { data[key] = value }
                override suspend fun delete(key: String) { data.remove(key) }
                override suspend fun readAll(): Map<String, String> = error("Unrelated credentials")
                override suspend fun deleteAll(): Unit = error("Unrelated credentials")
            }
            val auth = ForumAuth(storage)
            assertTrue(runCatching { auth.accept("https://elsewhere.test", code) }.isFailure)
            auth.accept(base, code)
            val grant = checkNotNull(auth.session(base))
            assertEquals("test-client", grant.client)
            assertTrue("forum.pending" !in storage.data)
            auth.clear(base, grant)
            assertTrue(runCatching { auth.accept(base, code) }.isFailure)
            assertNull(auth.session(base))
        }
    }

    @Test fun anonymizedDiscoursePagesAndChunksStayOnTheSelectedSite(): Unit = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("forum.example.test", request.url.host)
            assertEquals("fixture", request.header("User-Api-Client-Id"))
            val name = when (request.url.encodedPath) {
                "/board/latest.json" -> "meta_latest"
                "/board/search.json" -> "meta_search"
                "/board/t/322376.json" -> "meta_topic_322376"
                "/board/t/322376/posts.json" -> {
                    assertEquals(20, request.url.queryParameterValues("post_ids[]").size)
                    "meta_posts_322376"
                }
                else -> error("No external requests allowed")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body(fixture("$name.json").toResponseBody()).build()
        }.build()
        val api = ForumApi("https://forum.example.test/board", ForumGrant("unused", "fixture"), http)
        assertEquals(30, api.feed(ForumFeed(), 0).rows.size)
        assertTrue(api.feed(ForumFeed(search = "sample"), 0).rows.isNotEmpty())
        val first = api.topic(322376, null)
        assertEquals(20, first.posts.size)
        // Deleted replies mean floor #26 is stream entry #21.
        val next = api.topic(322376, 26L)
        assertEquals(26L, next.posts[20].id("post_number"))
        assertEquals(40, next.posts.size)
        assertEquals(first.missing.drop(20), next.missing)
    }
}
