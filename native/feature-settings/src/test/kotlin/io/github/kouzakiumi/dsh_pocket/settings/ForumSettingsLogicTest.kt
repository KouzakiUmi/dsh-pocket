package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import java.io.File
import java.net.URLEncoder
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class ForumSettingsLogicTest {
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
