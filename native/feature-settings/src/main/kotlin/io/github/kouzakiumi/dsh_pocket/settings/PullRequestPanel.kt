package io.github.kouzakiumi.dsh_pocket.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl

private fun PullState.label(s: L10n) = when (this) {
    PullState.Open -> s.pullRequestOpen
    PullState.Draft -> s.pullRequestDraft
    PullState.Merged -> s.pullRequestMerged
    PullState.Closed -> s.pullRequestClosed
}

@Composable
private fun PullGlyph(state: PullState?, label: String? = null, size: Int = 20) {
    val colors = DshThemeTokens.colors
    ChatGlyph(if (state == PullState.Merged) 0xe0ee else 0xe0ed, label, size, when (state) {
        PullState.Open -> colors.success
        PullState.Draft -> colors.textTertiary
        PullState.Closed -> colors.danger
        PullState.Merged -> if (MaterialTheme.colorScheme.surface.luminance() < .5f)
            Color(0xFFA371F7) else Color(0xFF8250DF)
        null -> MaterialTheme.colorScheme.onSurface
    })
}

private fun PullOutcome.color(colors: DshColors) = when (this) {
    PullOutcome.Failed -> colors.danger
    PullOutcome.Running -> colors.warning
    PullOutcome.Passed -> colors.success
    PullOutcome.Cancelled, PullOutcome.Skipped -> colors.textTertiary
}

@Composable
internal fun PullOverview(
    lookup: PullLookup, account: PullAccount, s: L10n, under: Boolean, refresh: () -> Unit, current: () -> Boolean,
) {
    var shown by remember { mutableStateOf(false) }
    val pull = lookup.pull
    val value = lookup.value(s, account.grant != null)
    if (value != null) DshSettingsRow(s.pullRequestRowTitle, Modifier.testTag("overview-pull-request"),
        subtitle = value.takeIf { under }, value = value.takeUnless { under }, leading = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PullGlyph(pull?.state, pull?.state?.label(s))
                val standing = pull?.standing
                if (standing != null) {
                    val label = when (standing) {
                        PullOutcome.Failed -> s.pullRequestCiFailing
                        PullOutcome.Running -> s.pullRequestCiRunning
                        PullOutcome.Cancelled -> s.pullRequestCiCancelled
                        else -> s.pullRequestCiPassing
                    }
                    Box(Modifier.size(7.dp).background(standing.color(DshThemeTokens.colors), CircleShape)
                        .semantics { contentDescription = label })
                }
            }
        }, onClick = { if (current()) shown = true })
    if (shown) PullSheet(lookup, account, s, refresh, current) { shown = false }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun PullSheet(
    lookup: PullLookup, account: PullAccount, s: L10n, refresh: () -> Unit, current: () -> Boolean,
    close: () -> Unit,
) {
    val context = LocalContext.current
    val colors = DshThemeTokens.colors
    val scope = rememberCoroutineScope()
    val grant = account.grant
    val pull = lookup.pull
    val git = lookup.git
    val wantsSignIn = lookup.failure == PullFailure.NotFound
    var signIn by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    fun open(url: String) {
        if (current() && account.grant === grant && !context.forumBrowser(url))
            Toast.makeText(context, s.pullRequestOpenFailed, Toast.LENGTH_SHORT).show()
    }
    val web = pull?.link ?: git?.let {
        ("https://github.com/" + it.bases.first() + "/pulls").toHttpUrl().newBuilder()
            .addQueryParameter("q", "is:pr head:" + it.branch).build().toString()
    }
    DshBottomSheet(onDismissRequest = close,
        modifier = Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * .85f).dp)) {
        Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            DshSheetHeader(pull?.let { "#" + it.number + " " + it.title } ?: s.pullRequestRowTitle, Modifier.weight(1f))
            if (lookup.checking) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            } else IconButton(onClick = refresh) { ChatGlyph(0xe024, s.pullRequestRefresh) }
        }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (pull != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PullGlyph(pull.state, size = 16)
                Text(listOf(pull.state.label(s), pull.head + " → " + pull.base, pull.repo).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when (lookup.failure) {
                PullFailure.RateLimited -> Text(s.pullRequestRateLimited(lookup.resetAt?.let {
                    DateFormat.getTimeFormat(context).format(Date(it))
                } ?: "—"), color = colors.warning)
                PullFailure.NotFound -> if (git != null) {
                    val repo = git.bases.first().toString()
                    Text(if (grant == null) s.pullRequestSignInNeeded(repo) else s.pullRequestNoAccess(grant.login, repo),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                PullFailure.Unavailable -> if (pull != null) Text(s.pullRequestStale, color = colors.warning)
                else -> Unit
            }
            if (pull != null && pull.live) PullChecks(pull, s, ::open)
            if (web != null) Button(onClick = { open(web) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .testTag("pull-request-open")) {
                ChatGlyph(0xe00a, size = 18, color = LocalContentColor.current)
                Spacer(Modifier.width(8.dp))
                Text(s.pullRequestOpenOnGitHub)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(grant?.let { s.pullRequestSignedIn(it.login) } ?: s.pullRequestAnonymous,
                    Modifier.weight(1f), color = colors.textTertiary, style = MaterialTheme.typography.bodySmall)
                TextButton(modifier = Modifier.testTag("pull-request-account"), enabled = !busy, onClick = {
                    if (current() && grant === account.grant) {
                        if (grant == null) signIn = true else {
                            busy = true
                            scope.launch {
                                try {
                                    account.signOut(grant)
                                    if (current() && wantsSignIn && account.grant == null) signIn = true
                                } catch (cancel: CancellationException) { throw cancel }
                                catch (_: Exception) { Toast.makeText(context, s.commonFailed, Toast.LENGTH_SHORT).show() }
                                finally { busy = false }
                            }
                        }
                    }
                }) {
                    Text(when {
                        grant == null -> s.pullRequestSignIn
                        wantsSignIn -> s.pullRequestSwitchAccount
                        else -> s.pullRequestSignOut
                    })
                }
            }
        }
    }
    if (signIn) PullSignIn(account, s, { signIn && current() }) { signIn = false }
}

@Composable
private fun PullChecks(pull: PullStatus, s: L10n, open: (String) -> Unit) {
    var expanded by remember(pull.link) { mutableStateOf(false) }
    val summary = buildList {
        add(s.pullRequestChecks)
        for (outcome in listOf(PullOutcome.Failed, PullOutcome.Running, PullOutcome.Passed, PullOutcome.Cancelled, PullOutcome.Skipped)) {
            val count = pull.count(outcome).toLong()
            if (count > 0) add(when (outcome) {
                PullOutcome.Failed -> s.pullRequestChecksFailed(count)
                PullOutcome.Running -> s.pullRequestChecksRunning(count)
                PullOutcome.Passed -> s.pullRequestChecksPassed(count)
                PullOutcome.Cancelled -> s.pullRequestChecksCancelled(count)
                PullOutcome.Skipped -> s.pullRequestChecksSkipped(count)
            })
        }
    }
    DshSettingsSection(title = summary.joinToString(" · ")) {
        if (pull.checks.isEmpty()) DshSettingsRow(s.pullRequestChecksNone, leading = { ChatGlyph(0xe054) })
        for (check in pull.checks) {
            if (!expanded && check.outcome != PullOutcome.Failed) continue
            val glyph = when (check.outcome) {
                PullOutcome.Failed -> 0xe036
                PullOutcome.Running -> 0xe068
                PullOutcome.Passed -> 0xe053
                PullOutcome.Cancelled -> 0xe019
                PullOutcome.Skipped -> 0xe033
            }
            DshSettingsRow(check.name, leading = { ChatGlyph(glyph, color = check.outcome.color(DshThemeTokens.colors)) },
                onClick = check.link?.let { link -> { open(link) } })
        }
        val rest = pull.checks.size - pull.count(PullOutcome.Failed)
        if (rest > 0) {
            val angle by animateFloatAsState(if (expanded) 180f else 0f, label = "checks")
            DshSettingsRow(if (expanded) s.pullRequestChecksHideRest else s.pullRequestChecksShowRest(rest.toLong()),
                Modifier.testTag("pull-request-checks-more"), leading = { Box(Modifier.rotate(angle)) { ChatGlyph(0xe007) } },
                showChevron = false, onClick = { expanded = !expanded })
        }
        if (pull.truncated && (expanded || rest == 0)) DshSettingsRow(s.pullRequestChecksTruncated,
            leading = { ChatGlyph(0xe062) })
    }
    DshSettingsSection {
        DshSettingsRow(s.pullRequestReview, leading = { ChatGlyph(0xe0c9) }, value = when (pull.review) {
            PullReview.Approved -> s.pullRequestApproved
            PullReview.ChangesRequested -> s.pullRequestChangesRequested
            PullReview.Required -> s.pullRequestReviewWaiting
            PullReview.None -> s.pullRequestReviewNone
        })
        DshSettingsRow(s.pullRequestMerge, leading = { ChatGlyph(0xe0ee) }, value = when (pull.merge) {
            PullMerge.Ready -> s.pullRequestMergeReady
            PullMerge.Conflicts -> s.pullRequestMergeConflicts
            PullMerge.Blocked -> s.pullRequestMergeBlocked
            PullMerge.Behind -> s.pullRequestMergeBehind(pull.base)
            PullMerge.Unknown -> s.pullRequestMergeUnknown
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PullSignIn(
    account: PullAccount, s: L10n, current: () -> Boolean,
    headline: String = s.pullRequestSignInTitle, lead: String = s.pullRequestSignInLead, close: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var challenge by remember { mutableStateOf<PullUserCode?>(null) }
    var error by remember { mutableStateOf<PullLoginIssue?>(null) }
    val context = LocalContext.current
    LaunchedEffect(attempt) {
        error = null
        challenge = null
        try {
            account.signIn(current) { challenge = it }
            if (current()) close()
        } catch (cancel: CancellationException) { throw cancel }
        catch (failure: Exception) {
            error = (failure as? PullLoginError)?.issue ?: PullLoginIssue.Network
            challenge = null
        }
    }
    DshBottomSheet(onDismissRequest = close, title = headline) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
            .padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(lead, style = MaterialTheme.typography.bodyMedium)
            val code = challenge
            val issue = error
            if (code != null) {
                fun copy() {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("", code.code))
                    Toast.makeText(context, s.githubSignInCopied, Toast.LENGTH_SHORT).show()
                }
                Surface(onClick = ::copy, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer) {
                    Text(code.code, Modifier.padding(vertical = 20.dp), textAlign = TextAlign.Center,
                        style = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodyLarge, applyScale = false),
                        fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = 4.sp)
                }
                Text(s.githubSignInSteps, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                Button(modifier = Modifier.fillMaxWidth(), onClick = {
                    if (current()) {
                        copy()
                        if (!context.forumBrowser(code.url))
                            Toast.makeText(context, s.pullRequestOpenFailed, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(s.githubSignInOpen) }
            }
            if (issue != null) {
                Text(when (issue) {
                    PullLoginIssue.Expired -> s.githubSignInExpired
                    PullLoginIssue.Denied -> s.githubSignInDenied
                    PullLoginIssue.Network -> s.githubSignInNetwork
                    PullLoginIssue.Rejected -> s.githubSignInRejected
                    PullLoginIssue.Unconfigured -> s.githubSignInUnconfigured
                })
                Button(onClick = { attempt++ }) { Text(s.githubSignInAgain) }
            } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Text(if (code == null) s.githubSignInPreparing else s.githubSignInWaiting,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
