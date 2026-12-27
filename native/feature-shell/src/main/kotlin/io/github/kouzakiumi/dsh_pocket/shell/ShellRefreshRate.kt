package io.github.kouzakiumi.dsh_pocket.shell

import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

internal data class ShellDisplayMode(val id: Int, val width: Int, val height: Int, val hz: Float)

internal fun bestDisplayMode(current: ShellDisplayMode, modes: List<ShellDisplayMode>): Int {
    val compatible = modes.filter {
        it.width == current.width && it.height == current.height && it.hz.isFinite() && it.hz > 0f
    }
    // A single-rate panel cannot be accelerated. Rewriting LayoutParams still forces a window update.
    val best = compatible.maxByOrNull { it.hz } ?: return 0
    return if (compatible.any { it.hz < best.hz }) best.id else 0
}

private fun android.view.Display.Mode.record() = ShellDisplayMode(modeId, physicalWidth, physicalHeight, refreshRate)

/** Auto reacts to consecutive draws without requesting any new frames just to detect activity. */
@Composable
internal fun ShellRefreshRate(mode: RefreshMode) {
    val view = LocalView.current
    val window = view.context.findComponentActivity()?.window ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(view, window, mode, lifecycle) {
        val request = DisplayRequest(view, window)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> request.attach(mode)
                // Android can still be animating the live window into Recents. Do not
                // relayout it mid-gesture. A cancelled swipe resumes without an idle vote.
                Lifecycle.Event.ON_PAUSE -> request.pause()
                Lifecycle.Event.ON_STOP -> request.detach()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            request.detach()
        }
    }
}

private class DisplayRequest(private val view: View, private val window: Window) : ViewTreeObserver.OnDrawListener {
    private var lastDraw = 0L
    private var requested = false
    private var observer: ViewTreeObserver? = null
    private val release = Runnable {
        requested = false
        lastDraw = 0L
        vote(0)
    }
    private val apply = Runnable {
        if (!view.isAttachedToWindow || !requested) return@Runnable
        val display = view.display ?: return@Runnable
        runCatching { bestDisplayMode(display.mode.record(), display.supportedModes.map { it.record() }) }
            .onSuccess(::vote)
    }

    fun attach(mode: RefreshMode) {
        when (mode) {
            RefreshMode.Max -> { requested = true; view.post(apply) }
            RefreshMode.Auto -> {
                observer = view.viewTreeObserver.also { it.addOnDrawListener(this) }
                if (requested) view.postDelayed(release, 350L)
            }
            RefreshMode.System -> vote(0)
        }
    }

    override fun onDraw() {
        val now = SystemClock.uptimeMillis()
        if (requested || (lastDraw != 0L && now - lastDraw <= 100L)) {
            if (!requested) {
                requested = true
                view.post(apply)
            }
            view.removeCallbacks(release)
            view.postDelayed(release, 350L)
        }
        lastDraw = now
    }

    private fun vote(id: Int) {
        val params = window.attributes
        if (params.preferredDisplayModeId == id) return
        runCatching { window.attributes = params.apply { preferredDisplayModeId = id } }
    }

    fun pause() {
        observer?.takeIf { it.isAlive }?.removeOnDrawListener(this)
        observer = null
        view.removeCallbacks(apply)
        view.removeCallbacks(release)
        lastDraw = 0L
    }

    fun detach() {
        pause()
        release.run()
    }
}
