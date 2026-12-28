package io.github.kouzakiumi.dsh_pocket.chat

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import kotlinx.coroutines.isActive

/** The same sections as the drawer, with one lazy item per workspace even for large groups. */
@Composable
internal fun WorkspaceManagerPage(
    workspaces: List<Workspace>,
    strings: L10n,
    labels: ChatHomeLabels,
    prefs: WorkspacePrefs,
    chatCounts: Map<String, Int>,
    local: Boolean,
    listState: LazyListState,
    enabled: Boolean,
    onBack: () -> Unit,
    onBrowse: () -> Unit,
    onAdd: () -> Unit,
    onOpen: (Workspace) -> Unit,
    onMove: (WorkspaceEdit.Move) -> Unit,
    status: @Composable () -> Unit,
) {
    val sections = remember(workspaces, prefs, labels) {
        workspaceSections(workspaces, prefs, labels.pinned, labels.other)
    }
    // Pinning and grouping only change the local projection. Move still uses Host positions.
    val positions = remember(workspaces) {
        workspaces.mapIndexed { index, row -> row.workspaceId to index }.toMap()
    }
    val motion = LocalChatPreferences.current
    val animate = motion.animations && systemMotionAllowed()
    val firstAppearance = remember(listState) {
        // Reattaching an existing list after browsing or import is not a new entrance.
        if (listState.layoutInfo.totalItemsCount == 0 && listState.firstVisibleItemIndex == 0 &&
            listState.firstVisibleItemScrollOffset == 0) SystemClock.uptimeMillis() else null
    }
    val entered = remember(listState) { mutableSetOf<String>() }
    DshSettingsScaffold(
        title = strings.remoteWorkspace,
        modifier = Modifier.testTag("workspace-manager"),
        onNavigateBack = onBack,
        backContentDescription = strings.commonBack,
        backModifier = Modifier.testTag("workspace-close"),
        listState = listState,
        listModifier = Modifier.testTag("workspace-list"),
        itemSpacing = 0.dp,
        showLargeTitle = false,
        bottomBar = status,
    ) {
        item("heading") {
            Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 20.dp)) {
                Text(strings.remoteWorkspace, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                if (workspaces.isNotEmpty()) Text(
                    strings.remoteWorkspaceCount(workspaces.size.toLong()), Modifier.testTag("workspace-count"),
                    style = MaterialTheme.typography.bodyMedium, color = DshThemeTokens.colors.textTertiary,
                )
            }
        }
        if (workspaces.isEmpty()) item("empty") {
            FeatureEmptyView(FeatureKind.workspace, strings.remoteWorkspaceEmpty,
                Modifier.padding(bottom = DshSettingsMetrics.groupGap), message = strings.remoteWorkspaceEmptyHint)
        }
        item("add") {
            DshSettingsSection(Modifier.padding(bottom = DshSettingsMetrics.groupGap)) {
                DshSettingsRow(
                    strings.remoteWorkspaceAdd, Modifier.testTag("workspace-browse"),
                    leading = { ChatGlyph(0xe040, size = 20, color = MaterialTheme.colorScheme.primary) },
                    trailing = {
                        TextButton(onClick = onAdd, enabled = enabled,
                            modifier = Modifier.widthIn(max = 132.dp).testTag("workspace-add")) {
                            Text(strings.remoteDirectoryEnterPath, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    enabled = enabled, onClick = onBrowse,
                )
            }
        }
        var next = 0
        for ((sectionIndex, section) in sections.withIndex()) {
            section.title?.let { title ->
                item("section-$sectionIndex") {
                    Text(
                        title, Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp)
                            .testTag("workspace-section-$sectionIndex").semantics { heading() },
                        style = MaterialTheme.typography.labelLarge, color = DshThemeTokens.colors.textTertiary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val first = next
            next += section.rows.size
            itemsIndexed(section.rows, key = { _, row -> "row-${row.workspaceId}" },
                contentType = { _, row -> row.workspaceId }) { index, row ->
                val id = row.workspaceId
                val position = positions.getValue(id)
                val entering = remember(listState, id) {
                    animate && firstAppearance != null && first + index < 8 && id !in entered
                }
                val entrance = if (entering && firstAppearance != null) {
                    SideEffect { entered.add(id) }
                    Modifier.listEntrance(first + index, firstAppearance, animate, motion.motion.fluid)
                } else Modifier
                val style = DshThemeTokens.style
                val surfaces = DshThemeTokens.surfaces
                val last = index == section.rows.lastIndex
                val top = if (index == 0) style.groupRadius else 0f
                val bottom = if (last) style.groupRadius else 0f
                Surface(
                    Modifier.fillMaxWidth().padding(horizontal = DshSettingsMetrics.inset)
                        .padding(bottom = if (last) DshSettingsMetrics.groupGap else 0.dp),
                    shape = DshShapeTokens.cornerShape(top, top, bottom, bottom, style.shapes.cornerStyle),
                    color = surfaces.card.effectiveFill(surfaces.blurEnabled),
                ) {
                    // Recycled rows and reorders must invalidate retained accessibility actions.
                    key(row, positions) {
                        val path = drawerPath(row.path, local, labels.phoneStorage, labels.phonePath)
                        val count = strings.workspaceChatCount(chatCounts[id] ?: 0)
                        Column(entrance) {
                            WorkspaceManagerRow(row, strings, "$path · $count", enabled,
                                position > 0, position < workspaces.lastIndex, onOpen, onMove)
                            if (!last) DshSettingsDivider(indented = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceManagerRow(
    row: Workspace,
    strings: L10n,
    detail: String,
    enabled: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onOpen: (Workspace) -> Unit,
    onMove: (WorkspaceEdit.Move) -> Unit,
) {
    val lifetime = rememberCoroutineScope()
    val id = row.workspaceId
    DshSettingsRow(
        row.managerLabel(strings), Modifier.testTag("workspace-row-$id"), subtitle = detail,
        leading = { ChatGlyph(0xe089, size = 20, color = MaterialTheme.colorScheme.onSurfaceVariant) },
        enabled = enabled,
        onClick = { if (lifetime.isActive) onOpen(row) },
        trailing = {
            Row {
                IconButton(
                    onClick = { if (lifetime.isActive) onMove(WorkspaceEdit.Move(row, up = true)) },
                    enabled = enabled && canMoveUp, modifier = Modifier.testTag("workspace-up-$id"),
                ) { Icon(DshIcons.ChevronRight, strings.moveUp, Modifier.rotate(-90f)) }
                IconButton(
                    onClick = { if (lifetime.isActive) onMove(WorkspaceEdit.Move(row, up = false)) },
                    enabled = enabled && canMoveDown, modifier = Modifier.testTag("workspace-down-$id"),
                ) { Icon(DshIcons.ChevronRight, strings.moveDown, Modifier.rotate(90f)) }
            }
        },
    )
}
