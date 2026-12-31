package io.github.kouzakiumi.dsh_pocket.shell

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatPreferences
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*

private data class ThemeEdit(val stage: LocalThemeLibrary.Stage, val editing: Boolean)
private data class ThemeReplacement(val stage: LocalThemeLibrary.Stage, val original: ThemePack)

@Composable
internal fun ThemePacksSection(model: ShellModel, pack: ThemePack?, s: L10n, saving: Boolean) {
    val rows = rememberThemePackRows(model, pack, s, saving)
    rows()
}

/** An editor or file operation belongs to the page, even if the source row scrolls away. */
@Composable
internal fun rememberThemePackRows(
    model: ShellModel, pack: ThemePack?, s: L10n, saving: Boolean,
): @Composable () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var generation by remember { mutableIntStateOf(0) }
    val installed by produceState<List<ThemePack>>(emptyList(), model, pack, generation) {
        value = withContext(Dispatchers.IO) { model.installedThemes() }
    }
    var busy by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<ThemeEdit?>(null) }
    var replacement by remember { mutableStateOf<ThemeReplacement?>(null) }
    var removing by remember { mutableStateOf<ThemePack?>(null) }
    var permissionFor by remember { mutableStateOf<ThemePack?>(null) }
    val activeStage = edit?.stage ?: replacement?.stage
    DisposableEffect(activeStage) {
        onDispose { if (activeStage != null) model.discardTheme(activeStage) }
    }
    val enabled = !busy && !saving && activeStage == null && removing == null && permissionFor == null
    fun toast(text: String) {
        if (scope.isActive) Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }
    fun run(failure: String, block: suspend () -> Unit) {
        if (busy || !scope.isActive) return
        busy = true
        issue = null
        scope.launch {
            try { block() } catch (cancel: CancellationException) { throw cancel }
            catch (error: ThemePackFormatException) { issue = s.themeProblem(error.message.orEmpty()) }
            catch (_: Exception) { issue = failure }
            finally { busy = false }
        }
    }
    fun open(initial: ThemePack, editing: Boolean) = run(s.commonFailedTryAgain) {
        var work: LocalThemeLibrary.Stage? = null
        try {
            withContext(Dispatchers.IO) { work = model.localThemes.edit(initial) }
            edit = ThemeEdit(checkNotNull(work), editing)
            work = null
        } finally { work?.let(model::discardTheme) }
    }
    suspend fun install(work: LocalThemeLibrary.Stage, previous: ThemePack?) {
        model.editThemes { _, choose -> publish(work, previous, choose) }
        generation++
        toast(if (previous == null) s.studio("主题包已导入并启用。", "Theme pack imported and applied.")
            else s.studio("主题包已更新并启用。", "Theme pack updated and applied."))
    }
    val importError = s.studio("导入主题包失败，请检查 ZIP、theme.json 和素材。", "Check the ZIP, theme.json and assets.")
    val picker = rememberLauncherForActivityResult(LocalThemePicker) { uri ->
        if (uri != null) run(importError) {
            var work: LocalThemeLibrary.Stage? = null
            try {
                val previous = withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    val stage = checkNotNull(context.contentResolver.openInputStream(uri)).use(model.localThemes::prepare)
                    work = stage
                    model.localThemes.selected(userThemeIdFor(stage.pack.id))
                }
                val stage = checkNotNull(work)
                if (previous != null) {
                    replacement = ThemeReplacement(stage, previous)
                    work = null
                } else install(stage, null)
            } finally { work?.let(model::discardTheme) }
        }
    }
    fun export(item: ThemePack) = run(s.studio("导出主题包失败。", "Failed to export theme pack.")) {
        val result = withContext(Dispatchers.IO) {
            val temp = Files.createTempDirectory(context.cacheDir.toPath(), "dsh-theme-export-").toFile()
            try {
                val file = File(temp, item.publicId + ".zip")
                file.outputStream().use { model.localThemes.export(item, it) }
                context.publishDownload(file) { scope.isActive }
            } finally { temp.deleteRecursively() }
        }
        toast(s.studio("已导出 ", "Exported ") + result)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val item = permissionFor
        permissionFor = null
        if (item != null) {
            if (granted) export(item) else issue = s.viewShareNoPermission
        }
    }
    issue?.let { problem ->
        AlertDialog(onDismissRequest = { issue = null }, text = { Text(problem) },
            confirmButton = { TextButton({ issue = null }) { Text(s.commonClose) } })
    }
    removing?.let { item ->
        DshConfirmDialog(s.studio("移除主题包", "Remove"), item.displayName(s.locale.tag), s.commonDelete, s.commonCancel, {
            removing = null
            run(s.commonFailedTryAgain) {
                model.editThemes { active, choose -> remove(item) { active != item.id || choose(null) } }
                generation++
                toast(s.studio("已移除 ", "Removed ") + item.displayName(s.locale.tag))
            }
        }, { removing = null }, destructive = true)
    }
    replacement?.let { pending ->
        DshConfirmDialog(s.studio("更新已有主题包？", "Replace this theme pack?"),
            pending.original.displayName(s.locale.tag) + "\n" + pending.original.publicId, s.commonSave, s.commonCancel, {
                run(importError) {
                    try { install(pending.stage, pending.original) } finally { replacement = null }
                }
            }, { if (!busy) replacement = null })
    }
    edit?.let { request ->
        val draft = remember(request) { ThemeStudioDraft(request.stage.pack, request.editing, installed.map { it.publicId }.toSet(), s) }
        val options = model.configuration.collectAsState().value?.getOrNull()?.options
        val preferences = options?.chat?.copy(animations = options.animations) ?: LocalChatPreferences.current
        CompositionLocalProvider(LocalChatPreferences provides preferences) {
            ThemeStudioSheet(draft, model.localThemes, request.stage, blur = options?.blur != false,
                lightweight = options?.lightweight == true, onClose = { edit = null }) { data, replacing ->
                model.editThemes { _, choose -> save(request.stage, data, replacing, choose) }
                generation++
                edit = null
                toast(s.studio("已保存并启用 ", "Saved and applied ") + data.displayName(s.locale.tag))
            }
        }
    }
    return {
        DshSettingsRow(s.studio("晨雾玻璃（默认）", "Mist Glass (Default)"), Modifier.testTag("theme-pack-default"),
            subtitle = s.studio("半透明磨砂玻璃与柔和环境光晕", "Translucent glass chrome with ambient hue glow"),
            leading = { ChatGlyph(0xe0ce) }, trailing = {
                if (pack == null) ChatGlyph(0xe02f, size = 18, color = MaterialTheme.colorScheme.primary)
            }, enabled = enabled, onClick = { model.save { setThemePack(null) } })
        for (item in ThemePack.BUILT_INS + installed) key(item.id) {
            var menu by remember { mutableStateOf(false) }
            val user = item.folderPath != null
            val title = item.displayName(s.locale.tag)
            DshSettingsRow(title, Modifier.testTag("theme-pack-${item.id}"), enabled = enabled,
                subtitle = item.description.takeIf { it.isNotEmpty() } ?: item.author,
                leading = { ThemeMiniature(item) },
                trailing = {
                    Row {
                        if (pack?.id == item.id) Box(Modifier.height(48.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                            ChatGlyph(0xe02f, size = 18, color = MaterialTheme.colorScheme.primary)
                        }
                        Box {
                            IconButton(onClick = { menu = true }, enabled = enabled, modifier = Modifier.testTag("theme-menu-${item.id}")) {
                                ChatGlyph(0xe004, s.studio("更多操作", "More actions"), size = 18)
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text(s.studio("以此为模板编辑", "Edit / Remix")) },
                                    onClick = { menu = false; open(item, user) })
                                DropdownMenuItem(text = { Text(s.studio("导出主题包 (.zip)", "Export ZIP")) }, onClick = {
                                    menu = false
                                    val write = Manifest.permission.WRITE_EXTERNAL_STORAGE
                                    if (Build.VERSION.SDK_INT >= 29 || context.checkSelfPermission(write) == PackageManager.PERMISSION_GRANTED)
                                        export(item)
                                    else try {
                                        permissionFor = item
                                        permission.launch(write)
                                    } catch (_: Exception) { permissionFor = null; issue = s.viewShareNoPermission }
                                })
                                if (user) DropdownMenuItem(text = {
                                    Text(s.studio("移除主题包", "Remove"), color = MaterialTheme.colorScheme.error)
                                }, onClick = { menu = false; removing = item })
                            }
                        }
                    }
                },
                onClick = { model.save { setThemePack(item.id) } })
        }
        DshSettingsRow(s.studio("自定义并创建主题包", "Create Custom Theme Pack"), Modifier.testTag("theme-pack-studio"),
            subtitle = s.studio("实时预览 · 任意色号、材质、本地字体与背景/插画自由组合",
                "Live preview · any color, surface, local font & artwork"), leading = { ChatGlyph(0xe0ce) },
            enabled = enabled, onClick = { open(pack ?: ThemeStudioDraft.blank, false) })
        DshSettingsRow(s.studio("导入主题包 (.zip)", "Import Theme Pack (.zip)"), Modifier.testTag("theme-pack-import"),
            subtitle = s.studio("导入含 theme.json、自定义字体或插画的主题压缩包",
                "Load a declarative theme.json archive with fonts or artwork"), leading = { ChatGlyph(0xe02d) },
            enabled = enabled, onClick = {
                try { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
                catch (_: Exception) { issue = importError }
            })
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun ThemeMiniature(pack: ThemePack) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    val accent = remember(pack) { DshAccent.fromThemePack(pack) }.seedFor(dark)
    val tokens = if (dark) pack.palette.dark else pack.palette.light
    val top = tokens.backdropTop?.let { Color(it) } ?: MaterialTheme.colorScheme.surfaceContainer
    val bottom = tokens.backdropBottom?.let { Color(it) } ?: top
    val bubble = tokens.userBubble?.let { Color(it) } ?: accent.copy(alpha = .3f)
    Canvas(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))) {
        val u = size.width / 40
        drawRect(Brush.verticalGradient(listOf(top, bottom)))
        drawRoundRect(bubble, Offset(19*u, 9*u), Size(14*u, 7*u), CornerRadius(3*u))
        drawCircle(accent, 3*u, Offset(10*u, 27*u))
        drawRoundRect(accent.copy(alpha = .4f), Offset(16*u, 25*u), Size(16*u, 4*u), CornerRadius(2*u))
    }
}
