package io.github.kouzakiumi.dsh_pocket.shell

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.*
import org.json.JSONObject

class DeviceReport(val info: Map<String, Any?>, val logs: List<String>) {
    internal fun export(output: OutputStream, ime: Map<String, Any?>?) {
        ZipOutputStream(output.buffered()).use { zip ->
            fun entry(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
            entry("diagnostics.json", JSONObject(info).toString(2))
            entry("engine.log", logs.joinToString("\n"))
            if (ime?.get("code") == "ok") entry("system-ime.json", JSONObject(ime).toString(2))
        }
    }

    internal fun share(context: Context, ime: Map<String, Any?>?): Uri {
        val folder = File(context.cacheDir, "artifacts/diagnostics").apply { mkdirs() }
        folder.listFiles()?.filter { it.isFile && it.lastModified() < System.currentTimeMillis() - 86400000L }
            ?.forEach { it.delete() }
        val file = File.createTempFile("dsh-diagnostics-", ".zip", folder)
        export(file.outputStream(), ime)
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }
}

@Composable
internal fun DiagnosticsPage(
    device: DeviceSettingsHost, strings: L10n, back: () -> Unit, chat: ChatHostModel?, returnHome: () -> Unit = back,
) {
    val context = LocalContext.current
    val engine = (context.applicationContext as? StandaloneChatHost)?.managedEngine as? EngineLaunchHost
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<DeviceReport?>(null) }
    var ime by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var capturing by remember { mutableStateOf<Job?>(null) }
    var working by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var showDetails by remember { mutableStateOf(false) }
    var showTraces by remember { mutableStateOf(false) }
    if (showTraces && device is PhoneTraceHost) {
        PhoneTracePage(device, strings, chat) { showTraces = false }
        return
    }

    fun perform(action: suspend () -> Unit) {
        if (working) return
        working = true
        result = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                result = strings.commonFailedTryAgain
            } finally {
                working = false
            }
        }
    }
    fun refresh() = perform { report = withContext(Dispatchers.IO) { device.diagnostics() } }
    LaunchedEffect(device) { refresh() }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val snapshot = report
        if (uri != null && snapshot != null) perform {
            val capture = ime
            withContext(Dispatchers.IO) {
                require(uri.scheme == "content")
                snapshot.export(checkNotNull(context.contentResolver.openOutputStream(uri, "wt")), capture)
            }
        }
    }

    val snapshot = report
    val lines = remember(snapshot, query) {
        snapshot?.logs.orEmpty().asReversed().filter { it.contains(query, ignoreCase = true) }
    }
    DshSettingsScaffold(
        title = strings.phoneEngineDiagnostics, onNavigateBack = back, backContentDescription = strings.commonBack,
    ) {
        item {
            DshSettingsSection(footer = strings.phoneDiagnosticsNote) {
                if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
                DshSettingsRow(strings.webRefresh, subtitle = result, enabled = !working, onClick = ::refresh)
                if (snapshot != null) {
                    DshSettingsRow(strings.pluginsRuntime, onClick = { showDetails = !showDetails })
                    if (showDetails) SelectionContainer {
                        Text(remember(snapshot) { JSONObject(snapshot.info).toString(2) },
                            Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                    DshSettingsRow(strings.phoneDiagnosticsExport, enabled = !working,
                        onClick = { runCatching { save.launch("dsh-diagnostics.zip") }
                            .onFailure { result = strings.commonSaveFailed } })
                    DshSettingsRow(strings.phoneDiagnosticsShare, subtitle = strings.phoneDiagnosticsShareHint,
                        enabled = !working, onClick = {
                            perform {
                                val capture = ime
                                val uri = withContext(Dispatchers.IO) { snapshot.share(context, capture) }
                                val intent = Intent(Intent.ACTION_SEND).setType("application/zip")
                                    .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                intent.clipData = ClipData.newRawUri(null, uri)
                                context.startActivity(Intent.createChooser(intent, strings.commonShare))
                            }
                        })
                    DshSettingsRow(strings.diagnosticsForAi, subtitle = strings.diagnosticsForAiHint, enabled = !working,
                        onClick = {
                            perform {
                                result = if (withContext(Dispatchers.IO) { device.publishDiagnostics() })
                                    strings.diagnosticsForAiDone else strings.diagnosticsForAiFailed
                            }
                        })
                }
            }
        }
        if (chat != null && chat.automaticDiagnostics != null) item {
            AutomaticDiagnosticRows(strings, chat.automaticDiagnostics, chat::diagnosticLogin) { carrier, id ->
                if (chat.diagnosticLogin() === carrier) {
                    chat.requestSession(carrier, id)
                    returnHome()
                }
            }
        }
        item {
            DshSettingsSection(title = strings.systemImeTitle, footer = strings.systemImePrivacy) {
                val status = when (ime?.get("code")) {
                    "ok" -> "${strings.systemImeEventCount} · ${(ime?.get("events") as? List<*>)?.size ?: 0}"
                    "noEvents" -> strings.systemImeNoEvents
                    "denied" -> strings.systemImeDenied
                    "busy" -> strings.systemImeBusy
                    "unsupported" -> strings.systemImeUnsupported
                    "unavailable" -> strings.systemImeUnavailable
                    "cancelled" -> strings.systemImeCancelled
                    "timeout" -> strings.systemImeTimeout
                    "limitExceeded" -> strings.systemImeLimitExceeded
                    null -> strings.systemImeNotCollected
                    else -> strings.systemImeFailed
                }
                DshSettingsRow(strings.systemImeCollect,
                    subtitle = if (capturing != null) strings.systemImeCollecting else status,
                    enabled = capturing == null && !working, onClick = {
                        val activity = context.findComponentActivity() ?: return@DshSettingsRow
                        ime = null
                        val job = scope.launch(start = CoroutineStart.LAZY) {
                            try {
                                ime = device.collectIme(activity)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                ime = mapOf("code" to "failed")
                            } finally {
                                capturing = null
                            }
                        }
                        capturing = job
                        job.start()
                    })
                if (ime != null || capturing != null) DshSettingsRow(strings.systemImeClear,
                    enabled = !working, onClick = { capturing?.cancel(); ime = null })
            }
        }
        if (engine != null) item("launch-options") {
            EngineLaunchSection(engine, strings, onTrace = if (device is PhoneTraceHost) ({
                if (!working && capturing == null) showTraces = true
            }) else null, traceEnabled = !working && capturing == null)
        }
        item {
            OutlinedTextField(query, { query = it.take(128) }, label = { Text(strings.phoneEngineLogs) },
                singleLine = true, modifier = Modifier.fillMaxWidth().padding(16.dp))
        }
        if (snapshot != null && lines.isEmpty()) item { Text(strings.commonNoResults, Modifier.padding(16.dp)) }
        items(lines) { line ->
            SelectionContainer {
                Text(line, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
}
