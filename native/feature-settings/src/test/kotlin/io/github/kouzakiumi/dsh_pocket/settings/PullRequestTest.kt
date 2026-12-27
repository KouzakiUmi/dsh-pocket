package io.github.kouzakiumi.dsh_pocket.settings

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PullRequestTest {
    private val origin = "[remote \"origin\"] url = git@github.com:octo/app.git\n"
    private val sha = "12".repeat(20)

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
