package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.github.kouzakiumi.dsh_pocket.core.design.DshBeat
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsUninstalledNamed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellUndo
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

internal enum class RemovalDecision { Undo, Expired, Invalidated }

/** One confirmed operation. The timer is the only way to reach Expired. No command is stored or restored. */
internal class PluginRemovalWindow(private val owner: Any) {
    private var closed = false
    fun owns(other: Any) = owner === other

    @Synchronized
    private fun close(decision: RemovalDecision): RemovalDecision? {
        if (closed) return null
        closed = true
        return decision
    }

    fun undo() = close(RemovalDecision.Undo)
    fun invalidate() = close(RemovalDecision.Invalidated)

    suspend fun awaitExpiry(
        current: () -> Boolean,
        wait: suspend (Long) -> Unit = { delay(it) },
    ): RemovalDecision? {
        if (!current()) return invalidate()
        wait(4_000L)
        currentCoroutineContext().ensureActive()
        return if (current()) close(RemovalDecision.Expired) else invalidate()
    }
}

/** Route-level placement also covers nested market pages, independent of the confirmation dialog's anchor. */
private object RemovalNoticePosition : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ) = IntOffset(((windowSize.width - popupContentSize.width) / 2).coerceAtLeast(0),
        (windowSize.height - popupContentSize.height).coerceAtLeast(0))
}

/** Mount after confirmation. The caller rechecks the exact inventory before dispatching on expiry.
 * Leaving composition retires the plan. A new login, even if equal by value, cannot inherit it. */
@NonRestartableComposable
@Composable
internal fun PluginRemoval(
    strings: L10n,
    title: String,
    owner: Any,
    current: () -> Boolean,
    onUndo: () -> Unit,
    onExpired: () -> Unit,
    onInvalidated: () -> Unit,
) {
    val plan = remember { PluginRemovalWindow(owner) }
    var visible by remember { mutableStateOf(true) }
    val live by rememberUpdatedState(current)
    val undo by rememberUpdatedState(onUndo)
    val expired by rememberUpdatedState(onExpired)
    val invalidated by rememberUpdatedState(onInvalidated)
    val sameOwner = plan.owns(owner)
    val eligible = sameOwner && current()
    val feedback = LocalDshFeedback.current

    fun finish(decision: RemovalDecision?) {
        if (decision == null) return
        visible = false
        when (decision) {
            RemovalDecision.Undo -> undo()
            RemovalDecision.Expired -> expired()
            RemovalDecision.Invalidated -> invalidated()
        }
    }

    DisposableEffect(plan) { onDispose { plan.invalidate() } }
    if (!visible) return
    LaunchedEffect(plan, eligible) {
        if (!eligible) finish(plan.invalidate())
        else {
            feedback.emit(DshBeat.Thud)
            finish(plan.awaitExpiry(current = { sameOwner && live() }))
        }
    }
    if (!eligible) return
    Popup(RemovalNoticePosition, properties = PopupProperties(
        focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false,
    )) {
        Snackbar(
            modifier = Modifier.navigationBarsPadding().imePadding().padding(12.dp)
                .widthIn(max = 600.dp).fillMaxWidth().testTag("plugin-removal")
                .semantics { liveRegion = LiveRegionMode.Polite },
            action = {
                TextButton(onClick = { finish(plan.undo()) }, modifier = Modifier.testTag("plugin-removal-undo")) {
                    Text(strings.shellUndo, color = MaterialTheme.colorScheme.inversePrimary)
                }
            },
        ) {
            Text(strings.pluginsUninstalledNamed(title), maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}
