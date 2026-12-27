package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal fun JsonObject.field(key: String): String? = this[key].presetString()?.takeIf { it.isNotBlank() }
internal fun JsonObject.id(key: String = "id"): Long? = this[key].presetNumber()?.takeIf { it > 0 }
internal fun JsonObject.rows(key: String) = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
internal fun JsonObject.nested(key: String) = this[key] as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.flag(key: String) = this[key] == JsonPrimitive(true)
internal fun JsonObject.unread() = this["all_unread_notifications_count"].presetNumber()
    ?: ((id("unread_notifications") ?: 0L) + (id("unread_high_priority_notifications") ?: 0L))

internal class ForumError(val status: Int) : Exception("Forum request failed")

internal fun Exception.forumMessage(s: L10n): String = when ((this as? ForumError)?.status) {
    -1 -> s.speechInsecure
    401 -> s.stateSignInExpired
    403 -> s.stateForbidden
    404, 410 -> s.stateForumContentMissing
    429 -> s.stateTooManyActions
    400, 409, 422 -> s.stateForumSendFailed
    null -> s.stateForumUnreachable
    else -> s.stateForumServerError
}

private val forumHttp by lazy {
    OkHttpClient.Builder().retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
        .callTimeout(90, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            // Never retry an ambiguous POST, including a 503 with Retry-After: 0.
            val request = chain.request()
            if (request.tag(AtomicBoolean::class.java)?.compareAndSet(false, true) == false) throw IOException()
            chain.proceed(request)
        }.build()
}

internal class ForumApi(val base: String, val grant: ForumGrant?, private val client: OkHttpClient = forumHttp) {
    init { require(forumBase(base) == base) }
    val signedIn get() = grant != null
    val root = base.toHttpUrl()
    val secure = forumTransportAllowed(base)

    private suspend fun request(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        method: String = "GET",
        form: Map<String, String> = emptyMap(),
        multipart: RequestBody? = null,
    ): JsonObject {
        if (!secure) throw ForumError(-1)
        val url = root.newBuilder().addEncodedPathSegments(path).apply {
            for ((key, value) in query) addQueryParameter(key, value)
        }.build()
        val req = Request.Builder().url(url).header("Accept", "application/json")
        if (grant != null) req.header("User-Api-Key", grant.key).header("User-Api-Client-Id", grant.client)
        if (method != "GET") {
            require(signedIn)
            val body = multipart ?: FormBody.Builder().apply { for ((k, v) in form) add(k, v) }.build()
            req.method(method, body).tag(AtomicBoolean::class.java, AtomicBoolean())
        }
        return send(req.build(), if (multipart == null) 20L else 90L) { response ->
            val source = response.body?.source()
            if (source == null || source.exhausted()) {
                if (method == "GET") throw ForumError(502)
                return@send JsonObject(emptyMap())
            }
            if (source.request(4L * 1024 * 1024 + 1)) throw ForumError(413)
            val data = Json.parseToJsonElement(source.readUtf8()) as? JsonObject ?: throw ForumError(502)
            if ((data["errors"] as? JsonArray)?.isNotEmpty() == true && !data.flag("success")) throw ForumError(422)
            data
        }
    }

    private suspend fun <T> send(request: Request, seconds: Long, decode: (Response) -> T): T =
        suspendCancellableCoroutine { waiter ->
            val call = client.newCall(request)
            call.timeout().timeout(seconds, TimeUnit.SECONDS)
            waiter.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = waiter.resumeWithException(e)
                override fun onResponse(call: Call, response: Response) {
                    waiter.resumeWith(runCatching {
                        response.use {
                            if (!it.isSuccessful) throw ForumError(it.code)
                            decode(it)
                        }
                    })
                }
            })
        }

    suspend fun image(url: String): ByteArray {
        require(secure && url.startsWith("$base/uploads/"))
        val target = url.toHttpUrl()
        require(target.toString().startsWith("$base/uploads/") && target.username.isEmpty() && target.password.isEmpty())
        val request = Request.Builder().url(target)
        if (grant != null) request.header("User-Api-Key", grant.key).header("User-Api-Client-Id", grant.client)
        return send(request.build(), 20L) { response ->
            val content = checkNotNull(response.body)
            require(content.contentType()?.type == "image")
            val source = content.source()
            if (source.request(10L * 1024 * 1024 + 1)) throw ForumError(413)
            source.readByteArray()
        }
    }

    suspend fun site() = request("site.json")
    suspend fun user(): JsonObject {
        val result = request("session/current.json")
        val user = if ("current_user" in result) result.nested("current_user") else result
        if (user.field("username") == null) throw ForumError(401)
        return user
    }
    suspend fun summary(user: String): JsonObject {
        require(user.isNotBlank() && user !in setOf(".", ".."))
        val name = root.newBuilder().addPathSegment(user).build().encodedPath.substringAfterLast('/')
        return request("u/$name/summary.json").nested("user_summary")
    }
    suspend fun revoke() { request("user-api-key/revoke", method = "POST") }

    suspend fun feed(route: ForumFeed, page: Int): ForumPage {
        require(page >= 0)
        return when {
            route.search != null -> {
                val reply = request("search.json", listOf("q" to route.search, "page" to (page + 1).toString()))
                val topics = reply.rows("topics").associateBy { it.id() }
                val hits = reply.rows("posts").mapNotNull { match ->
                    val topic = topics[match.id("topic_id") ?: return@mapNotNull null] ?: return@mapNotNull null
                    JsonObject(topic + match.filterKeys { it in setOf("post_number", "blurb", "username") })
                }
                val group = reply.nested("grouped_search_result")
                ForumPage(hits, group.flag("more_full_page_results") || group.flag("more_posts"))
            }
            route.notifications -> {
                require(signedIn)
                val reply = request("notifications.json", listOf("limit" to "30", "offset" to page.toString()))
                ForumPage(reply.rows("notifications"), reply.field("load_more_notifications") != null)
            }
            else -> {
                val category = route.category
                val path = when {
                    category != null -> {
                        val slug = category.field("slug")?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]+")) } ?: "-"
                        "c/$slug/${checkNotNull(category.id())}/l/latest.json"
                    }
                    route.top -> "top.json"
                    else -> "latest.json"
                }
                val reply = request(path, buildList {
                    if (route.top) add("period" to "monthly")
                    if (page > 0) add("page" to page.toString())
                }).nested("topic_list")
                ForumPage(reply.rows("topics"), reply.field("more_topics_url") != null, reply["can_create_topic"].presetFlag())
            }
        }
    }

    suspend fun topic(id: Long, focus: Long?): ForumTopic {
        require(id > 0)
        val result = request("t/$id.json")
        if (result.id() != id) throw ForumError(404)
        val stream = result.nested("post_stream")
        val order = (stream["stream"] as? JsonArray).orEmpty().mapNotNull { it.presetNumber()?.takeIf { n -> n > 0 } }
        val posts = stream.rows("posts").filter { it.id() != null && it.id("topic_id") == id }.distinctBy { it.id() }
        val known = posts.mapTo(mutableSetOf()) { it.id() }
        var topic = ForumTopic(result, posts, order.filterNot { it in known })
        if (focus == null || focus <= 1) return topic
        // Deleted posts leave gaps in post_number. The stream contains IDs, not floor numbers.
        repeat(8) {
            if (topic.missing.isEmpty() || topic.posts.any { (it.id("post_number") ?: 0L) >= focus }) return topic
            try { topic = more(topic) } catch (_: IOException) { return topic } catch (_: ForumError) { return topic }
        }
        return topic
    }

    suspend fun more(topic: ForumTopic, ids: List<Long> = topic.missing.take(20)): ForumTopic {
        if (ids.isEmpty()) return topic
        val result = request("t/${topic.id}/posts.json", ids.map { "post_ids[]" to it.toString() })
        val fresh = result.nested("post_stream").rows("posts").filter { it.id()?.let(ids::contains) == true && it.id("topic_id") == topic.id }
        return topic.copy(posts = (topic.posts + fresh).distinctBy { it.id() }.sortedBy { it.id("post_number") },
            missing = topic.missing - ids.toSet())
    }

    suspend fun mark(id: Long?) {
        request("notifications/mark-read.json", method = "PUT", form = if (id == null) emptyMap() else mapOf("id" to "$id"))
    }
    suspend fun like(post: Long, liked: Boolean) {
        if (liked) request("post_actions/$post.json", listOf("post_action_type_id" to "2"), "DELETE")
        else request("post_actions.json", method = "POST",
            form = mapOf("id" to "$post", "post_action_type_id" to "2", "flag_topic" to "false"))
    }
    suspend fun bookmark(post: Long, bookmark: Long?): Long? {
        if (bookmark == null) return request("bookmarks.json", method = "POST",
            form = mapOf("bookmarkable_id" to "$post", "bookmarkable_type" to "Post")).id() ?: throw ForumError(502)
        request("bookmarks/$bookmark.json", method = "DELETE")
        return null
    }

    suspend fun publish(title: String, body: String, category: Long?, topic: Long?, reply: Long?): JsonObject? {
        require(body.isNotBlank())
        val result = request("posts.json", method = "POST", form = buildMap {
            put("raw", body)
            if (topic == null) {
                require(title.isNotBlank())
                put("title", title)
                if (category != null) put("category", "$category")
                put("archetype", "regular")
            } else {
                put("topic_id", "$topic")
                if (reply != null) put("reply_to_post_number", "$reply")
            }
        })
        if (result.field("action") == "enqueued") return null
        val post = if ("post" in result) result.nested("post") else result
        val id = post.id("topic_id") ?: throw ForumError(502)
        require(topic == null || topic == id)
        return post
    }

    suspend fun upload(bytes: ByteArray, mime: String, extension: String): String {
        val data = request("uploads.json", method = "POST", multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM).addFormDataPart("type", "composer").addFormDataPart("synchronous", "true")
            .addFormDataPart("file", "image.$extension", bytes.toRequestBody(mime.toMediaType())).build())
        val url = data.field("short_url") ?: data.field("url") ?: throw ForumError(502)
        require(url.matches(Regex("""(?:upload://|/uploads/)[a-zA-Z0-9_./-]+""")) ||
            url.startsWith("$base/uploads/") && url.none { it == ')' || it.isWhitespace() })
        val width = data.id("thumbnail_width") ?: data.id("width")
        val height = data.id("thumbnail_height") ?: data.id("height")
        val size = if (width != null && height != null) "|${width}x$height" else ""
        return "![image$size]($url)"
    }
}

internal data class ForumFeed(
    val top: Boolean = false,
    val category: JsonObject? = null,
    val search: String? = null,
    val notifications: Boolean = false,
)
internal class ForumPage(val rows: List<JsonObject>, val more: Boolean, val canPost: Boolean? = null)

internal data class ForumTopic(val info: JsonObject, val posts: List<JsonObject>, val missing: List<Long>) {
    val id = checkNotNull(info.id())
    val closed = info.flag("closed") || info.flag("archived")
    val canReply = !closed && info.nested("details").flag("can_create_post")
    fun replace(post: JsonObject) = copy(posts = posts.map { if (it.id() == post.id()) post else it })
    fun withReply(post: JsonObject): ForumTopic {
        val postId = post.id() ?: return this
        if (post.id("topic_id") != id || posts.any { it.id() == postId }) return this
        val count = info.id("posts_count") ?: (posts.size + missing.size).toLong()
        return copy(
            info = JsonObject(info + ("posts_count" to JsonPrimitive(count + 1))),
            posts = posts + post, missing = missing - postId,
        )
    }
    fun bookmark(post: JsonObject): Long? = if ("bookmark_id" in post) post.id("bookmark_id") else
        info.rows("bookmarks").firstOrNull {
            it.field("bookmarkable_type") == "Post" && it.id("bookmarkable_id") == post.id()
        }?.id()
}
