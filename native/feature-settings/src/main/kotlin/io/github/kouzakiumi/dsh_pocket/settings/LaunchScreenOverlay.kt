package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.accessSkip
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*

private val launched = AtomicBoolean()
internal var launchVisible by mutableStateOf(false)
    private set

/** The shell draws and loads normally. A late or broken custom screen never holds the system splash. */
@Composable
fun LaunchScreenOverlay(strings: L10n, reducedMotion: Boolean = false, lightweight: Boolean = false) {
    val context = LocalContext.current
    var active by remember { mutableStateOf(false) }
    var item by remember { mutableStateOf<WallpaperMedia?>(null) }
    var ready by remember { mutableStateOf(false) }
    fun dismiss() {
        item = null
        launchVisible = false
    }
    LifecycleResumeEffect(Unit) {
        active = true
        onPauseOrDispose {
            active = false
            dismiss()
        }
    }
    LaunchedEffect(active) {
        if (!active || !launched.compareAndSet(false, true)) return@LaunchedEffect
        val media = withTimeoutOrNull(300) {
            withContext(Dispatchers.IO) {
                runCatching { WallpaperFiles(context, MediaSlot.Launch).load() }.getOrNull()
            }
        }
        if (active && media?.on == true) {
            launchVisible = true
            item = media
        }
    }
    val media = item ?: return
    BackHandler { dismiss() }
    LaunchedEffect(ready, media, reducedMotion, lightweight) {
        delay(when {
            !ready -> 1500L
            reducedMotion || lightweight -> 350L
            media.video -> (media.durationMs ?: 5000L).coerceIn(1L, 120_000L) + 2000L
            media.animated -> 12_000L
            else -> 750L
        })
        dismiss()
    }
    Box(Modifier.fillMaxSize().testTag("launch-overlay").clickable(onClickLabel = strings.accessSkip) { dismiss() }) {
        var appeared by remember { mutableStateOf(reducedMotion || lightweight) }
        LaunchedEffect(media) { appeared = true }
        val fade by animateFloatAsState(if (appeared) 1f else 0f, tween(durationMillis = 280), label = "launchOverlayFade")
        Box(Modifier.fillMaxSize().alpha(if (reducedMotion || lightweight) 1f else fade)) {
            WallpaperSurface(media, reducedMotion, lightweight,
                onReady = { ready = true }, onEnd = ::dismiss, onFailure = ::dismiss)
        }
        FilledTonalButton(onClick = ::dismiss, modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp)) {
            Text(strings.accessSkip)
        }
    }
}
