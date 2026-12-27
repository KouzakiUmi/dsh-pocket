package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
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
    val surfaces = DshThemeTokens.surfaces
    return background(Brush.verticalGradient(listOf(surfaces.backdropTop, surfaces.backdropBottom)))
}
