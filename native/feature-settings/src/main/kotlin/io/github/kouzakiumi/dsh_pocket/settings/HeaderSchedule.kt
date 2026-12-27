package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.time.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonPrimitive

/** A read is keyed by the actual carrier, session and follow generation. There
 * is no independent event subscription or automatic retry after an error. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HeaderSchedule(
    carrier: DshCarrier, session: String, revision: Long, ready: Boolean, strings: L10n,
    current: () -> Boolean, queue: suspend (String, String, String?) -> Unit, manage: (String) -> Unit,
    overviewUnder: Boolean? = null,
) {
    if (!carrier.allowsEndpoint("schedule/catalog")) return
    key(carrier, session) {
        HeaderScheduleContent(carrier, session, revision, ready, strings, current, queue, manage, overviewUnder)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HeaderScheduleContent(
    carrier: DshCarrier, session: String, revision: Long, ready: Boolean, strings: L10n,
    current: () -> Boolean, queue: suspend (String, String, String?) -> Unit, manage: (String) -> Unit,
    overviewUnder: Boolean?,
) {
    val live by rememberUpdatedState(current)
    val send by rememberUpdatedState(queue)
    val gateway = remember { CarrierScheduleSettingsGateway(carrier) { id, text, zone ->
        check(id == session && live())
        send(id, text, zone)
    } }
    var retry by remember { mutableIntStateOf(0) }
    var tasks by remember { mutableStateOf(emptyList<ScheduleTask>()) }
    var failed by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ScheduleTask?>(null) }
    var fromList by remember { mutableStateOf(false) }
    LaunchedEffect(revision, ready, retry) {
        if (!ready || !live()) return@LaunchedEffect
        try {
            val rows = headerTasks(gateway.listCatalog(), session)
            ensureActive()
            if (live()) {
                tasks = rows
                selected?.let { previous -> rows.firstOrNull { it.id == previous.id }?.let { selected = it } }
                failed = false
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { if (live()) failed = true }
    }
    if (tasks.isEmpty() && !shown) return
    val first = if (shown) selected?.scheduledInstant() ?: tasks.firstOrNull()?.scheduledInstant() else null
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LaunchedEffect(first, shown, revision) {
        while (isActive) {
            now = ZonedDateTime.now()
            delay(scheduleRetick(first, now))
        }
    }
    fun open() {
        if (live()) {
            selected = tasks.singleOrNull()
            fromList = selected == null
            shown = true
        }
    }
    if (tasks.isNotEmpty() && overviewUnder != null) {
        val value = tasks.first().scheduledInstant()?.let { strings.viewScheduleNext(scheduleStamp(it, now, strings)) }
            ?: tasks.size.toString()
        DshSettingsRow(strings.catalogSchedules, Modifier.testTag("overview-schedules"),
            subtitle = value.takeIf { overviewUnder }, value = value.takeUnless { overviewUnder },
            leading = { ChatGlyph(0xe0a8) }, onClick = ::open)
    } else if (tasks.isNotEmpty()) IconButton(onClick = ::open, modifier = Modifier.padding(end = 5.dp).size(34.dp).background(
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f), CircleShape).testTag("chat-schedule")) {
        ChatGlyph(0xe018, headerScheduleLabel(tasks, now, strings), 18)
    }
    if (!shown) return
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    val task = selected
    var problem by remember(task?.id) { mutableStateOf<String?>(null) }
    fun close() {
        if (sending) return
        if (fromList && selected != null) selected = null else shown = false
    }
    DshBottomSheet(::close, title = task?.title?.ifEmpty { strings.viewScheduleUntitled } ?: strings.viewScheduleTitle) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (failed) DshSettingsRow(strings.viewScheduleRefreshFailed, value = strings.commonRetry,
                enabled = ready && !sending, onClick = { retry++ })
            if (task == null) {
                if (tasks.isEmpty()) FeatureEmptyView(FeatureKind.automation, strings.viewScheduleNone, compact = true)
                for (row in tasks) {
                    val stamp = row.scheduledInstant()?.let {
                        if (it.isAfter(now.toInstant())) strings.viewScheduleNext(scheduleStamp(it, now, strings))
                        else scheduleRelative(it, now, strings)
                    }
                    DshSettingsRow(row.title.ifEmpty { strings.viewScheduleUntitled }, subtitle = stamp,
                        onClick = { selected = row })
                }
            } else {
                val ended = tasks.none { it.id == task.id }
                val runs = remember(task, now.zone) { scheduleRuns(task, now.zone) }
                val rule = formatScheduleRule(task, strings)
                val zone = task.timeZone?.let { runCatching { ZoneId.of(it) }.getOrNull() }
                val offset = zone?.rules?.getOffset(now.toInstant())
                Text(if (zone == null || offset == null || offset == now.offset) rule else
                    strings.viewScheduleZone(rule, zone.id.substringAfterLast('/').replace('_', ' '),
                        "UTC" + if (offset == ZoneOffset.UTC) "+00:00" else offset.id))
                if (ended) Text(strings.viewScheduleEnded)
                else if (runs.isNotEmpty()) DshSettingsSection(title = strings.viewScheduleUpcoming) {
                    runs.forEachIndexed { index, at ->
                        DshSettingsRow(scheduleStamp(at, now, strings),
                            value = if (index == 0) scheduleRelative(at, now, strings) else null,
                            showChevron = false)
                    }
                }
                if (task.prompt.isNotBlank()) Text(task.prompt, style = MaterialTheme.typography.bodyMedium)
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (!ended) Button(onClick = {
                    if (!sending && live() && ready && tasks.any { it == task }) {
                        sending = true
                        problem = null
                        scope.launch {
                            try {
                                if (task.usesTargetProtocol && !carrier.allowsEndpoint("schedule/run")) {
                                    problem = strings.remoteWorkspaceErrUnsupported
                                } else {
                                    gateway.runTaskNow(task, now.zone.id)
                                    if (live()) shown = false
                                }
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (e: Exception) {
                                problem = if (e is DshHttpException && e.statusCode == 404 ||
                                    e is DshRemoteException && e.code == "gateway/invocation-unavailable" &&
                                    (e.details?.get("endpoint") as? JsonPrimitive)?.content == "schedule/run")
                                    strings.remoteWorkspaceErrUnsupported else strings.viewScheduleSendFailed
                            } finally { sending = false }
                        }
                    }
                }, enabled = ready && !sending, modifier = Modifier.fillMaxWidth().testTag("schedule-run-now")) {
                    Text(if (sending) strings.viewScheduleSending else strings.viewScheduleRunNow)
                }
                OutlinedButton(onClick = {
                    if (live()) { shown = false; manage(task.id) }
                }, enabled = !sending, modifier = Modifier.fillMaxWidth().testTag("schedule-manage")) {
                    Text(strings.viewScheduleManage)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
