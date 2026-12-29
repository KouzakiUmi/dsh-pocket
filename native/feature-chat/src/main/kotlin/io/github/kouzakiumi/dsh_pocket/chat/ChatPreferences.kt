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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens

enum class ChatTableTint(val pref: String) { Follow("follow"), Fill("fill"), None("none") }

@Immutable
data class TableTintFills(val header: Color, val stripe: Color)

internal fun ChatTableTint.fills(header: Color, ink: Color, dark: Boolean, wallpaper: Boolean) = TableTintFills(
    when {
        this == ChatTableTint.None -> Color.Transparent
        wallpaper -> ink.copy(alpha = if (dark) .10f else .08f)
        else -> header
    },
    if (this == ChatTableTint.Fill) ink.copy(alpha = if (dark) .06f else .05f) else Color.Transparent,
)

@Composable
fun ChatTableTint.tableFills(): TableTintFills = fills(DshThemeTokens.colors.codeWellHeader,
    MaterialTheme.colorScheme.onSurface, DshThemeTokens.isDark,
    LocalChatPreferences.current.wallpaper || DshThemeTokens.surfaces.hasWallpaper)

@Immutable
data class ChatMotion(
    val fluid: Boolean = false,
    val progressiveBlur: Boolean = false,
    val textShimmer: Boolean = false,
    val textScramble: Boolean = false,
    val dynamicToolbar: Boolean = false,
)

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
    val tableTint: ChatTableTint = ChatTableTint.Follow,
    val motion: ChatMotion = ChatMotion(),
) {
    init { require(textScale in 0.5f..2f) }
}

val LocalChatPreferences = compositionLocalOf { ChatPreferences() }

/** Compose's window recomposer observes Android's animator duration scale while this
 * screen is visible. Accessibility and system power policy can suppress all extra motion. */
@Composable
fun systemMotionAllowed(): Boolean {
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    return scale > 0f && android.animation.ValueAnimator.areAnimatorsEnabled()
}

@Composable
fun currentChatMotion(): ChatMotion {
    val prefs = LocalChatPreferences.current
    return if (prefs.animations && systemMotionAllowed()) prefs.motion else ChatMotion()
}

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
    if (LocalChatPreferences.current.wallpaper || DshThemeTokens.surfaces.hasWallpaper) return this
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
