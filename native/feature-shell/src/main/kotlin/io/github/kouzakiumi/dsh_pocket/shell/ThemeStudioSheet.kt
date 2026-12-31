package io.github.kouzakiumi.dsh_pocket.shell

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.settings.rememberWallpaperBackdropState
import java.io.File
import kotlinx.coroutines.*

internal enum class StudioSection(val id: String) {
    Info("info"), Colors("colors"), Surfaces("surfaces"), Typography("typography"),
    Shapes("shapes"), Components("components"), Empty("empty");

    fun title(s: L10n): String = when (this) {
        Info -> s.studioBasics
        Colors -> s.studioColors
        Surfaces -> s.studioSurfaces
        Typography -> s.studioFonts
        Shapes -> s.studioShapes
        Components -> s.studioComponents
        Empty -> s.commonNewChat
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThemeStudioSheet(
    draft: ThemeStudioDraft, library: LocalThemeLibrary, work: LocalThemeLibrary.Stage, blur: Boolean,
    onClose: () -> Unit, lightweight: Boolean = false, save: suspend (ThemePack, ThemePack?) -> Unit,
) {
    val s = draft.s
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var json by remember { mutableStateOf(false) }
    var template by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf<StudioAsset?>(null) }
    val available = !busy && picking == null
    val expanded = remember { mutableStateMapOf<StudioSection, Boolean>() }
    val preview = remember(draft) { StudioPreviewOptions() }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { next ->
        if (next != SheetValue.Hidden) true else when {
            busy || picking != null -> false
            draft.dirty -> { discard = true; false }
            else -> true
        }
    })
    fun close() {
        if (busy || picking != null) return
        if (draft.dirty) discard = true else onClose()
    }
    val picker = rememberLauncherForActivityResult(LocalThemePicker) { uri: Uri? ->
        val slot = picking
        picking = null
        if (uri != null && slot != null && !busy) {
            busy = true
            scope.launch {
                try {
                    val name = withContext(Dispatchers.IO) {
                        require(uri.scheme == "content")
                        val resolver = context.contentResolver
                        val fileName = if (slot.font) runCatching {
                            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                                if (it.moveToFirst()) it.getString(0) else null
                            }
                        }.getOrNull() else null
                        checkNotNull(resolver.openInputStream(uri)).use {
                            library.pick(work, it, fileName ?: slot.stem, slot.font)
                        }
                    }
                    ensureActive()
                    draft.asset(slot, name, picked = true)
                    preview.showAsset(slot)
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) {
                    issue = if (slot.font) s.studioFontError
                    else s.studioImageError
                } finally { busy = false }
            }
        }
    }
    fun pick(asset: StudioAsset) {
        if (busy || picking != null) return
        picking = asset
        try {
            picker.launch(if (asset.font) arrayOf("font/*", "application/x-font-ttf", "application/octet-stream")
                else arrayOf("image/png", "image/webp", "image/gif", "image/jpeg"))
        } catch (_: Exception) { picking = null; issue = s.commonFailedTryAgain }
    }
    fun commit() {
        if (busy || picking != null) return
        val blocker = draft.error()
        if (blocker != null) {
            issue = blocker
            return
        }
        val data = draft.forSave
        val replacing = draft.replacing
        busy = true
        scope.launch {
            try { save(data, replacing) }
            catch (cancel: CancellationException) { throw cancel }
            catch (problem: ThemePackFormatException) { issue = s.themeProblem(problem.message.orEmpty()) }
            catch (_: Exception) { issue = s.commonSaveFailedRetry }
            finally { busy = false }
        }
    }
    DshBottomSheet(onDismissRequest = ::close, sheetState = sheet, modifier = Modifier.testTag("theme-studio")) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.94f).imePadding()) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                val fontScale = LocalDensity.current.fontScale
                val toolbarWidth = maxWidth
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (toolbarWidth >= 520.dp * fontScale.coerceAtLeast(1f)) {
                        Text(s.studioTitle, Modifier.padding(horizontal = 8.dp),
                            style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.SpaceEvenly) {
                        StudioKey("undo", 0xe039, s.shellUndo, available && draft.canUndo, click = draft::undo)
                        StudioKey("redo", 0xe024, s.studioRedo, available && draft.canRedo, click = draft::redo)
                        StudioKey("template", 0xe0c1, s.studioTemplate, available) { template = true }
                        StudioKey("randomize", 0xe0d4, s.studioRandom, available) { draft.randomize() }
                        StudioKey("json", 0xe09b, "JSON", available, description = s.studioJson) { json = true }
                    }
                    // The commit action stays outside the scroller, including with large text and the IME open.
                    Button(::commit, Modifier.widthIn(max = toolbarWidth * .45f).testTag("theme-studio-save"),
                        enabled = available, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(s.studioSaveApply, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            StudioEditorBody(draft, work.dir, blur, expanded, available, ::pick,
                Modifier.fillMaxWidth().weight(1f), lightweight = lightweight, preview = preview)
        }
    }
    if (discard) DshConfirmDialog(s.botsDiscardTitle, s.studioUnsaved,
        s.botsDiscard, s.botsKeepEditing, onConfirm = { discard = false; onClose() }, onDismiss = { discard = false },
        destructive = true)
    if (template) DshBottomSheet({ template = false }, title = s.studioPickTemplate) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            ThemeStudioDraft.templates.forEach { pack ->
                DshSettingsRow(pack.displayName(s.locale.tag), Modifier.testTag("theme-studio-template-${pack.id}"),
                    subtitle = pack.description, showChevron = false, leading = {
                        Canvas(Modifier.size(22.dp)) { drawCircle(androidx.compose.ui.graphics.Color(pack.palette.seed)) }
                    }, onClick = { draft.applyTemplate(pack); template = false })
            }
        }
    }
    if (json) ThemeJsonEditor(draft, close = { json = false }) { pack ->
        draft.replace(pack)
        if (draft.missing.isNotEmpty()) {
            expanded[StudioSection.Components] = true
            expanded[StudioSection.Typography] = true
        }
        json = false
    }
    issue?.let { message -> AlertDialog(onDismissRequest = { issue = null },
        text = { Text(message, Modifier.testTag("theme-studio-error")) },
        confirmButton = { TextButton({ issue = null }) { Text(s.commonClose) } }) }
}

@Stable
internal class StudioPreviewOptions {
    var newChat by mutableStateOf(false)
    var wallpaper by mutableStateOf(true)

    fun showAsset(slot: StudioAsset) {
        when (slot) {
            StudioAsset.Background -> wallpaper = false
            StudioAsset.Hero -> newChat = true
            StudioAsset.Ui -> Unit
            else -> newChat = false
        }
    }
}

@Composable
internal fun StudioEditorBody(
    draft: ThemeStudioDraft, folder: File, blur: Boolean, expanded: MutableMap<StudioSection, Boolean>,
    available: Boolean, pick: (StudioAsset) -> Unit, modifier: Modifier,
    lightweight: Boolean = false,
    preview: StudioPreviewOptions? = null,
) {
    val s = draft.s
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val boundary = remember(list) { SettingsListBoundary(list) }
    val focus = LocalFocusManager.current
    val currentDark = DshThemeTokens.isDark
    var dark by remember(draft) { mutableStateOf(currentDark) }
    val previewOptions = preview ?: remember(draft) { StudioPreviewOptions() }
    val newChat = previewOptions.newChat
    var full by remember(draft) { mutableStateOf(false) }
    var typed by remember(draft) { mutableStateOf(false) }
    val useWallpaper = previewOptions.wallpaper
    val wallpaper = rememberWallpaperBackdropState()
    val moving = wallpaper.moving(!LocalChatPreferences.current.animations, lightweight)
    fun expand(show: Boolean) {
        if (show) focus.clearFocus()
        full = show
    }
    if (full) StudioPreview(draft, folder, newChat, dark, blur, lightweight, wallpaper.takeIf { useWallpaper },
        expanded = true, typed = typed, onExpand = ::expand)
    @Composable fun controls(compact: Boolean) {
        @Composable fun option(tag: String, text: String, checked: Boolean, set: (Boolean) -> Unit) {
            val target = Modifier.testTag("theme-studio-preview-$tag")
            if (compact) {
                FilterChip(checked, { set(!checked) }, label = { Text(text, maxLines = 1) }, modifier = target)
            } else {
                Row(target.fillMaxWidth().heightIn(min = 44.dp)
                    .toggleable(checked, role = Role.Switch, onValueChange = set),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    DshSwitch(checked, onCheckedChange = null, mergeWithRowSemantics = true)
                }
            }
        }
        option("dark", s.commonDark, dark) { dark = it }
        if (wallpaper.available) option("wallpaper", s.wallpaperTitle, useWallpaper) { previewOptions.wallpaper = it }
        option("page", s.commonNewChat, newChat) { previewOptions.newChat = it }
        option("draft", s.studioDraft, typed) { typed = it }
    }
    BoxWithConstraints(modifier) {
        // Keep the list's 300dp budget while IME insets animate. Removing a 120dp
        // preview at once resized the focused list in the opposite direction.
        val room = (maxHeight - 300.dp).coerceIn(0.dp, 324.dp)
        val compact = room < 164.dp || maxWidth < 300.dp
        Column(Modifier.fillMaxSize()) {
            if (room > 0.dp) Row(Modifier.fillMaxWidth().height(room).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!full && room >= 48.dp) {
                    StudioPreview(draft, folder, newChat, dark, blur, lightweight, wallpaper.takeIf { useWallpaper },
                        expanded = false, typed = typed, onExpand = ::expand, modifier = Modifier.weight(1f))
                } else Spacer(Modifier.weight(1f))
                if (!compact) Column(Modifier.width(148.dp).verticalScroll(rememberScrollState())) {
                    controls(false)
                    OutlinedButton({ expand(true) }, Modifier.fillMaxWidth().testTag("theme-studio-expand")) {
                        Text(s.studioFullPreview)
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (compact) {
                    AssistChip({ expand(true) }, { Text(s.wallpaperPreview) },
                        Modifier.testTag("theme-studio-expand"))
                    controls(true)
                }
                StudioSection.entries.forEachIndexed { index, group ->
                    AssistChip(onClick = {
                        if (available) {
                            // A focused text field must not pull the list back after a section jump.
                            focus.clearFocus()
                            if (group == StudioSection.Empty) previewOptions.newChat = true
                            if (group == StudioSection.Surfaces) previewOptions.newChat = false
                            scope.launch { list.scrollToItem(index) }
                        }
                    }, label = { Text(group.title(s)) },
                        modifier = Modifier.testTag("theme-studio-jump-${group.id}"))
                }
            }
            Box(Modifier.weight(1f)) {
                LazyColumn(Modifier.fillMaxSize().testTag("theme-studio-fields").nestedScroll(boundary), state = list,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(StudioSection.entries, key = { _, it -> it.id }) { _, group ->
                        val open = expanded[group] == true
                        StudioFields(draft, group, dark, open, { expanded[group] = !open }, pick,
                            wallpaperGuard = wallpaper.guarded.takeIf { useWallpaper && wallpaper.available },
                            moving = useWallpaper && moving, hidingWallpaper = !useWallpaper && wallpaper.available)
                    }
                }
                if (!available) Box(Modifier.matchParentSize().blockTouches())
            }
        }
    }
}

@Composable
private fun StudioKey(
    id: String, code: Int, label: String, enabled: Boolean, description: String = label, click: () -> Unit,
) {
    TextButton(click, Modifier.testTag("theme-studio-$id").sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        enabled = enabled, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ChatGlyph(code, size = 20, color = LocalContentColor.current)
            Text(label, Modifier.clearAndSetSemantics { contentDescription = description },
                style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

private fun Modifier.blockTouches() = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeJsonEditor(draft: ThemeStudioDraft, close: () -> Unit, apply: (ThemePack) -> Unit) {
    val s = draft.s
    val clipboard = LocalClipboardManager.current
    val focus = remember { FocusRequester() }
    val initial = remember(draft) { draft.json() }
    var field by remember(draft) { mutableStateOf(TextFieldValue(initial)) }
    var discard by remember { mutableStateOf(false) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { next ->
        if (next == SheetValue.Hidden && field.text != initial) {
            discard = true
            false
        } else true
    })
    var checked by remember { mutableStateOf<ThemeJsonCheck?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    fun type(value: TextFieldValue) {
        if (field.text != value.text) {
            checked = null
            note = null
        }
        field = value
    }
    val text = field.text
    LaunchedEffect(text) {
        delay(180)
        val result = withContext(Dispatchers.Default) { checkThemeJson(text) }
        if (text == field.text) checked = result
    }
    val answer = checked
    val offset = answer?.offset
    fun dismiss() {
        if (field.text != initial) discard = true else close()
    }
    DshBottomSheet(::dismiss, title = s.studioJson, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.88f).imePadding().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                TextButton(::dismiss, Modifier.testTag("theme-studio-json-cancel")) { Text(s.commonCancel) }
                TextButton(onClick = { clipboard.setText(AnnotatedString(text)); note = s.commonCopied }) { Text(s.commonCopy) }
                TextButton(onClick = {
                    clipboard.getText()?.text?.let { type(TextFieldValue(it, TextRange(it.length))) }
                }) { Text(s.commonPaste) }
            }
            OutlinedTextField(field, ::type, Modifier.fillMaxWidth().weight(1f).focusRequester(focus)
                .testTag("theme-studio-json-text"), isError = answer?.error != null,
                textStyle = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall))
            val status = when {
                answer == null -> s.studioChecking
                offset != null -> {
                    val line = text.take(offset).count { it == '\n' } + 1
                    s.studioJsonLine(line.toLong())
                }
                answer.error != null -> s.themeProblem(answer.error)
                else -> note ?: s.studioValid
            }
            Text(status, Modifier.clickable(enabled = offset != null) {
                if (offset != null) {
                    field = field.copy(selection = TextRange(offset))
                    focus.requestFocus()
                }
            }.padding(vertical = 8.dp), color = if (answer?.error == null) LocalContentColor.current else MaterialTheme.colorScheme.error)
            Button(enabled = answer?.pack != null, onClick = { checked?.pack?.let(apply) },
                modifier = Modifier.fillMaxWidth().testTag("theme-studio-json-apply")) { Text(s.studioApply) }
        }
    }
    if (discard) DshConfirmDialog(s.botsDiscardTitle, s.studioUnsaved,
        s.botsDiscard, s.botsKeepEditing, onConfirm = close, onDismiss = { discard = false }, destructive = true)
}
