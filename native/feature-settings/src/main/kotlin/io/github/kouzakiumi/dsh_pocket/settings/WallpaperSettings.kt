package io.github.kouzakiumi.dsh_pocket.settings

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.*
import kotlin.math.roundToInt

internal fun launchMediaSize(bytes: Long): String {
    if (bytes < 1024 * 1024) return "${(bytes + 1023L) / 1024L} KB"
    val mb = bytes / (1024.0 * 1024)
    return if (mb >= 10) "${mb.roundToInt()} MB" else "%.1f MB".format(java.util.Locale.ROOT, mb)
}

@Composable
fun WallpaperSettings(
    strings: L10n,
    initialPage: String? = null,
    reducedMotion: Boolean = false,
    lightweight: Boolean = false,
    onBack: () -> Unit,
) {
    val slot = if (initialPage == "launch-screen") MediaSlot.Launch else MediaSlot.Wallpaper
    key(slot) {
        val page = strings.mediaSettings(slot, reducedMotion, lightweight, onBack)
        page()
    }
}

/** Inline controls embedded inside Appearance's launch-screen / wallpaper sections (no scaffold or nested cards). */
@Composable
fun WallpaperInlineSection(
    strings: L10n,
    initialPage: String,
    reducedMotion: Boolean = false,
    lightweight: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val rows = rememberWallpaperRows(strings, initialPage, reducedMotion, lightweight, modifier)
    rows()
}

/** Keep the file owner, picker and dialogs in the page. Only thumbnails and controls enter the lazy item. */
@Composable
fun rememberWallpaperRows(
    strings: L10n,
    initialPage: String,
    reducedMotion: Boolean = false,
    lightweight: Boolean = false,
    modifier: Modifier = Modifier,
): @Composable () -> Unit {
    val slot = if (initialPage == "launch-screen") MediaSlot.Launch else MediaSlot.Wallpaper
    return key(slot) {
        strings.mediaSettings(slot, reducedMotion, lightweight, onBack = {}, embedded = true, modifier = modifier)
    }
}

private val LaunchMistTop = Color(0xFFEBF1FE)
private val LaunchMistBottom = Color(0xFFF6F7FC)
private val LaunchNightTop = Color(0xFF1D222C)
private val LaunchNightBottom = Color(0xFF1B1C23)

internal fun wallpaperPreviewStatus(strings: L10n, item: WallpaperMedia?, reducedMotion: Boolean, lightweight: Boolean): String =
    when {
        reducedMotion -> strings.wallpaperPreviewReducedMotion
        lightweight -> strings.wallpaperPreviewLightweight
        item != null && (item.video || item.animated) && !item.play -> strings.wallpaperPreviewPaused
        else -> strings.wallpaperPreview
    }

@Composable
private fun LaunchDefaultBrandScreen(modifier: Modifier = Modifier, markTag: String = "launch-preview-default") {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val top = if (dark) LaunchNightTop else LaunchMistTop
    val bottom = if (dark) LaunchNightBottom else LaunchMistBottom
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(durationMillis = 450), label = "launchBrandAlpha")
    Box(
        modifier = modifier.background(Brush.verticalGradient(listOf(top, bottom))),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = "file:///android_asset/pocket/umi.png",
            contentDescription = null,
            modifier = Modifier.fillMaxWidth(0.44f).aspectRatio(1f).alpha(alpha).testTag(markTag),
        )
    }
}

private enum class WallpaperPreviewMode { Default, Custom, Frame }

@Composable
private fun L10n.mediaSettings(
    slot: MediaSlot, reducedMotion: Boolean, lightweight: Boolean, onBack: () -> Unit,
    embedded: Boolean = false, modifier: Modifier = Modifier,
): @Composable () -> Unit {
    val strings = this
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val files = remember(context) { WallpaperFiles(context, slot) }
    val launch = slot == MediaSlot.Launch
    val unreadable = if (launch) launchUnreadable else wallpaperUnreadable
    var original by remember { mutableStateOf<WallpaperMedia?>(null) }
    var draft by remember { mutableStateOf<WallpaperMedia?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var broken by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<WallpaperPreviewMode?>(null) }
    LaunchedEffect(files) {
        try {
            val loaded = withContext(Dispatchers.IO) { runCatching { files.load() } }
            original = loaded.getOrNull()
            draft = original
            broken = loaded.isFailure
            if (broken) error = unreadable
            busy = false
            awaitCancellation()
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { files.discard() }
        }
    }
    val saveMutex = remember(files) { kotlinx.coroutines.sync.Mutex() }
    var saveError by remember { mutableStateOf(false) }
    suspend fun persist(next: WallpaperMedia?, leaveOnDone: Boolean) {
        saveMutex.lock()
        try {
            val before = original
            val changed = withContext(Dispatchers.IO) {
                files.save(before, next)
                next?.file?.takeIf { it != before?.file }?.length()
            }
            original = next
            draft = next
            broken = false
            saveError = false
            if (changed != null) {
                val message = when {
                    !launch -> wallpaperChanged
                    changed <= 0 -> launchChanged
                    else -> launchChangedSize(launchMediaSize(changed))
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
            if (leaveOnDone) onBack()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            draft = original
            saveError = true
            error = commonSaveFailedRetry
        } finally {
            saveMutex.unlock()
        }
    }
    fun applyChange(next: WallpaperMedia) {
        if (busy) return
        draft = next
        saving = true
        error = null
        scope.launch {
            try { persist(next, leaveOnDone = false) }
            finally { saving = false }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        busy = true
        error = null
        val previous = draft
        scope.launch {
            try {
                val staged = withContext(Dispatchers.IO) { files.stage(uri, previous, coroutineContext.job) }
                draft = staged
                persist(staged, leaveOnDone = false)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (limit: MediaLimit) {
                error = when {
                    limit.picture -> if (launch) launchTooLarge else wallpaperTooLarge
                    else -> if (launch) launchOverLimit else wallpaperOverLimit
                }
            } catch (_: UnsupportedOperationException) {
                error = if (launch) launchUnsupported else wallpaperUnsupportedMedia
            } catch (_: Exception) {
                error = unreadable
            } finally { busy = false }
        }
    }
    fun save() {
        if (busy) return
        val next = draft
        saving = true
        busy = true
        scope.launch {
            try { persist(next, leaveOnDone = broken && next == null) }
            finally { saving = false; busy = false }
        }
    }
    fun back() {
        when {
            preview != null -> preview = null
            !saving -> onBack()
        }
    }
    BackHandler(enabled = !embedded || preview != null) { back() }
    val current = draft
    // Keep the standalone scaffold and the inline rows at their exact scroll positions.
    // A preview is read-only. Only a changed, confirmed crop should persist another draft.
    preview?.let { mode ->
        Dialog(onDismissRequest = { preview = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            (LocalView.current.parent as? DialogWindowProvider)?.window?.let { ThemeWindowBars(it) }
            if (mode != WallpaperPreviewMode.Default && current != null) {
                WallpaperPreview(strings, current, mode == WallpaperPreviewMode.Frame, reducedMotion, lightweight,
                    onCancel = { preview = null },
                    onDone = { updated ->
                        preview = null
                        if (mode == WallpaperPreviewMode.Frame && updated != current) applyChange(updated)
                    }, onFailure = { preview = null; error = unreadable })
            } else Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("media-preview-full")) {
                if (launch) {
                    LaunchDefaultBrandScreen(Modifier.fillMaxSize())
                } else {
                    Box(Modifier.fillMaxSize().dshBackdrop())
                    WallpaperSampleChat(strings, wallpaperPreviewStatus(strings, null, reducedMotion, lightweight))
                }
                Surface(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(12.dp),
                    shape = MaterialTheme.shapes.extraLarge, tonalElevation = 5.dp) {
                    TextButton(onClick = { preview = null }, modifier = Modifier.testTag("media-preview-done")) {
                        Text(commonDone)
                    }
                }
            }
        }
    }
    val ratio = LocalConfiguration.current.let { it.screenWidthDp.toFloat() / it.screenHeightDp.coerceAtLeast(1) }
    val choiceRows: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.Top,
        ) {
            val usingCustom = current != null && current.on
            MediaPhoneCard(
                label = if (launch) launchDefault else wallpaperDefault,
                selected = !usingCustom,
                ratio = ratio,
                enabled = !busy && !saving,
                modifier = Modifier.weight(1f).testTag("media-choice-default"),
                onClick = { if (current != null && current.on) applyChange(current.copy(on = false)) },
            ) {
                if (launch) {
                    LaunchDefaultBrandScreen(Modifier.fillMaxSize())
                } else {
                    Box(Modifier.fillMaxSize().dshBackdrop()) {
                        MediaChatSketch()
                    }
                }
            }
            MediaPhoneCard(
                label = if (launch) launchCustom else wallpaperCustom,
                selected = usingCustom,
                ratio = ratio,
                enabled = !busy && !saving,
                modifier = Modifier.weight(1f).testTag("media-choice-custom"),
                onClick = {
                    when {
                        current != null -> if (!current.on) applyChange(current.copy(on = true))
                        else -> try {
                            picker.launch(arrayOf("image/jpeg", "image/png", "image/gif", "image/webp", "video/mp4", "video/webm"))
                        } catch (_: RuntimeException) {
                            error = if (launch) launchUnavailable else wallpaperUnavailable
                        }
                    }
                },
            ) {
                if (current != null) {
                    WallpaperSurface(current, reducedMotion = true, lightweight = lightweight, muted = true,
                        onFailure = { error = unreadable })
                    MediaChatSketch()
                } else {
                    Box(
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        DshGlyph(
                            0xe030,
                            size = 26,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        DshSettingsRow(if (launch) launchPreview else wallpaperPreview,
            modifier = Modifier.testTag("media-preview"), enabled = !busy,
            onClick = {
                preview = if (current?.on == true) WallpaperPreviewMode.Custom else WallpaperPreviewMode.Default
            })
        if (current != null && current.on && !current.center) {
            DshSettingsRow(if (launch) launchFrame else wallpaperFrame, Modifier.testTag("media-frame"),
                subtitle = wallpaperEditorHint, enabled = !busy, onClick = { preview = WallpaperPreviewMode.Frame })
        }
        DshSettingsRow(if (launch) launchReplace else wallpaperReplaceMedia, Modifier.testTag("media-pick"),
            enabled = !busy && !saving, onClick = {
                try {
                    picker.launch(arrayOf("image/jpeg", "image/png", "image/gif", "image/webp", "video/mp4", "video/webm"))
                } catch (_: RuntimeException) {
                    error = if (launch) launchUnavailable else wallpaperUnavailable
                }
            })
    }
    val fitRows: @Composable () -> Unit = {
        val c = current
        if (c != null && c.on) {
            MediaOption(launchFitFill, !c.center, !busy && !saving) { applyChange(c.copy(center = false)) }
            MediaOption(launchFitCenter, c.center, !busy && !saving) { applyChange(c.copy(center = true)) }
            if (c.audio) DshSettingsSwitchRow(launchSound, c.sound,
                { applyChange(c.copy(sound = it)) }, subtitle = launchSoundHint, enabled = !busy && !saving)
        }
    }
    val backgroundRows: @Composable () -> Unit = {
        val c = current
        if (c != null && c.on) {
            listOf("auto" to launchBackdropAuto, "edge" to launchBackdropEdge,
                "white" to launchBackdropWhite, "black" to launchBackdropBlack).forEach { (id, label) ->
                MediaOption(label, c.backdrop == id, !busy && !saving && (id != "edge" || c.edge != null)) {
                    applyChange(c.copy(backdrop = id))
                }
            }
        }
    }
    val wallpaperLookRows: @Composable () -> Unit = {
        val c = current
        if (c != null && c.on) {
            if (Build.VERSION.SDK_INT >= 31) MediaSlider(wallpaperBlur, c.blur, !busy && !lightweight,
                update = { draft = c.copy(blur = it) },
                finish = { draft?.let(::applyChange) })
            MediaSlider(wallpaperLighten, c.lighten, !busy,
                update = { draft = c.copy(lighten = it) },
                finish = { draft?.let(::applyChange) })
            MediaSlider(wallpaperDim, c.dim, !busy,
                update = { draft = c.copy(dim = it) },
                finish = { draft?.let(::applyChange) })
            DshSettingsSwitchRow(wallpaperGuard, c.guard, { applyChange(c.copy(guard = it)) },
                subtitle = wallpaperGuardHint, enabled = !busy && !saving)
            if (c.video || c.animated) {
                DshSettingsSwitchRow(if (c.video) wallpaperPlayVideo else wallpaperPlay, c.play,
                    { applyChange(c.copy(play = it)) }, enabled = !busy && !saving,
                    subtitle = if (c.video) wallpaperPlayVideoHint else wallpaperPlayHint)
            }
            if (c.audio) MediaSlider(wallpaperVolume, c.volume, !busy && c.play,
                update = { draft = c.copy(volume = it) },
                finish = { draft?.let(::applyChange) })
        }
    }
    if (embedded) return {
        Column(modifier.fillMaxWidth().testTag(if (launch) "appearance-launch-inline" else "appearance-wallpaper-inline")) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { message -> Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
            choiceRows()
            if (current != null && current.on) {
                DshSettingsDivider()
                if (launch) {
                    fitRows()
                    DshSettingsDivider()
                    backgroundRows()
                } else {
                    wallpaperLookRows()
                }
            }
        }
    }
    return {
        DshSettingsScaffold(if (launch) launchScreenTitle else wallpaperTitle,
            Modifier.testTag(if (launch) "launch-screen" else "wallpaper"), ::back, commonBack,
            actions = {
                if ((broken && current == null) || saveError) {
                    TextButton(onClick = ::save, enabled = !busy, modifier = Modifier.testTag("media-save")) {
                        Text(if (broken && current == null) shellRestoreDefaults else commonRetry)
                    }
                }
            },
        ) {
            if (busy) item("progress") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            error?.let { message ->
                item("error") { DshSettingsSection { DshSettingsRow(message, danger = true) } }
            }
            item("choice") {
                DshSettingsSection(footer = if (launch) launchFooter else wallpaperFooterMedia) {
                    choiceRows()
                }
            }
            if (current != null && current.on) item("look") {
                if (launch) {
                    DshSettingsSection(title = launchFit) { fitRows() }
                    DshSettingsSection(title = launchBackground) { backgroundRows() }
                } else {
                    DshSettingsSection { wallpaperLookRows() }
                }
            }
        }
    }
}

@Composable
private fun MediaPhoneCard(
    label: String,
    selected: Boolean,
    ratio: Float,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    preview: @Composable BoxScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .semantics { this.selected = selected }
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .heightIn(max = 172.dp)
                .widthIn(max = 112.dp)
                .aspectRatio(ratio.coerceIn(0.42f, 0.72f))
                .clip(shape)
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) scheme.primary else scheme.outlineVariant,
                    shape = shape,
                ),
            content = preview,
        )
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) scheme.primary else scheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MediaChatSketch() {
    val surfaces = DshThemeTokens.surfaces
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().padding(8.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            Modifier.fillMaxWidth(0.55f).height(8.dp)
                .background(surfaces.chrome.effectiveFill(false), CircleShape),
        )
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(
                Modifier.align(Alignment.End).fillMaxWidth(0.68f).height(11.dp)
                    .background(surfaces.userBubble, RoundedCornerShape(6.dp)),
            )
            Box(
                Modifier.fillMaxWidth(0.84f).height(6.dp)
                    .background(scheme.onSurface.copy(alpha = 0.28f), CircleShape),
            )
            Box(
                Modifier.fillMaxWidth(0.62f).height(6.dp)
                    .background(scheme.onSurface.copy(alpha = 0.18f), CircleShape),
            )
        }
        Box(
            Modifier.fillMaxWidth().height(12.dp)
                .background(surfaces.chrome.effectiveFill(false), CircleShape),
        )
    }
}

@Composable
private fun MediaOption(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    DshSettingsRow(label, enabled = enabled, onClick = onClick,
        trailing = { RadioButton(selected, onClick = null, enabled = enabled) })
}

@Composable
private fun MediaSlider(
    label: String, value: Float, enabled: Boolean, update: (Float) -> Unit, finish: () -> Unit,
) {
    DshSettingsRow(label, value = "${(value * 100).roundToInt()}%", enabled = enabled)
    val scheme = MaterialTheme.colorScheme
    Slider(
        value = value,
        onValueChange = { v -> update(((v * 20f).roundToInt() / 20f).coerceIn(0f, 1f)) },
        modifier = Modifier.padding(horizontal = 16.dp),
        enabled = enabled,
        valueRange = 0f..1f,
        steps = 19,
        onValueChangeFinished = finish,
        colors = SliderDefaults.colors(
            activeTrackColor = scheme.onSurfaceVariant,
            inactiveTrackColor = scheme.onSurface.copy(alpha = 0.1f),
            thumbColor = scheme.onSurfaceVariant,
        ),
    )
}

@Composable
private fun WallpaperSampleChat(strings: L10n, status: String) {
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 86.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            Modifier.fillMaxWidth(),
            shape = CircleShape,
            color = surfaces.chrome.effectiveFill(surfaces.blurEnabled),
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(strings.wallpaperSampleTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(status, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.weight(1f))
        Surface(
            Modifier.align(Alignment.End),
            shape = style.bubbleShape(),
            color = surfaces.userBubble,
            contentColor = surfaces.onUserBubble,
        ) {
            Text(strings.wallpaperSampleQuestion, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyLarge)
        }
        Surface(
            Modifier.fillMaxWidth(),
            shape = style.groupShape(),
            color = surfaces.card.effectiveFill(surfaces.blurEnabled),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DshGlyph(0xe0b4, size = 15, color = scheme.primary)
                    Text(strings.wallpaperSampleTool, style = MaterialTheme.typography.labelMedium, color = scheme.primary)
                }
                Text(strings.wallpaperSampleAnswer, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
                Text(strings.wallpaperSampleNote, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                Text(strings.wallpaperSampleStatus, style = MaterialTheme.typography.labelSmall, color = DshThemeTokens.colors.textTertiary)
            }
        }
        Surface(
            Modifier.fillMaxWidth(),
            shape = CircleShape,
            color = surfaces.pill.effectiveFill(surfaces.blurEnabled),
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(strings.chatComposerHint, style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                Box(Modifier.size(24.dp).background(scheme.primary, CircleShape))
            }
        }
    }
}

@Composable
private fun WallpaperPreview(
    strings: L10n, initial: WallpaperMedia, framing: Boolean, reducedMotion: Boolean, lightweight: Boolean,
    onCancel: () -> Unit, onDone: (WallpaperMedia) -> Unit, onFailure: () -> Unit,
): Unit = with(strings) {
    var item by remember(initial) { mutableStateOf(initial) }
    val gesture = if (!framing) Modifier else Modifier.pointerInput(initial) {
        detectTransformGestures { _, pan, zoom, _ ->
            val next = item.copy(zoom = (item.zoom * zoom).coerceIn(1f, 5f))
            val frame = next.frame(size.width.toFloat(), size.height.toFloat())
            fun move(previous: Float, delta: Float, spare: Float) =
                if (spare < 1f) 0f else (previous - 2 * delta / spare).coerceIn(-1f, 1f)
            item = next.copy(
                alignX = move(item.alignX, pan.x, (frame.scaleX - 1) * size.width),
                alignY = move(item.alignY, pan.y, (frame.scaleY - 1) * size.height),
            )
        }
    }
    Box(Modifier.fillMaxSize().testTag("media-preview-full")) {
        Box(Modifier.fillMaxSize().then(gesture)) {
            // Framing has no sample chat. Don't decode a new contrast map for every pinch event.
            val preview = if (framing && !item.launch) item.copy(guard = false) else item
            WallpaperSurface(preview, reducedMotion || framing, lightweight, muted = framing, onFailure = onFailure)
        }
        if (!framing && !item.launch) {
            WallpaperContent(item) {
                WallpaperSampleChat(strings, wallpaperPreviewStatus(strings, item, reducedMotion, lightweight))
            }
        }
        Surface(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(12.dp),
            shape = MaterialTheme.shapes.extraLarge, tonalElevation = 5.dp) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (framing) {
                    TextButton(onClick = onCancel) { Text(commonCancel) }
                    TextButton(onClick = { item = item.copy(zoom = 1f, alignX = 0f, alignY = 0f) }) { Text(wallpaperEditorReset) }
                }
                TextButton(onClick = { onDone(item) }, modifier = Modifier.testTag("media-preview-done")) { Text(commonDone) }
            }
        }
    }
}
