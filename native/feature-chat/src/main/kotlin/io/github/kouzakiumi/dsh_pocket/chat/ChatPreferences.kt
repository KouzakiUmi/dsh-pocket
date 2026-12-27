package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import io.github.kouzakiumi.dsh_pocket.core.design.dshBackdrop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/** Shared by main chat, external agent and embedded transcript/composer surfaces. */
@Immutable
data class ChatPreferences(
    val hardwareEnterSends: Boolean = false,
    val textScale: Float = 1f,
    val wallpaper: Boolean = false,
    val visualReplies: Boolean = true,
    val suggestions: Boolean = true,
    val animations: Boolean = true,
    val foldCompletedTurns: Boolean = true,
) {
    init { require(textScale in 0.5f..2f) }
}

val LocalChatPreferences = compositionLocalOf { ChatPreferences() }

/** Scale text without changing layout dp, touch targets, or the system's font-scale preference. */
@Composable
internal fun ChatTextScale(content: @Composable () -> Unit) {
    val base = LocalDensity.current
    val ratio = LocalChatPreferences.current.textScale
    val scaled = remember(base, ratio) {
        if (ratio == 1f) base else Density(base.density, base.fontScale * ratio)
    }
    CompositionLocalProvider(LocalDensity provides scaled, content = content)
}

@Composable
fun Modifier.chatBackdrop(): Modifier {
    if (LocalChatPreferences.current.wallpaper) return this
    return dshBackdrop()
}

/** ChatChrome.typingOf uses the unresized window, even during IME animation. */
@Immutable
data class ChatViewport(val hideHeader: Boolean, val composerOpens: Boolean)

internal fun chatViewport(narrow: Boolean, heightDp: Int, keyboard: Boolean): ChatViewport =
    ChatViewport(hideHeader = keyboard && heightDp < 480, composerOpens = narrow && heightDp >= 480)

@Composable
fun currentChatViewport(narrow: Boolean = LocalConfiguration.current.screenWidthDp < 600): ChatViewport {
    val height = LocalConfiguration.current.screenHeightDp
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    return remember(narrow, height, ime, density) {
        derivedStateOf { chatViewport(narrow, height, ime.getBottom(density) > 0) }
    }.value
}
