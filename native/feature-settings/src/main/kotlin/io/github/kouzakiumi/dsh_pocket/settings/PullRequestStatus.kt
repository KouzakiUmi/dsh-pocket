package io.github.kouzakiumi.dsh_pocket.settings

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal enum class PullState { Open, Draft, Merged, Closed }
internal enum class PullOutcome { Failed, Running, Cancelled, Passed, Skipped }
internal enum class PullReview { None, Required, Approved, ChangesRequested }
internal enum class PullMerge { Unknown, Ready, Conflicts, Blocked, Behind }
internal data class PullCheck(val name: String, val outcome: PullOutcome, val link: String?)
internal data class PullStatus(
    val repo: PullRepo, val number: Long, val title: String, val link: String, val state: PullState,
    val head: String, val base: String, val checks: List<PullCheck> = emptyList(), val truncated: Boolean = false,
    val review: PullReview = PullReview.None, val merge: PullMerge = PullMerge.Unknown,
) {
    val live get() = state == PullState.Open || state == PullState.Draft
    fun count(outcome: PullOutcome) = checks.count { it.outcome == outcome }
    val counted get() = checks.size - count(PullOutcome.Skipped)
    val standing get() = if (live && counted > 0) checks.minOf { it.outcome } else null
}

private fun JsonElement.objects() = (this as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
private fun JsonObject.link(key: String): String? = field(key)?.toHttpUrlOrNull()
    ?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }?.toString()

private fun JsonObject.outcome(): PullOutcome {
    if (field("status") != "completed") return PullOutcome.Running
    return when (field("conclusion")) {
        "success" -> PullOutcome.Passed
        "skipped", "neutral" -> PullOutcome.Skipped
        "cancelled" -> PullOutcome.Cancelled
        "failure", "timed_out", "action_required", "startup_failure" -> PullOutcome.Failed
        else -> PullOutcome.Running
    }
}

private fun reviewOf(reviews: JsonElement, pull: JsonObject): PullReview {
    val latest = mutableMapOf<Any, String>()
    for (review in reviews.objects()) {
        val user = review.nested("user")
        val key = user.id() ?: user.field("login") ?: continue
        val state = review.field("state") ?: continue
        if (state in setOf("APPROVED", "CHANGES_REQUESTED", "DISMISSED")) latest[key] = state
    }
    return when {
        "CHANGES_REQUESTED" in latest.values -> PullReview.ChangesRequested
        "APPROVED" in latest.values -> PullReview.Approved
        pull.rows("requested_reviewers").isNotEmpty() || pull.rows("requested_teams").isNotEmpty() -> PullReview.Required
        else -> PullReview.None
    }
}

private suspend fun PullApi.status(repo: PullRepo, pull: JsonObject): PullStatus {
    val number = pull.id("number") ?: throw PullError()
    val head = pull["head"] as? JsonObject ?: throw PullError()
    val base = pull["base"] as? JsonObject ?: throw PullError()
    val state = when {
        pull.field("merged_at") != null -> PullState.Merged
        pull.field("state") != "open" -> PullState.Closed
        pull.flag("draft") -> PullState.Draft
        else -> PullState.Open
    }
    val summary = PullStatus(repo, number, pull.field("title").orEmpty().caption(512),
        pull.link("html_url") ?: throw PullError(), state, head.field("ref").orEmpty(), base.field("ref").orEmpty())
    val sha = head.field("sha") ?: return summary
    if (!summary.live) return summary
    if (!sha.matches(Regex("[A-Za-z0-9]{1,64}"))) throw PullError()
    return coroutineScope {
        val args = mapOf("per_page" to "100")
        val runs = async { get(repo, "/commits/$sha/check-runs", args) }
        val contexts = async { get(repo, "/commits/$sha/status", args) }
        val reviews = async { get(repo, "/pulls/$number/reviews", args) }
        val report = runs.await() as? JsonObject ?: throw PullError()
        val rows = report.rows("check_runs")
        val checks = rows.map {
            PullCheck(it.field("name").orEmpty(), it.outcome(), it.link("html_url") ?: it.link("details_url"))
        } + (contexts.await() as? JsonObject ?: throw PullError()).rows("statuses").map {
            val outcome = when (it.field("state")) {
                "success" -> PullOutcome.Passed
                "failure", "error" -> PullOutcome.Failed
                else -> PullOutcome.Running
            }
            PullCheck(it.field("context").orEmpty(), outcome, it.link("target_url"))
        }
        summary.copy(checks = checks.sortedWith(compareBy(PullCheck::outcome, PullCheck::name)),
            truncated = (report["total_count"].presetNumber() ?: 0) > rows.size,
            review = reviewOf(reviews.await(), pull), merge = when (pull.field("mergeable_state")) {
                "clean", "has_hooks", "unstable" -> PullMerge.Ready
                "dirty" -> PullMerge.Conflicts
                "blocked" -> PullMerge.Blocked
                "behind" -> PullMerge.Behind
                else -> PullMerge.Unknown
            })
    }
}

private fun JsonObject.atHead(sha: String?) = sha == null || nested("head").field("sha") == sha

private suspend fun PullApi.carries(repo: PullRepo, pull: JsonObject, sha: String?): Boolean {
    if (pull.atHead(sha)) return true
    val number = pull.id("number") ?: return false
    for (page in 1..3) {
        val commits = get(repo, "/pulls/$number/commits", mapOf("per_page" to "100", "page" to "$page")).objects()
        if (commits.any { it.field("sha") == sha }) return true
        if (commits.size < 100) break
    }
    return false
}

/** An open PR wins over a newer closed one. Re-read its detail to handle a
 * simultaneous push/merge. A closed PR must contain this checkout's commit. */
internal suspend fun PullApi.find(git: WorkspaceGit): PullStatus? {
    git.pinned?.let { (repo, number) ->
        try {
            val pull = get(repo, "/pulls/$number") as? JsonObject ?: throw PullError()
            if (pull.id("number") == number && (pull.field("state") == "open" || carries(repo, pull, git.sha))) {
                return status(repo, pull)
            }
        } catch (error: PullError) {
            if (error.failure != PullFailure.NotFound) throw error
        }
    }
    val label = git.head.owner + ":" + git.branch
    val candidates = mutableListOf<Pair<PullRepo, JsonObject>>()
    val answered = mutableSetOf<PullRepo>()
    suspend fun ask(repo: PullRepo) {
        try {
            val pulls = get(repo, "/pulls", mapOf("head" to label, "state" to "all", "sort" to "updated",
                "direction" to "desc", "per_page" to "100")) as? JsonArray ?: throw PullError()
            for (pull in pulls.objects()) {
                if (pull.nested("head").field("label").equals(label, ignoreCase = true)) candidates += repo to pull
            }
            answered.add(repo)
        } catch (error: PullError) {
            if (error.failure != PullFailure.NotFound) throw error
        }
    }
    suspend fun pick(): PullStatus? {
        candidates.sortByDescending { it.second.field("updated_at") }
        for ((i, pair) in candidates.withIndex()) {
            val (repo, listed) = pair
            if (listed.field("state") != "open") continue
            val number = listed.id("number") ?: throw PullError()
            val detail = get(repo, "/pulls/$number") as? JsonObject ?: throw PullError()
            if (detail.id("number") != number) throw PullError()
            if (detail.field("state") == "open") return status(repo, detail)
            candidates[i] = repo to detail
        }
        candidates.sortByDescending { it.second.field("updated_at") }
        var reads = 0
        for ((repo, pull) in candidates) {
            if (pull.atHead(git.sha) || reads++ < 3 && carries(repo, pull, git.sha)) return status(repo, pull)
        }
        candidates.clear()
        return null
    }
    for (repo in git.bases) ask(repo)
    pick()?.let { return it }
    if (git.head in answered) {
        val full = (get(git.head, "") as? JsonObject)?.nested("parent")?.field("full_name")
        val parent = full?.let { PullRepo.fromPath(it) }
        if (parent != null && parent !in git.bases) {
            ask(parent)
            return pick()
        }
    }
    if (answered.isEmpty()) throw PullError(PullFailure.NotFound)
    return null
}
