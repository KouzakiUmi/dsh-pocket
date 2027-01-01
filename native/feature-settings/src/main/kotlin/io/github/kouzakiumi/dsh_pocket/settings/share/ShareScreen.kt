package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import android.net.Uri
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShareFile
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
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
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatSession
import io.github.kouzakiumi.dsh_pocket.settings.PersonalizationHost
import io.github.kouzakiumi.dsh_pocket.settings.ReplyEditor
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Confirmation(val label: String, val body: String, val action: () -> Unit)
private enum class SharePane { Home, Select, Link, File }
private enum class ShareScope { Whole, Picked, Reply }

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
    session: NativeChatSession? = null,
    sourceCarrier: DshCarrier? = null,
    sourceSession: String? = null,
    replyKey: String? = null,
    publish: (suspend (java.io.File, String) -> String)? = null,
    profileCarrier: DshCarrier? = null,
    gist: GistSession? = null,
    profileOnly: Boolean = false,
) {
    val strings = this
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val service = remember(context) { HostedShares(FlutterSecureSecretStore(context)) }
    val owner = remember { current }
    val latestOwner by rememberUpdatedState(current)
    val live = { scope.isActive && owner() && latestOwner() }
    val snapshot = remember { items.toList() }
    val storedSession = remember(sourceCarrier, sourceSession) {
        if (session == null && sourceCarrier != null && sourceSession != null)
            ShareStoredSession(sourceCarrier, sourceSession, live) else null
    }
    val attached = session != null || snapshot.isNotEmpty() || storedSession != null
    val registration = remember(session) { session?.state?.value?.actions }
    val attachments = remember(session) { ShareAttachments() }
    var source by remember { mutableStateOf<Replay?>(null) }
    var attempts by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var selection by remember { mutableStateOf(if (replyKey == null) ShareScope.Whole else ShareScope.Reply) }
    var picked by remember { mutableStateOf<Set<String>?>(null) }
    var editing by remember { mutableStateOf(emptySet<String>()) }
    var pane by remember { mutableStateOf(SharePane.Home) }
    var privacy by remember { mutableStateOf(SharePrivacy()) }
    var format by remember { mutableStateOf(Output.File) }
    var preview by remember { mutableStateOf<Replay?>(null) }
    var profileOpen by remember(profileCarrier) { mutableStateOf(false) }
    var image by remember { mutableStateOf<Replay?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var afterPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    var input by remember { mutableStateOf("") }
    var ttl by remember { mutableStateOf("30d") }
    var decision by remember { mutableStateOf<Confirmation?>(null) }
    var links by remember { mutableStateOf<List<HostedEntry>?>(null) }
    var created by remember { mutableStateOf<HostedEntry?>(null) }
    var removal by remember { mutableStateOf<HostedDeletion?>(null) }
    var undo by remember { mutableStateOf<HostedDeletion?>(null) }
    val canAct = live() && !busy && !picking

    LaunchedEffect(attempts, storedSession, session, registration) {
        if (!attached || initial != null || file != null || hostedOnly || profileOnly || !live()) return@LaunchedEffect
        loadError = null
        try {
            val frame = if (registration != null && session?.state?.value?.actions === registration)
                session?.shareHistory(live) else null
            val ready = storedSession?.let { readWhenReady(live) { it.read(strings) } } ?: withContext(Dispatchers.Default) {
                shareSource(frame?.items ?: snapshot, frame?.title ?: title, strings, frame?.artifactLog?.trajectory().orEmpty())
            }
            if (live()) {
                source = ready
                if (frame?.hasMore == true) notice = stateChatEarlierHistoryFailed
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (live()) loadError = stateChatHistoryFailed
        }
    }

    suspend fun prepare(data: Replay): Replay {
        if (storedSession != null) return attachments.prepare(data, live, storedSession::image)
        val owner = registration ?: return data
        val active = { live() && session?.state?.value?.actions === owner }
        return attachments.prepare(data, active, owner.commands::image)
    }

    fun perform(failure: String, gistRead: Boolean = false, action: suspend () -> Unit) {
        if (busy || !live()) return
        busy = true
        notice = null
        scope.launch {
            try {
                if (live()) action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: TooLarge) {
                notice = if (attached) viewShareTooLarge(4L) else pluginsTooLargeShareFile
            } catch (_: SecurityException) {
                notice = if (failure == commonSaveFailed) viewShareNoPermission else failure
            } catch (e: ShareHttpError) {
                notice = if (gistRead) strings.gistProblem(e, false) else when (e.status) {
                    404 -> remoteHostedErrGone
                    413 -> remoteHostedErrTooLarge
                    429 -> remoteHostedErrRateLimited
                    in 500..599 -> remoteHostedErrUnavailable
                    else -> failure
                }
            } catch (e: Exception) {
                notice = if (gistRead && (e is GistFailure || e is java.io.IOException))
                    strings.gistProblem(e, false) else failure
            } finally {
                busy = false
            }
        }
    }

    fun read(text: String?, uri: Uri? = null) {
        val link = text?.takeUnless { it.startsWith('{') }?.lineSequence()?.firstNotNullOfOrNull(::parseLink)
        val failure = when {
            uri != null -> pluginsShareFileReadFailed
            link?.id != null && link.kind == "profile" -> pluginsShareDamaged
            link?.id != null -> remoteHostedCannotOpen
            else -> pluginsShareDamaged
        }
        perform(failure, gistRead = link?.id != null && link.kind == "profile") {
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
    val storage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val resume = afterPermission
        afterPermission = null
        picking = false
        if (resume != null && live()) {
            if (granted) resume() else notice = viewShareNoPermission
        }
    }
    fun withStorage(save: Boolean, block: () -> Unit) {
        val permission = android.Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (!save || android.os.Build.VERSION.SDK_INT >= 29 ||
            context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) block()
        else {
            afterPermission = block
            picking = true
            try { storage.launch(permission) } catch (_: Exception) {
                afterPermission = null
                picking = false
                notice = viewShareNoPermission
            }
        }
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

    val imagePage = image
    if (imagePage != null) {
        ShareImagePage(imagePage, strings, canAct, publish != null, notice,
            back = { image = null; notice = null },
            export = { card, save ->
                val action = if (save) viewShareSaveImage else commonShare
                decision = Confirmation(action, imagePage.title + "\n" + viewShareImagePreview) {
                    withStorage(save) {
                        perform(if (save) commonSaveFailed else viewShareImageFailed) {
                            if (live() && image === imagePage) {
                                val location = exportCard(context, strings, card, live, if (save) requireNotNull(publish) else null)
                                if (live() && location != null) notice = featuresExportSavedTo(location)
                            }
                        }
                    }
                }
            })
        return
    }
    val page = preview
    if (profileOnly && profileCarrier != null) {
        ProfilePanel(strings, profileCarrier, personalization, live, null, gist, onBack)
        return
    }
    if (profileOpen && profileCarrier != null) {
        ProfilePanel(strings, profileCarrier, personalization, live, page?.profile, gist) { profileOpen = false }
        return
    }
    if (page != null) {
        var editPreferences by remember(page, personalization) { mutableStateOf(false) }
        val canImport = page.preferences != null && personalization != null && canAct
        if (editPreferences && personalization != null && page.preferences != null) {
            ReplyEditor(strings, personalization, live, page.preferences) { editPreferences = false }
            return
        }
        ReplayPage(page, strings, onBack = { preview = null },
            onImport = if (canAct && profileCarrier != null && page.profile?.empty == false)
                ({ profileOpen = true }) else null,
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
    val back: () -> Unit = {
        when {
            !hostedOnly && links != null -> { links = null; notice = null }
            pane != SharePane.Home -> { pane = SharePane.Home; notice = null }
            else -> onBack()
        }
    }
    BackHandler(enabled = activeLinks != null || pane != SharePane.Home, onBack = back)
    val data = source
    val rows = remember(data) { data?.entries.orEmpty().filter { it.messageKey != null } }
    val defaults = remember(data, replyKey) { data?.initialMessages(replyKey).orEmpty() }
    val keys = when (selection) {
        ShareScope.Whole -> null
        ShareScope.Picked -> picked ?: defaults
        ShareScope.Reply -> defaults
    }
    val share = remember(data, keys, privacy) { data?.selectMessages(keys, privacy) }
    val count = remember(share, strings) {
        val entries = share?.entries.orEmpty()
        val tools = entries.count { it.type == "tool" }
        val images = entries.sumOf { it.imageCount }
        buildList {
            add(viewShareMessageCount(entries.count { it.messageKey != null }.toLong()))
            if (tools > 0) add(viewShareToolCount(tools.toLong()))
            if (images > 0) add(viewImageCount(images.toLong()))
            add(viewShareRedacted)
        }.joinToString(" · ")
    }
    fun pick() {
        editing = picked ?: defaults
        pane = SharePane.Select
    }
    fun send(out: Output, name: String, save: Boolean = false) {
        val content = share ?: return
        val excerpt = content.entries.firstOrNull()?.let { (it.plain ?: it.text).ifBlank { it.files.joinToString() }.limit(140) }.orEmpty()
        decision = Confirmation(if (save) commonSave else commonShare, "$name · $count\n${content.title}\n\n$excerpt") {
            withStorage(save) { perform(if (save) commonSaveFailed else viewShareOpenFailed) {
                val prepared = if (out == Output.Html || out == Output.File) prepare(content) else content
                if (save) {
                    val path = saveExport(context, prepared, out, strings, live, requireNotNull(publish))
                    if (live()) notice = featuresExportSavedTo(path)
                } else if (out == Output.Text && selection == ShareScope.Reply) {
                    val reply = prepared.entries.last { it.type == "reply" }
                    if (live()) shareText(context, strings, reply.plain ?: reply.text)
                } else export(context, prepared, out, strings, live)
            } }
        }
    }
    val ttlOptions = mapOf("7d" to remoteHostedTtlWeek, "30d" to remoteHostedTtlMonth, "forever" to remoteHostedTtlForever)
    val outgoing = canAct && share?.entries?.any { it.messageKey != null } == true
    val excerpt = share?.entries?.firstOrNull()?.let { (it.plain ?: it.text).ifBlank { it.files.joinToString() }.limit(140) }.orEmpty()
    val label = if (hostedOnly || activeLinks != null) remoteHostedMyLinks else when (pane) {
        SharePane.Home -> commonShare
        SharePane.Select -> viewSharePickMessages
        SharePane.Link -> viewShareLink
        SharePane.File -> viewShareAsFile
    }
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
        if (!attached) item {
            DshSettingsSection(title = stateShareCode) {
                if (profileCarrier != null && initial == null && file == null) {
                    DshSettingsRow(pluginsShareProfile, enabled = canAct, onClick = { profileOpen = true })
                }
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
        if (!attached) return@DshSettingsScaffold
        if (data == null || share == null) {
            if (loadError == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else item { DshSettingsRow(commonRetry, subtitle = loadError, onClick = { attempts++ }) }
            return@DshSettingsScaffold
        }
        if (rows.isEmpty()) {
            item { DshSettingsRow(viewShareEmpty) }
            return@DshSettingsScaffold
        }
        if (pane == SharePane.Select) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { editing = emptySet() }) { Text(commonClear) }
                    Button(enabled = editing.isNotEmpty(), onClick = {
                        picked = editing
                        selection = ShareScope.Picked
                        pane = SharePane.Home
                    }) { Text(viewShareDoneCount(editing.size.toLong())) }
                }
            }
            items(rows, key = { requireNotNull(it.messageKey) }) { row ->
                val id = requireNotNull(row.messageKey)
                DshSettingsRow(
                    title = if (row.type == "user") viewShareYou else "DSH",
                    subtitle = (row.plain ?: row.text).ifBlank { row.files.joinToString().ifEmpty { viewShareImageMarker } }.limit(260),
                    trailing = { Checkbox(checked = id in editing, onCheckedChange = null) },
                    onClick = { editing = if (id in editing) editing - id else editing + id },
                )
            }
            return@DshSettingsScaffold
        }
        item {
            DshSettingsSection(title = share.title) {
                if (pane == SharePane.Home) {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (replyKey != null) FilterChip(selection == ShareScope.Reply, { selection = ShareScope.Reply },
                            { Text(viewShareScopeReply) }, enabled = canAct && defaults.isNotEmpty())
                        FilterChip(selection == ShareScope.Picked, ::pick, { Text(viewShareScopePicked) }, enabled = canAct)
                        FilterChip(selection == ShareScope.Whole, { selection = ShareScope.Whole },
                            { Text(viewShareWhole) }, enabled = canAct)
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(privacy.thinking, { privacy = privacy.copy(thinking = !privacy.thinking) },
                            { Text(viewShareThinking) }, enabled = canAct)
                        FilterChip(privacy.tools, { privacy = privacy.copy(tools = !privacy.tools) },
                            { Text(viewShareIncludeTools) }, enabled = canAct)
                        FilterChip(privacy.images, { privacy = privacy.copy(images = !privacy.images) },
                            { Text(viewShareImages) }, enabled = canAct)
                    }
                }
                DshSettingsRow(viewSharePreview, subtitle = count, enabled = outgoing, onClick = {
                    perform(viewShareOpenFailed) {
                        val result = prepare(share)
                        if (live()) preview = result
                    }
                })
            }
        }
        when (pane) {
            SharePane.Home -> item {
                DshSettingsSection {
                    DshSettingsRow(viewShareLink, subtitle = viewShareLinkHint, enabled = outgoing,
                        onClick = { pane = SharePane.Link })
                    DshSettingsRow(viewShareAsImage, enabled = outgoing, onClick = {
                        perform(viewShareImageFailed) {
                            val result = prepare(share)
                            if (live()) image = result
                        }
                    })
                    DshSettingsRow(viewShareAsFile, enabled = outgoing, onClick = { pane = SharePane.File })
                    DshSettingsRow(viewShareAsText, enabled = outgoing, onClick = { send(Output.Text, viewShareAsText) })
                    DshSettingsRow(remoteHostedMyLinks, enabled = canAct, onClick = ::manage)
                }
            }
            SharePane.File -> item {
                DshSettingsSection {
                    val formats = mapOf(Output.File to viewShareChatFile, Output.Html to viewShareWebPage, Output.Markdown to "Markdown")
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        formats.forEach { (out, name) ->
                            FilterChip(format == out, { format = out }, { Text(name) }, enabled = canAct)
                        }
                    }
                    val name = conversationStem(share.title, strings) + "." + format.suffix
                    DshSettingsRow(name, subtitle = when (format) {
                        Output.File -> viewShareFileHint
                        Output.Html -> viewShareWebHint
                        else -> viewShareMarkdownHint
                    })
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (publish != null) OutlinedButton(enabled = outgoing, onClick = { send(format, name, true) }) {
                            Text(commonSave)
                        }
                        Button(enabled = outgoing, onClick = { send(format, name) }) { Text(commonShare) }
                    }
                    DshSettingsRow(stateShareCode, enabled = outgoing, onClick = { send(Output.Code, stateShareCode) })
                }
            }
            SharePane.Link -> item {
                DshSettingsSection {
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
                                val prepared = prepare(share)
                                val link = withContext(Dispatchers.IO) {
                                    val bytes = prepared.file().toByteArray()
                                    if (bytes.size > FILE_LIMIT) throw TooLarge()
                                    service.upload(bytes, prepared.title, expiry, live)
                                }
                                if (live()) {
                                    created = link
                                    links = listOf(link)
                                    if (!link.saved) notice = remoteHostedCreatedUnsaved
                                }
                            }
                        }
                    })
                    DshSettingsRow(remoteHostedMyLinks, enabled = canAct, onClick = ::manage)
                }
            }
            SharePane.Select -> Unit
        }
    }
}
