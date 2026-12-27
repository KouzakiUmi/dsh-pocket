package io.github.kouzakiumi.dsh_pocket.settings

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
    key(slot) { strings.MediaSettings(slot, reducedMotion, lightweight, onBack) }
}

@Composable
private fun L10n.MediaSettings(
    slot: MediaSlot, reducedMotion: Boolean, lightweight: Boolean, onBack: () -> Unit,
) {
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
    var preview by remember { mutableStateOf(false) }
    var framing by remember { mutableStateOf(false) }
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
        if (preview) preview = false else if (!saving) onBack()
    }
    BackHandler { back() }
    val current = draft
    if (current != null && preview) {
        WallpaperPreview(strings, current, framing, reducedMotion, lightweight, onCancel = { preview = false },
            onDone = { updated ->
                preview = false
                if (updated != original) applyChange(updated)
            }, onFailure = { preview = false; error = unreadable })
        return
    }
    val ratio = LocalConfiguration.current.let { it.screenWidthDp.toFloat() / it.screenHeightDp.coerceAtLeast(1) }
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
                        Box(Modifier.fillMaxSize().dshBackdrop()) {
                            MediaChatSketch()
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
                if (current != null && current.on) {
                    DshSettingsRow(if (launch) launchPreview else wallpaperPreview,
                        modifier = Modifier.testTag("media-preview"), enabled = !busy,
                        onClick = { framing = false; preview = true })
                    if (!current.center) DshSettingsRow(if (launch) launchFrame else wallpaperFrame,
                        subtitle = wallpaperEditorHint, enabled = !busy, onClick = { framing = true; preview = true })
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
        }
        if (current != null && current.on) item("look") {
            if (launch) {
                DshSettingsSection(title = launchFit) {
                    MediaOption(launchFitFill, !current.center, !busy && !saving) { applyChange(current.copy(center = false)) }
                    MediaOption(launchFitCenter, current.center, !busy && !saving) { applyChange(current.copy(center = true)) }
                    if (current.audio) DshSettingsSwitchRow(launchSound, current.sound,
                        { applyChange(current.copy(sound = it)) }, subtitle = launchSoundHint, enabled = !busy && !saving)
                }
                DshSettingsSection(title = launchBackground) {
                    listOf("auto" to launchBackdropAuto, "edge" to launchBackdropEdge,
                        "white" to launchBackdropWhite, "black" to launchBackdropBlack).forEach { (id, label) ->
                        MediaOption(label, current.backdrop == id, !busy && !saving && (id != "edge" || current.edge != null)) {
                            applyChange(current.copy(backdrop = id))
                        }
                    }
                }
            } else {
                DshSettingsSection {
                    if (Build.VERSION.SDK_INT >= 31) MediaSlider(wallpaperBlur, current.blur, !busy && !lightweight,
                        update = { draft = current.copy(blur = it) },
                        finish = { draft?.let(::applyChange) })
                    MediaSlider(wallpaperLighten, current.lighten, !busy,
                        update = { draft = current.copy(lighten = it) },
                        finish = { draft?.let(::applyChange) })
                    MediaSlider(wallpaperDim, current.dim, !busy,
                        update = { draft = current.copy(dim = it) },
                        finish = { draft?.let(::applyChange) })
                    DshSettingsSwitchRow(wallpaperGuard, current.guard, { applyChange(current.copy(guard = it)) },
                        subtitle = wallpaperGuardHint, enabled = !busy && !saving)
                    if (current.video || current.animated) {
                        DshSettingsSwitchRow(if (current.video) wallpaperPlayVideo else wallpaperPlay, current.play,
                            { applyChange(current.copy(play = it)) }, enabled = !busy && !saving,
                            subtitle = if (current.video) wallpaperPlayVideoHint else wallpaperPlayHint)
                    }
                    if (current.audio) MediaSlider(wallpaperVolume, current.volume, !busy && current.play,
                        update = { draft = current.copy(volume = it) },
                        finish = { draft?.let(::applyChange) })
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
    Slider(value, update, Modifier.padding(horizontal = 16.dp), enabled = enabled, onValueChangeFinished = finish)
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
            WallpaperSurface(item, reducedMotion || framing, lightweight, muted = framing, onFailure = onFailure)
        }
        if (!framing && !item.launch) {
            val surfaces = DshThemeTokens.surfaces
            val style = DshThemeTokens.style
            val scheme = MaterialTheme.colorScheme
            Column(Modifier.align(Alignment.Center).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Surface(
                    Modifier.align(Alignment.End),
                    shape = style.bubbleShape(),
                    color = surfaces.userBubble,
                    contentColor = surfaces.onUserBubble,
                ) {
                    Text(wallpaperSampleQuestion, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyLarge)
                }
                Text(
                    wallpaperSampleAnswer,
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurface,
                )
            }
        }
        Surface(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(12.dp),
            shape = MaterialTheme.shapes.extraLarge, tonalElevation = 5.dp) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (framing) {
                    TextButton(onClick = onCancel) { Text(commonCancel) }
                    TextButton(onClick = { item = item.copy(zoom = 1f, alignX = 0f, alignY = 0f) }) { Text(wallpaperEditorReset) }
                }
                TextButton(onClick = { onDone(item) }) { Text(commonDone) }
            }
        }
    }
}
