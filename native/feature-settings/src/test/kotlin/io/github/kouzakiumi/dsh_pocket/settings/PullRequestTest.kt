package io.github.kouzakiumi.dsh_pocket.settings

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Headers
import org.junit.Assert.*
import org.junit.Test

class PullRequestTest {
    private val origin = "[remote \"origin\"] url = git@github.com:octo/app.git\n"
    private val sha = "12".repeat(20)
    private val repo = checkNotNull(PullRepo.fromPath("octo/app"))
    private val git = WorkspaceGit("feat/x", repo, listOf(repo), sha, null)

    private fun reply(code: Int = 200, text: String? = null, vararg headers: Pair<String, String>) =
        PullReply(code, Headers.Builder().apply { for ((k, v) in headers) add(k, v) }.build(),
            text?.let(Json::parseToJsonElement))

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
        suspend fun checkout(rewrite: String) = workspaceGit("/repo") {
            when (it) {
                "/repo/.git/HEAD" -> "ref: refs/heads/main"
                "/repo/.git/config" -> origin + """
                    pushurl=work:org/app.git
                    [url "https://other.test/"] insteadOf=work:
                    [url "$rewrite"] # alias
                    insteadOf=work:org/
                    insteadOf=something-else:
                    [url "https://other.test/"] insteadOf=work:org/
                    [url "https://other.test/"] insteadOf=git@github.com:
                """
                "/repo/.git/refs/heads/main" -> sha
                else -> null
            }
        }
        assertEquals("mine/app", checkout("git@github.com:mine/")?.head.toString())
        assertNull(checkout("https://elsewhere.test/mine/"))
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
