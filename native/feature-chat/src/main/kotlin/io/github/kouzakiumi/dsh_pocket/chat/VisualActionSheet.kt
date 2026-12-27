package io.github.kouzakiumi.dsh_pocket.chat

import android.widget.Toast
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil

private val LocalVisualCard = compositionLocalOf<VisualReply?> { null }

// The piece owns a stationary hold even when a plot consumes down for its readout.
// The surrounding card must leave controls and nested pieces alone. Neither intercepts a drag.
@Composable
private fun Modifier.visualHold(piece: Boolean, onOpen: () -> Unit): Modifier {
    val feedback = LocalDshFeedback.current
    val open by rememberUpdatedState { feedback.emit(DshBeat.Press); onOpen() }
    return semantics { onLongClick { open(); true } }.pointerInput(piece) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = !piece)
            down.consume()
            var ended = false
            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                waitForUpOrCancellation()
                ended = true
            }
            if (!ended) {
                open()
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }
    }
}

@Composable
internal fun VisualCardActions(card: VisualReply, s: L10n, content: @Composable () -> Unit) {
    var sheet by remember(card) { mutableStateOf(false) }
    val actions = LocalVisualImageActions.current
    var snapshot by remember(card) { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    val ready = snapshot
    val layer = if (sheet || ready != null) rememberGraphicsLayer() else null
    val background = MaterialTheme.colorScheme.surface
    val capture = if (layer == null || ready == null) Modifier else {
        DisposableEffect(ready) { onDispose { ready.cancel() } }
        Modifier.drawWithContent {
            drawContent()
            if (!ready.isCompleted && size.minDimension > 0f) {
                val ratio = minOf(3f / density, 4096f / size.maxDimension)
                val pixels = IntSize(ceil(size.width * ratio).toInt(), ceil(size.height * ratio).toInt())
                layer.record(size = pixels) {
                    drawRect(background)
                    scale(ratio, pivot = Offset.Zero) { this@drawWithContent.drawContent() }
                }
                ready.complete(Unit)
            }
        }
    }
    CompositionLocalProvider(LocalVisualCard provides card) {
        Box(Modifier.fillMaxWidth().testTag("visual-card-body").visualHold(false) { sheet = true }.then(capture)) {
            content()
        }
    }
    if (sheet && layer != null) {
        val export: ((Boolean) -> Unit)? = actions?.let {
            { save ->
                it.deliver(save) {
                    val wait = CompletableDeferred<Unit>()
                    snapshot = wait
                    try {
                        checkNotNull(withTimeoutOrNull(5000) { wait.await() })
                        layer.toImageBitmap()
                    } finally {
                        snapshot = null
                    }
                }
            }
        }
        VisualActionSheet(s, card, null, null, export) { sheet = false }
    }
}

@Composable
internal fun VisualPieceActions(
    part: ReplyPart, title: String?, s: L10n, expand: (() -> Unit)?, modifier: Modifier,
    content: @Composable () -> Unit,
) {
    var sheet by remember(part, title) { mutableStateOf(false) }
    Box(modifier.testTag("visual-figure-body").visualHold(true) { sheet = true }) {
        content()
        val export = figureExport(part, title, s)
        if (sheet) VisualActionSheet(s, LocalVisualCard.current, part, expand, export) { sheet = false }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VisualActionSheet(
    s: L10n, card: VisualReply?, part: ReplyPart?, expand: (() -> Unit)?,
    export: ((Boolean) -> Unit)?, close: () -> Unit,
) {
    val context = LocalContext.current
    val summary = remember(card, part, s) { (card ?: VisualReply(null, checkNotNull(part))).summary(s) }
    val csv = remember(part, s) { part?.let { visualCsv(it, s) } }
    val labels = remember(s) { buildChatTimelineLabels(s) }
    val copied = {
        Toast.makeText(context, s.commonCopied, Toast.LENGTH_SHORT).show()
        close()
    }
    DshBottomSheet(onDismissRequest = close, modifier = Modifier.testTag("visual-actions")) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(summary, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), maxLines = 2,
                style = MaterialTheme.typography.bodyMedium, overflow = TextOverflow.Ellipsis)
            DshSheetGroup {
                if (expand != null) DshSettingsRow(s.viewFullOpen, Modifier.testTag("visual-expand"),
                    showChevron = false, onClick = { close(); expand() })
                if (export != null) {
                    DshSettingsRow(s.viewShareSaveImage, Modifier.testTag("visual-save"),
                        showChevron = false, onClick = { export(true); close() })
                    DshSettingsRow(s.viewCardShareImage, Modifier.testTag("visual-share"),
                        showChevron = false, onClick = { export(false); close() })
                }
                if (csv != null) DshSettingsRow(s.viewCardCopyData, Modifier.testTag("visual-copy-data"),
                    showChevron = false, onClick = copyAction({ csv }, labels, copied))
                if (card != null) DshSettingsRow(s.viewCardCopyText, Modifier.testTag("visual-copy-text"),
                    showChevron = false, onClick = copyAction({ summary }, labels, copied))
            }
        }
    }
}
