package io.github.kouzakiumi.dsh_pocket.settings.share

import android.net.Uri
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShareFile
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.NativeShareIntake
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.settings.PersonalizationHost
import io.github.kouzakiumi.dsh_pocket.settings.ReplyEditor
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Confirmation(val label: String, val body: String, val action: () -> Unit)

/** Session-owned snapshot. No resolver read, fetch, upload, clipboard access or editing on entry. */
@Composable
fun L10n.ShareScreen(
    onBack: () -> Unit,
    items: List<ChatItem> = emptyList(),
    title: String = "",
    initial: String? = null,
    file: Uri? = null,
    current: () -> Boolean = { true },
    onContinue: ((String, IncomingShareFile) -> Unit)? = null,
    hostedOnly: Boolean = false,
    personalization: PersonalizationHost? = null,
) {
    val strings = this
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val service = remember(context) { HostedShares(FlutterSecureSecretStore(context)) }
    val owner = remember { current }
    val live = { scope.isActive && owner() && current() }
    val snapshot = remember { items.toList() }
    var source by remember { mutableStateOf<Replay?>(null) }
    var selected by remember { mutableStateOf(emptySet<Int>()) }
    var preview by remember { mutableStateOf<Replay?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var ttl by remember { mutableStateOf("30d") }
    var decision by remember { mutableStateOf<Confirmation?>(null) }
    var links by remember { mutableStateOf<List<HostedEntry>?>(null) }
    var created by remember { mutableStateOf<HostedEntry?>(null) }
    var removal by remember { mutableStateOf<HostedDeletion?>(null) }
    var undo by remember { mutableStateOf<HostedDeletion?>(null) }
    val canAct = live() && !busy && !picking

    LaunchedEffect(Unit) {
        if (initial != null || file != null || hostedOnly || !live()) return@LaunchedEffect
        val ready = withContext(Dispatchers.Default) { conversation(snapshot, title, strings) }
        if (live()) {
            source = ready
            if (ready.entries.isNotEmpty()) selected = setOf(ready.entries.lastIndex)
        }
    }

    fun perform(failure: String, action: suspend () -> Unit) {
        if (busy || !live()) return
        busy = true
        notice = null
        scope.launch {
            try {
                if (live()) action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: TooLarge) {
                notice = pluginsTooLargeShareFile
            } catch (e: ShareHttpError) {
                notice = when (e.status) {
                    404 -> remoteHostedErrGone
                    413 -> remoteHostedErrTooLarge
                    429 -> remoteHostedErrRateLimited
                    in 500..599 -> remoteHostedErrUnavailable
                    else -> failure
                }
            } catch (_: Exception) {
                notice = failure
            } finally {
                busy = false
            }
        }
    }

    fun read(text: String?, uri: Uri? = null) {
        val link = text?.takeUnless { it.startsWith('{') }?.lineSequence()?.firstNotNullOfOrNull(::parseLink)
        val failure = when {
            uri != null -> pluginsShareFileReadFailed
            link?.id != null -> remoteHostedCannotOpen
            else -> pluginsShareDamaged
        }
        perform(failure) {
            val result = withContext(Dispatchers.IO) {
                check(live())
                val raw = when {
                    uri != null -> requireNotNull(NativeShareIntake.readShareFile(context, uri, FILE_LIMIT))
                        .bytes.decodeToString(throwOnInvalidSequence = true)
                    link != null -> service.fetch(link)
                    else -> requireNotNull(text)
                }
                decodeShare(raw, strings, link)
            }
            if (live()) preview = result
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (picking && live() && uri != null) read(null, uri)
        picking = false
    }

    if (!live()) {
        DshSettingsScaffold(commonShare, onNavigateBack = onBack, backContentDescription = commonBack) {
            item { DshSettingsRow(commonNotConnected) }
        }
        return
    }
    decision?.let { pending ->
        DshConfirmDialog(
            if (pending.label == commonDelete) remoteHostedDeleteTitle else pending.label,
            pending.body, pending.label, commonCancel,
            onConfirm = {
                if (decision === pending && canAct && live()) {
                    decision = null
                    pending.action()
                }
            },
            onDismiss = { decision = null },
            destructive = pending.label == commonDelete,
        )
    }

    LaunchedEffect(removal) {
        val pending = removal ?: return@LaunchedEffect
        if (pending.canUndo) undo = pending
        pending.awaitDecision()
        undo = null
        val outcome = pending.outcome.await()
        if (live() && removal === pending) {
            removal = null
            if (outcome != DeletionOutcome.Deleted && outcome != DeletionOutcome.Stale) {
                val row = if (outcome == DeletionOutcome.UndoUnsaved) HostedEntry(pending.entry.raw, saved = false)
                    else pending.entry
                links = links?.let { rows -> if (rows.none { it.id == row.id }) listOf(row) + rows else rows }
                if (!row.saved && created == null) created = row
            }
            notice = when (outcome) {
                DeletionOutcome.UndoUnsaved -> remoteHostedUndoUnsaved
                DeletionOutcome.Forbidden -> remoteHostedErrForbidden
                DeletionOutcome.Offline -> remoteHostedErrDeleteNetwork
                DeletionOutcome.Failed, DeletionOutcome.Stale -> remoteHostedErrDelete
                else -> notice
            }
            if (links != null && !busy) {
                // Multiple persisted deletions may have resumed together.
                runCatching { withContext(Dispatchers.IO) { service.snapshot() } }.getOrNull()?.let { (rows, next) ->
                    if (live() && links != null && !busy && removal == null) {
                        links = (listOfNotNull(created?.takeUnless { it.saved }) + rows).distinctBy { it.id }
                        removal = next
                    }
                }
            }
        }
    }

    val page = preview
    if (page != null) {
        var editPreferences by remember(page, personalization) { mutableStateOf(false) }
        val canImport = page.preferences != null && personalization != null && canAct
        if (editPreferences && personalization != null && page.preferences != null) {
            ReplyEditor(strings, personalization, live, page.preferences) { editPreferences = false }
            return
        }
        ReplayPage(page, strings, onBack = { preview = null },
            onPreferences = if (canImport) { { editPreferences = true } } else null,
            onEdit = if (onContinue == null || !canAct) null else {
                {
                    decision = Confirmation(viewReplayContinue, page.title + "\n" + viewShareMessageCount(page.entries.size.toLong())) {
                        perform(pluginsShareOpenFailed) {
                            val attachment = withContext(Dispatchers.Default) { page.continuation(strings) }
                            if (live() && preview === page) onContinue(viewContinuePrompt, attachment)
                        }
                    }
                }
            },
        )
        notice?.let { message ->
            AlertDialog(
                onDismissRequest = { notice = null }, text = { Text(message) },
                confirmButton = { TextButton(onClick = { notice = null }) { Text(commonClose) } },
            )
        }
        return
    }

    fun manage() = perform(remoteHostedLoadFailed) {
        val (stored, pending) = withContext(Dispatchers.IO) { service.snapshot() }
        if (live()) {
            links = (listOfNotNull(created?.takeUnless { it.saved }) + stored).distinctBy { it.id }
            removal = pending
        }
    }

    LaunchedEffect(hostedOnly) { if (hostedOnly && links == null && !busy) manage() }
    val activeLinks = links
    val back: () -> Unit = { if (!hostedOnly && links != null) { links = null; notice = null } else onBack() }
    BackHandler(enabled = activeLinks != null, onBack = back)
    val data = source
    val share = remember(data, selected) {
        data?.let {
            Replay(it.title, it.start, it.entries.filterIndexed { i, _ -> i in selected })
        }
    }
    val count = viewShareMessageCount(selected.size.toLong())
    val ttlOptions = mapOf("7d" to remoteHostedTtlWeek, "30d" to remoteHostedTtlMonth, "forever" to remoteHostedTtlForever)
    val outgoing = canAct && share != null && selected.isNotEmpty()
    val excerpt = share?.entries?.firstOrNull()?.let { it.text.ifBlank { it.files.joinToString() }.limit(140) }.orEmpty()
    val label = if (hostedOnly || activeLinks != null) remoteHostedMyLinks else commonShare
    DshSettingsScaffold(title = label, onNavigateBack = back, backContentDescription = commonBack,
        bottomBar = {
            undo?.let { pending ->
                Snackbar(action = {
                    TextButton(onClick = { if (!pending.undo()) notice = remoteHostedUndoFailed }) { Text(remoteUndo) }
                }, modifier = Modifier.navigationBarsPadding().padding(12.dp)) { Text(remoteHostedLinkDeleted) }
            }
        },
    ) {
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (hostedOnly && activeLinks == null) {
            if (!busy) item { DshSettingsRow(commonRetry, subtitle = notice ?: remoteHostedLoadFailed, onClick = ::manage) }
            return@DshSettingsScaffold
        }
        notice?.let { message -> item { DshSettingsRow(message, onClick = { notice = null }) } }
        if (activeLinks != null) {
            if (activeLinks.isEmpty()) item { DshSettingsRow(remoteHostedNoLinks) }
            items(activeLinks) { row ->
                DshSettingsSection(title = row.title.ifBlank { pluginsChat }) {
                    val expiry = row.expiry(strings, Instant.now())
                    fun available() = !row.expired && links?.any { it.raw == row.raw } == true
                    DshSettingsRow(viewSharePreview, subtitle = expiry, enabled = canAct && !row.expired, onClick = {
                        if (available()) read(row.url) else notice = remoteHostedErrGone
                    })
                    DshSettingsRow(pluginsShareLink, enabled = canAct && !row.expired, onClick = {
                        decision = Confirmation(commonShare, row.title + "\n" + expiry) {
                            if (available()) perform(viewShareOpenFailed) { shareText(context, strings, row.url) }
                            else notice = remoteHostedErrGone
                        }
                    })
                    DshSettingsRow(commonCopyLink, enabled = canAct && !row.expired, onClick = {
                        decision = Confirmation(commonCopyLink, row.title + "\n" + expiry) {
                            perform(viewShareOpenFailed) {
                                if (!available()) throw ShareHttpError(404)
                                copyLink(context, row.url)
                                notice = commonCopied
                            }
                        }
                    })
                    if (!row.saved) DshSettingsRow(remoteHostedSaveFailed, value = commonRetry, enabled = canAct, onClick = {
                        perform(remoteHostedSaveFailed) {
                            val stored = withContext(Dispatchers.IO) { service.save(row) }
                            created = stored
                            links = links?.map { if (it.raw == row.raw) stored else it }
                        }
                    })
                    DshSettingsRow(commonDelete, danger = true, enabled = canAct && removal == null, onClick = {
                        decision = Confirmation(commonDelete, remoteHostedDeleteBody(row.title)) {
                            perform(remoteHostedDeleteSaveFailed) {
                                check(removal == null && links?.contains(row) == true)
                                removal = withContext(Dispatchers.IO) { service.remove(row, live) }
                                if (created?.id == row.id) created = null
                                links = links?.filterNot { it.id == row.id }
                            }
                        }
                    })
                }
            }
            return@DshSettingsScaffold
        }
        item {
            DshSettingsSection(title = stateShareCode) {
                if (initial != null || file != null) {
                    val link = initial?.let(::parseLink)
                    val target = when {
                        file != null -> ".dshgo"
                        link?.id == null -> stateShareCode
                        link.kind == "profile" -> "api.github.com"
                        else -> ORIGIN
                    }
                    DshSettingsRow(commonOpen, subtitle = target, enabled = canAct, onClick = { read(initial, file) })
                } else {
                    OutlinedTextField(
                        input, { if (it.length <= 1024 * 1024) input = it }, maxLines = 3,
                        label = { Text("$stateShareCode / $viewShareLink") },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    )
                    Row(Modifier.padding(horizontal = 16.dp)) {
                        TextButton(onClick = { read(input.trim()) }, enabled = canAct && input.isNotBlank()) {
                            Text(viewSharePreview)
                        }
                        TextButton(enabled = canAct, onClick = {
                            picking = true
                            try { picker.launch("*/*") } catch (_: Exception) {
                                picking = false
                                notice = pluginsShareFileReadFailed
                            }
                        }) { Text("$commonOpen .dshgo") }
                    }
                }
                DshSettingsRow(remoteHostedMyLinks, onClick = ::manage, enabled = canAct)
            }
        }
        if (data == null || share == null) return@DshSettingsScaffold
        if (data.entries.isEmpty()) {
            item { DshSettingsRow(viewShareEmpty) }
            return@DshSettingsScaffold
        }
        item {
            DshSettingsSection(title = share.title) {
                DshSettingsRow(viewSharePreview, subtitle = count, enabled = outgoing, onClick = { preview = share })
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp)) {
                    for ((format, name) in listOf(
                        Output.Text to viewShareAsText, Output.Code to stateShareCode, Output.File to ".dshgo",
                        Output.Markdown to "Markdown", Output.Html to "HTML",
                    )) {
                        TextButton(enabled = outgoing, onClick = {
                            decision = Confirmation(commonShare, "$name · $count\n${share.title}\n\n$excerpt") {
                                perform(viewShareOpenFailed) { export(context, share, format, strings, live) }
                            }
                        }) { Text(name) }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ttlOptions.forEach { (id, text) ->
                        FilterChip(id == ttl, { ttl = id }, { Text(text) }, enabled = canAct)
                    }
                }
                DshSettingsRow(viewShareCreateLink, subtitle = viewShareLinkHint, enabled = outgoing && created?.saved != false, onClick = {
                    val expiry = ttl
                    decision = Confirmation(viewShareCreateLink, "$count · ${ttlOptions[expiry]}\n$ORIGIN\n$viewShareLinkHint\n\n$excerpt") {
                        perform(viewShareLinkFailed) {
                            val link = withContext(Dispatchers.IO) {
                                service.upload(share.file().toByteArray(), share.title, expiry, live)
                            }
                            if (live()) {
                                created = link
                                links = listOf(link)
                                if (!link.saved) notice = remoteHostedCreatedUnsaved
                            }
                        }
                    }
                })
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = { selected = data.entries.indices.toSet() }) { Text(viewShareWhole) }
                TextButton(onClick = { selected = setOf(data.entries.lastIndex) }) { Text(viewShareScopeReply) }
                TextButton(onClick = { selected = emptySet() }) { Text(commonClear) }
            }
        }
        itemsIndexed(data.entries) { index, row ->
            DshSettingsRow(
                title = if (row.type == "user") viewShareYou else "DSH",
                subtitle = row.text.ifBlank { row.files.joinToString() }.limit(260),
                trailing = { Checkbox(checked = index in selected, onCheckedChange = null) },
                onClick = { selected = if (index in selected) selected - index else selected + index },
            )
        }
    }
}
