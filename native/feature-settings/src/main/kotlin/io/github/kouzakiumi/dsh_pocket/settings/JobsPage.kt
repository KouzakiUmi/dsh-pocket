package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Background jobs of one DSH conversation. The shell owns the login and selection. */
@Composable
fun JobsPage(
    carrier: DshCarrier,
    sessionId: String,
    strings: L10n,
    onBack: () -> Unit,
    current: () -> Boolean,
) {
    val state = rememberSessionJobs(carrier, sessionId, strings, current)
    SessionJobsTab(state, strings, onBack)
}

/** The optional detail tab and the full list share one job/list stream. */
class SessionJobs internal constructor(internal val client: JobsClient, internal val host: PresetHost) {
    internal var rows by mutableStateOf<List<BackgroundJob>?>(null)
    internal var error by mutableStateOf<String?>(null)
    internal var attempt by mutableIntStateOf(0)
    val count: Int get() = rows?.size ?: 0
    val liveCount: Int get() = rows?.count { it.live } ?: 0
    fun belongsTo(carrier: DshCarrier, session: String) =
        carrier === host.carrier && session == client.sessionId && host.live()
}

@Composable
fun rememberSessionJobs(
    carrier: DshCarrier, sessionId: String, strings: L10n, current: () -> Boolean,
): SessionJobs = key(PresetOwnerKey(carrier), sessionId) {
    val owner by rememberUpdatedState(current)
    val host = remember { PresetHost(carrier) { owner() } }
    val state = remember { SessionJobs(JobsClient(host, sessionId), host) }
    DisposableEffect(host) { onDispose { host.retire() } }
    LaunchedEffect(state, state.attempt) {
        try {
            state.client.watch { if (host.live()) state.rows = it }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            if (host.live()) state.error = failure.jobError(strings, "job/list", strings.featuresJobsReadFailed)
        }
    }
    state
}

@Composable
fun SessionJobsTab(state: SessionJobs, strings: L10n, onBack: () -> Unit, embedded: Boolean = false) {
    if (!state.host.live()) return
    key(state) {
        var selected by remember { mutableStateOf<BackgroundJob?>(null) }
        val job = selected
        if (job != null && !embedded) {
            BackHandler { selected = null }
            JobOutputPage(state.client, job, strings) { selected = null }
        } else {
            JobsList(state, strings, onBack, embedded) { if (state.host.live()) selected = it }
            if (job != null) JobOutputDialog(state, job, strings) { selected = null }
        }
    }
}

/** The overview opens a job's live output directly. The card title still opens the full tab. */
@Composable
fun SessionJobsOverview(state: SessionJobs, s: L10n, openList: () -> Unit) {
    if (!state.host.live()) return
    val jobs = state.rows.orEmpty()
    var selected by remember(state) { mutableStateOf<BackgroundJob?>(null) }
    if (jobs.isNotEmpty()) {
        val live = state.liveCount
        SessionOverviewCard(s.featuresJobs, if (live > 0) s.botsRunningCount(live.toLong()) else null,
            openList, "overview-jobs") {
            for (job in jobs.take(3)) {
                DshSettingsRow(job.displayName.ifBlank { s.featuresJobs }, Modifier.testTag("overview-job|" + job.id),
                    subtitle = job.summary(s), leading = {
                        io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph(0xe04d)
                    }, onClick = {
                        if (state.host.live() && state.rows.orEmpty().any { it === job }) selected = job
                    })
            }
            if (jobs.size > 3) DshSettingsRow(s.shellPanelMore((jobs.size - 3).toLong()), onClick = openList)
        }
    }
    val job = selected
    if (job != null) JobOutputDialog(state, job, s) { selected = null }
}

@Composable
private fun JobOutputDialog(state: SessionJobs, job: BackgroundJob, s: L10n, close: () -> Unit) {
    Dialog(onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        JobOutputPage(state.client, job, s, close)
    }
}

@Composable
private fun JobsList(state: SessionJobs, s: L10n, back: () -> Unit, embedded: Boolean, open: (BackgroundJob) -> Unit) {
    val error = state.error
    SessionDetailList(s.featuresJobs, Modifier.testTag("jobs-page"), back, s.commonBack, embedded) {
        if (!embedded) item {
            Text(s.featuresJobsSubtitle, Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.textTertiary)
        }
        val rows = state.rows
        when {
            error != null -> item {
                DshSettingsSection {
                    DshSettingsRow(s.commonRetry, Modifier.testTag("jobs-retry"), subtitle = error, onClick = {
                        state.rows = null
                        state.error = null
                        state.attempt++
                    })
                }
            }
            rows == null -> item { DshSettingsSection { DshSettingsRow(s.stateLoading) } }
            rows.isEmpty() -> item {
                DshSettingsSection { DshSettingsRow(s.featuresJobsEmpty, subtitle = s.featuresJobsEmptyHint) }
            }
            else -> {
                val (live, ended) = rows.partition { it.live }
                if (live.isNotEmpty()) item { JobGroup(s.commonInProgress, live, s, open) }
                if (ended.isNotEmpty()) item { JobGroup(s.featuresJobsEndedCount(ended.size.toLong()), ended, s, open) }
                if (embedded) item {
                    Text(s.featuresJobsSubtitle, Modifier.padding(horizontal = 24.dp),
                        style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.textTertiary)
                }
            }
        }
    }
}

@Composable
private fun JobGroup(title: String, jobs: List<BackgroundJob>, s: L10n, open: (BackgroundJob) -> Unit) {
    val muted = DshThemeTokens.colors.textTertiary
    DshSettingsSection(title = title) {
        jobs.forEachIndexed { index, job ->
            if (index > 0) DshSettingsDivider(indented = true)
            key(job.id, job.started, index) {
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { open(job) }
                        .heightIn(min = DshSettingsMetrics.rowHeightTwoLine)
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(18.dp)) {
                            drawRect(muted, style = Stroke(1.5.dp.toPx()))
                            drawLine(muted, Offset(4.dp.toPx(), 5.dp.toPx()), Offset(8.dp.toPx(), center.y), 1.5.dp.toPx())
                            drawLine(muted, Offset(8.dp.toPx(), center.y), Offset(4.dp.toPx(), 13.dp.toPx()), 1.5.dp.toPx())
                            drawLine(muted, Offset(9.dp.toPx(), 13.dp.toPx()), Offset(14.dp.toPx(), 13.dp.toPx()), 1.5.dp.toPx())
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(job.displayName.ifBlank { s.featuresJobs }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(job.summary(s), style = MaterialTheme.typography.bodySmall,
                            color = if (job.status == "failed") DshThemeTokens.colors.danger else muted,
                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(DshIcons.ChevronRight, null, Modifier.size(18.dp), tint = muted)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JobOutputPage(client: JobsClient, initial: BackgroundJob, s: L10n, back: () -> Unit) {
    var transcript by remember { mutableStateOf(JobTranscript(initial)) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var confirmation by remember { mutableStateOf<BackgroundJob?>(null) }
    var stopping by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val messages = remember { SnackbarHostState() }
    val job = transcript.job
    val canStop = client.canStop(job) && error == null
    LaunchedEffect(attempt) {
        try {
            client.follow(initial) { update ->
                transcript = update
                if (!update.job.live || confirmation?.label != update.job.label) confirmation = null
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            confirmation = null
            error = failure.jobError(s, "job/follow", s.featuresJobOutputReadFailed)
        }
    }
    Box(Modifier.fillMaxSize().dshBackdrop()) {
        LocalDshBackdropOverlay.current?.invoke()
        Scaffold(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            snackbarHost = { SnackbarHost(messages) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                    title = {
                        Column {
                            Text(s.featuresJobOutput, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(job.summary(s), style = MaterialTheme.typography.bodySmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = back) { Icon(DshIcons.ArrowBack, s.commonBack) }
                    },
                    actions = {
                        if (canStop) IconButton(
                            onClick = { if (!stopping && client.canStop(job)) confirmation = job },
                            enabled = !stopping,
                            modifier = Modifier.testTag("job-stop").semantics { contentDescription = s.commonStop },
                        ) {
                            val tint = LocalContentColor.current
                            Canvas(Modifier.size(16.dp)) { drawRect(tint) }
                        }
                    },
                )
            },
        ) { inset ->
            Column(Modifier.fillMaxSize().padding(inset).padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                error?.let { message ->
                    DshSettingsRow(s.commonRetry, subtitle = message, onClick = {
                        error = null
                        attempt++
                    })
                }
                JobTerminal(transcript, s, failed = error != null) { notice -> scope.launch { messages.showSnackbar(notice) } }
            }
        }
    }

    val pending = confirmation
    if (canStop && pending != null) {
        DshConfirmDialog(
            s.featuresJobStopTitle, pending.label, s.commonStop, s.commonCancel,
            destructive = true,
            onDismiss = { confirmation = null },
            onConfirm = {
                if (confirmation === pending && !stopping && error == null && client.canStop(transcript.job)) {
                    confirmation = null
                    stopping = true
                    scope.launch {
                        try {
                            if (!client.stop(pending, transcript.job)) messages.showSnackbar(s.featuresJobAlreadyEnded)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (failure: Exception) {
                            stopping = false
                            messages.showSnackbar(failure.jobError(s, "job/kill", s.featuresJobStopFailed))
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun JobTerminal(transcript: JobTranscript, s: L10n, failed: Boolean, notice: (String) -> Unit) {
    val accent = DshThemeTokens.surfaces.accent
    val tones = remember(accent) { NeutralTones.forAccent(accent) }
    val code = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall.copy(
        fontSize = 13.sp, lineHeight = 19.sp,
    ))
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val lines = transcript.lines
    Surface(
        Modifier.fillMaxSize().testTag("job-output"),
        shape = DshThemeTokens.style.groupShape(),
        color = tones.terminal, contentColor = tones.paper,
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(s.featuresOutput, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (transcript.trimmed) s.featuresJobRecentLines(JobOutputBuffer.MAX_LINES.toLong())
                    else s.phoneLogLineCount(lines.size.toLong()),
                    style = MaterialTheme.typography.labelSmall, color = tones.paperMuted)
                IconButton(
                    enabled = lines.isNotEmpty(),
                    modifier = Modifier.semantics { contentDescription = s.phoneLogCopyAll },
                    onClick = {
                        try {
                            clipboard.setText(AnnotatedString(lines.joinToString("\n")))
                            notice(s.phoneLogCopiedLines(lines.size.toLong()))
                        } catch (_: Exception) {
                            notice(s.commonFailedTryAgain)
                        }
                    },
                ) {
                    val color = LocalContentColor.current
                    Canvas(Modifier.size(18.dp)) {
                        val outline = Stroke(1.5.dp.toPx())
                        drawRect(color, Offset(6.dp.toPx(), 5.dp.toPx()), Size(11.dp.toPx(), 12.dp.toPx()), style = outline)
                        drawLine(color, Offset(1.dp.toPx(), 1.dp.toPx()), Offset(12.dp.toPx(), 1.dp.toPx()), outline.width)
                        drawLine(color, Offset(1.dp.toPx(), 1.dp.toPx()), Offset(1.dp.toPx(), 12.dp.toPx()), outline.width)
                    }
                }
                IconButton(
                    enabled = lines.isNotEmpty(),
                    modifier = Modifier.semantics { contentDescription = s.commonShare },
                    onClick = {
                        try {
                            val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_SUBJECT, s.featuresJobOutputSubject)
                                .putExtra(Intent.EXTRA_TEXT, lines.joinToString("\n"))
                            context.startActivity(Intent.createChooser(intent, s.commonShare))
                        } catch (_: Exception) {
                            notice(s.commonFailedTryAgain)
                        }
                    },
                ) {
                    val color = LocalContentColor.current
                    Canvas(Modifier.size(18.dp)) {
                        val start = Offset(3.dp.toPx(), center.y)
                        drawCircle(color, 2.5.dp.toPx(), start)
                        for (y in listOf(3.dp, 15.dp)) {
                            val point = Offset(15.dp.toPx(), y.toPx())
                            drawLine(color, start, point, 1.5.dp.toPx())
                            drawCircle(color, 2.5.dp.toPx(), point)
                        }
                    }
                }
            }
            SelectionContainer {
                Text("$ " + transcript.job.label, Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    style = code, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (lines.isEmpty()) {
                if (!failed) Text(if (transcript.job.live) s.featuresJobOutputWaiting else s.featuresJobOutputEmpty,
                    Modifier.padding(16.dp), style = code, color = tones.paperMuted)
            } else {
                SelectionContainer {
                    LazyColumn(
                        Modifier.fillMaxSize().testTag("job-lines"), reverseLayout = true,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        items(lines.size) { index -> Text(lines[lines.lastIndex - index], style = code) }
                    }
                }
            }
        }
    }
}
