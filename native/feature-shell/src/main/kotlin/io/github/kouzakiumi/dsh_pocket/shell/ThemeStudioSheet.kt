package io.github.kouzakiumi.dsh_pocket.shell

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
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
            Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.studio("主题工坊创作器", "Theme Studio"), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, maxLines = 2)
                StudioKey("undo", 0xe039, s.studio("撤销上一步", "Undo"), available && draft.canUndo, draft::undo)
                StudioKey("template", 0xe0c1, s.studio("切换起手模板", "Switch starter template"), available) { template = true }
                StudioKey("randomize", 0xe0d4, s.studio("随机灵感风格", "Random inspiration"), available) { draft.randomize() }
                StudioKey("json", 0xe09b, s.studio("直接编辑 JSON", "Edit as JSON"), available) { json = true }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            StudioEditorBody(draft, work.dir, blur, expanded, available, ::pick, ::commit,
                Modifier.fillMaxWidth().weight(1f), lightweight = lightweight)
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

@Composable
internal fun StudioEditorBody(
    draft: ThemeStudioDraft, folder: File, blur: Boolean, expanded: MutableMap<StudioSection, Boolean>,
    available: Boolean, pick: (StudioAsset) -> Unit, commit: () -> Unit, modifier: Modifier,
    lightweight: Boolean = false,
) {
    val s = draft.s
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val boundary = remember(list) { SettingsListBoundary(list) }
    val focus = LocalFocusManager.current
    var dark by remember { mutableStateOf(false) }
    var newChat by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier) {
        // Keep the list's 300dp budget while IME insets animate. Removing a 120dp
        // preview at once resized the focused list in the opposite direction.
        val room = (maxHeight - 300.dp).coerceIn(0.dp, 250.dp)
        Column(Modifier.fillMaxSize()) {
            if (room > 0.dp) Row(Modifier.fillMaxWidth().height(room).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChatTextScale {
                    StudioPreview(draft, folder, newChat, dark, blur, lightweight, Modifier.weight(1f))
                }
                if (room >= 96.dp) Column(Modifier.widthIn(max = 104.dp)) {
                    FilterChip(newChat, { newChat = !newChat }, label = { Text(s.commonNewChat, maxLines = 1) },
                        modifier = Modifier.testTag("theme-studio-preview-page"))
                    FilterChip(dark, { dark = !dark }, label = { Text(s.studio("深色", "Dark")) },
                        modifier = Modifier.testTag("theme-studio-preview-dark"))
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StudioSection.entries.forEachIndexed { index, group ->
                    AssistChip(onClick = {
                        if (available) {
                            // A focused text field must not pull the list back after a section jump.
                            focus.clearFocus()
                            if (group == StudioSection.Empty) newChat = true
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
                        StudioFields(draft, group, dark, open, { expanded[group] = !open }, pick)
                    }
                    item {
                        Button(onClick = commit, enabled = available,
                            modifier = Modifier.fillMaxWidth().testTag("theme-studio-save")) {
                            Text(s.studio("保存并启用主题包", "Save & Apply Theme Pack"))
                        }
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

/** Use a fixed 390x500 logical canvas; impose no screen or engine state on the draft. */
@Composable
private fun StudioPreview(
    draft: ThemeStudioDraft, folder: File, newChat: Boolean, dark: Boolean, blur: Boolean,
    lightweight: Boolean, modifier: Modifier,
) {
    val s = draft.s
    var pack by remember(draft) { mutableStateOf(draft.pack) }
    LaunchedEffect(draft) {
        snapshotFlow { draft.pack }.collect { value ->
            pack = value
            delay(80)
        }
    }
    val preview = remember(pack, folder) { pack.copy(id = "draft-preview", folderPath = folder.path) }
    val lines = remember(s) {
        listOf(AssistantChatItem("a1", s.studio("## 调好了\n\n看这里的 `inline` 和 [链接](https://example.com)。\n\n- 颜色与材质",
            "## All set\n\nA reply with `inline code` and a [link](https://example.com).\n\n- Colours and material")
             + "\n\n~~~dart\nTheme load(String id) {\n  return Theme(id, size: 16);\n}\n~~~", "", 1),
            UserChatItem(2, 0, s.studio("再换成深色看看", "Now try it in dark mode"), emptyList(), emptyList()))
    }
    val labels = remember(s) { buildChatTimelineLabels(s) }
    val composer = remember(s) { ChatComposerLabels.from(s) }
    val value = remember(newChat) { TextFieldState(if (newChat) s.studio("你好", "Hello") else "") }
    // The preview frame sits outside its own DshTheme. Use the draft, independently of the editor theme.
    val frame = remember(preview.shapes) { DshShapeTokens.materialShapes(preview).medium }
    BoxWithConstraints(modifier.fillMaxHeight().clip(frame)
        .clearAndSetSemantics { contentDescription = s.studio("主题预览", "Theme preview") },
        contentAlignment = Alignment.Center) {
        val scale = minOf(maxHeight.value / 500f, maxWidth.value / 390f)
        Box(Modifier.requiredSize(390.dp, 500.dp).graphicsLayer { scaleX = scale; scaleY = scale }) {
            DshTheme(darkTheme = dark, themePack = preview, blurEnabled = blur) {
                Box(Modifier.fillMaxSize().dshBackdrop()) {
                    ThemePackBackdrop(reducedMotion = !LocalChatPreferences.current.animations, lightweight = lightweight)
                    Column(Modifier.fillMaxSize()) {
                        val previewStyle = DshThemeTokens.style
                        val previewSurfaces = DshThemeTokens.surfaces
                        val headerGlass = previewStyle.headerGlass(MaterialTheme.colorScheme) ?: previewSurfaces.chrome
                        val headerShape = previewStyle.pillShape(44f)
                        val headerBorder = if (headerGlass.hairline.alpha > 0f) {
                            BorderStroke(headerGlass.hairlineWidthDp.dp, headerGlass.hairline)
                        } else null
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).height(44.dp),
                            shape = headerShape,
                            color = headerGlass.effectiveFill(previewSurfaces.blurEnabled),
                            border = headerBorder,
                        ) {
                            Row(
                                Modifier.fillMaxSize().padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ChatGlyph(0xe0c5)
                                Text(
                                    s.studio("实时预览", "Live preview"),
                                    Modifier.weight(1f),
                                    style = previewStyle.headerTitleTextStyle(MaterialTheme.typography.titleMedium),
                                )
                                ChatGlyph(0xe004)
                            }
                        }
                        if (newChat) ChatWelcome(s, true, {}, Modifier.weight(1f))
                        else ChatTimeline(lines, labels, Modifier.weight(1f))
                        ChatComposer(value, composer, {}, {}, onPlus = {})
                    }
                    Box(Modifier.matchParentSize().blockTouches())
                }
            }
        }
    }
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
