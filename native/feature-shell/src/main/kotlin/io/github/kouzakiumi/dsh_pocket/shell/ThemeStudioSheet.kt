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

internal enum class StudioSection(val id: String, val zh: String, val en: String) {
    Info("info", "基本信息", "Basics"), Colors("colors", "颜色", "Colors"),
    Surfaces("surfaces", "材质与背景", "Material"), Typography("typography", "字体", "Fonts"),
    Shapes("shapes", "形状与间距", "Shape"), Components("components", "界面组件", "Components"),
    Empty("empty", "新对话页", "New chat"),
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
                    issue = if (slot.font) s.studio("请选择有效的 TTF 或 OTF 字体。", "Choose a valid TTF or OTF font.")
                    else s.studio("请检查图片的大小和格式。", "Check the image size and format.")
                } finally { busy = false }
            }
        }
    }
    fun pick(asset: StudioAsset) {
        if (busy || picking != null) return
        picking = asset
        try {
            picker.launch(if (asset.font) arrayOf("font/*", "application/x-font-ttf", "application/octet-stream")
                else arrayOf("image/png", "image/webp", "image/gif"))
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
                val space = maxWidth - 192.dp
                val title = s.studio("主题工坊", "Theme Studio")
                val apply = s.studio("保存并启用", "Save & apply")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (space >= 24.dp + (if (s.locale.tag.startsWith("zh")) 154.dp else 192.dp) * fontScale) {
                        Text(title, Modifier.weight(1f).padding(start = 8.dp),
                            style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    } else Spacer(Modifier.weight(1f))
                    StudioKey("undo", 0xe039, s.studio("撤销上一步", "Undo"), available && draft.canUndo, draft::undo)
                    StudioKey("template", 0xe0c1, s.studio("切换起手模板", "Switch starter template"), available) { template = true }
                    StudioKey("randomize", 0xe0d4, s.studio("随机灵感风格", "Random inspiration"), available) { draft.randomize() }
                    StudioKey("json", 0xe09b, s.studio("直接编辑 JSON", "Edit as JSON"), available) { json = true }
                    // Keep the sole commit action reachable from every section, including with the IME open.
                    if (space >= 24.dp + 86.dp * fontScale) {
                        Button(::commit, Modifier.testTag("theme-studio-save"), enabled = available,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(apply, maxLines = 1)
                        }
                    } else StudioKey("save", 0xe02f, apply, available, ::commit)
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            StudioEditorBody(draft, work.dir, blur, expanded, available, ::pick,
                Modifier.fillMaxWidth().weight(1f), lightweight = lightweight, preview = preview)
        }
    }
    if (discard) DshConfirmDialog(s.botsDiscardTitle, s.studio("主题尚未保存。", "Your theme has unsaved changes."),
        s.botsDiscard, s.botsKeepEditing, onConfirm = { discard = false; onClose() }, onDismiss = { discard = false },
        destructive = true)
    if (template) DshBottomSheet({ template = false }, title = s.studio("切换起手模板", "Start from a Template")) {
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
        option("dark", s.studio("深色", "Dark"), dark) { dark = it }
        if (wallpaper.available) option("wallpaper", s.studio("当前壁纸", "Wallpaper"), useWallpaper) { previewOptions.wallpaper = it }
        option("page", s.commonNewChat, newChat) { previewOptions.newChat = it }
        option("draft", s.studio("试填文字", "Draft text"), typed) { typed = it }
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
                        Text(s.studio("放大预览", "Full preview"))
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (compact) {
                    AssistChip({ expand(true) }, { Text(s.studio("预览", "Preview")) },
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
                    }, label = { Text(s.studio(group.zh, group.en)) },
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
private fun StudioKey(id: String, code: Int, label: String, enabled: Boolean, click: () -> Unit) {
    IconButton(click, Modifier.testTag("theme-studio-$id"), enabled = enabled) {
        ChatGlyph(code, label, size = 20, color = LocalContentColor.current)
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
    var field by remember { mutableStateOf(TextFieldValue(draft.json())) }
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
    DshBottomSheet(close, title = s.studio("直接编辑 JSON", "Edit as JSON")) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.88f).imePadding().padding(horizontal = 16.dp)) {
            Row {
                TextButton(onClick = { clipboard.setText(AnnotatedString(text)); note = s.commonCopied }) { Text(s.commonCopy) }
                TextButton(onClick = {
                    clipboard.getText()?.text?.let { type(TextFieldValue(it, TextRange(it.length))) }
                }) { Text(s.commonPaste) }
            }
            OutlinedTextField(field, ::type, Modifier.fillMaxWidth().weight(1f).focusRequester(focus)
                .testTag("theme-studio-json-text"), isError = answer?.error != null,
                textStyle = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall))
            val status = when {
                answer == null -> s.studio("检查中…", "Checking…")
                offset != null -> {
                    val line = text.take(offset).count { it == '\n' } + 1
                    s.studio("JSON 在第 $line 行附近写错了，点这里跳过去。", "JSON error near line $line. Tap to go there.")
                }
                answer.error != null -> s.themeProblem(answer.error)
                else -> note ?: s.studio("格式没问题。", "Looks good.")
            }
            Text(status, Modifier.clickable(enabled = offset != null) {
                if (offset != null) {
                    field = field.copy(selection = TextRange(offset))
                    focus.requestFocus()
                }
            }.padding(vertical = 8.dp), color = if (answer?.error == null) LocalContentColor.current else MaterialTheme.colorScheme.error)
            Button(enabled = answer?.pack != null, onClick = { checked?.pack?.let(apply) },
                modifier = Modifier.fillMaxWidth().testTag("theme-studio-json-apply")) { Text(s.studio("应用", "Apply")) }
        }
    }
}
