package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally

internal val LocalPageMotion = androidx.compose.runtime.staticCompositionLocalOf { ShellPageMotion(false, false) }

/** Flutter 2.3.25 AppMotion.push, pushFluid and _Recede. Both navigation stacks use this. */
internal class ShellPageMotion(enabled: Boolean, fluid: Boolean) {
    val duration = when {
        !enabled -> 0
        fluid -> 360
        else -> 300
    }
    private val glide = CubicBezierEasing(.32f, .72f, 0f, 1f)
    fun offset(width: Int, foreground: Boolean) = when {
        duration == 0 -> 0
        foreground -> width
        else -> -(width / 4)
    }
    fun enter(pop: Boolean) = if (duration == 0) EnterTransition.None
        else slideInHorizontally(tween(duration, easing = glide)) { offset(it, foreground = !pop) }
    fun exit(pop: Boolean) = if (duration == 0) ExitTransition.None
        else slideOutHorizontally(tween(duration, easing = glide)) { offset(it, foreground = pop) }
}
