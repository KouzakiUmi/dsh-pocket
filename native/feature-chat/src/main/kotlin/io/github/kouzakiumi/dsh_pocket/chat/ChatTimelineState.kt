package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Scroll state for one [ChatTimeline]. */
class ChatTimelineState internal constructor(
    val listState: LazyListState,
    following: MutableState<Boolean> = mutableStateOf(true),
) {
    /** True while new content should keep the latest row at the bottom. */
    var pinned by following
        private set
    var unreadRows by mutableStateOf(0)
        private set
    var hasNewContent by mutableStateOf(false)
        private set
    private var lastTail: ChatItem? = null

    private fun pin() {
        unreadRows = 0
        hasNewContent = false
        pinned = true
    }

    internal var touching by mutableStateOf(false)
    internal var stamp by mutableStateOf<String?>(null)
        private set
    private var expandingFrom: LazyListLayoutInfo? = null
    private var sourceToRow = IntArray(0)
    private var visibleKeys: List<String> = emptyList()
    private var visibleSources = IntArray(0)
    private var sourceKeys: List<String> = emptyList()

    /** External jumps identify an item in the unmodified session frame. */
    suspend fun scrollToSourceItem(index: Int) {
        listState.scrollToItem(sourceToRow.getOrNull(index) ?: index)
    }

    /** When a just-finished turn folds away the current reading row, anchor its new header.
     * Unchanged keys, including a prepend, are handled by LazyColumn itself. */
    internal fun updateRows(keys: List<String>, next: TimelineRows, fresh: Int, tail: ChatItem?) {
        if (!pinned && !hasNewContent && tailAdvanced(lastTail, tail)) hasNewContent = true
        lastTail = tail
        if (sourceToRow === next.sourceToRow) return
        if (!pinned && sourceKeys.isNotEmpty()) {
            if (fresh > 0) {
                unreadRows += fresh
                hasNewContent = true
            } else if (keys.lastOrNull() != sourceKeys.last() && sourceKeys.last() in keys) hasNewContent = true
        }
        if (!pinned && !touching && !listState.isScrollInProgress && visibleKeys != next.keys) {
            val first = listState.firstVisibleItemIndex
            val old = visibleKeys.getOrNull(first)
            if (old != null && old !in next.keys) {
                val source = visibleSources.getOrNull(first)?.let { sourceKeys.getOrNull(it) }
                val index = source?.let { keys.indexOf(it) } ?: -1
                val target = next.sourceToRow.getOrNull(index)
                if (target != null) listState.requestScrollToItem(target)
            }
        }
        sourceToRow = next.sourceToRow
        sourceKeys = keys
        if (visibleKeys != next.keys || visibleSources.size != next.rows.size || next.rows.indices.any {
            visibleSources[it] != next.rows[it].source
        }) {
            visibleKeys = next.keys
            visibleSources = IntArray(next.rows.size) { next.rows[it].source }
        }
    }

    /** A tap can release before its row has grown. Wait for the next layout to test the gap. */
    internal fun holdExpansion() {
        if (pinned) expandingFrom = listState.layoutInfo
    }

    internal fun toggleStamp(key: String) {
        stamp = key.takeUnless { it == stamp }
    }

    /** Called when a user drag moves the list; never for programmatic scrolling. */
    fun onUserScroll() {
        expandingFrom = null
        pinned = false
    }

    /** Re-evaluates pinning after a gesture or fling settles. */
    fun refreshPinned() {
        if (!listState.canScrollForward) pin() else pinned = false
    }

    private fun position() = TimelinePosition(
        first = listState.firstVisibleItemIndex,
        offset = listState.firstVisibleItemScrollOffset,
        count = listState.layoutInfo.totalItemsCount,
        viewport = listState.layoutInfo.viewportSize,
    )

    /**
     * Observe completed layouts, not tokens. The viewport also changes when the keyboard opens
     * or Markdown finishes layout. A new gap below the viewport is not a scroll gesture.
     * A child job isolates MutatorMutex cancellation when a reader takes over mid-follow.
     */
    internal suspend fun followLayouts() = coroutineScope {
        var previous: TimelinePosition? = null
        snapshotFlow { Triple(listState.layoutInfo, listState.isScrollInProgress, touching) }
            .collect { (layout, scrolling, fingerDown) ->
                if (layout.totalItemsCount == 0) {
                    expandingFrom = null
                    stamp = null
                    if (previous != null) pin()
                    previous = null
                    return@collect
                }
                if (scrolling || fingerDown || layout.viewportSize.height == 0) return@collect
                val current = position()
                if (expandingFrom != null && expandingFrom !== layout) {
                    expandingFrom = null
                    refreshPinned()
                } else if (!listState.canScrollForward) {
                    pin()
                } else if (current.movedUpFrom(previous)) {
                    // Includes accessibility and requestScrollToItem, which can skip a drag.
                    onUserScroll()
                } else if (pinned) {
                    launch {
                        if (pinned && !touching && !listState.isScrollInProgress) scrollToBottom()
                    }.join()
                }
                previous = position()
            }
    }

    /** Only seek when the tail is offscreen. A growing last line needs just the new gap. */
    suspend fun scrollToBottom() {
        expandingFrom = null
        val lastIndex = listState.layoutInfo.totalItemsCount - 1
        if (lastIndex >= 0 && listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index != lastIndex) {
            listState.scrollToItem(lastIndex)
        }
        val layout = listState.layoutInfo
        val last = layout.visibleItemsInfo.lastOrNull()
        if (last != null && last.index == lastIndex) {
            val gap = last.offset + last.size + layout.afterContentPadding - layout.viewportEndOffset
            if (gap > 0) listState.scrollBy(gap.toFloat())
        }
        pin()
    }
}

@Composable
fun rememberChatTimelineState(): ChatTimelineState {
    val listState = rememberLazyListState()
    val following = rememberSaveable { mutableStateOf(true) }
    return remember(listState) { ChatTimelineState(listState, following) }
}
