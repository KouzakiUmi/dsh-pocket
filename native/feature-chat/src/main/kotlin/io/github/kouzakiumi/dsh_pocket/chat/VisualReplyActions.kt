package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap

/** A picture of a rendered node. It cannot name an external resource or select a file. */
fun interface VisualImageActions {
    fun deliver(save: Boolean, capture: suspend () -> ImageBitmap)
    fun original(save: Boolean, picture: ChatPicture) = deliver(save) { picture.bitmap }
}

val LocalVisualImageActions = compositionLocalOf<VisualImageActions?> { null }

/** Times are phone-clock epoch milliseconds. A null time withdraws the alarm with this id. */
data class VisualTimerAlarm(
    val id: String, val at: Long?, val channel: String, val title: String, val text: String, val publicText: String,
)

val LocalVisualTimerAlarm = compositionLocalOf<((VisualTimerAlarm) -> Unit)?> { null }
