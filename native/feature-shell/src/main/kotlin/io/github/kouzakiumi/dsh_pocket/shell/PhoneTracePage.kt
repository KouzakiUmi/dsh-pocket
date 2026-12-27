package io.github.kouzakiumi.dsh_pocket.shell

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private val traceFormat = Json { prettyPrint = true }

private suspend fun Context.saveTrace(entry: PhoneTraceEntry, text: String, current: () -> Boolean): String =
    withContext(Dispatchers.IO) {
        val folder = Files.createTempDirectory(cacheDir.toPath(), "phone-trace-").toFile()
        val file = File(folder, "phone-trace-${entry.id}.json")
        try {
            file.writeText(text)
            publishDownload(file, "application/json", current)
        } finally {
            file.delete()
            folder.delete()
        }
    }

@Composable
internal fun PhoneTracePage(host: PhoneTraceHost, strings: L10n, chat: ChatHostModel?, back: () -> Unit) = key(host) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<PhoneTraceEntry>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var active by remember { mutableStateOf<PhoneTraceEntry?>(null) }
    var pendingPermission by remember { mutableStateOf<PhoneTraceEntry?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var foreground by remember { mutableStateOf<Any?>(null) }

    LifecycleResumeEffect(host) {
        foreground = Any()
        onPauseOrDispose { foreground = null }
    }
    fun leave() {
        foreground = null
        pendingPermission = null
        back()
    }
    BackHandler { leave() }
    LaunchedEffect(revision) {
        failed = false
        entries = null
        result = null
        try {
            entries = host.phoneTraces().also { records ->
                check(records.size <= 50 && records.distinctBy { it.id }.size == records.size)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { failed = true }
    }

    fun export(entry: PhoneTraceEntry, save: Boolean) {
        val owner = foreground ?: return
        if (active != null || entry !in entries.orEmpty()) return
        val history = chat?.traceHistory()
        active = entry
        result = null
        scope.launch {
            try {
                val report = checkNotNull(host.phoneTrace(entry.id))
                check(report.entry.id == entry.id && report.entry.task == entry.task)
                val turn = report.turn
                fun current() = foreground === owner && active === entry && scope.isActive
                if (!current()) return@launch
                val attempts = if (history != null && turn != null) withContext(Dispatchers.Default) {
                    history.read(turn)
                } else null
                fun allowed() = current() && (attempts == null || turn != null && history?.eligible(turn) == true)
                val text = withContext(Dispatchers.Default) {
                    traceFormat.encodeToString(JsonObject.serializer(), report.export(attempts))
                }
                if (!allowed()) return@launch
                result = if (save) {
                    strings.stateDiagnosticsSaved(context.saveTrace(entry, text, ::allowed))
                } else {
                    val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
                    clipboard.setPrimaryClip(ClipData.newPlainText(strings.activityTraceTitle, text))
                    strings.pluginsDiagnosticsCopied
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                result = strings.commonFailedTryAgain
            } finally { active = null }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            pendingPermission = null
            result = strings.viewShareNoPermission
        }
    }
    val write = Manifest.permission.WRITE_EXTERNAL_STORAGE
    LaunchedEffect(foreground, pendingPermission) {
        val entry = pendingPermission
        if (foreground != null && entry != null && context.checkSelfPermission(write) == PackageManager.PERMISSION_GRANTED) {
            pendingPermission = null
            export(entry, true)
        }
    }
    val ready = foreground != null && active == null && pendingPermission == null
    fun refresh() {
        if (ready && (failed || entries != null)) revision++
    }
    DshSettingsScaffold(strings.phoneControlTitle + " · " + strings.activityTraceTitle,
        onNavigateBack = ::leave, backContentDescription = strings.commonBack,
        actions = {
            TextButton(onClick = ::refresh, enabled = ready && (failed || entries != null),
                modifier = Modifier.testTag("trace-refresh")) { Text(strings.phoneActionLogRefresh) }
        },
        bottomBar = { result?.let { Text(it, Modifier.padding(16.dp)) } },
    ) {
        val records = entries
        when {
            failed -> item { DshSettingsSection {
                DshSettingsRow(strings.commonRetry, Modifier.testTag("trace-retry"),
                    subtitle = strings.commonFailedTryAgain, onClick = ::refresh)
            } }
            records == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            records.isEmpty() -> item { Text(strings.phoneActionLogEmpty, Modifier.padding(16.dp)) }
            else -> itemsIndexed(records, key = { _, row -> row.id }) { index, row ->
                DshSettingsSection {
                    val elapsed = row.elapsed?.let { "$it ms" } ?: "—"
                    DshSettingsRow(strings.botsTaskId + " · " + (row.task ?: "—"), subtitle = "${row.callCount} · $elapsed")
                    if (row === active) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton({ export(row, false) }, Modifier.testTag("trace-copy-$index"), enabled = ready) {
                            Text(strings.commonCopy)
                        }
                        TextButton({
                            if (Build.VERSION.SDK_INT >= 29 ||
                                context.checkSelfPermission(write) == PackageManager.PERMISSION_GRANTED) export(row, true)
                            else {
                                pendingPermission = row
                                runCatching { permission.launch(write) }.onFailure {
                                    pendingPermission = null
                                    result = strings.commonFailedTryAgain
                                }
                            }
                        }, Modifier.testTag("trace-save-$index"), enabled = ready) { Text(strings.phoneDiagnosticsSave) }
                    }
                }
            }
        }
    }
}
