package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.worktreeCleanupFailed
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsPetRestore
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClear
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClose
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonMore
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsRefresh
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRunning
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonUntitledChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellAll
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellArchive
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellArchiveFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellArchiveStopsTurn
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellArchived
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellDeletePermanently
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellDeleteChatConfirmation
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellDeleteWarning
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellChatsLoadFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellContentSearchFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellContentSearchLimit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellHostTitleSearchOnly
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellLoadingChats
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellNoChatsYet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellNoMatchingChats
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellRestoreAndOpen
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellRestoreBeforeOpening
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellSearchChats
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellSearchContentHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellSearchingMessages
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary

/** Stable test tags for [SessionLibrary] Compose UI regressions. */
object SessionLibraryTags {
    const val Root = "session-library"
    const val Search = "session-library-search"
    const val SearchClear = "session-library-search-clear"
    const val FilterAll = "session-library-filter-all"
    const val FilterArchived = "session-library-filter-archived"
    const val Loading = "session-library-loading"
    const val Error = "session-library-error"
    const val Retry = "session-library-retry"
    const val ActionError = "session-library-action-error"
    const val ContentNotice = "session-library-content-notice"
    const val Empty = "session-library-empty"
    const val ArchiveConfirmDialog = "session-library-archive-confirm"
    const val ArchiveConfirmButton = "session-library-archive-confirm-btn"
    const val RestoreOpenDialog = "session-library-restore-open-dialog"
    const val RestoreOpenButton = "session-library-restore-open-btn"

    fun row(sessionId: String): String = "session-library-row:$sessionId"
    fun action(sessionId: String): String = "session-library-action:$sessionId"
}

/**
 * Pure Compose session search, archive, and restore screen built on [DshSettingsScaffold].
 *
 * - Reads via [SessionDirectory.from] and subscribes to [workspaceFeed] only while mounted
 *   (the host shell pauses its own subscription before entering this screen).
 * - Archived deletion requires a fresh capability check and a separate destructive confirmation.
 * - Excludes subagent rows and prevents opening archived sessions before restore completes.
 */
@Composable
fun SessionLibrary(
    carrier: DshCarrier,
    strings: L10n,
    onBack: () -> Unit,
    onOpenSession: (String) -> Unit,
    modifier: Modifier = Modifier,
    archivedOnly: Boolean = false,
    onDeleteArchived: (suspend (String) -> String?)? = null,
    cleanupCurrent: () -> Boolean = { true },
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    val labels by rememberUpdatedState(strings)
    val current by rememberUpdatedState(cleanupCurrent)
    val controller = remember(PresetOwnerKey(carrier), scope, archivedOnly) {
        SessionLibraryController(CarrierSessionLibraryGateway(carrier) { current() }, scope,
            initialFilter = if (archivedOnly) SessionLibraryFilter.Archived else SessionLibraryFilter.All,
            onCleanupFailed = { Toast.makeText(context, labels.worktreeCleanupFailed, Toast.LENGTH_LONG).show() })
    }
    val state by controller.state.collectAsState()
    val epoch = state.epoch
    val currentOnOpenSession by rememberUpdatedState(onOpenSession)

    LaunchedEffect(controller) {
        controller.start()
    }
    DisposableEffect(controller) {
        onDispose { controller.cancel() }
    }

    SessionLibraryContent(
        state = state,
        strings = strings,
        onBack = onBack,
        onQueryChange = controller::updateQuery,
        onFilterChange = controller::setFilter,
        onRetry = controller::reload,
        onMore = controller::loadMore,
        onOpenActiveSession = { sessionId ->
            if (controller.canOpen(sessionId, epoch)) currentOnOpenSession(sessionId)
        },
        onArchive = { sessionId, stopActivity -> controller.archive(sessionId, stopActivity, epoch) },
        onRestore = { sessionId, openAfter ->
            controller.restore(
                sessionId = sessionId,
                epoch = epoch,
                onRestored = if (openAfter) ({ currentOnOpenSession(sessionId) }) else null,
            )
        },
        onDismissActionError = controller::dismissActionError,
        checkDeletion = { onDeleteArchived != null && carrier is HttpWsCarrier && carrier.supportsSessionDeletion() },
        onDelete = { row, epoch -> onDeleteArchived?.let { controller.deleteArchived(row, epoch, it) } },
        modifier = modifier,
    )
}

@Composable
internal fun SessionLibraryContent(
    state: SessionLibraryState,
    strings: L10n,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onFilterChange: (SessionLibraryFilter) -> Unit,
    onRetry: () -> Unit,
    onOpenActiveSession: (String) -> Unit,
    onArchive: (sessionId: String, stopActivity: Boolean) -> Unit,
    onRestore: (sessionId: String, openAfter: Boolean) -> Unit,
    onDismissActionError: () -> Unit,
    modifier: Modifier = Modifier,
    checkDeletion: suspend () -> Boolean = { false },
    onDelete: (SessionSummary, Long) -> Unit = { _, _ -> },
    onMore: (SessionLibraryState) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val dshColors = DshThemeTokens.colors
    val focus = remember { FocusRequester() }
    val archive = state.filter == SessionLibraryFilter.Archived
    val terms = remember(state.query) { libraryTerms(state.query) }
    var autoFocus by remember { mutableStateOf(!archive) }
    val epoch = state.epoch
    var confirmArchive by remember(epoch) { mutableStateOf<SessionSummary?>(null) }
    var confirmRestoreOpen by remember(epoch) { mutableStateOf<SessionSummary?>(null) }
    var confirmDelete by remember(epoch) { mutableStateOf<SessionSummary?>(null) }
    LaunchedEffect(state.sessions, state.archivedIds) {
        val byId = state.sessions.associateBy { it.sessionId }
        confirmArchive?.let { target ->
            if (target.sessionId !in byId || target.sessionId in state.archivedIds) confirmArchive = null
        }
        confirmRestoreOpen?.let { target ->
            if (target.sessionId !in byId || target.sessionId !in state.archivedIds) confirmRestoreOpen = null
        }
        confirmDelete?.let { target ->
            if (target.sessionId !in byId || target.sessionId !in state.archivedIds) confirmDelete = null
        }
    }
    val rows = remember(state.sessions, state.archivedIds, state.query, state.contentHits, state.filter) {
        state.rows
    }
    val activeRows = remember(rows) { rows.filter { !it.archived } }
    val archivedRows = remember(rows) { rows.filter { it.archived } }

    DshSettingsScaffold(
        title = if (archive) strings.shellArchived else strings.shellSearchChats,
        modifier = modifier.testTag(SessionLibraryTags.Root),
        onNavigateBack = onBack,
        backContentDescription = strings.commonBack,
        contentPadding = PaddingValues(top = DshSpace.sm, bottom = DshSpace.xxxl),
    ) {
        item(key = "controls") {
            LaunchedEffect(focus) {
                if (autoFocus) {
                    autoFocus = false
                    focus.requestFocus()
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DshSpace.gutter),
                verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
            ) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = if (archive) strings.shellArchived else strings.shellSearchContentHint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingIcon = if (state.query.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = { onQueryChange("") },
                                modifier = Modifier.testTag(SessionLibraryTags.SearchClear),
                            ) {
                                Icon(
                                    imageVector = DshIcons.Close,
                                    contentDescription = strings.commonClear,
                                )
                            }
                        }
                    } else {
                        null
                    },
                    shape = DshShapeTokens.radiusMd,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .testTag(SessionLibraryTags.Search),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(DshSpace.sm)) {
                    FilterChip(
                        selected = state.filter == SessionLibraryFilter.All,
                        onClick = { onFilterChange(SessionLibraryFilter.All) },
                        label = { Text(strings.shellAll) },
                        modifier = Modifier.testTag(SessionLibraryTags.FilterAll),
                    )
                    FilterChip(
                        selected = state.filter == SessionLibraryFilter.Archived,
                        onClick = { onFilterChange(SessionLibraryFilter.Archived) },
                        label = { Text(strings.shellArchived) },
                        modifier = Modifier.testTag(SessionLibraryTags.FilterArchived),
                    )
                }

                val notice = when {
                    state.contentSearchStatus == SessionContentSearchStatus.Searching -> strings.shellSearchingMessages
                    state.contentSearchStatus == SessionContentSearchStatus.Unsupported -> strings.shellHostTitleSearchOnly
                    state.contentSearchStatus == SessionContentSearchStatus.Failed -> strings.shellContentSearchFailed
                    state.contentSearchStatus == SessionContentSearchStatus.Ok && state.contentHasMore && !state.canLoadMore ->
                        strings.shellContentSearchLimit
                    else -> null
                }
                if (notice != null) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.contentSearchStatus == SessionContentSearchStatus.Failed) {
                            dshColors.warning
                        } else {
                            colors.onSurfaceVariant
                        },
                        modifier = Modifier.testTag(SessionLibraryTags.ContentNotice),
                    )
                }
            }
        }

        if (state.actionError != null) {
            item(key = "action-error") {
                Surface(
                    shape = DshShapeTokens.radiusMd,
                    color = colors.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DshSpace.gutter)
                        .testTag(SessionLibraryTags.ActionError),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                    ) {
                        Icon(
                            imageVector = DshIcons.Warning,
                            contentDescription = null,
                            tint = colors.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = state.actionError.ifBlank { strings.shellArchiveFailed },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onDismissActionError,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = DshIcons.Close,
                                contentDescription = strings.commonClose,
                                tint = colors.onErrorContainer,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }

        when {
            state.workspaceFailed || state.error != null && state.sessions.isEmpty() -> item(key = "error") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DshSpace.gutter, vertical = DshSpace.xxl)
                        .testTag(SessionLibraryTags.Error),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
                ) {
                    Text(
                        text = strings.shellChatsLoadFailed,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.error,
                    )
                    TextButton(
                        onClick = onRetry,
                        modifier = Modifier.testTag(SessionLibraryTags.Retry),
                    ) {
                        Text(strings.commonRetry)
                    }
                }
            }
            !archive && terms.isEmpty() -> item(key = "prompt") {
                Text(strings.shellSearchContentHint,
                    Modifier.padding(horizontal = DshSpace.gutter, vertical = DshSpace.xxl)
                        .testTag("session-library-prompt"),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            !state.workspaceFailed && (!state.workspaceReady || state.loading && state.sessions.isEmpty()) -> item(key = "loading") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DshSpace.gutter, vertical = DshSpace.xxl)
                        .testTag(SessionLibraryTags.Loading),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = strings.shellLoadingChats,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(start = DshSpace.sm),
                    )
                }
            }

            rows.isEmpty() -> item(key = "empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DshSpace.gutter, vertical = DshSpace.xxl)
                        .testTag(SessionLibraryTags.Empty),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (state.query.isNotBlank()) {
                            strings.shellNoMatchingChats
                        } else {
                            strings.shellNoChatsYet
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            else -> {
                if (activeRows.isNotEmpty()) {
                    item(key = "section-active") {
                        DshSettingsSection(title = strings.shellAll) {
                            activeRows.forEachIndexed { index, row ->
                                if (index > 0) DshSettingsDivider()
                                SessionLibraryRowItem(
                                    row = row,
                                    terms = terms,
                                    busy = row.session.sessionId in state.busySessionIds,
                                    strings = strings,
                                    onClick = { onOpenActiveSession(row.session.sessionId) },
                                    onAction = {
                                        if (row.session.running) {
                                            confirmArchive = row.session
                                        } else {
                                            onArchive(row.session.sessionId, false)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                if (archivedRows.isNotEmpty()) {
                    item(key = "section-archived") {
                        DshSettingsSection(title = strings.shellArchived) {
                            archivedRows.forEachIndexed { index, row ->
                                if (index > 0) DshSettingsDivider()
                                SessionLibraryRowItem(
                                    row = row,
                                    terms = terms,
                                    busy = row.session.sessionId in state.busySessionIds,
                                    strings = strings,
                                    onClick = { confirmRestoreOpen = row.session },
                                    onAction = { onRestore(row.session.sessionId, false) },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (state.canLoadMore && state.workspaceReady) item(key = "search-more") {
            TextButton(onClick = { onMore(state) }, enabled = state.contentSearchStatus != SessionContentSearchStatus.Searching,
                modifier = Modifier.fillMaxWidth().testTag("session-library-more"),
                shape = io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens.style.pillShape(40f)) {
                Text(when {
                    state.contentSearchStatus == SessionContentSearchStatus.Failed -> strings.commonRetry
                    state.contentHasMore -> strings.commonMore
                    else -> strings.pluginsRefresh
                })
            }
        }
    }

    confirmArchive?.let { session ->
        AlertDialog(
            onDismissRequest = { confirmArchive = null },
            modifier = Modifier.testTag(SessionLibraryTags.ArchiveConfirmDialog),
            title = { Text(session.title?.takeIf { it.isNotBlank() } ?: strings.commonUntitledChat) },
            text = { Text(strings.shellArchiveStopsTurn) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (confirmArchive !== session) return@TextButton
                        confirmArchive = null
                        onArchive(session.sessionId, true)
                    },
                    modifier = Modifier.testTag(SessionLibraryTags.ArchiveConfirmButton),
                ) {
                    Text(strings.shellArchive)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmArchive = null }) {
                    Text(strings.commonCancel)
                }
            },
        )
    }

    confirmRestoreOpen?.let { session ->
        var supported by remember(session, epoch) { mutableStateOf(false) }
        LaunchedEffect(session, epoch) {
            if (!session.running) {
                val available = try {
                    readWhenReady({ confirmRestoreOpen === session }, optionalRoute = true) { checkDeletion() }
                } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                catch (_: Exception) { false }
                if (confirmRestoreOpen === session) supported = available
            }
        }
        AlertDialog(
            onDismissRequest = { confirmRestoreOpen = null },
            modifier = Modifier.testTag(SessionLibraryTags.RestoreOpenDialog),
            title = { Text(session.title?.takeIf { it.isNotBlank() } ?: strings.commonUntitledChat) },
            text = {
                Column {
                    Text(strings.shellRestoreBeforeOpening)
                    if (supported) TextButton({
                        if (confirmRestoreOpen === session) {
                            confirmRestoreOpen = null
                            confirmDelete = session
                        }
                    }, Modifier.testTag("session-library-delete")) {
                        Text(strings.shellDeletePermanently, color = dshColors.danger)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (confirmRestoreOpen !== session) return@TextButton
                        confirmRestoreOpen = null
                        onRestore(session.sessionId, true)
                    },
                    modifier = Modifier.testTag(SessionLibraryTags.RestoreOpenButton),
                ) {
                    Text(strings.shellRestoreAndOpen)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestoreOpen = null }) {
                    Text(strings.commonCancel)
                }
            },
        )
    }
    confirmDelete?.let { session ->
        val title = session.title?.takeIf { it.isNotBlank() } ?: strings.commonUntitledChat
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(strings.shellDeleteChatConfirmation(title)) },
            text = { Text(strings.shellDeleteWarning) },
            confirmButton = {
                TextButton({
                    if (confirmDelete === session) {
                        confirmDelete = null
                        onDelete(session, epoch)
                    }
                }, Modifier.testTag("session-library-delete-confirm")) {
                    Text(strings.shellDeletePermanently, color = dshColors.danger)
                }
            },
            dismissButton = { TextButton({ confirmDelete = null }) { Text(strings.commonCancel) } },
        )
    }
}

@Composable
private fun highlighted(text: String, terms: List<String>): androidx.compose.ui.text.AnnotatedString {
    val excerpt = remember(text, terms) { libraryExcerpt(text, terms) }
    val primary = MaterialTheme.colorScheme.primary
    return remember(excerpt, primary) {
        buildAnnotatedString {
            append(excerpt.text)
            for (hit in excerpt.matches) addStyle(SpanStyle(color = primary, fontWeight = FontWeight.SemiBold),
                hit.first, hit.last + 1)
        }
    }
}

@Composable
private fun SessionLibraryRowItem(
    row: SessionLibraryRow,
    terms: List<String>,
    busy: Boolean,
    strings: L10n,
    onClick: () -> Unit,
    onAction: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dshColors = DshThemeTokens.colors
    val title = row.session.title?.takeIf { it.isNotBlank() } ?: strings.commonUntitledChat
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(enabled = !busy, onClick = onClick)
                .testTag(SessionLibraryTags.row(row.session.sessionId)),
            verticalArrangement = Arrangement.spacedBy(DshSpace.xxs),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
            ) {
                Text(
                    text = highlighted(title, terms),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (row.session.running && !row.archived) {
                    Text(
                        text = strings.commonRunning,
                        style = MaterialTheme.typography.labelSmall,
                        color = dshColors.warning,
                    )
                }
                if (row.archived) {
                    Text(
                        text = strings.shellArchived,
                        style = MaterialTheme.typography.labelSmall,
                        color = dshColors.textTertiary,
                    )
                }
            }
            val snippet = row.snippet?.takeIf { it.isNotBlank() }
            if (snippet != null) {
                Text(
                    text = highlighted(snippet, terms),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (row.folder != null) {
                Text(
                    text = highlighted(row.folder, terms),
                    style = MaterialTheme.typography.bodySmall,
                    color = dshColors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            TextButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = DshSpace.sm, vertical = 0.dp),
                modifier = Modifier.testTag(SessionLibraryTags.action(row.session.sessionId)),
            ) {
                Text(
                    text = if (row.archived) strings.botsPetRestore else strings.shellArchive,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}
