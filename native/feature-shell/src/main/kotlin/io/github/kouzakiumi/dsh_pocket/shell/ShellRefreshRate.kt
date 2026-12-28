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
        val request = DisplayRequest(view, window, mode)
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            request.update(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED), focused)
        }
        val tree = view.viewTreeObserver
        tree.addOnWindowFocusChangeListener(focus)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> request.update(true, view.hasWindowFocus())
                Lifecycle.Event.ON_PAUSE -> request.update(false, view.hasWindowFocus())
                Lifecycle.Event.ON_STOP -> request.detach()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (tree.isAlive) tree.removeOnWindowFocusChangeListener(focus)
            request.detach()
        }
    }
}

/** Only consecutive motion frames extend an automatic request. A blinking cursor is not motion. */
internal class ShellMotionFrames {
    private var previous: Long? = null
    private var gaps = 0
    var active = false
        private set

    fun update(resumed: Boolean, focused: Boolean): Boolean {
        val next = resumed && focused
        if (active == next) return false
        active = next
        previous = null
        gaps = 0
        return true
    }

    fun draw(now: Long): Boolean {
        if (!active) return false
        val last = previous
        previous = now
        gaps = if (last != null && now - last in 0L..45L) minOf(gaps + 1, 2) else 0
        return gaps == 2
    }

    // Check the actual decor again at the write, even if the focus notification is still queued.
    fun canChangeWindow(attached: Boolean, focused: Boolean) = active && attached && focused

    companion object { const val IDLE_MS = 700L }
}

private class DisplayRequest(private val view: View, private val window: Window, private val mode: RefreshMode) :
    ViewTreeObserver.OnDrawListener {
    private val frames = ShellMotionFrames()
    private var requested = false
    private var observer: ViewTreeObserver? = null
    private fun interactive() = frames.canChangeWindow(view.isAttachedToWindow, view.hasWindowFocus())
    private val release = Runnable {
        if (!interactive()) return@Runnable
        requested = false
        vote(0)
    }
    private val apply = Runnable {
        if (!interactive() || !requested) return@Runnable
        val display = view.display ?: return@Runnable
        runCatching { bestDisplayMode(display.mode.record(), display.supportedModes.map { it.record() }) }
            .onSuccess(::vote)
    }

    fun update(resumed: Boolean, focused: Boolean) {
        if (!frames.update(resumed, focused)) return
        // The launcher can take focus well before onPause. Cancel both pending writes
        // without touching LayoutParams while the system is moving the live window.
        if (!frames.active) {
            observer?.takeIf { it.isAlive }?.removeOnDrawListener(this)
            observer = null
            view.removeCallbacks(apply)
            view.removeCallbacks(release)
            return
        }
        when (mode) {
            RefreshMode.Max -> { requested = true; view.post(apply) }
            RefreshMode.Auto -> {
                observer = view.viewTreeObserver.also { it.addOnDrawListener(this) }
                // A lost focus event may have cancelled the very first post(apply).
                requested = window.attributes.preferredDisplayModeId != 0
                if (requested) view.postDelayed(release, ShellMotionFrames.IDLE_MS)
            }
            RefreshMode.System -> vote(0)
        }
    }

    override fun onDraw() {
        if (frames.draw(SystemClock.uptimeMillis())) {
            if (!requested) {
                requested = true
                view.post(apply)
            }
            view.removeCallbacks(release)
            view.postDelayed(release, ShellMotionFrames.IDLE_MS)
        }
    }

    private fun vote(id: Int) {
        if (!interactive()) return
        val params = window.attributes
        if (params.preferredDisplayModeId == id) return
        runCatching { window.attributes = params.apply { preferredDisplayModeId = id } }
    }

    fun detach() {
        update(false, false)
        requested = false
        // Stopping can still overlap a launcher transition. Do not relayout the outgoing
        // window. On the next focused resume System clears the old vote, Auto times it
        // out after idle and Max re-evaluates the current display. Destruction drops it.
    }
}
