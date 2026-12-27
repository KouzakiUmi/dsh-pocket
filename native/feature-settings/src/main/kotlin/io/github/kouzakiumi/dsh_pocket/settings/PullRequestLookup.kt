package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal data class PullLookup(
    val git: WorkspaceGit? = null, val pull: PullStatus? = null, val failure: PullFailure? = null,
    val resetAt: Long? = null, val checking: Boolean = false,
) {
    fun failed(branch: WorkspaceGit, error: PullError, reset: Long?): PullLookup {
        val keep = branch.sameBranch(git) &&
            (error.failure == PullFailure.RateLimited || error.failure == PullFailure.Unavailable)
        return PullLookup(branch, pull.takeIf { keep }, error.failure, error.resetAt ?: reset)
    }

    fun interval(signedIn: Boolean, remaining: Int?, reset: Long?, now: Long): Long {
        val normal = if (git == null || pull?.live == false || !signedIn) 300_000L else 60_000L
        val until = resetAt ?: reset ?: return normal
        return if (failure == PullFailure.RateLimited || (remaining ?: 60) < 10)
            maxOf(normal, until - now + 5000L) else normal
    }

    fun value(s: L10n, signedIn: Boolean): String? {
        if (pull != null) return buildList {
            add("#" + pull.number)
            if (pull.live && pull.counted > 0) add(s.pullRequestChecksShort(
                pull.count(PullOutcome.Passed).toLong(), pull.counted.toLong()))
            if (pull.live) when {
                pull.merge == PullMerge.Conflicts -> add(s.pullRequestConflicts)
                pull.review == PullReview.ChangesRequested -> add(s.pullRequestChangesRequested)
                pull.review == PullReview.Approved -> add(s.pullRequestApproved)
                pull.review == PullReview.Required -> add(s.pullRequestReviewRequired)
            }
        }.joinToString(" · ")
        if (git == null) return null
        return when (failure) {
            PullFailure.NotFound -> if (signedIn) s.pullRequestNoAccessValue else s.pullRequestSignInValue
            PullFailure.RateLimited -> s.pullRequestRateLimitedValue
            else -> null
        }
    }
}

/** Only a mounted overview reads metadata. A change of grant clears the displayed
 * private data immediately; rotation of that same grant keeps the visible result. */
@Composable
fun PullRequestRow(
    carrier: DshCarrier, session: String, cwd: String, running: Boolean,
    strings: L10n, under: Boolean, current: () -> Boolean,
) {
    if (session.isBlank() || cwd.isBlank() || !current() || !carrier.allowsEndpoint("workspaceFiles/read")) return
    val context = LocalContext.current
    val account = remember { PullAccount.onDevice(context) }
    LaunchedEffect(account) { account.restore() }
    if (!account.restored) return
    key(PresetOwnerKey(carrier), session, cwd) {
        val owner = rememberPaneHost(carrier, current)
        val grant = account.grant
        var lookup by remember(grant?.session) { mutableStateOf(PullLookup()) }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val wake = remember { Channel<Unit>(Channel.CONFLATED) }
        var wasRunning by remember { mutableStateOf(running) }
        LaunchedEffect(running) {
            if (wasRunning && !running) wake.trySend(Unit)
            wasRunning = running
        }
        fun live() = owner.live() && account.grant === grant
        val dirty = account.dirty
        LaunchedEffect(grant, dirty) {
            if (grant == null) return@LaunchedEffect
            var retry = 30_000L
            while (live()) {
                val scheduled = grant.refreshAt?.minus(System.currentTimeMillis()) ?: Long.MAX_VALUE
                val wait = if (dirty) minOf(30_000L, scheduled) else scheduled
                if (wait == Long.MAX_VALUE) break
                delay(wait.coerceAtLeast(0L))
                if (!live()) break
                try {
                    account.fresh(grant)
                    if (!dirty || !account.dirty) break
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) {
                    delay(retry)
                    retry = minOf(300_000L, retry * 2)
                }
            }
        }
        LaunchedEffect(lifecycle, grant) {
            val api = grant?.api(PullNetwork, ::live) ?: PullApi(null, current = ::live)
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (live()) {
                    lookup = lookup.copy(checking = true)
                    val next = lookup.read(owner, session, cwd, account, grant, api)
                    ensureActive()
                    if (!live()) break
                    lookup = next
                    val interval = next.interval(grant != null, api.remaining, api.resetAt, System.currentTimeMillis())
                    withTimeoutOrNull(interval) { wake.receive() }
                }
            }
        }
        PullOverview(lookup, account, strings, under, refresh = { wake.trySend(Unit) }, current = owner::live)
    }
}

private suspend fun PullLookup.read(
    owner: PresetHost, session: String, cwd: String, account: PullAccount, grant: PullGrant?, api: PullApi,
): PullLookup {
    if (grant != null) {
        try { account.fresh(grant) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { return copy(failure = PullFailure.Unavailable, checking = false) }
        if (account.grant !== grant) throw CancellationException()
    }
    val branch = try { owner.workspaceGit(session, cwd) }
    catch (cancel: CancellationException) { throw cancel }
    catch (_: Exception) { return copy(checking = false) }
        ?: return PullLookup()
    return try { PullLookup(branch, api.find(branch)) }
    catch (cancel: CancellationException) { throw cancel }
    catch (error: PullError) {
        if (error.failure == PullFailure.Unauthorized && grant != null) {
            try { account.fresh(grant, refused = true) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* A transient refresh failure keeps the account, never the refused PR. */ }
        }
        failed(branch, error, api.resetAt)
    } catch (_: Exception) { failed(branch, PullError(), api.resetAt) }
}
