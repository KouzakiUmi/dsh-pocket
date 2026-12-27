package io.github.kouzakiumi.dsh_pocket.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val selectionRevision = mutableLongStateOf(0L)

@Composable
fun selectedExecHostLabel(
    carrier: DshCarrier, session: String, strings: L10n, revision: Long, current: () -> Boolean,
): String? {
    if (session.isBlank() || !current()) return null
    return key(PresetOwnerKey(carrier), session) {
        val owner = rememberPaneHost(carrier, current)
        var state by remember { mutableStateOf<ExecHostState?>(null) }
        LaunchedEffect(owner, revision, selectionRevision.longValue) {
            state = try { ExecHostOption(owner, session) { false }.load() }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
        }
        state?.takeIf { it.selection != null }?.label(strings, true)
    }
}

@Composable
fun ExecHostRow(
    carrier: DshCarrier, session: String, strings: L10n, phone: Boolean, revision: Long, current: () -> Boolean,
    readOnly: Boolean, under: Boolean, onAddSsh: (() -> Unit)?,
) {
    if (session.isBlank() || !current()) return
    key(PresetOwnerKey(carrier), session, revision, readOnly) {
        val owner = rememberPaneHost(carrier, current)
        val client = remember(owner) { ExecHostOption(owner, session) { !readOnly && owner.live() } }
        var state by remember { mutableStateOf<ExecHostState?>(null) }
        var failed by remember { mutableStateOf(false) }
        var open by remember { mutableStateOf(false) }
        var retry by remember { mutableIntStateOf(0) }
        LaunchedEffect(owner, retry) {
            failed = false
            try { state = client.load() }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { failed = owner.live() }
        }
        if (failed) DshSettingsRow(strings.execHostTitle, value = strings.commonRetry,
            leading = { ChatGlyph(0xe04d) }, onClick = { retry++ })
        val options = state
        if (options != null && !failed) {
            val label = options.label(strings, phone)
            DshSettingsRow(strings.execHostTitle, Modifier.testTag("overview-exec-host"),
                value = label.takeUnless { under }, subtitle = label.takeIf { under },
                leading = { ChatGlyph(0xe04d) },
                onClick = if (client.canChoose || client.canClear && options.selection != null) {
                    { if (owner.live()) open = true }
                } else null)
            if (open) ExecHostSheet(client, options, strings, phone,
                onAdd = onAddSsh?.takeIf { phone && client.canChoose }?.let { add ->
                    { if (owner.live()) { open = false; add() } }
                }, onBack = { open = false },
                applied = {
                    if (owner.live()) {
                        state = it
                        open = false
                        retry++
                        selectionRevision.longValue++
                    }
                })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExecHostSheet(
    client: ExecHostOption, state: ExecHostState, s: L10n, phone: Boolean, onAdd: (() -> Unit)?,
    onBack: () -> Unit, applied: (ExecHostState) -> Unit,
) {
    var browsing by remember { mutableStateOf<ExecMachine?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun commit(machine: ExecMachine?, here: DirectoryLevel?) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { applied(client.save(machine, here)) }
            catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { error = execFailure(s, failure, write = true) }
            finally { busy = false }
        }
    }
    fun back() {
        if (busy) return
        client.leaveFolders()
        error = null
        if (browsing == null) onBack() else browsing = null
    }
    val machine = browsing
    DshBottomSheet(onDismissRequest = { if (!busy) onBack() }, title = machine?.displayName ?: s.execHostTitle,
        modifier = Modifier.fillMaxHeight(.75f), closeContentDescription = s.commonClose) {
        BackHandler(onBack = ::back)
        error?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.error) }
        if (machine != null) {
            ExecFolders(client, machine, state.selection?.takeIf { it.host == machine.handle }?.cwd,
                busy, s, ::back) { commit(machine, it) }
        } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text(s.execHostHint, Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                DshSettingsRow(if (phone) s.execHostLocalPhone else s.execHostLocal,
                    subtitle = if (phone) s.execHostLocalPhoneHint else s.execHostLocalHint,
                    leading = { ChatGlyph(if (phone) 0xe07a else 0xe079) },
                    trailing = { if (state.selection == null) ChatGlyph(0xe02f, size = 18, color = MaterialTheme.colorScheme.primary) },
                    onClick = if (busy || state.selection == null || !client.canClear) null else { { commit(null, null) } })
            }
            items(state.hosts, key = { it.handle }) { host ->
                val chosen = state.selection?.takeIf { it.host == host.handle }
                DshSettingsRow(host.displayName, Modifier.testTag("exec-host-" + host.handle),
                    subtitle = chosen?.cwd ?: s.execHostPickFolder, leading = { ChatGlyph(0xe079) },
                    trailing = {
                        Row {
                            if (chosen != null) ChatGlyph(0xe02f, size = 18, color = MaterialTheme.colorScheme.primary)
                            ChatGlyph(0xe006, size = 16)
                        }
                    }, enabled = !busy && client.canChoose, onClick = { browsing = host; error = null })
            }
            if (state.hosts.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ChatGlyph(0xe079, size = 28)
                    Text(s.execHostEmptyTitle, style = MaterialTheme.typography.titleSmall)
                    Text(if (phone) s.execHostEmptyLocal else s.execHostEmptyRemote, textAlign = TextAlign.Center)
                    if (onAdd != null) FilledTonalButton(onClick = onAdd, modifier = Modifier.testTag("exec-host-add")) {
                        Text(s.execHostAdd)
                    }
                    if (!phone) SshExample(s)
                }
            } else if (onAdd != null) item {
                DshSettingsRow(s.execHostAdd, Modifier.testTag("exec-host-add"), leading = { ChatGlyph(0xe030) },
                    onClick = onAdd, showChevron = false, enabled = !busy)
            }
        }
    }
}

@Composable
private fun SshExample(s: L10n) {
    val example = "Host build\n  HostName 192.168.1.20\n  User me"
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth()) {
            SelectionContainer(Modifier.padding(12.dp).weight(1f)) {
                Text(example, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("", example))
                copied = true
            }) { ChatGlyph(if (copied) 0xe02f else 0xe01e, if (copied) s.commonCopied else s.commonCopy, size = 16) }
        }
    }
}

@Composable
private fun ExecFolders(
    client: ExecHostOption, host: ExecMachine, start: String?, busy: Boolean, s: L10n, back: () -> Unit,
    choose: (DirectoryLevel) -> Unit,
) {
    var requested by remember { mutableStateOf(start) }
    var sequence by remember { mutableIntStateOf(0) }
    var listing by remember { mutableStateOf<DirectoryLevel?>(null, neverEqualPolicy()) }
    var loading by remember { mutableStateOf(true) }
    var slow by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Exception?>(null) }
    var hidden by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf<String?>(null) }
    fun open(path: String?) {
        if (busy) return
        loading = true
        failure = null
        requested = path
        sequence++
    }
    LaunchedEffect(sequence) {
        loading = true
        slow = false
        val timer = launch { delay(5_000L); slow = true }
        try {
            listing = client.folders(host, requested)
            hidden = false
            input = null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) { failure = error }
        finally { timer.cancel(); loading = false }
    }
    val level = listing
    val error = failure
    val typed = input
    fun submit() {
        val path = typed?.trim().orEmpty()
        if (path.isEmpty()) input = null else open(path)
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back, enabled = !busy) { ChatGlyph(0xe012, s.commonBack) }
            if (typed != null) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(focus) { focus.requestFocus() }
                TextField(typed, { input = it }, Modifier.weight(1f).focusRequester(focus).testTag("exec-host-path"),
                    singleLine = true, placeholder = { Text(s.execHostPathHint) }, enabled = !busy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }))
            } else {
                val scroll = rememberScrollState()
                LaunchedEffect(level, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
                Row(Modifier.weight(1f).horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
                    level?.crumbs?.forEachIndexed { index, crumb ->
                        if (index != 0) ChatGlyph(0xe006, size = 12)
                        TextButton({ open(crumb.path) }, enabled = !busy && index != level.crumbs.lastIndex) { Text(crumb.name) }
                    }
                }
            }
            val home = if (error != null) requested == null else level == null || level.path == level.home
            IconButton({ open(null) }, enabled = !busy && !home) { ChatGlyph(0xe08e, s.execHostHome) }
            IconButton({ if (typed == null) input = level?.path.orEmpty() else submit() }, enabled = !busy) {
                ChatGlyph(if (typed == null) 0xe034 else 0xe02f, s.execHostEnterPath)
            }
        }
        if (loading && level != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                error != null -> Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val headline = execFailure(s, error)
                    Text(headline)
                    val detail = (error as? DshRemoteException)?.message
                    if (!detail.isNullOrBlank() && detail != headline) Text(detail.caption(400),
                        style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    FilledTonalButton({ open(requested) }, Modifier.testTag("exec-host-retry")) { Text(s.commonRetry) }
                    if (headline == s.execHostErrNoFolder && requested != null) TextButton({ open(null) }) { Text(s.execHostHome) }
                }
                level == null -> Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                    Text(s.execHostConnecting(host.displayName))
                    if (slow) Text(s.execHostPreparing, style = MaterialTheme.typography.bodySmall)
                }
                else -> key(level.path) {
                    val shown = level.entries.filter { hidden || !it.hidden }
                    LazyColumn(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (shown.isEmpty()) item { Text(s.execHostNoFolders, Modifier.padding(16.dp)) }
                        items(shown, key = { it.path }) { folder ->
                            DshSettingsRow(folder.name, leading = { ChatGlyph(0xe089) }, enabled = !busy,
                                onClick = { open(folder.path) })
                        }
                        val count = level.entries.size - shown.size
                        if (count > 0) item {
                            TextButton({ hidden = true }, Modifier.testTag("exec-host-show-hidden")) {
                                Text(s.execHostHiddenCount(count.toLong()) + " · " + s.execHostShowHidden)
                            }
                        }
                        if (level.truncated) item { Text(s.execHostTruncated, Modifier.padding(16.dp)) }
                    }
                }
            }
        }
        Button({ level?.let(choose) }, Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 46.dp),
            enabled = level != null && error == null && !loading && !busy && typed == null) {
            if (busy) CircularProgressIndicator(Modifier.size(16.dp)) else ChatGlyph(0xe01c, size = 18)
            Spacer(Modifier.width(8.dp))
            Text(if (level == null) s.execHostRunHereEmpty else s.execHostRunHere(folderName(level.path) ?: level.path),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
