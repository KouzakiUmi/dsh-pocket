package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class ShareGistTest {
    private val s = L10n.of(L10nLocale.En)
    private val id = "aa5a315d61ae9438b18d"
    private val large = ProfileOutput("My settings", "a".repeat(2000) + ".BBBBBBBB", LocalDate.of(2026, 12, 26))

    /** Terminate every request before the chain can open a socket. */
    private fun publisher(status: Int, reply: String, observe: (Request) -> Unit) =
        GistPublisher(OkHttpClient.Builder().addInterceptor { chain ->
            observe(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("fixture").body(reply.toResponseBody()).build()
        }.build())

    @Test fun postIsUnlistedOneShotAndOnlyTheLoginRetainsTheToken() = runBlocking {
        var count = 0
        val holder = GistSession()
        val publisher = publisher(201, """{"id":"$id","public":false}""") { request ->
            count++
            assertEquals("POST", request.method)
            assertEquals("https://api.github.com/gists", request.url.toString())
            assertEquals("Bearer fixture-token", request.header("Authorization"))
            assertNull(request.header("Cookie"))
            val body = requireNotNull(request.body)
            assertTrue(body.isOneShot())
            val payload = Buffer().also(body::writeTo).readUtf8()
            assertFalse(payload.contains("fixture-token"))
            val json = Json.parseToJsonElement(payload).jsonObject
            assertEquals(JsonPrimitive(false), json["public"])
            val files = json.getValue("files").jsonObject
            assertEquals(setOf("dsh-go-profile-20261226.dshgo"), files.keys)
            assertEquals(large.envelope(), files.getValue(large.file).jsonObject.str("content"))
        }
        val result = publisher.create(large, s.pluginsProfileTitle, " fixture-token ") { true }
        assertEquals("$ORIGIN/share/#gist=$id&c=BBBBBBBB", result)
        holder.accepted(" fixture-token ")
        assertEquals("fixture-token", holder.token)
        assertNull(GistSession().token)
        holder.clear()
        assertNull(holder.token)
        assertTrue(runCatching { publisher.create(large, "x", "token") { false } }.isFailure)
        assertTrue(runCatching { publisher.create(ProfileOutput("x", "b.BBBBBBBB"), "x", "token") { true } }.isFailure)
        assertTrue(runCatching { publisher.create(large, "x", "a\nb") { true } }.isFailure)
        assertEquals(1, count)
    }

    @Test fun badIdsPublicResponseRevokedLoginAndErrorBodiesCannotEscape() = runBlocking {
        for (body in listOf("""{"id":"$id","public":true}""", """{"id":"../other"}""", "{}")) {
            val p = publisher(201, body) {}
            assertTrue(runCatching { p.create(large, "settings", "token") { true } }.isFailure)
        }
        var live = true
        val stale = publisher(201, """{"id":"$id"}""") { live = false }
        assertTrue(runCatching { stale.create(large, "settings", "token") { live } }.isFailure)
        for (status in listOf(401, 403, 307, 500)) {
            var calls = 0
            val p = publisher(status, """{"id":"$id","message":"private"}""") { calls++ }
            val e = runCatching { p.create(large, "settings", "token") { true } }.exceptionOrNull()
            assertEquals(1, calls)
            val text = s.gistProblem(e as GistFailure, true)
            assertEquals(if (status in listOf(401, 403)) s.pluginsGistTokenInvalid
                else s.pluginsGistCreateHttpFailed(status.toLong()), text)
            assertFalse(text.contains("private"))
        }
        assertEquals(s.pluginsGitHubUnreachable, s.gistProblem(IOException("hidden"), true))
        assertEquals(s.pluginsGitHubTimeout, s.gistProblem(SocketTimeoutException(), false))
        assertEquals(s.pluginsGistNotFound, s.gistProblem(ShareHttpError(404), false))
    }

    private fun data(text: String, raw: String? = null) = buildJsonObject {
        putJsonObject("files") {
            putJsonObject("x.dshgo") {
                put("filename", "x.dshgo")
                put("content", text)
                if (raw != null) {
                    put("truncated", true)
                    put("raw_url", raw)
                }
            }
        }
    }.toString().encodeToByteArray()

    @Test fun fileAndGistAcceptTheSameEscapesAndRejectChangedChecksum() = runBlocking {
        val skill = ProfileSkill("outline", mapOf("SKILL.md" to "Outline first."))
        val bundle = ProfileBundle(emptyMap(), emptyList(), emptyList(), listOf(skill.encode()), null)
        val code = profileCode(bundle.body(setOf("skill:outline"), "Reader"))
        val output = ProfileOutput("Reader", code)
        val envelope = output.envelope()
        val link = requireNotNull(parseLink(output.link(id)))
        val escaped = "\\u" + code.first().code.toString(16).padStart(4, '0') + code.drop(1)
        for (text in listOf(envelope, code, envelope.replace("\"code\"", "\"\\u0063ode\""),
            envelope.replace(code, escaped))) {
            val fetched = fetchProfileGist(id) { url, size ->
                assertEquals("https://api.github.com/gists/$id", url)
                assertEquals(FILE_LIMIT, size)
                data(text)
            }
            assertEquals(text, fetched)
            assertEquals(bundle.skills, decodeShare(fetched, s, link).profile?.skills)
        }
        val changed = requireNotNull(parseLink(output.link(id).substringBeforeLast('=') +
            if (link.key == "AAAAAAAA") "=BBBBBBBB" else "=AAAAAAAA"))
        assertTrue(runCatching { decodeShare(envelope, s, changed) }.isFailure)
    }

    @Test fun truncatedTextOnlyGoesToRawGistHost() = runBlocking {
        val raw = "https://gist.githubusercontent.com/owner/$id/raw/profile"
        var calls = 0
        val fetched = fetchProfileGist(id) { url, _ ->
            if (++calls == 1) data("partial", raw) else {
                assertEquals(raw, url)
                large.envelope().encodeToByteArray()
            }
        }
        assertEquals(large.envelope(), fetched)
        assertEquals(2, calls)
        val e = runCatching {
            fetchProfileGist(id) { _, _ -> calls++; data("partial", "https://gist.githubusercontent.com.evil.test/x") }
        }.exceptionOrNull()
        assertEquals(s.pluginsGistNoProfile, s.gistProblem(e as GistFailure, false))
        assertEquals(3, calls)
    }
}
