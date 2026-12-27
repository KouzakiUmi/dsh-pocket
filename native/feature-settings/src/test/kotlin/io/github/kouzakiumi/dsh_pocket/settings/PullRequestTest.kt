package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.Headers
import org.junit.Assert.*
import org.junit.Test

class PullRequestTest {
    private val origin = "[remote \"origin\"] url = git@github.com:octo/app.git\n"
    private val sha = "12".repeat(20)
    private val repo = checkNotNull(PullRepo.fromPath("octo/app"))
    private val git = WorkspaceGit("feat/x", repo, listOf(repo), sha, null)

    @Test fun hidesEmptyBranchesAndKeepsOnlyTransientFailuresOnTheSameBranch() {
        val strings = L10n.forTag("zh")
        val status = PullStatus(repo, 3, "title", "https://github.com/octo/app/pull/3", PullState.Open, "feat/x", "main",
            checks = listOf(PullCheck("build", PullOutcome.Passed, null), PullCheck("lint", PullOutcome.Skipped, null)),
            review = PullReview.Approved, merge = PullMerge.Conflicts)
        val lookup = PullLookup(git, status)
        assertNull(PullLookup(git).value(strings, true))
        assertEquals("#3 · CI 1/1 · 有冲突", lookup.value(strings, true))
        assertEquals("#3", lookup.copy(pull = status.copy(state = PullState.Merged)).value(strings, true))
        val stale = lookup.failed(git.copy(sha = null), PullError(), null)
        assertSame(status, stale.pull)
        assertNull(lookup.failed(git.copy(branch = "other"), PullError(), null).pull)
        assertNull(lookup.failed(git, PullError(PullFailure.Unauthorized), null).pull)
        val missing = lookup.failed(git, PullError(PullFailure.NotFound), null)
        assertNull(missing.pull)
        assertEquals(strings.pullRequestSignInValue, missing.value(strings, false))
        assertEquals(strings.pullRequestNoAccessValue, missing.value(strings, true))
        assertEquals(60_000L, lookup.interval(true, 10, null, 5000))
        assertEquals(300_000L, lookup.interval(false, 10, null, 5000))
        assertEquals(300_000L, lookup.copy(pull = status.copy(state = PullState.Closed)).interval(true, 10, null, 5000))
        assertEquals(600_000L, lookup.interval(true, 9, 600_000, 5000))
    }

    private fun reply(code: Int = 200, text: String? = null, vararg headers: Pair<String, String>) =
        PullReply(code, Headers.Builder().apply { for ((k, v) in headers) add(k, v) }.build(),
            text?.let { Json.parseToJsonElement(it) })

    private class PrSecrets(var value: String? = null) : SecretStore {
        var failDelete = false
        var afterWrite = {}
        private fun verify(key: String) = assertEquals("github.pulls.account.v1", key)
        override suspend fun read(key: String): String? { verify(key); return value }
        override suspend fun write(key: String, value: String) { verify(key); this.value = value; afterWrite() }
        override suspend fun delete(key: String) { verify(key); check(!failDelete); value = null }
        override suspend fun readAll(): Map<String, String> = error("do not inspect other grants")
        override suspend fun deleteAll(): Unit = error("do not delete other grants")
        override suspend fun contains(key: String): Boolean = error("unexpected access")
    }

    private val code = """{"verification_uri":"https://github.com/login/device","device_code":"device","user_code":"A-B","expires_in":900}"""

    @Test fun localGitRestoresOnlyItsToolsBindingAndClearsOnRevocation(): Unit = runBlocking {
        val key = "github.pocket.tools.account.v2"
        val saved = mutableMapOf(
            key to """{"id":7,"login":"octo","token":"tools"}""",
            "github.pocket.tools.account.v1" to "old",
            "github.pulls.account.v1" to "pr",
            "workshop.github.account.v1" to "star",
        )
        val store = object : SecretStore {
            override suspend fun read(key: String): String? {
                assertEquals("github.pocket.tools.account.v2", key)
                return saved[key]
            }
            override suspend fun write(key: String, value: String) { saved[key] = value }
            override suspend fun delete(key: String) { saved.remove(key) }
            override suspend fun readAll(): Map<String, String> = error("no enumeration")
            override suspend fun deleteAll(): Unit = error("no shared logout")
            override suspend fun contains(key: String): Boolean = error("unexpected access")
        }
        var status = 200
        val account = PullAccount(store, PullTransport { request ->
            assertEquals("https://api.github.com/user", request.url.toString())
            assertEquals("Bearer tools", request.header("Authorization"))
            reply(status, """{"id":7,"login":"octo"}""")
        }, binding = GithubBinding.Tools)
        val grants = mutableListOf<String?>()
        val bridge = PocketGitBinding(account) { grants.add(it) }
        bridge.sync(false)
        bridge.sync(false)
        assertEquals(listOf("tools"), grants)
        status = 503
        bridge.sync(true)
        assertEquals(listOf("tools"), grants)
        status = 401
        bridge.sync(true)
        assertNull(account.grant)
        assertEquals(listOf("tools", null), grants)
        assertEquals(mapOf("github.pulls.account.v1" to "pr", "workshop.github.account.v1" to "star"), saved)
    }

    @Test fun deviceGrantIsExplicitAndPrivateSlowDownAndSignOutMatchOriginal(): Unit = runBlocking {
        val secrets = PrSecrets()
        var polls = 0
        val delays = mutableListOf<Long>()
        val account = PullAccount(secrets, PullTransport { request ->
            val path = request.url.encodedPath
            if (path == "/user") {
                assertEquals("api.github.com", request.url.host)
                assertEquals("Bearer test_grant", request.header("Authorization"))
                reply(200, """{"id":1,"login":"me"}""")
            } else {
                assertNull(request.header("Authorization"))
                assertEquals("github.com", request.url.host)
                val form = request.body as FormBody
                val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
                if (path == "/login/device/code") {
                    assertEquals("repo", fields["scope"])
                    reply(200, code)
                } else {
                    assertEquals("/login/oauth/access_token", path)
                    assertEquals("device", fields["device_code"])
                    reply(200, when (++polls) {
                        1 -> """{"error":"slow_down"}"""
                        2 -> """{"error":"authorization_pending"}"""
                        else -> """{"access_token":"test_grant"}"""
                    })
                }
            }
        }, wait = { delays.add(it) })
        account.restore()
        assertNull(account.grant)
        assertEquals(0, polls)
        account.signIn({ true }) { assertEquals("A-B", it.code) }
        assertEquals(listOf(5000L, 10000L, 10000L), delays)
        val grant = checkNotNull(account.grant)
        assertEquals("me", grant.login)
        assertFalse(grant.toString().contains("test_grant"))
        assertNotNull(secrets.value)
        secrets.failDelete = true
        assertTrue(runCatching { account.signOut(grant) }.isFailure)
        assertSame(grant, account.grant)
        secrets.failDelete = false
        account.signOut(grant)
        assertNull(secrets.value)
        assertNull(account.grant)
    }

    @Test fun rejectsUntrustedApprovalUrlsAndCancelsWhenPanelLeavesDuringWrite(): Unit = runBlocking {
        var valid = false
        var live = true
        val storage = PrSecrets().apply { afterWrite = { live = false } }
        val account = PullAccount(storage, PullTransport {
            reply(200, when (it.url.encodedPath) {
                "/login/device/code" -> if (valid) code else code.replace("github.com", "github.com@elsewhere.test")
                "/login/oauth/access_token" -> """{"access_token":"example"}"""
                "/user" -> """{"id":1,"login":"octo"}"""
                else -> error("unexpected path")
            })
        }, wait = {})
        account.restore()
        assertTrue(runCatching { account.signIn({ true }) { error("untrusted") } }.exceptionOrNull() is PullError)
        valid = true
        account.signIn({ live }) {}
        assertNull(account.grant)
        assertNull(storage.value)
        live = true
        assertTrue(runCatching { account.signIn({ live }) { live = false } }.exceptionOrNull() is CancellationException)
    }

    @Test fun revokedOrReplacedGrantCannotInvalidateTheNextSession(): Unit = runBlocking {
        val backing = PrSecrets("""{"id":2,"login":"octo","token":"old","refresh_token":"r","expires_at":1}""")
        var calls = 0
        val account = PullAccount(backing, PullTransport {
            assertEquals("github.com", it.url.host)
            assertNull(it.header("Authorization"))
            when (++calls) {
                1 -> throw PullError()
                2 -> reply(200, """{"access_token":"new","refresh_token":"r2","expires_in":3600}""")
                else -> reply(400, """{"error":"invalid_grant"}""")
            }
        })
        account.restore()
        val old = checkNotNull(account.grant)
        assertTrue(runCatching { account.fresh(old) }.isFailure)
        assertSame(old, account.grant)
        account.fresh(old)
        val next = checkNotNull(account.grant)
        assertSame(old.session, next.session)
        assertNotSame(old, next)
        account.fresh(old, refused = true)
        assertSame(next, account.grant)
        assertEquals(2, calls)
        account.fresh(next, refused = true)
        assertNull(account.grant)
        assertNull(backing.value)
        assertNull(PullGrant.decode("""{"id":1,"login":"x","token":"bad token"}"""))
        assertNull(PullGrant.decode("""{"id":1,"login":"x","token":"old","refresh_token":false}"""))
    }

    @Test fun detailSupersedesListAndSummarizesReviewMergeChecksAndStatuses(): Unit = runBlocking {
        val api = PullApi(null, PullTransport { request ->
            assertNull(request.header("Authorization"))
            assertEquals("api.github.com", request.url.host)
            val data = when (request.url.encodedPath.removePrefix("/repos/octo/app")) {
                "/pulls" -> {
                    assertEquals("octo:feat/x", request.url.queryParameter("head"))
                    """[{"number":2,"head":{"label":"other:feat/x"},"state":"open"},
                        {"number":3,"head":{"label":"octo:feat/x","sha":"old"},"state":"open"}]"""
                }
                "/pulls/3" -> """{"number":3,"title":"Fix","state":"open","draft":true,"mergeable_state":"dirty",
                    "head":{"ref":"feat/x","sha":"new456"},"base":{"ref":"main"},"html_url":"https://github.com/octo/app/pull/3"}"""
                "/commits/new456/check-runs" -> """{"total_count":3,"check_runs":[
                    {"name":"unit","status":"completed","conclusion":"success"},
                    {"name":"lint","status":"completed","conclusion":"neutral"}]}"""
                "/commits/new456/status" -> """{"statuses":[{"context":"build","state":"failure","target_url":"javascript:bad"}]}"""
                "/pulls/3/reviews" -> """[{"user":{"id":1},"state":"CHANGES_REQUESTED"},{"user":{"id":1},"state":"DISMISSED"},
                    {"user":{"login":"reviewer"},"state":"APPROVED"},{"user":{"login":"reviewer"},"state":"COMMENTED"}]"""
                else -> error("unexpected api path")
            }
            reply(200, data)
        })
        val status = checkNotNull(api.find(git))
        assertEquals(PullState.Draft, status.state)
        assertEquals(PullReview.Approved, status.review)
        assertEquals(PullMerge.Conflicts, status.merge)
        assertEquals(PullOutcome.Failed, status.standing)
        assertEquals(2, status.counted)
        assertTrue(status.truncated)
        assertNull(status.checks.first().link)
        assertEquals(listOf("build", "unit", "lint"), status.checks.map { it.name })
    }

    @Test fun closedPullMustCarryCommitAndMayLiveOnForkParent(): Unit = runBlocking {
        val api = PullApi(null, PullTransport {
            reply(200, when (it.url.encodedPath) {
                "/repos/octo/app/pulls" -> """[{"number":4,"state":"closed","head":{"label":"octo:feat/x","sha":"old"}}]"""
                "/repos/octo/app/pulls/4/commits" -> "[]"
                "/repos/octo/app" -> """{"parent":{"full_name":"base/app"}}"""
                "/repos/base/app/pulls" -> """[{"number":8,"head":{"label":"octo:feat/x","sha":"new"},"base":{"ref":"main"},
                    "state":"closed","merged_at":"2026-11-30T00:00:00Z","html_url":"https://github.com/base/app/pull/8"}]"""
                "/repos/base/app/pulls/8/commits" -> """[{"sha":"$sha"}]"""
                else -> error("unexpected api path")
            })
        })
        assertEquals(PullState.Merged, api.find(git)?.state)
        assertNull(api.find(git.copy(sha = "unrelated")))
    }

    @Test fun bearerStaysAtApiOriginAndConditionalResponsesNeverCrossClients(): Unit = runBlocking {
        var calls = 0
        val http = PullTransport {
            assertEquals("api.github.com", it.url.host)
            assertEquals("Bearer grant", it.header("Authorization"))
            when (++calls) {
                1 -> reply(200, "[]", "etag" to "v1")
                2 -> { assertEquals("v1", it.header("If-None-Match")); reply(304) }
                3 -> { assertNull(it.header("If-None-Match")); reply(302, null, "location" to "https://elsewhere.test/") }
                4 -> reply(429, null, "Retry-After" to "10")
                else -> error("unexpected retry")
            }
        }
        val api = PullApi("grant", http)
        assertSame(api.get(repo, "/pulls"), api.get(repo, "/pulls"))
        val fresh = PullApi("grant", http, now = { 5_000 })
        val refused = runCatching { fresh.get(repo, "/pulls") }.exceptionOrNull() as PullError
        assertEquals(PullFailure.Unavailable, refused.failure)
        val limited = runCatching { fresh.get(repo, "/pulls") }.exceptionOrNull() as PullError
        assertEquals(PullFailure.RateLimited, limited.failure)
        assertEquals(15_000L, limited.resetAt)
        assertEquals(4, calls)
    }

    @Test fun recognizesGitHubOnlyAndNeverKeepsUrlCredentials() {
        for (url in listOf("git@github.com:octo/app.git", "https://x:secret@github.com/octo/app.git",
            "ssh://git@ssh.github.com:443/octo/app.git", "git://github.com/octo/app", "https://github.com/octo/app/")) {
            val repo = PullRepo.remote(url)
            assertEquals("octo/app", repo.toString())
            assertEquals(PullRepo.fromPath("Octo/App"), repo)
        }
        for (url in listOf("git@gitlab.com:u/n", "https://github.com@evil.test/u/n", "https://github.com/u/r/tree/main",
            "https://github.com/u/..", "https://github.com/u/%2f", "/srv/git/app.git", "C:\\repos\\app")) {
            assertNull(PullRepo.remote(url))
        }
    }

    @Test fun linkedCheckoutResolvesRebaseForkPinnedPullAndPackedRef(): Unit = runBlocking {
        val fixture = mapOf(
            "/work/.git" to "gitdir: /repo/.git/worktrees/app\n",
            "/repo/.git/worktrees/app/HEAD" to sha,
            "/repo/.git/worktrees/app/rebase-merge/head-name" to "refs/heads/feat/one\n",
            "/repo/.git/worktrees/app/commondir" to "../..\n",
            "/repo/.git/worktrees/app/../../config" to origin + """
                [remote "upstream"] URL = git@github.com:base/app.git # Parent
                [branch "feat/one"]
                remote=upstream
                merge=refs/pull/52/head
            """,
            "/repo/.git/worktrees/app/../../packed-refs" to "$sha refs/heads/feat/one\n",
        )
        val checkout = checkNotNull(workspaceGit("/work/modules/ui/") { fixture[it] })
        assertEquals("feat/one", checkout.branch)
        assertEquals("octo/app", checkout.head.toString())
        assertEquals(listOf("base/app", "octo/app"), checkout.bases.map { it.toString() })
        assertEquals(PullRepo.fromPath("base/app") to 52L, checkout.pinned)
        assertEquals(sha, checkout.sha)
        assertTrue(checkout.sameBranch(checkout.copy(sha = null)))
        assertFalse(checkout.sameBranch(checkout.copy(branch = "main")))
    }

    @Test fun resolvesExplicitPushUrlOnceWithLongestAliasFirstAndChecksFinalHost(): Unit = runBlocking {
        suspend fun checkout(rewrite: String, repeated: String = "https://later.test/") = workspaceGit("/repo") {
            when (it) {
                "/repo/.git/HEAD" -> "ref: refs/heads/main"
                "/repo/.git/config" -> origin + """
                    pushurl=work:org/app.git
                    [url "https://other.test/"] insteadOf=work:
                    [url "$rewrite"] # alias
                    insteadOf=work:org/
                    insteadOf=something-else:
                    [url "$repeated"] insteadOf=work:org/
                    [url "https://other.test/"] insteadOf=git@github.com:
                """
                "/repo/.git/refs/heads/main" -> sha
                else -> null
            }
        }
        assertEquals("mine/app", checkout("git@github.com:mine/")?.head.toString())
        assertNull(checkout("https://elsewhere.test/mine/"))
        // Reopening the first base appends to that earlier group, so it wins equal lengths.
        assertNull(checkout("git@github.com:mine/", repeated = "https://other.test/"))
    }

    @Test fun detachedUnsafeOrAbsentCheckoutsDoNotReadArbitraryPaths(): Unit = runBlocking {
        val reads = mutableListOf<String>()
        for (head in listOf(sha, "ref: refs/heads/../../outside", "ref: refs/heads/a\\..\\secret")) {
            assertNull(workspaceGit("C:\\work") {
                reads.add(it)
                if (it.endsWith("/HEAD")) head else null
            })
        }
        assertTrue(reads.all { it.startsWith("C:\\work/.git/") && ".." !in it && "config" !in it })
        reads.clear()
        assertNull(workspaceGit("/empty") { reads.add(it); null })
        assertEquals(listOf("/empty/.git/HEAD", "/empty/.git", "/.git/HEAD", "/.git"), reads)
    }
}
