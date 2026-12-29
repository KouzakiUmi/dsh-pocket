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
import androidx.compose.runtime.withFrameNanos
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
    internal var showJump by mutableStateOf(false)
        private set
    internal var userScrollGeneration: Long = 0
        private set
    private var settleUserScroll = false
    private var lastTail: ChatItem? = null

    private fun pin() {
        showJump = false
        settleUserScroll = false
        unreadRows = 0
        hasNewContent = false
        pinned = true
    }

    internal var touching by mutableStateOf(false)
    private var dragging = false
    internal var stamp by mutableStateOf<String?>(null)
        private set
    private var expandingFrom: LazyListLayoutInfo? = null
    private var sourceToRow = IntArray(0)
    private var visibleKeys: List<String> = emptyList()
    private var visibleSources = IntArray(0)
    private var sourceKeys: List<String> = emptyList()
    private var firstSource by mutableStateOf<String?>(null)

    /** Approximate unmeasured rows with the visible mean. The leading header and the
     * offset within a tall first message are known, even when that row fills the screen. */
    internal fun nearHistoryStart(firstKey: String?, density: Float): Boolean {
        val info = listState.layoutInfo
        if (firstSource != firstKey || info.totalItemsCount < visibleKeys.size ||
            info.viewportSize.height <= 0 || info.visibleItemsInfo.isEmpty()) return false
        // The initial layout starts at the top before the first bottom seek.
        if (pinned && listState.canScrollForward) return false
        val first = listState.firstVisibleItemIndex
        val offset = listState.firstVisibleItemScrollOffset
        if (first == 0) return offset <= 800f * density
        val average = info.visibleItemsInfo.sumOf { it.size }.toFloat() / info.visibleItemsInfo.size
        return 48f * density + (first - 1) * average + offset <= 800f * density
    }

    /** External jumps identify an item in the unmodified session frame. */
    suspend fun scrollToSourceItem(index: Int) {
        listState.scrollToItem(sourceToRow.getOrNull(index) ?: index)
    }

    /** LazyColumn only indexes keys near the viewport. A prepended page may put
     * the reading row far outside that range, even if its own key survives. */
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
            val message = if (visibleSources.getOrNull(first) == -1) first + 1 else first
            if (old != null && (old != next.keys.getOrNull(first) ||
                visibleKeys.getOrNull(message) != next.keys.getOrNull(message))) {
                // A history button is not the reading anchor. Neither is a tool that just
                // folded away. Keep the nearest surviving message at its measured Y,
                // including a positive top inset. Never issue a second post-layout jump.
                val survivor = listState.layoutInfo.visibleItemsInfo.firstOrNull { row ->
                    row.index >= first && visibleSources.getOrNull(row.index) != -1 &&
                        visibleKeys.getOrNull(row.index) == row.key &&
                        row.key.toString() in next.keys
                }
                if (survivor != null) {
                    val target = next.keys.indexOf(survivor.key.toString())
                    if (survivor.index != target || first != survivor.index) {
                        listState.requestScrollToItem(target, -survivor.offset)
                    }
                } else {
                    val source = visibleSources.getOrNull(first)?.let { sourceKeys.getOrNull(it) }
                    val index = source?.let { keys.indexOf(it) } ?: -1
                    val target = next.sourceToRow.getOrNull(index)
                    if (target != null) listState.requestScrollToItem(target)
                }
            }
        }
        sourceToRow = next.sourceToRow
        sourceKeys = keys
        firstSource = keys.firstOrNull()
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

    /** An explicit collapse can remove the current reading row. Anchor the surviving
     * title on that tap, before the next measure, never from placement or drawing. */
    internal fun holdCollapsedHeader(key: String, topGapPx: Int) {
        val index = visibleKeys.indexOf(key)
        val first = listState.firstVisibleItemIndex
        if (index < 0 || index > first || (first == index && listState.firstVisibleItemScrollOffset <= topGapPx)) return
        onUserScroll()
        listState.requestScrollToItem(index, topGapPx)
    }

    internal fun toggleStamp(key: String) {
        stamp = key.takeUnless { it == stamp }
    }

    internal fun beginTouch() {
        // Invalidate a pending send acknowledgement or follow even before touch slop.
        userScrollGeneration++
        touching = true
        dragging = false
    }

    /** Only dismiss the keyboard once per drag, even when reading older messages. */
    internal fun onListDrag(): Boolean {
        onUserScroll()
        if (!touching || dragging) return false
        dragging = true
        return true
    }

    /** Called when a user drag moves the list; never for programmatic scrolling. */
    fun onUserScroll() {
        userScrollGeneration++
        settleUserScroll = true
        expandingFrom = null
        pinned = false
    }

    /** Re-evaluates pinning after a gesture or fling settles. */
    fun refreshPinned() {
        settleUserScroll = false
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
    internal suspend fun followLayouts(density: Float = 1f, fluid: Boolean = false) = coroutineScope {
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
                if (layout.viewportSize.height == 0) return@collect
                val gap = layout.trailingGap()
                // Flutter uses 160 dp to show and 24 dp to hide. A single threshold
                // makes the control flash as the last line wraps or an image resolves.
                showJump = !pinned && gap > (if (showJump) 24f else 160f) * density
                if (scrolling || fingerDown) return@collect
                val current = position()
                if (expandingFrom != null && expandingFrom !== layout) {
                    expandingFrom = null
                    if (gap > 24f * density) pinned = false
                    showJump = !pinned && gap > 160f * density
                } else if (settleUserScroll) {
                    settleUserScroll = false
                    if (gap <= 24f * density) pin()
                } else if (listState.canScrollForward && current.movedUpFrom(previous)) {
                    // Includes accessibility and requestScrollToItem, which can skip a drag.
                    onUserScroll()
                    settleUserScroll = false
                    showJump = gap > 160f * density
                }
                // Only a gesture or an explicit jump can resume following. A transient
                // shrink (folded reasoning, images, keyboard) can fit the entire tail.
                if (pinned && expandingFrom == null && listState.canScrollForward) {
                    val generation = userScrollGeneration
                    val glide = fluid && previous?.viewport == current.viewport && gap <= 240f * density
                    launch {
                        // Snapshot notifications can arrive during lazy subcomposition.
                        // A synchronous scroll forces a remeasure, so wait for a frame
                        // before snapping. Fluid following already waits inside its loop.
                        if (!glide) withFrameNanos { }
                        if (!canFollow(generation) || !listState.canScrollForward) return@launch
                        if (listState.layoutInfo.totalItemsCount == 0) return@launch
                        if (position().movedUpFrom(current)) {
                            onUserScroll()
                            return@launch
                        }
                        if (glide) glideToTail(generation, density) else scrollToBottom()
                    }.join()
                }
                previous = position()
            }
    }

    private fun canFollow(generation: Long): Boolean = generation == userScrollGeneration &&
        pinned && !touching && expandingFrom == null && !listState.isScrollInProgress

    /** Re-read the actual gap each frame. More text may arrive mid-glide. Never hold
     * the list's scroll mutex across frames, so a finger can take over immediately. */
    private suspend fun glideToTail(generation: Long, density: Float) {
        var last = position()
        var frame = withFrameNanos { it }
        while (canFollow(generation) && listState.canScrollForward) {
            val now = withFrameNanos { it }
            if (!canFollow(generation) || !listState.canScrollForward) return
            val current = position()
            if (current.movedUpFrom(last)) {
                // A direct accessibility jump does not always dispatch nested scroll.
                onUserScroll()
                return
            }
            val gap = listState.layoutInfo.trailingGap()
            if (current.viewport != last.viewport || gap > 240f * density || gap <= .5f * density) {
                scrollToBottom()
                return
            }
            if (listState.scrollBy(chatFollowStep(gap, now - frame).toFloat()) <= 0f) return
            frame = now
            last = position()
        }
    }

    /** Capture when sending. A late receipt must not interrupt reading, even before touch slop. */
    fun followOnAcceptance(): suspend () -> Unit {
        val generation = userScrollGeneration
        return {
            if (generation == userScrollGeneration && !touching && !listState.isScrollInProgress) scrollToBottom()
        }
    }

    /** Only seek when the tail is offscreen. A growing last line needs just the new gap. */
    suspend fun scrollToBottom() {
        val generation = userScrollGeneration
        expandingFrom = null
        val lastIndex = listState.layoutInfo.totalItemsCount - 1
        if (lastIndex >= 0 && listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index != lastIndex) {
            listState.scrollToItem(lastIndex)
        }
        if (generation != userScrollGeneration || touching) return
        val layout = listState.layoutInfo
        val last = layout.visibleItemsInfo.lastOrNull()
        if (last != null && last.index == lastIndex) {
            val gap = last.offset + last.size + layout.afterContentPadding - layout.viewportEndOffset
            if (gap > 0) listState.scrollBy(gap.toFloat())
        }
        if (generation == userScrollGeneration && !touching) pin()
    }
}

private fun LazyListLayoutInfo.trailingGap(): Int {
    val last = visibleItemsInfo.lastOrNull() ?: return 0
    if (last.index < totalItemsCount - 1) return Int.MAX_VALUE
    return (last.offset + last.size + afterContentPadding - viewportEndOffset).coerceAtLeast(0)
}

@Composable
fun rememberChatTimelineState(): ChatTimelineState {
    val listState = rememberLazyListState()
    val following = rememberSaveable { mutableStateOf(true) }
    return remember(listState) { ChatTimelineState(listState, following) }
}
