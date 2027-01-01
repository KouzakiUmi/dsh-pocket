package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

internal fun shownExecDirectories(level: ExecHostDirectoryLevel, hidden: Boolean) = if (hidden) level.directories else level.directories.filterNot { it.hidden }

@Composable
internal fun WorkspaceExecHosts(carrier: DshCarrier, s: L10n, onPick: suspend (String) -> String?) {
    val scope = rememberCoroutineScope()
    var hosts by remember { mutableStateOf<List<ExecHost>>(emptyList()) }
    var watchError by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<ExecHost?>(null) }
    var level by remember { mutableStateOf<ExecHostDirectoryLevel?>(null) }
    var path by remember { mutableStateOf<String?>(null) }; var requestedPath by remember { mutableStateOf<String?>(null) }
    var hidden by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var directoryError by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf(emptyList<String>()) }
    var connectJob by remember { mutableStateOf<Job?>(null) }; var browseJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(carrier) {
        try { carrier.watchExecHosts().collect { hosts = it } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { watchError = e.message ?: s.execHostListFailed; hosts = emptyList() }
    }
    fun cancelBrowse() {
        val previous = browseJob
        browseJob = null
        previous?.cancel()
    }
    fun cancelHostJobs() {
        val previous = connectJob
        connectJob = null
        previous?.cancel()
        cancelBrowse()
        busy = false
    }
    fun browse(target: String?) {
        val host = selected ?: return
        cancelBrowse()
        requestedPath = target; error = null; directoryError = false; busy = true
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext.job
            try {
                val loaded = carrier.listExecHostDirectories(host.handle, target)
                if (browseJob === self) { level = loaded; path = target }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                if (browseJob === self) { directoryError = true; error = e.message ?: s.execHostListFailed }
            } finally { if (browseJob === self) busy = false }
        }
        browseJob = job
        job.start()
    }
    fun connect(host: ExecHost) {
        cancelHostJobs()
        selected = host; level = null; path = null; error = null; directoryError = false; log = emptyList(); connecting = true
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext.job
            try {
                carrier.connectExecHost(host.handle).collect { item ->
                    if (connectJob !== self) return@collect
                    item.stage?.let { log = (log + it).takeLast(30) }
                    item.line?.let { log = (log + it).takeLast(30) }
                }
                if (connectJob === self && selected === host) browse(null)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { if (connectJob === self && selected === host) error = e.message ?: s.execHostFailed }
            finally { if (connectJob === self && selected === host) connecting = false }
        }
        connectJob = job
        job.start()
    }
    fun leaveHost() {
        cancelHostJobs()
        selected = null; level = null; connecting = false; error = null
    }
    Column(Modifier.fillMaxWidth().testTag("exec-hosts").padding(horizontal = 16.dp)) {
        Text(s.workspaceExecHosts, style = MaterialTheme.typography.titleMedium)
        if (selected == null) {
            Text(s.execHostHint, style = MaterialTheme.typography.bodySmall)
            watchError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (hosts.isEmpty() && watchError == null) Text(s.execHostEmptyTitle)
            hosts.forEach { host -> Row(Modifier.fillMaxWidth().testTag("exec-host-${host.handle}").clickable { connect(host) }.padding(16.dp)) { Text(host.displayName) } }
        } else {
            Text(selected!!.displayName)
            log.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (connecting) {
                Text(s.execHostConnecting(selected!!.displayName)); LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton({ leaveHost() }, modifier = Modifier.testTag("exec-host-cancel")) { Text(s.commonCancel) }
                TextButton({ leaveHost() }) { Text(s.commonBack) }
            } else if (error != null && level == null) {
                Text(error!!, color = MaterialTheme.colorScheme.error)
                TextButton({ if (directoryError) browse(requestedPath) else connect(selected!!) }, modifier = Modifier.testTag("exec-host-retry")) { Text(s.commonRetry) }
                TextButton({ leaveHost() }, modifier = Modifier.testTag("exec-host-back")) { Text(s.commonBack) }
            } else if (level != null) {
                val current = level!!; val rows = shownExecDirectories(current, hidden); val hiddenCount = current.directories.count { it.hidden }
                Text(current.path, Modifier.testTag("exec-host-path"))
                Row { TextButton({ browse(null) }, enabled = !busy) { Text(s.execHostHome) }; if (path != null) TextButton({ browse(null) }, enabled = !busy) { Text(s.commonBack) }; if (error != null) TextButton({ browse(requestedPath) }, enabled = !busy, modifier = Modifier.testTag("exec-host-retry")) { Text(s.commonRetry) } }
                if (hiddenCount > 0) TextButton({ hidden = !hidden }, Modifier.testTag("exec-host-show-hidden")) { Text(s.execHostHiddenCount(hiddenCount.toLong()) + " · " + s.execHostShowHidden) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Column(Modifier.heightIn(max = 360.dp)) {
                    rows.forEach { dir -> Row(Modifier.fillMaxWidth().testTag("exec-host-child-${dir.name}").clickable(enabled = !busy) { browse(dir.path) }.padding(14.dp)) { Text(dir.name) } }
                    if (rows.isEmpty()) Text(s.execHostNoFolders)
                    if (current.truncated) Text(s.execHostTruncated)
                }
                Button({ busy = true; scope.launch { try { val standIn = carrier.createExecHostWorkspace(selected!!.handle, current.path); val message = onPick(standIn); if (message != null) error = message } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = e.message ?: s.execHostFailed } finally { busy = false } } }, enabled = !busy, modifier = Modifier.testTag("exec-host-pick")) { Text(s.remoteDirectoryChoose) }
            }
        }
    }
}
