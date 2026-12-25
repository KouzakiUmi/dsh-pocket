package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/** Scroll state for one [ChatTimeline]. */
class ChatTimelineState internal constructor(val listState: LazyListState) {
    /** True while new content should keep the latest row at the bottom. */
    var pinned by mutableStateOf(true)
        private set

    /** Called when a user drag moves the list; never for programmatic scrolling. */
    fun onUserScroll() {
        pinned = false
    }

    /** Re-evaluates pinning after a gesture or fling settles. */
    fun refreshPinned() {
        pinned = !listState.canScrollForward
    }

    /** Moves to the true end, including a final row taller than the viewport. */
    suspend fun scrollToBottom() {
        val count = listState.layoutInfo.totalItemsCount
        if (count == 0) return
        listState.scrollToItem(count - 1)
        // A positive delta is clamped to the true end, including a final row
        // taller than the viewport and both content paddings.
        listState.scroll { scrollBy(Int.MAX_VALUE.toFloat()) }
        pinned = true
    }
}

@Composable
fun rememberChatTimelineState(): ChatTimelineState {
    val listState = rememberLazyListState()
    return remember(listState) { ChatTimelineState(listState) }
}
