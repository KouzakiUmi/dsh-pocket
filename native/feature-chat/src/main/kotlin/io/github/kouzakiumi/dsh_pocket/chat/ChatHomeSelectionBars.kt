package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary

@Composable
internal fun DrawerOptionsKey(controller: DrawerSelection) {
    IconButton({ controller.sheet = DrawerSheet.Options },
        Modifier.size(36.dp).testTag("home-view-options"), enabled = !controller.busy && controller.live()) {
        ChatGlyph(0xe004, controller.s.shellChatList, 19, DshThemeTokens.colors.textTertiary)
    }
}

@Composable
internal fun DrawerSelectionTop(controller: DrawerSelection, ids: Set<String>) {
    val s = controller.s
    val selected = controller.selected.orEmpty()
    val all = ids.isNotEmpty() && selected.containsAll(ids)
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        TextButton({ controller.selected = if (all) emptySet() else ids },
            Modifier.testTag("home-select-all").heightIn(min = 36.dp),
            enabled = !controller.busy && ids.isNotEmpty()) { Text(if (all) s.shellDeselectAll else s.shellSelectAll) }
        Text(if (selected.isEmpty()) s.shellSelectChats else s.shellSelectedCount(selected.size.toLong()),
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Button({ controller.selected = null }, Modifier.testTag("home-select-done").heightIn(min = 36.dp),
            contentPadding = PaddingValues(horizontal = 16.dp), enabled = !controller.busy) { Text(s.commonDone) }
    }
}

@Composable
internal fun DrawerSelectionBottom(
    controller: DrawerSelection, index: ChatFolderIndex, rows: List<SessionSummary>, pins: List<String>,
) {
    val s = controller.s
    val chosen = controller.selected.orEmpty()
    val enabled = !controller.busy && controller.live() && chosen.isNotEmpty() && controller.hidden.isEmpty()
    val targets = index.pinTargets(chosen)
    val pinned = targets.isNotEmpty() && targets.all { it in pins }
    val problem = controller.disabledReason(chosen, rows)
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, top = 6.dp, end = 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DrawerKey(0xe041, s.shellMoveToFolder, "move", enabled) {
            controller.sheet = DrawerSheet.Move(index.folderTargets(chosen))
        }
        DrawerKey(if (pinned) 0xe046 else 0xe045, if (pinned) s.shellUnpin else s.commonPin, "pin", enabled) {
            controller.pin(targets, pins)
        }
        DrawerKey(0xe043, s.shellArchive, "archive", enabled) { controller.archive(chosen, rows) }
        DrawerKey(0xe035, s.commonDelete, "delete", enabled && problem == null, danger = true, hint = problem) {
            controller.sheet = DrawerSheet.Delete(chosen)
        }
    }
}

@Composable
private fun RowScope.DrawerKey(icon: Int, title: String, tag: String, enabled: Boolean,
                              danger: Boolean = false, hint: String? = null, action: () -> Unit) {
    val ink = if (danger) DshThemeTokens.colors.danger else MaterialTheme.colorScheme.onSurface
    val color = if (enabled) ink else ink.copy(alpha = .34f)
    Column(Modifier.weight(1f).heightIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = hint, onClick = action)
        .testTag("home-batch-$tag"), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        ChatGlyph(icon, size = 22, color = color)
        Text(title, Modifier.padding(top = 2.dp), color = color, fontSize = 11.sp, lineHeight = 13.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
internal fun DrawerReceipt(item: DrawerNotice, controller: DrawerSelection, modifier: Modifier) {
    Snackbar(modifier.testTag("home-drawer-receipt"), shape = MaterialTheme.shapes.medium,
        action = if (item.undo == null) null else ({
            TextButton({ controller.undo(item) }, Modifier.testTag("home-undo")) {
                Text(controller.s.shellUndo, color = MaterialTheme.colorScheme.inversePrimary)
            }
        })) { Text(item.text, maxLines = 4, overflow = TextOverflow.Ellipsis) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DrawerFolderRow(folder: ChatFolder, count: Int, controller: DrawerSelection) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).heightIn(min = 44.dp).clip(MaterialTheme.shapes.medium)
        .combinedClickable(role = Role.Button, onClick = {
            controller.update(controller.layout.copy(folders = controller.layout.folders.map {
                if (it.id == folder.id) it.copy(collapsed = !it.collapsed) else it
            }))
        }, onLongClick = { if (controller.selected == null) controller.sheet = DrawerSheet.Folder(folder) })
        .testTag("home-folder-${folder.id}").padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        FolderMark(folder.tint, folder.emoji)
        Text(folder.name, Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontSize = 15.sp, fontWeight = FontWeight.Normal)
        val muted = DshThemeTokens.colors.textTertiary
        if (count > 0) Text(count.toString(), Modifier.padding(end = 6.dp), color = muted,
            style = MaterialTheme.typography.bodySmall)
        ChatGlyph(if (folder.collapsed) 0xe006 else 0xe007, size = 16, color = muted)
    }
}

@Composable
internal fun FolderMark(tint: Int?, emoji: String?) {
    val colors = DshThemeTokens.colors
    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
        when {
            emoji != null -> Text(emoji, fontSize = 16.sp, maxLines = 1)
            tint != null -> ChatGlyph(0xe08a, size = 20, color = colors.onIdentity[tint])
            else -> ChatGlyph(0xe089, size = 20, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
