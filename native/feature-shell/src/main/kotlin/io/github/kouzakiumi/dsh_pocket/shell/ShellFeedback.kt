package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.core.design.DshBeat
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback

@Composable
internal fun ShellFeedback(model: ShellModel, content: @Composable () -> Unit) {
    val config by model.configuration.collectAsStateWithLifecycle()
    val prefs = config?.getOrNull()?.options?.feedback
    val context = LocalContext.current.applicationContext
    val platform = LocalHapticFeedback.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val feedback = remember(lifecycle, platform, context) {
        AndroidFeedback(context) { beat ->
            platform.performHapticFeedback(when (beat) {
                DshBeat.Press, DshBeat.Thud, DshBeat.Error -> HapticFeedbackType.LongPress
                else -> HapticFeedbackType.TextHandleMove
            })
        }.apply { preferences = FeedbackPreferences(false, false, false) }
    }
    val haptics = remember(feedback) {
        object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                feedback.emit(if (hapticFeedbackType == HapticFeedbackType.LongPress) DshBeat.Press else DshBeat.Tick)
            }
        }
    }
    DisposableEffect(lifecycle, feedback) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> feedback.resume()
                Lifecycle.Event.ON_PAUSE -> feedback.pause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            feedback.close()
        }
    }
    var loaded by remember(feedback) { mutableStateOf(false) }
    LaunchedEffect(feedback, prefs) {
        if (prefs != null) {
            val previous = feedback.preferences
            feedback.preferences = prefs
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                feedback.resume()
                if (loaded && !previous.haptics && prefs.haptics) feedback.emit(DshBeat.On, sound = false)
                if (loaded && !previous.sounds && prefs.sounds) feedback.emit(DshBeat.On, haptic = false)
            }
            loaded = true
        }
    }
    CompositionLocalProvider(LocalDshFeedback provides feedback, LocalHapticFeedback provides haptics, content = content)
}
