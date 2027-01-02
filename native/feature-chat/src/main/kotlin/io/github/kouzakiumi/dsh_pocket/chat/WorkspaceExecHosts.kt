package io.github.kouzakiumi.dsh_pocket.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

internal fun shownExecDirectories(level: ExecHostDirectoryLevel, hidden: Boolean) = if (hidden) level.directories else level.directories.filterNot { it.hidden }

@Composable
internal fun WorkspaceExecHosts(
    carrier: DshCarrier,
    s: L10n,
    onPick: suspend (String) -> String?,
    onBusyChange: (Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var hosts by remember { mutableStateOf<List<ExecHost>>(emptyList()) }
    var loadingHosts by remember { mutableStateOf(true) }
    var watchRevision by remember { mutableIntStateOf(0) }
    var watchError by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<ExecHost?>(null) }
    var level by remember { mutableStateOf<ExecHostDirectoryLevel?>(null) }
    var path by remember { mutableStateOf<String?>(null) }
    var pathStack by remember { mutableStateOf<List<String?>>(emptyList()) }
    var requestedPath by remember { mutableStateOf<String?>(null) }
    var requestedStack by remember { mutableStateOf<List<String?>>(emptyList()) }
    var hidden by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var directoryError by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf(emptyList<String>()) }
    var connectJob by remember { mutableStateOf<Job?>(null) }
    var browseJob by remember { mutableStateOf<Job?>(null) }
    val activeWork = connecting || busy
    LaunchedEffect(activeWork) { onBusyChange(activeWork) }
    DisposableEffect(Unit) { onDispose { onBusyChange(false) } }
    LaunchedEffect(carrier, watchRevision) {
        loadingHosts = true
        watchError = null
        try {
            readWhenReady({ true }) {
                carrier.watchExecHosts().collect {
                    hosts = it
                    loadingHosts = false
                }
            }
            loadingHosts = false
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            watchError = s.execHostListFailed
            hosts = emptyList()
            loadingHosts = false
        }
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
    fun browse(target: String?, pushParent: Boolean = false, nextStack: List<String?> = pathStack) {
        val host = selected ?: return
        val parentPath = path
        val updatedStack = if (pushParent && parentPath != target) nextStack + parentPath else nextStack
        cancelBrowse()
        requestedPath = target
        requestedStack = updatedStack
        error = null
        directoryError = false
        busy = true
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext.job
            try {
                val loaded = readWhenReady({ browseJob === self }) {
                    carrier.listExecHostDirectories(host.handle, target)
                }
                if (browseJob === self) {
                    level = loaded
                    path = target
                    pathStack = updatedStack
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (browseJob === self) {
                    directoryError = true
                    error = s.execHostListFailed
                }
            } finally {
                if (browseJob === self) busy = false
            }
        }
        browseJob = job
        job.start()
    }
    fun connect(host: ExecHost) {
        cancelHostJobs()
        selected = host
        level = null
        path = null
        pathStack = emptyList()
        requestedPath = null
        requestedStack = emptyList()
        error = null
        directoryError = false
        log = emptyList()
        connecting = true
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext.job
            try {
                carrier.connectExecHost(host.handle).collect { item ->
                    if (connectJob !== self) return@collect
                    item.stage?.let { log = (log + it).takeLast(30) }
                    item.line?.let { log = (log + it).takeLast(30) }
                }
                if (connectJob === self && selected === host) browse(null, pushParent = false, nextStack = emptyList())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (connectJob === self && selected === host) error = s.execHostFailed
            } finally {
                if (connectJob === self && selected === host) connecting = false
            }
        }
        connectJob = job
        job.start()
    }
    fun leaveHost() {
        cancelHostJobs()
        selected = null
        level = null
        path = null
        pathStack = emptyList()
        requestedPath = null
        requestedStack = emptyList()
        connecting = false
        error = null
        directoryError = false
    }
    fun stepBack() {
        if (busy) return
        if (pathStack.isNotEmpty()) {
            val target = pathStack.last()
            browse(target, pushParent = false, nextStack = pathStack.dropLast(1))
        } else {
            leaveHost()
        }
    }
    BackHandler(enabled = selected != null && !busy) { stepBack() }
    Column(Modifier.fillMaxWidth().testTag("exec-hosts").padding(horizontal = 16.dp)) {
        Text(s.workspaceExecHosts, style = MaterialTheme.typography.titleMedium)
        if (selected == null) {
            Text(s.execHostHint, style = MaterialTheme.typography.bodySmall)
            if (loadingHosts) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
            watchError?.let { message ->
                Surface(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    shape = DshThemeTokens.style.cardShape(),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall)
                        TextButton({ watchRevision++ }, modifier = Modifier.testTag("exec-host-watch-retry")) {
                            Text(s.commonRetry)
                        }
                    }
                }
            }
            if (!loadingHosts && hosts.isEmpty() && watchError == null) Text(s.execHostEmptyTitle)
            hosts.forEach { host -> Row(Modifier.fillMaxWidth().testTag("exec-host-${host.handle}").clickable { connect(host) }.padding(16.dp)) { Text(host.displayName) } }
        } else {
            Text(selected!!.displayName)
            log.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (connecting) {
                Text(s.execHostConnecting(selected!!.displayName))
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ leaveHost() }, modifier = Modifier.testTag("exec-host-cancel")) { Text(s.commonCancel) }
                    TextButton({ leaveHost() }) { Text(s.commonBack) }
                }
            } else if (error != null && level == null) {
                Text(error!!, color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ if (directoryError) browse(requestedPath, pushParent = false, nextStack = requestedStack) else connect(selected!!) }, modifier = Modifier.testTag("exec-host-retry")) { Text(s.commonRetry) }
                    TextButton({ leaveHost() }, modifier = Modifier.testTag("exec-host-back")) { Text(s.commonBack) }
                }
            } else if (level != null) {
                val current = level!!
                val rows = shownExecDirectories(current, hidden)
                val hiddenCount = current.directories.count { it.hidden }
                Text(current.path, Modifier.testTag("exec-host-path"))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton({ browse(null, pushParent = false, nextStack = emptyList()) }, enabled = !busy) { Text(s.execHostHome) }
                    TextButton({ stepBack() }, enabled = !busy, modifier = Modifier.testTag("exec-host-back")) { Text(s.commonBack) }
                    if (error != null) TextButton({ browse(requestedPath, pushParent = false, nextStack = requestedStack) }, enabled = !busy, modifier = Modifier.testTag("exec-host-retry")) { Text(s.commonRetry) }
                }
                if (hiddenCount > 0) TextButton({ hidden = !hidden }, Modifier.testTag("exec-host-show-hidden")) {
                    Text(s.execHostHiddenCount(hiddenCount.toLong()) + " · " + s.execHostShowHidden)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    rows.forEach { dir ->
                        Row(Modifier.fillMaxWidth().testTag("exec-host-child-${dir.name}").clickable(enabled = !busy) {
                            browse(dir.path, pushParent = true)
                        }.padding(14.dp)) { Text(dir.name) }
                    }
                    if (rows.isEmpty()) Text(s.execHostNoFolders)
                    if (current.truncated) Text(s.execHostTruncated)
                }
                Button({
                    busy = true
                    scope.launch {
                        try {
                            val standIn = carrier.createExecHostWorkspace(selected!!.handle, current.path)
                            val message = onPick(standIn)
                            if (message != null) error = message
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            error = s.execHostFailed
                        } finally {
                            busy = false
                        }
                    }
                }, enabled = !busy, modifier = Modifier.testTag("exec-host-pick")) { Text(s.remoteDirectoryChoose) }
            }
        }
    }
}
