package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import kotlinx.coroutines.*
import java.time.Instant

internal sealed interface DrawerSheet {
    data object Options : DrawerSheet
    data object Manage : DrawerSheet
    class Folder(val folder: ChatFolder) : DrawerSheet
    class Edit(val folder: ChatFolder? = null, val move: Set<String> = emptySet()) : DrawerSheet
    class Move(val ids: Set<String>) : DrawerSheet
    class Session(val row: SessionSummary) : DrawerSheet
    class Delete(val ids: Set<String>) : DrawerSheet
}

internal class DrawerNotice(val text: String, val undo: (() -> Unit)? = null)

internal class DrawerSelection(val actions: ChatDrawerActions, private val scope: CoroutineScope) {
    val s = actions.strings
    val layout get() = actions.folders.layout
    var sheet by mutableStateOf<DrawerSheet?>(null)
    var selected by mutableStateOf<Set<String>?>(null)
    var busy by mutableStateOf(false)
        private set
    var deletionProblem by mutableStateOf<String?>(s.shellDeleteChecking)
        private set
    var hidden by mutableStateOf(emptySet<String>())
        private set
    var notice by mutableStateOf<DrawerNotice?>(null)
        private set
    private var archive: Job? = null
    private val checked = mutableSetOf<String>()

    fun live() = scope.isActive && actions.current()

    suspend fun checkDeletion() {
        deletionProblem = s.shellDeleteChecking
        if (!live()) return
        deletionProblem = try {
            if (actions.deletionSupported()) null else s.shellDeleteUnsupported
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { s.shellDeleteUnavailable }
    }

    fun disabledReason(ids: Set<String>, rows: List<SessionSummary>): String? = when {
        busy -> s.shellDeletingChats
        !actions.current() -> s.shellDeleteOwnerChanged
        hidden.isNotEmpty() -> s.shellDeleteArchivePending
        deletionProblem != null -> deletionProblem
        rows.count { it.sessionId in ids } != ids.size -> s.shellDeleteInventoryChanged
        rows.any { it.sessionId in ids && it.running } -> s.shellDeleteRunning
        else -> null
    }

    fun choose(id: String) {
        val ids = selected ?: return
        if (live() && !busy) selected = if (id in ids) ids - id else ids + id
    }

    fun update(layout: ChatFolderLayout) {
        if (live()) actions.folders.update(layout)
    }

    fun flash(message: String, undo: (() -> Unit)? = null) {
        val next = DrawerNotice(message, undo)
        notice = next
        scope.launch {
            delay(4000L)
            if (notice === next) notice = null
        }
    }

    fun undo(item: DrawerNotice) {
        if (notice !== item || !live()) return
        notice = null
        item.undo?.invoke()
    }

    fun move(ids: Set<String>, target: ChatFolder?) {
        if (!live() || busy) return
        if (target != null && layout.folders.none { it.id == target.id }) return
        val before = layout.assignments(ids)
        update(layout.move(ids, target?.id))
        selected = null
        sheet = null
        flash(if (target == null) s.shellMovedOutOfFolder else s.shellMovedToFolder(target.name)) {
            update(layout.restore(before))
        }
    }

    fun remove(folder: ChatFolder) {
        if (!live() || busy) return
        val index = layout.folders.indexOf(folder)
        if (index < 0) return
        update(layout.copy(folders = layout.folders - folder))
        sheet = null
        flash(s.shellFolderDeleted(folder.name)) {
            val list = layout.folders.toMutableList()
            if (list.none { it.id == folder.id }) {
                val assigned = list.flatMap { it.sessions }.toSet()
                list.add(index.coerceAtMost(list.size), folder.copy(sessions = folder.sessions - assigned))
                update(layout.copy(folders = list))
            }
        }
    }

    /** Read only event zero, at most two calls at once, and cache this login's immutable results. */
    suspend fun ensureCreated(rows: List<SessionSummary>) {
        val pending = rows.map { it.sessionId }.filter { it !in checked && it !in actions.folders.timestamps }
        for (batch in pending.chunked(2)) {
            if (!live()) return
            val times = coroutineScope {
                batch.map { id ->
                    async {
                        val time: Instant? = try { actions.firstEvent(id) }
                        catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { null }
                        id to time
                    }
                }.awaitAll()
            }
            if (!live()) return
            checked.addAll(batch)
            actions.folders.record(times.mapNotNull { (id, time) -> time?.let { id to it } }.toMap())
        }
    }

    fun pin(targets: Set<String>, pinned: List<String>) {
        if (targets.isEmpty() || !live() || busy) return
        val unpin = targets.all { it in pinned }
        val work = if (unpin) targets.toList() else targets.filterNot { it in pinned }.asReversed()
        busy = true
        scope.launch {
            var done = 0L
            try {
                for (id in work) {
                    if (!live()) return@launch
                    if (actions.pin(id, !unpin) == null) done++
                }
                if (!live()) return@launch
                sheet = null
                selected = null
                flash(when {
                    done == 0L -> if (unpin) s.shellUnpinFailed else s.shellPinFailed
                    unpin -> s.shellChatsUnpinned(done)
                    else -> s.shellChatsPinned(done)
                })
            } finally { busy = false }
        }
    }

    /** Keep a user-visible four-second undo window. No Host write occurs before it expires. */
    fun archive(ids: Set<String>, rows: List<SessionSummary>) {
        if (!live() || busy || ids.isEmpty() || hidden.isNotEmpty()) return
        val matching = rows.filter { it.sessionId in ids }
        if (matching.size != ids.size) return
        val single = matching.singleOrNull()?.takeIf { sheet is DrawerSheet.Session }
        actions.closeSelected(ids)
        if (!live()) return
        hidden = ids
        sheet = null
        selected = null
        val count = ids.size.toLong()
        val message = if (single == null) {
            if (matching.any { it.running }) s.shellChatsStoppedArchived(count) else s.shellChatsArchived(count)
        } else {
            val title = chatTitleShown(chatHomeTitle(single, s.commonUntitledChat), s)
            if (single.running) s.shellChatStoppedArchived(title) else s.shellChatArchived(title)
        }
        val receipt = DrawerNotice(message) {
            archive?.cancel()
            archive = null
            hidden = emptySet()
        }
        notice = receipt
        archive = scope.launch {
            try {
                delay(4000L)
                if (notice !== receipt || !live()) return@launch
                notice = null
                busy = true
                var done = 0L
                for (id in ids) {
                    if (!live()) return@launch
                    if (actions.archive(id) == null) done++
                }
                if (live() && done < count) {
                    flash(if (done == 0L) s.shellArchiveFailed else s.shellChatsArchivedPartial(done, count - done))
                }
            } finally {
                if (archive === coroutineContext.job) {
                    if (notice === receipt) notice = null
                    archive = null
                    busy = false
                    hidden = emptySet()
                }
            }
        }
    }

    /** No automatic replays of failed or uncertain permanent writes. Recheck the owner on every edge. */
    fun delete(confirmation: DrawerSheet.Delete, rows: List<SessionSummary>) {
        if (sheet !== confirmation || !live() || busy || hidden.isNotEmpty()) return
        val ids = confirmation.ids
        if (ids.isEmpty() || disabledReason(ids, rows) != null) return
        busy = true
        scope.launch {
            var done = 0L
            val failed = mutableListOf<String>()
            try {
                for (id in ids) {
                    if (!live()) return@launch
                    val error = actions.delete(id)
                    if (error == null) done++ else failed.add(error)
                    if (error == s.shellDeleteConnectionLost || error == s.shellDeleteProtocolError) break
                }
                if (!live()) return@launch
                selected = null
                sheet = null
                val count = ids.size.toLong()
                flash(if (done == count) s.shellChatsDeleted(done)
                    else (listOf(s.shellDeletePartial(done, count - done)) + failed.distinct()).joinToString("\n"))
                actions.refresh()
            } finally { busy = false }
        }
    }
}
