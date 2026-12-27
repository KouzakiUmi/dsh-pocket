package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import java.util.UUID
import kotlin.math.roundToInt

/** A modal window cannot blur the list behind it. Resolve the glass over the dimmed backdrop
 * before drawing the sheet, so text from the drawer cannot bleed through it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DrawerBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    closeContentDescription: String? = null,
    showDragHandle: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val surfaces = DshThemeTokens.surfaces
    val resolved = remember(surfaces) {
        val base = surfaces.scrim.compositeOver(surfaces.sheet.fallbackFill)
        surfaces.copy(sheet = surfaces.sheet.copy(fill = surfaces.sheet.fill.compositeOver(base)))
    }
    CompositionLocalProvider(LocalDshSurfaces provides resolved) {
        DshBottomSheet(onDismissRequest, modifier, title = title, closeContentDescription = closeContentDescription,
            showDragHandle = showDragHandle, content = content)
    }
}

/** Both the drawer and a first-send draft use the same folder list. Drafts cannot create folders. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatMoveFolderSheet(
    strings: L10n,
    folders: List<ChatFolder>,
    current: Set<String?>,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onCreate: (() -> Unit)? = null,
    onChoose: (ChatFolder?) -> Unit,
) {
    DrawerBottomSheet(onDismissRequest = onDismiss,
        title = if (onCreate == null) strings.shellFolders else strings.shellMoveToFolder,
        closeContentDescription = strings.commonClose, showDragHandle = false) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).imePadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 18.dp)) {
            for (folder in folders) key(folder.id) {
                val selected = current.singleOrNull() == folder.id
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("home-move-to-${folder.id}")
                    .clickable(enabled = enabled, role = Role.Button) {
                        if (selected) onDismiss() else onChoose(folder)
                    }, verticalAlignment = Alignment.CenterVertically) {
                    FolderMark(folder.tint, folder.emoji)
                    Text(folder.name, Modifier.weight(1f).padding(horizontal = 10.dp),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (folder.sessions.isNotEmpty()) Text(folder.sessions.size.toString(),
                        Modifier.padding(end = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                    if (selected) ChatGlyph(0xe02f, size = 20, color = MaterialTheme.colorScheme.primary)
                    else Spacer(Modifier.width(20.dp))
                }
            }
            if (onCreate != null) DrawerAction(strings.shellNewFolder, 0xe040, "home-new-folder", enabled) { onCreate() }
            if (current.any { it != null }) DrawerAction(strings.shellMoveOutOfFolder, 0xe071,
                "home-move-out", enabled) { onChoose(null) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DrawerSheets(
    controller: DrawerSelection, index: ChatFolderIndex, rows: List<SessionSummary>, pins: List<String>,
    edit: ((SessionSummary) -> Unit)?, share: ((SessionSummary) -> Unit)?, library: (() -> Unit)?, close: () -> Unit,
) {
    val dialog = controller.sheet
    val active = controller.selected != null || dialog is DrawerSheet.Session || dialog is DrawerSheet.Delete
    LaunchedEffect(controller, active) { if (active) controller.checkDeletion() }
    if (dialog == null) return
    val s = controller.s
    val layout = controller.layout
    val enabled = controller.live() && !controller.busy && controller.hidden.isEmpty()
    fun dismiss() { if (!controller.busy) controller.sheet = null }
    if (dialog is DrawerSheet.Move) {
        ChatMoveFolderSheet(s, layout.folders, layout.assignments(dialog.ids).values.toSet(), enabled,
            onDismiss = ::dismiss, onCreate = { controller.sheet = DrawerSheet.Edit(move = dialog.ids) }) {
            controller.move(dialog.ids, it)
        }
        return
    }
    if (dialog is DrawerSheet.Delete) {
        val ids = dialog.ids
        val reason = controller.disabledReason(ids, rows)
        val first = rows.firstOrNull { it.sessionId in ids }
        AlertDialog(onDismissRequest = ::dismiss,
            title = { Text(if (ids.size == 1) s.shellDeleteChatConfirmation(first?.title ?: ids.first())
                else s.shellDeleteChatsConfirmation(ids.size.toLong())) },
            text = { Text(listOfNotNull(s.shellDeleteWarning, reason).joinToString("\n\n"),
                Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton({ controller.delete(dialog, rows) }, Modifier.testTag("home-delete-confirm"),
                    enabled = enabled && reason == null) {
                    Text(s.shellDeletePermanently, color = DshThemeTokens.colors.danger)
                }
            },
            dismissButton = { TextButton(::dismiss, enabled = !controller.busy) { Text(s.commonCancel) } },
        )
        return
    }
    val title = when (dialog) {
        DrawerSheet.Options -> s.shellChatList
        DrawerSheet.Manage -> s.shellManageFolders
        is DrawerSheet.Folder -> dialog.folder.name
        is DrawerSheet.Move -> return
        is DrawerSheet.Edit -> if (dialog.folder != null) s.shellEditFolder else s.shellNewFolder
        is DrawerSheet.Session -> chatTitleShown(dialog.row.title ?: s.commonUntitledChat, s)
        is DrawerSheet.Delete -> return
    }
    key(dialog) {
        DrawerBottomSheet(onDismissRequest = ::dismiss, title = title, closeContentDescription = s.commonClose,
            showDragHandle = false) {
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 18.dp)) {
                when (dialog) {
                    DrawerSheet.Options -> {
                        Text(s.shellSort, style = MaterialTheme.typography.labelLarge)
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val created = LocalHostUiConfig.current.drawerSort?.let { it == "created" } ?: layout.created
                            DrawerCapsule(s.shellRecentActivity, !created, Modifier.testTag("home-sort-activity")) {
                                controller.update(layout.copy(created = false))
                            }
                            DrawerCapsule(s.shellCreatedTime, created, Modifier.testTag("home-sort-created")) {
                                controller.update(layout.copy(created = true))
                            }
                        }
                        DrawerAction(s.shellNewFolder, 0xe040, "home-new-folder", enabled) {
                            controller.sheet = DrawerSheet.Edit()
                        }
                        if (layout.folders.isNotEmpty()) DrawerAction(s.shellManageFolders, 0xe051, "home-manage-folders", enabled) {
                            controller.sheet = DrawerSheet.Manage
                        }
                        if (library != null || controller.actions.onArchived != null) {
                            DrawerAction(s.shellArchived, 0xe043, "home-archived", enabled) {
                                dismiss()
                                close()
                                (controller.actions.onArchived ?: library)?.invoke()
                            }
                        }
                        DrawerAction(s.shellMultiSelect, 0xe042, "home-multi-select", enabled && rows.isNotEmpty()) {
                            controller.selected = emptySet()
                            dismiss()
                        }
                    }
                    is DrawerSheet.Session -> {
                        val row = dialog.row
                        val id = row.sessionId
                        val ids = setOf(id)
                        val valid = enabled && rows.any { it.sessionId == id }
                        val currentPins by rememberUpdatedState(pins)
                        val pinned = index.group(id) in index.pinned
                        DrawerAction(if (pinned) s.shellUnpin else s.commonPin, if (pinned) 0xe046 else 0xe045,
                            if (pinned) "session-unpin" else "session-pin", valid) {
                            if (controller.sheet === dialog && pins == currentPins) controller.pin(index.pinTargets(ids), pins)
                        }
                        if (edit != null) DrawerAction(s.commonRename, 0xe025, "home-rename", valid) {
                            if (controller.live()) { dismiss(); edit(row) }
                        }
                        DrawerAction(if (index.folder(id) == null) s.shellMoveToFolder else s.shellMoveToOtherFolder,
                            0xe041, "home-move", valid) { controller.sheet = DrawerSheet.Move(index.folderTargets(ids)) }
                        if (share != null) DrawerAction(s.commonShare, 0xe020, "home-share", valid) {
                            if (controller.live()) { dismiss(); close(); share(row) }
                        }
                        DrawerAction(s.shellMultiSelect, 0xe042, "home-multi-select", valid) {
                            controller.selected = ids
                            dismiss()
                        }
                        DrawerAction(s.shellArchive, 0xe043, "session-archive", valid, s.shellArchiveStopsTurn) {
                            if (controller.sheet === dialog) controller.archive(ids, rows)
                        }
                        val reason = controller.disabledReason(ids, rows)
                        DrawerAction(s.shellDeletePermanently, 0xe035, "session-delete-action", valid && reason == null,
                            reason ?: s.shellDeleteNoUndo, danger = true) { controller.sheet = DrawerSheet.Delete(ids) }
                        if (controller.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(::dismiss, Modifier.fillMaxWidth().testTag("session-cancel"),
                            enabled = !controller.busy) { Text(s.commonCancel) }
                    }
                    is DrawerSheet.Move -> Unit
                    is DrawerSheet.Folder -> {
                        DrawerAction(s.commonNewChat, 0xe03f, "home-folder-chat", enabled) {
                            if (controller.live() && dialog.folder in layout.folders) {
                                controller.actions.newChat(dialog.folder.id)
                                dismiss()
                                close()
                            }
                        }
                        DrawerAction(s.commonEdit, 0xe025, "home-folder-edit", enabled) {
                            controller.sheet = DrawerSheet.Edit(dialog.folder)
                        }
                        DrawerAction(s.shellDeleteFolder, 0xe035, "home-folder-remove", enabled, danger = true) {
                            controller.remove(dialog.folder)
                        }
                    }
                    is DrawerSheet.Edit -> DrawerFolderEditor(dialog, controller)
                    DrawerSheet.Manage -> for ((position, folder) in layout.folders.withIndex()) key(folder.id) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled) {
                            controller.sheet = DrawerSheet.Edit(folder)
                        }, verticalAlignment = Alignment.CenterVertically) {
                            FolderMark(folder.tint, folder.emoji)
                            Text(folder.name, Modifier.weight(1f).padding(horizontal = 10.dp))
                            Box(Modifier.size(40.dp).pointerInput(layout) {
                                var delta = 0f
                                detectDragGesturesAfterLongPress(onDragStart = { delta = 0f }, onDragEnd = {
                                    val target = (position + (delta / 52.dp.toPx()).roundToInt())
                                        .coerceIn(layout.folders.indices)
                                    controller.update(layout.reorder(position, target))
                                }) { change, amount -> change.consume(); delta += amount.y }
                            }, contentAlignment = Alignment.Center) { ChatGlyph(0xe010, s.shellDragToReorder, 20) }
                        }
                    }
                    is DrawerSheet.Delete -> Unit
                }
            }
        }
    }
}

@Composable
internal fun DrawerAction(title: String, icon: Int, tag: String, enabled: Boolean, hint: String? = null,
                         danger: Boolean = false, action: () -> Unit) {
    val color = if (danger) DshThemeTokens.colors.danger else MaterialTheme.colorScheme.onSurface
    val ink = if (enabled) color else color.copy(alpha = .42f)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
        .testTag(tag).clickable(enabled = enabled, role = Role.Button, onClick = action)
        .padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        ChatGlyph(icon, size = 21, color = ink)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, color = ink, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.textTertiary)
        }
    }
}

@Composable
private fun DrawerFolderEditor(dialog: DrawerSheet.Edit, controller: DrawerSelection) {
    val s = controller.s
    val old = dialog.folder
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var tint by remember { mutableStateOf(old?.tint) }
    var emoji by remember { mutableStateOf(old?.emoji) }
    val layout = controller.layout
    val duplicate = layout.folders.any { it.id != old?.id && it.name == name.trim() }
    OutlinedTextField(name, { text ->
        val chars = android.icu.text.BreakIterator.getCharacterInstance()
        chars.setText(text)
        val end = chars.next(20)
        name = if (end == android.icu.text.BreakIterator.DONE) text else text.take(end)
    }, Modifier.fillMaxWidth().testTag("home-folder-name"), singleLine = true,
        placeholder = { Text(s.commonName) }, isError = duplicate, shape = MaterialTheme.shapes.large)
    if (duplicate) Text(s.shellFolderNameExists, color = MaterialTheme.colorScheme.error)
    Text(s.shellFolderMark, Modifier.padding(start = 8.dp, top = 16.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val emojiSet = listOf("📁", "💼", "🧪", "📚", "🛠️", "💡", "🎯", "⭐", "🎨")
    Column(Modifier.fillMaxWidth().background(DshThemeTokens.surfaces.pill.fallbackFill, MaterialTheme.shapes.large)
        .padding(8.dp)) {
        repeat(2) { line ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                repeat(9) { i ->
                    val mark = if (line == 0 && i != 0) i - 1 else null
                    val symbol = if (line == 1) emojiSet[i] else null
                    val selected = emoji == symbol && tint == mark
                    val label = symbol ?: mark?.let { s.shellFolderColor((it + 1).toLong()) } ?: s.commonDefault
                    Box(Modifier.weight(1f).height(40.dp).clip(CircleShape).clickable(
                        role = Role.RadioButton, onClickLabel = label) { tint = mark; emoji = symbol },
                        contentAlignment = Alignment.Center) {
                        Box(Modifier.size(34.dp).then(if (selected) Modifier.border(
                            1.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier),
                            contentAlignment = Alignment.Center) { FolderMark(mark, symbol) }
                    }
                }
            }
        }
    }
    Button({
        if (controller.live() && (old == null || old in controller.layout.folders)) {
            val folder = old?.copy(name = name.trim(), tint = tint, emoji = emoji)
                ?: ChatFolder(UUID.randomUUID().toString(), name.trim(), tint, emoji)
            val next = if (old == null) listOf(folder) + layout.folders
                else layout.folders.map { if (it.id == old.id) folder else it }
            controller.update(layout.copy(folders = next))
            if (dialog.move.isNotEmpty()) controller.move(dialog.move, folder) else controller.sheet = null
        }
    }, Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 50.dp).testTag("home-folder-save"),
        enabled = name.isNotBlank() && !duplicate && controller.live(), shape = MaterialTheme.shapes.medium) {
        Text(if (old == null) s.commonCreate else s.commonSave)
    }
}
