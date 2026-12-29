package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.kouzakiumi.dsh_pocket.chat.TurnArtifactCards
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceFileClient
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Read the same loaded history as chat, even after navigating here has paused its owner. */
@NonRestartableComposable
@Composable
fun SessionArtifactsPage(
    carrier: DshCarrier,
    sessionId: String,
    strings: L10n,
    frame: NativeChatFrame,
    current: () -> Boolean,
    onBack: () -> Unit,
    renderMarkdown: (@Composable (String) -> Unit)? = null,
    artifactHost: String? = null,
    local: PermissionLocalHost? = null,
) {
    val owner = WorkspaceFileOwner(carrier, sessionId)
    if (sessionId.isBlank() || frame.session != sessionId || !current() ||
        (frame.phase != NativeChatFrame.Phase.READY && frame.phase != NativeChatFrame.Phase.PAUSED)
    ) {
        LaunchedEffect(owner) { onBack() }
        return
    }
    key(owner, frame.cwd, frame.artifactLog, artifactHost, local) {
        val groups by produceState<List<ArtifactTurn>?>(null) {
            value = artifactGroups(frame, local, current)
        }
        SessionArtifactsContent(owner, frame.cwd, groups, strings, current, onBack, renderMarkdown, artifactHost, local)
    }
}

private suspend fun artifactGroups(
    frame: NativeChatFrame, local: PermissionLocalHost?, current: () -> Boolean,
): List<ArtifactTurn> {
    val log = frame.artifactLog
    val outputs = if (local == null || log == null) emptyList() else withContext(Dispatchers.IO) {
        try {
            phoneArtifacts(phoneDownloads(), local, current)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
    return withContext(Dispatchers.Default) {
        val windows = if (outputs.isEmpty()) emptyMap() else phoneArtifactWindows(log?.trajectory().orEmpty())
        sessionArtifacts(log?.inputs().orEmpty(), frame.cwd, outputs, windows)
    }
}

/** The chat and the session file directory share ownership, snapshots and hand-off actions.
 * Rebuild on completed turns or history loads, never on individual streaming chunks. */
@Composable
fun rememberTurnArtifactCards(
    carrier: DshCarrier, frame: NativeChatFrame, sessionId: String, strings: L10n,
    artifactHost: String?, local: PermissionLocalHost?, active: Boolean, current: () -> Boolean,
    renderMarkdown: @Composable (String) -> Unit,
): TurnArtifactCards? {
    val log = frame.artifactLog ?: return null
    if (sessionId.isBlank() || frame.session != sessionId) return null
    val owner = WorkspaceFileOwner(carrier, sessionId)
    val cwd = frame.cwd
    val identity = remember(owner, artifactHost) { artifactSnapshotHost(artifactHost) }
    val live by rememberUpdatedState(current)
    return key(owner, cwd, identity, local) {
        var groups by remember { mutableStateOf(emptyMap<Int, ArtifactTurn>()) }
        LaunchedEffect(log.receivedThrough, frame.oldestSeq, active) {
            if (!active || !live()) return@LaunchedEffect
            val loaded = artifactGroups(frame, local) { live() }
            if (live()) groups = loaded.associateBy { it.endSeq }
        }
        if (groups.isEmpty()) null else TurnArtifactCards(groups.keys) { end ->
            groups[end]?.let { group ->
                key(owner, cwd, group, identity, local) {
                    SessionArtifactsContentBody(owner, cwd, listOf(group), strings, { live() }, {},
                        renderMarkdown, identity, local, inlineGroup = group)
                }
            }
        }
    }
}

private data class ArtifactRow(val group: ArtifactTurn, val index: Int) {
    val file get() = group.files[index]
    val id get() = "artifact-${group.endSeq}-$index"
}

private fun SessionArtifact.previewable(owner: WorkspaceFileOwner, files: WorkspaceFileClient): Boolean {
    if (phone != null) return when (workspaceFileKind(path)) {
        WorkspaceFileKind.Office, WorkspaceFileKind.Zip -> false
        WorkspaceFileKind.Text -> kind in setOf(ArtifactKind.Text, ArtifactKind.Web) || name.endsWith(".svg", true)
        else -> true
    }
    if (kind == ArtifactKind.Image) return files.canDownload &&
        (workspaceFileKind(path) == WorkspaceFileKind.Image || name.endsWith(".svg", true))
    val text = owner.carrier.allowsEndpoint("workspaceFiles/read")
    return when (workspaceFileKind(path)) {
        WorkspaceFileKind.Office -> files.canConvertOffice
        WorkspaceFileKind.Markdown, WorkspaceFileKind.Csv, WorkspaceFileKind.Tsv -> text
        WorkspaceFileKind.Text -> text && when (kind) {
            ArtifactKind.Text, ArtifactKind.Other -> true
            ArtifactKind.Image -> name.endsWith(".svg", ignoreCase = true)
            ArtifactKind.Web -> !name.endsWith(".mhtml", ignoreCase = true)
            else -> false
        }
        else -> files.canDownload
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SessionArtifactsContent(
    owner: WorkspaceFileOwner,
    cwd: String?,
    groups: List<ArtifactTurn>?,
    strings: L10n,
    current: () -> Boolean,
    onBack: () -> Unit,
    renderMarkdown: (@Composable (String) -> Unit)? = null,
    artifactHost: String? = null,
    local: PermissionLocalHost? = null,
) {
    val identity = remember(owner, artifactHost) { artifactSnapshotHost(artifactHost) }
    key(owner, cwd, groups, identity, local) {
        SessionArtifactsContentBody(owner, cwd, groups, strings, current, onBack, renderMarkdown, identity, local)
    }
}

internal fun artifactSnapshotHost(host: String?) = when (host) {
    "local:local" -> "local:" // Flutter HostConnection has a null id on the managed engine.
    null, "" -> UUID.randomUUID().toString()
    else -> host
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SessionArtifactsContentBody(
    owner: WorkspaceFileOwner,
    cwd: String?,
    groups: List<ArtifactTurn>?,
    strings: L10n,
    current: () -> Boolean,
    onBack: () -> Unit,
    renderMarkdown: (@Composable (String) -> Unit)?,
    artifactHost: String,
    local: PermissionLocalHost?,
    inlineGroup: ArtifactTurn? = null,
) {
    var present by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { present = false } }
    val activeOwner by rememberUpdatedState(current)
    fun valid() = present && activeOwner()
    val list = rememberSaveableStateHolder()
    val files = remember { WorkspaceFileClient(owner.carrier, owner.sessionId) }
    val root = LocalContext.current.applicationContext.filesDir
    val snapshots = remember(root) { SessionImageSnapshots(root) }
    fun source(row: ArtifactRow, valid: () -> Boolean): ArtifactCopy? {
        if (row.file.phone == null && row.file.kind != ArtifactKind.Image) return null
        return ArtifactCopy(files, artifactHost, owner.sessionId, cwd, row.group.turn, row.file, local, snapshots, valid)
    }
    var preview by remember { mutableStateOf<ArtifactRow?>(null) }
    var selected by remember { mutableStateOf<ArtifactRow?>(null) }
    var menu by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    // A slow launcher or Downloads provider must not block a different tile. Keep the work
    // outside lazy rows, keyed to the exact turn, so scrolling or opening a preview cannot retarget it.
    val activeRows = remember { mutableStateListOf<ArtifactRow>() }
    val operations = mutableMapOf<ArtifactRow, ArtifactActions>()
    for (item in activeRows) key(item) {
        fun active() = valid() && item in activeRows
        val operation = artifactActions(owner, files, item.file, remember { source(item, ::active) }, strings, ::active,
            focused = { active() && selected == item && preview == null })
        operations[item] = operation
        val retain = selected == item || operation.workspace.busy
        LaunchedEffect(retain, operation.workspace.notice) {
            if (!retain) {
                if (operation.workspace.notice != null) kotlinx.coroutines.delay(5_000)
                if (selected != item && !operation.workspace.busy) activeRows.remove(item)
            }
        }
    }
    fun enabled(item: ArtifactRow): Boolean = operations[item]?.workspace?.busy != true &&
        item.file.scoped(cwd) && (item.file.phone == null || local != null)
    fun pick(item: ArtifactRow, options: Boolean) {
        if (!valid() || !enabled(item)) return
        if (!options && item.file.previewable(owner, files)) {
            preview = item
            return
        }
        if (item !in activeRows) activeRows.add(item)
        selected = item
        open = !options && (item.file.phone != null || files.canDownload)
        menu = !open
    }
    val opened = preview
    if (opened != null) {
        fun active() = valid() && preview === opened
        val pinned = remember(opened) { source(opened, ::active) }
        val content: @Composable () -> Unit = {
            if (pinned != null) SessionArtifactPreview(owner, files, opened.file, pinned, strings, ::active) {
                preview = null
            } else WorkspaceArtifactPreview(
                owner, cwd, opened.group, opened.file, strings,
                current = { valid() && preview === opened },
                onBack = { preview = null },
                renderMarkdown = renderMarkdown,
            )
        }
        if (inlineGroup == null) content() else Dialog(onDismissRequest = { preview = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) { content() }
        }
        return
    }

    val row = selected
    val actions = row?.let { operations[it] }
    if (open && actions != null) LaunchedEffect(row) {
        open = false
        if (valid()) actions.launch(ArtifactTarget.Open)
    }
    val total = remember { groups?.uniqueCount() ?: 0 }
    if (inlineGroup != null) {
        InlineArtifactCard(inlineGroup, strings,
            enabled = ::enabled,
            onPick = ::pick,
            progress = { item ->
                operations[item]?.let { WorkspaceFileProgress(it.workspace, strings) }
            })
    } else list.SaveableStateProvider("artifacts") {
        DshSettingsScaffold(
            title = strings.featuresArtifactsTitle,
            onNavigateBack = onBack,
            backContentDescription = strings.commonBack,
        ) {
            if (groups == null) {
                item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                return@DshSettingsScaffold
            }
            item(key = "artifacts-total") {
                Text(
                    if (total == 0) strings.featuresArtifactsNoFiles else strings.featuresArtifactsTotal(total.toLong()),
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (groups.isEmpty()) item(key = "artifacts-empty") {
                DshSettingsSection {
                    DshSettingsRow(
                        strings.featuresArtifactsEmpty,
                        modifier = Modifier.testTag("artifacts-empty"),
                        subtitle = strings.featuresArtifactsEmptyHint,
                        leading = { ArtifactGlyph(0xe09d) },
                    )
                }
            }
            items(groups, key = { it.endSeq }) { group ->
                DshSettingsSection(
                    title = if (group.delivered) strings.featuresArtifactsDeliveredTurn(group.turn.toLong())
                        else strings.featuresArtifactsGeneratedTurn(group.turn.toLong()),
                    modifier = Modifier.testTag("artifact-turn-${group.endSeq}"),
                ) {
                    group.files.forEachIndexed { index, file ->
                        if (index > 0) DshSettingsDivider(indented = true)
                        val item = ArtifactRow(group, index)
                        val detail = file.detail(strings)
                        val ready = enabled(item)
                        DshSettingsRow(
                            file.name,
                            modifier = Modifier.testTag(item.id).semantics {
                                contentDescription = strings.chatArtifactSemantics(file.name, detail)
                            },
                            subtitle = detail,
                            leading = { ArtifactGlyph(file.kind.glyph, file.kind) },
                            enabled = ready,
                            onClick = { pick(item, false) },
                        )
                        DshSettingsDivider(indented = true)
                        DshSettingsRow(
                            strings.chatMoreActions,
                            modifier = Modifier.testTag("${item.id}-actions").semantics {
                                contentDescription = "${file.name}, ${strings.chatMoreActions}"
                            },
                            subtitle = file.name,
                            leading = { ArtifactGlyph(0xe004) },
                            enabled = ready,
                            onClick = { pick(item, true) },
                        )
                        operations[item]?.let { WorkspaceFileProgress(it.workspace, strings) }
                    }
                }
            }
        }
    }
    if (row != null && menu && actions != null) {
        val file = row.file
        fun choose(action: () -> Unit) {
            if (menu && selected == row && valid() && enabled(row)) {
                menu = false
                action()
            }
        }
        val path = file.absolute(cwd)
        val canPreview = file.previewable(owner, files)
        val canOpen = file.phone != null || files.canDownload
        val alreadyDownloaded = file.alreadyDownloaded(cwd)
        val hint = when {
            !canPreview && !canOpen -> strings.chatArtifactCopyPathOnly
            alreadyDownloaded -> strings.chatAlreadyInDownloads
            else -> null
        }
        DshBottomSheet(onDismissRequest = { menu = false }, title = file.name,
            subtitle = listOfNotNull(file.description, path, hint).joinToString("\n")) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (canPreview) ArtifactMenuRow("preview", strings.chatPreview, 0xe02e) { choose { preview = row } }
                if (canOpen) {
                    ArtifactMenuRow("open", strings.commonOpen, 0xe00a, strings.chatOpenInDefaultApp) {
                        choose { actions.launch(ArtifactTarget.Open) }
                    }
                    ArtifactMenuRow("open-with", strings.commonOpenWith, 0xe00c) {
                        choose { actions.launch(ArtifactTarget.OpenWith) }
                    }
                    ArtifactMenuRow("share", strings.commonShare, 0xe020) { choose { actions.launch(ArtifactTarget.Share) } }
                    if (!alreadyDownloaded) ArtifactMenuRow("save", strings.chatSaveToDownloads, 0xe02d,
                        strings.chatDownloadsFolderHint) {
                        choose { actions.workspace.download(file.path, null) }
                    }
                    if (file.phone == null) ArtifactMenuRow("save-as", strings.pluginsSaveAsFile, 0xe02d) {
                        choose { actions.workspace.save(file.path, null) }
                    }
                }
                ArtifactMenuRow("copy", strings.chatCopyPath, 0xe01e) { choose { actions.workspace.copy(path) } }
            }
        }
    }
}

@Composable
private fun ArtifactMenuRow(id: String, title: String, icon: Int, hint: String? = null, action: () -> Unit) {
    DshSettingsRow(title, modifier = Modifier.testTag("artifact-$id"), subtitle = hint,
        leading = { ArtifactGlyph(icon) }, showChevron = false, onClick = action)
}

@Composable
private fun ArtifactGlyph(code: Int, kind: ArtifactKind? = null) {
    val colors = DshThemeTokens.colors
    val tint = when (kind) {
        ArtifactKind.Pdf -> colors.danger
        ArtifactKind.Document -> colors.info
        ArtifactKind.Sheet -> colors.success
        ArtifactKind.Slides -> colors.warning
        ArtifactKind.Image, ArtifactKind.Video, ArtifactKind.Web -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val assets = LocalContext.current.assets
    val family = remember(assets) { DshBundledFontLoader.loadBundledFontFamily(assets, FontResolver.FAMILY_DSH_ICONS) }
    Text(code.toChar().toString(), Modifier.clearAndSetSemantics {}, color = tint, fontFamily = family, fontSize = 20.sp)
}

@Composable
private fun InlineArtifactCard(
    group: ArtifactTurn, strings: L10n, enabled: (ArtifactRow) -> Boolean,
    onPick: (ArtifactRow, Boolean) -> Unit, progress: @Composable (ArtifactRow) -> Unit,
) {
    var expanded by rememberSaveable(group.endSeq) { mutableStateOf(false) }
    val count = group.files.size.toLong()
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    Surface(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("chat-artifacts-" + group.endSeq),
        color = surfaces.card.effectiveFill(surfaces.blurEnabled), shape = style.cardShape(),
        border = BorderStroke(style.borderWidth, surfaces.card.hairline)) {
        Column {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                ArtifactGlyph(if (group.delivered) 0xe09d else 0xe0be)
                Text(if (group.delivered) strings.chatDeliveredFiles(count) else strings.chatGeneratedFiles(count),
                    style = MaterialTheme.typography.labelLarge)
            }
            for (index in 0 until if (expanded) group.files.size else minOf(4, group.files.size)) {
                val row = ArtifactRow(group, index)
                val file = row.file
                val ready = enabled(row)
                DshSettingsRow(file.name, subtitle = file.detail(strings), enabled = ready,
                    modifier = Modifier.testTag(row.id).combinedClickable(enabled = ready,
                        onLongClickLabel = strings.chatMoreActions, onLongClick = { onPick(row, true) },
                        onClick = { onPick(row, false) }),
                    leading = { ArtifactGlyph(file.kind.glyph, file.kind) },
                    trailing = {
                        IconButton({ onPick(row, true) }, enabled = ready, modifier = Modifier.testTag(row.id + "-actions")
                            .semantics { contentDescription = file.name + ", " + strings.chatMoreActions }) {
                            ArtifactGlyph(0xe004)
                        }
                    })
                progress(row)
            }
            if (count > 4) TextButton({ expanded = !expanded },
                modifier = Modifier.fillMaxWidth().testTag("chat-artifacts-expand-" + group.endSeq)
                    .semantics {
                        contentDescription = if (expanded) strings.chatCollapseFileList else strings.chatExpandAllFiles(count)
                    }) {
                Text(if (expanded) strings.commonCollapse else strings.chatAllFiles(count))
            } else Spacer(Modifier.height(8.dp))
        }
    }
}
