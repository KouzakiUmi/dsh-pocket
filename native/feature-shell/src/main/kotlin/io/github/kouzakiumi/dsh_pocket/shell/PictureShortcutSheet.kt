package io.github.kouzakiumi.dsh_pocket.shell

import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal object LauncherMask : Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val drawable = AdaptiveIconDrawable(ColorDrawable(), ColorDrawable())
        drawable.setBounds(0, 0, size.width.roundToInt(), size.height.roundToInt())
        return Outline.Generic(drawable.iconMask.asComposePath())
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PictureShortcutSheet(s: L10n, host: PictureShortcutHost, dismiss: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("DSH Pocket") }
    var picture by remember { mutableStateOf<ShortcutPicture?>(null) }
    var crop by remember { mutableStateOf(PictureCrop.centered(1, 1)) }
    var busy by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf(false) }
    val receipt = remember(app) { PicturePinReceipt(app) }
    DisposableEffect(receipt) { onDispose { receipt.clear() } }
    fun notice(text: String) = Toast.makeText(app, text, Toast.LENGTH_LONG).show()
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        scope.launch {
            try {
                if (uri == null) return@launch
                val next = withContext(Dispatchers.IO) { readShortcutPicture(app, uri) }
                if (next == null) notice(s.launchUnreadable) else {
                    receipt.clear()
                    picture = next
                    crop = PictureCrop.centered(next.image.width, next.image.height)
                    asked = false
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                notice(s.launchUnreadable)
            } catch (_: OutOfMemoryError) {
                notice(s.launchUnreadable)
            } finally {
                busy = false
            }
        }
    }
    fun pick() {
        if (busy) return
        busy = true
        try {
            picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
        } catch (_: Exception) {
            busy = false
            notice(s.launchUnavailable)
        }
    }
    fun add() {
        val source = picture ?: return
        if (busy) return
        busy = true
        asked = false
        val selected = crop
        val label = name
        scope.launch {
            try {
                val bitmap = withContext(Dispatchers.Default) { selected.adaptiveBitmap(source) }
                val sender = receipt.begin { dismiss(); notice(s.iconShortcutAdded) }
                when (host.pinPicture(label, bitmap, sender.intentSender)) {
                    PicturePinResult.Asked -> asked = true
                    PicturePinResult.Unsupported -> notice(s.iconShortcutUnsupported)
                    PicturePinResult.Failed -> notice(s.iconShortcutFailed)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                notice(s.iconShortcutFailed)
            } catch (_: OutOfMemoryError) {
                notice(s.iconShortcutFailed)
            } finally {
                if (!asked) receipt.clear()
                busy = false
            }
        }
    }

    DshBottomSheet(onDismissRequest = dismiss, title = s.iconShortcutRow,
        closeContentDescription = s.commonClose, showDragHandle = false) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
            .padding(horizontal = DshSheetGutter, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val source = picture
            val note = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.testTag("shortcut-well").sizeIn(maxWidth = 216.dp).fillMaxWidth().aspectRatio(1f)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, LauncherMask)
                .clip(LauncherMask).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center) {
                if (source == null) {
                    if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    else TextButton(::pick, Modifier.testTag("shortcut-pick")) {
                        DshGlyph(0xe01d, size = 20, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(6.dp))
                        Text(s.iconShortcutPick)
                    }
                } else Canvas(Modifier.fillMaxSize().pointerInput(source, busy) {
                    if (!busy) detectTransformGestures { focus, pan, zoom, _ ->
                        val side = size.width.toFloat().coerceAtLeast(1f)
                        crop = crop.move(source.image.width, source.image.height, zoom,
                            pan.x / side, pan.y / side, focus.x / side, focus.y / side)
                    }
                }) {
                    crop.draw(drawContext.canvas.nativeCanvas, source, size.width, adaptive = false)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                if (source != null) {
                    Text(s.iconShortcutHint, Modifier.weight(1f, fill = false), style = note)
                    TextButton(::pick, Modifier.testTag("shortcut-change"), enabled = !busy) { Text(s.iconShortcutChange) }
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(name, { if (it.codePointCount(0, it.length) <= 24) name = it },
                Modifier.fillMaxWidth().testTag("shortcut-name"), singleLine = true, enabled = !busy,
                label = { Text(s.iconShortcutName) })
            Spacer(Modifier.height(12.dp))
            Text(s.iconShortcutNote, Modifier.fillMaxWidth(), style = note)
            if (asked) {
                Spacer(Modifier.height(16.dp))
                Text(s.iconShortcutConfirm, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(s.iconShortcutNoDialog, Modifier.weight(1f), style = note)
                    TextButton({
                        val access = (app as? StandaloneChatHost)?.setupAccess
                        val opened = context.accessDestinations(AccessItem.popup, access)
                            .any { runCatching { context.startActivity(it) }.isSuccess }
                        if (!opened) notice(s.commonFailedTryAgain)
                    }, Modifier.testTag("shortcut-settings")) { Text(s.iconShortcutSettings) }
                }
            }
        }
        Button(::add, Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter)
            .padding(top = 12.dp).heightIn(min = 48.dp).testTag("shortcut-add"),
            enabled = picture != null && !busy) { Text(s.iconShortcutAdd) }
    }
}
