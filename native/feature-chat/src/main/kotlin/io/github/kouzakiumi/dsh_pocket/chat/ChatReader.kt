package io.github.kouzakiumi.dsh_pocket.chat

import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

/** A UI scope, not another connection. The source owns the login/visit check and input priority. */
class ChatReaderSource(
    val owner: Any, val running: Boolean, val waiting: String?, val agent: Boolean = false,
    val current: () -> Boolean,
)

internal val LocalChatReader = compositionLocalOf<(() -> Unit)?> { null }

private fun L10n.readerLabels(subtitle: String, quote: Boolean) = buildMap {
    put("title", nativeReaderTitle)
    put("subtitle", subtitle)
    put("start", chatOutputToStart)
    put("end", chatOutputToEnd)
    put("copy", commonCopy)
    put("copied", commonCopied)
    if (quote) put("quote", chatQuote)
    put("close", commonClose)
    put("search", nativeReaderSearch)
    put("empty", nativeReaderEmpty)
    put("clear", commonClear)
    put("failed", commonFailed)
}

@Composable
internal fun rememberOpenChatReader(
    source: ChatReaderSource?, items: List<ChatItem>, strings: L10n?, quote: ((String) -> Unit)?,
): (() -> Unit)? {
    val activity = LocalActivity.current ?: return null
    if (source == null || strings == null) return null
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val owner = source.owner
    val quoting = quote != null
    var open by remember(owner, activity, source.agent, quoting) { mutableStateOf(false) }
    val current by rememberUpdatedState(source)
    val onQuote by rememberUpdatedState(quote)
    val trigger: () -> Unit = remember(owner, activity, source.agent, quoting, strings) {
        {
            val waiting = current.waiting
            if (waiting != null) Toast.makeText(activity, waiting, Toast.LENGTH_SHORT).show()
            else if (current.current() && owner == current.owner) open = true
        }
    }
    if (!open) return trigger
    if (source.waiting != null || !source.current()) {
        SideEffect { open = false }
        return trigger
    }
    val colors = MaterialTheme.colorScheme
    val palette = remember(colors) {
        mapOf("surface" to colors.surface.toArgb(), "text" to colors.onSurface.toArgb(),
            "muted" to colors.onSurfaceVariant.toArgb(), "mine" to colors.primaryContainer.toArgb(),
            "mineText" to colors.onPrimaryContainer.toArgb(), "other" to colors.surfaceContainerHigh.toArgb())
    }
    val rows by rememberUpdatedState(items)
    // Project off the UI thread. Only the composition owns the Android window.
    // In particular, cancelling a projection on STOP must not dismiss a newer reader.
    key(owner, activity, strings, lifecycle, quoting, palette, source.agent) {
        var window by remember { mutableStateOf<ReaderWindow?>(null) }
        var dialog by remember { mutableStateOf<NativeChatReader?>(null) }
        val live = {
            open && current.owner == owner && current.waiting == null && !activity.isFinishing &&
                !activity.isDestroyed && current.current()
        }
        fun unavailable() {
            if (live()) Toast.makeText(activity, strings.nativeReaderUnavailable, Toast.LENGTH_SHORT).show()
            open = false
        }
        LaunchedEffect(Unit) {
            val projection = ChatReaderProjection(strings, source.agent)
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                snapshotFlow { rows }.conflate().collect { next ->
                    if (!live()) {
                        open = false
                        return@collect
                    }
                    val projected = withContext(Dispatchers.Default) { projection.project(next) }
                    if (live()) window = projected
                    delay(80)
                }
            }
        }
        val shown = window
        if (shown != null && shown.rows.isEmpty()) {
            SideEffect { unavailable() }
        } else if (shown != null) {
            val subtitle = shown.subtitle(source.running, strings)
            DisposableEffect(Unit) {
                val payload = NativeChatPayload(shown.rows, strings.readerLabels(subtitle, quoting), palette)
                val useQuote: ((NativeChatRow) -> Unit)? = if (!quoting) null else { row ->
                    if (live() && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        open = false
                        dialog?.dismiss()
                        onQuote?.invoke(row.text)
                    }
                }
                var attached = true
                val reader = NativeChatReader(activity, payload, useQuote)
                reader.setOnDismissListener { if (attached) open = false }
                try {
                    if (live()) {
                        reader.show()
                        dialog = reader
                    }
                } catch (_: android.view.WindowManager.BadTokenException) {
                    unavailable()
                }
                onDispose {
                    attached = false
                    reader.setOnDismissListener(null)
                    reader.dismiss()
                }
            }
            val active = dialog
            SideEffect {
                if (active?.isShowing == true && live()) active.render(shown.rows, subtitle, shown.changedFrom)
            }
        }
    }
    return trigger
}
