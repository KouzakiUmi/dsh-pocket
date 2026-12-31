package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.util.Locale
import kotlin.math.round

@Composable
internal fun StudioFields(
    draft: ThemeStudioDraft, group: StudioSection, dark: Boolean, open: Boolean, toggle: () -> Unit,
    pick: (StudioAsset) -> Unit, wallpaperGuard: Boolean? = null, moving: Boolean = false,
    hidingWallpaper: Boolean = false,
) {
    val s = draft.s
    val more: @Composable () -> Unit = {
        TextButton(toggle, modifier = Modifier.testTag("theme-studio-more-${group.id}")) {
            ChatGlyph(if (open) 0xe008 else 0xe007, size = 16, color = LocalContentColor.current)
            Text(if (open) s.commonCollapse else s.studio("更多选项", "More options"))
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(s.studio(group.zh, group.en), style = MaterialTheme.typography.titleSmall)
        with(draft) {
            when (group) {
                StudioSection.Info -> Basics(open, more)
                StudioSection.Colors -> Colors(dark, open, more)
                StudioSection.Surfaces -> Surfaces(dark, open, more, pick, wallpaperGuard, moving, hidingWallpaper)
                StudioSection.Typography -> Fonts(open, more, pick)
                StudioSection.Shapes -> Shapes(open, more)
                StudioSection.Components -> Components(open, more, pick)
                StudioSection.Empty -> NewChat(open, more, pick)
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String?, limit: Int, tag: String = "", onEdit: (String) -> Unit) {
    OutlinedTextField(value.orEmpty(), { onEdit(it.runes(limit)) }, label = { Text(label) }, singleLine = true,
        modifier = Modifier.fillMaxWidth().then(if (tag.isBlank()) Modifier else Modifier.testTag("theme-studio-$tag")))
}

@Composable
private fun ThemeStudioDraft.Basics(open: Boolean, more: @Composable () -> Unit) {
    val p = pack
    Field(s.studio("主题名称", "Theme name"), p.name, 120, "name", ::name)
    Field(s.studio("主题 ID（小写字母、数字、连字符）", "Theme ID (lower-case letters, digits, hyphens)"), p.id, 40, "id") { id ->
        update { it.copy(id = id) }
    }
    Field(s.studio("一句话简介（可选）", "Summary (optional)"), p.description, 512, "description") { text ->
        update { it.copy(description = text) }
    }
    more()
    if (open) {
        Field(s.studio("中文名称", "Chinese name"), p.titleZh, 120) { titles(it.ifBlank { null }, pack.titleEn) }
        Field(s.studio("英文名称", "English name"), p.titleEn, 120) { titles(pack.titleZh, it.ifBlank { null }) }
        var tags by remember { mutableStateOf(p.tags.joinToString(", ")) }
        fun parse(text: String) = text.split(',', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }
        LaunchedEffect(p.tags) { if (parse(tags) != p.tags) tags = p.tags.joinToString(", ") }
        Field(s.studio("标签（用逗号隔开，最多 8 个）", "Tags (comma separated, up to 8)"), tags, 320) { text ->
            tags = text
            update { it.copy(tags = parse(text)) }
        }
        Field(s.studio("作者", "Author"), p.author, 256) { text -> update { it.copy(author = text.ifBlank { null }) } }
        Field(s.studio("许可协议", "License"), p.license, 100) { text -> update { it.copy(license = text.ifBlank { null }) } }
        Field(s.studio("来源链接", "Source link"), p.source, 2048) { text -> update { it.copy(source = text.ifBlank { null }) } }
    }
}

@Composable
internal fun <T> Choices(label: String, value: T, items: List<Pair<T, String>>, write: (T) -> Unit) {
    Text(label, style = MaterialTheme.typography.bodyMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((choice, name) in items) FilterChip(value == choice, { write(choice) },
            label = { Text(name) }, shape = DshThemeTokens.style.pillShape(32f))
    }
}

@Composable
private fun <T : Enum<T>> ThemeStudioDraft.Options(
    label: String, value: T, values: List<T>, write: (T) -> Unit,
) = Choices(label, value, values.map { it to s.studioLabel(it) }, write)

@Composable
internal fun ThemeStudioDraft.Tune(
    label: String, value: Double?, min: Double, max: Double, fallback: Number = min,
    step: Double = .01, reset: (() -> Unit)? = null, percent: Boolean = false,
    tag: String? = null, sample: (@Composable () -> Unit)? = null, write: (Double) -> Unit,
) {
    val shown = (value ?: fallback.toDouble()).coerceIn(min, max)
    val sliderId = remember(label) { Any() }
    val display = if (percent) "${(shown * 100).roundToInt()}%"
        else String.format(Locale.ROOT, "%.2f", shown).trimEnd('0').trimEnd('.')
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (sample != null && LocalDensity.current.fontScale <= 1.3f) sample()
            Text(display, modifier = Modifier.widthIn(min = 54.dp), textAlign = TextAlign.End,
                color = if (value == null) DshThemeTokens.colors.textTertiary else MaterialTheme.colorScheme.primary)
            if (reset != null) IconButton(reset, enabled = value != null) {
                ChatGlyph(0xe039, label, size = 16, color = LocalContentColor.current)
            }
        }
        Slider(shown.toFloat(), { at ->
            slide(sliderId) { write((round(at.toDouble() / step) * step).coerceIn(min, max)) }
        }, modifier = Modifier
            // The list already has 16dp gutters. Leave the thumb clear of the system back gesture.
            .windowInsetsPadding(WindowInsets.systemGestures.only(WindowInsetsSides.Horizontal)
                .exclude(WindowInsets(left = 16.dp, right = 16.dp)))
            .semantics { contentDescription = label; stateDescription = display }
            .then(if (tag != null) Modifier.testTag("theme-studio-$tag") else Modifier),
            onValueChangeFinished = { endSlide() }, valueRange = min.toFloat()..max.toFloat())
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, write: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value, role = Role.Switch, onValueChange = write),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        DshSwitch(value, onCheckedChange = null, mergeWithRowSemantics = true)
    }
}

@Composable
private fun Localized(label: String, value: ThemeLocalizedText?, max: Int, write: (ThemeLocalizedText?) -> Unit) {
    fun save(zh: String?, en: String?) {
        write(if (zh == null && en == null) null else ThemeLocalizedText(zh, en))
    }
    Field("$label · 中文", value?.zh, max) { save(it.ifBlank { null }, value?.en) }
    Field("$label · English", value?.en, max) { save(value?.zh, it.ifBlank { null }) }
}

@Composable
private fun ThemeStudioDraft.Art(
    slot: StudioAsset, label: String, value: String?, pick: (StudioAsset) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton({ pick(slot) }, Modifier.weight(1f).testTag("theme-studio-image-${slot.stem}")) { Text(label) }
        if (value != null) TextButton({ asset(slot, null) }) { Text(s.commonClear) }
    }
    if (value != null) Text(value, color = if (value in missing) MaterialTheme.colorScheme.error else LocalContentColor.current)
}

/** A fixed light/dark boundary makes small alpha and blur changes visible at thumb size. */
@Composable
private fun MaterialSample(tag: String, glass: GlassStyle, shape: Shape, scheme: ColorScheme) {
    val enabled = DshThemeTokens.surfaces.blurEnabled
    val backdrop = rememberDshGlassBackdrop(enabled && glass.blurs && glass.fill.alpha < 1f)
    val swatch = remember(scheme) {
        val a = lerp(scheme.surface, scheme.primary, .74f)
        val b = lerp(scheme.surface, scheme.tertiary, .15f)
        Brush.linearGradient(0f to a, .48f to a, .48f to b, 1f to b)
    }
    Box(Modifier.size(72.dp, 38.dp).testTag("theme-studio-sample-$tag")
        .clip(RoundedCornerShape(8.dp)).clearAndSetSemantics {}) {
        Box(Modifier.matchParentSize().recordGlassBackdrop(backdrop).background(swatch))
        CompositionLocalProvider(LocalDshGlassBackdrop provides backdrop) {
            Box(Modifier.matchParentSize().padding(4.dp).dshGlassSurface(shape, glass, enabled),
                contentAlignment = Alignment.Center) {
                Text("Aa", style = MaterialTheme.typography.labelMedium, color = scheme.onSurface)
            }
        }
    }
}

@Composable
private fun ThemeStudioDraft.Surfaces(
    dark: Boolean, open: Boolean, more: @Composable () -> Unit, pick: (StudioAsset) -> Unit,
    wallpaperGuard: Boolean?, moving: Boolean, hidingWallpaper: Boolean,
) {
    val v = pack.surfaces
    fun change(write: (ThemeSurfaceSpec) -> ThemeSurfaceSpec) = update { it.copy(surfaces = write(it.surfaces)) }
    val raw = remember(pack.palette, v, dark) {
        val accent = DshAccent.fromThemePack(pack)
        val base = if (dark) DshSurfaces.dark(accent) else DshSurfaces.light(accent)
        applyThemePackSurfaces(base, pack, dark, blurEnabled = true)
    }
    val glass = remember(raw, wallpaperGuard, moving, pack.palette, v) {
        val guard = wallpaperGuard ?: false.takeIf { v.backdropImage != null && v.backdropOpacity > 0 }
        if (guard == null) raw else raw.forWallpaper(dark, guarded = guard, pack = pack, moving = moving)
    }
    val style = remember(pack, dark) { DshThemeStyle.build(pack, dark) }
    val scheme = remember(raw.accent, pack.palette, dark) {
        val base = if (dark) DshPalette.darkScheme(raw.accent) else DshPalette.lightScheme(raw.accent)
        applyThemePackScheme(base, pack, dark)
    }
    Options(s.studio("材质", "Material"), v.preset, ThemeSurfacePreset.entries, ::preset)
    // Keep this row mounted during slider drags so the field under the finger never moves.
    TextButton(onClick = ::followMaterial, enabled = hasFixedControls,
        modifier = Modifier.testTag("theme-studio-follow-material")) {
        Text(if (hasFixedControls) s.studio("让顶栏和输入框跟随材质", "Match header and composer to material")
            else s.studio("顶栏和输入框已跟随材质", "Header and composer follow material"))
    }
    Tune(s.studio("胶囊不透明度", "Pill opacity"), v.pillOpacity, 0.0, 1.0, glass.pill.fill.alpha,
        reset = { change { it.copy(pillOpacity = null) } }, percent = true, tag = "pill-opacity",
        sample = { MaterialSample("pill", glass.pill, style.pillShape(30f), scheme) }) { a ->
        change { it.copy(pillOpacity = a) }
    }
    Tune(s.studio("卡片不透明度", "Card opacity"), v.cardOpacity, 0.0, 1.0, glass.card.fill.alpha,
        reset = { change { it.copy(cardOpacity = null) } }, percent = true, tag = "card-opacity",
        sample = { MaterialSample("card", glass.card, style.cardShape(), scheme) }) { a ->
        change { it.copy(cardOpacity = a) }
    }
    ControlTints(dark, raw, glass, scheme, style)
    if (wallpaperGuard != null || hidingWallpaper) Text(
        if (hidingWallpaper) s.studio("仅预览隐藏了当前壁纸。要在会话中使用主题背景，请在壁纸设置中关闭自定义壁纸。",
            "Wallpaper is hidden in this preview. Turn off custom wallpaper in Settings to see the theme background in chats.")
        else s.studio("预览正使用当前壁纸。关闭上方的壁纸开关可查看主题背景，不会修改已设置的壁纸。",
            "Turn off Wallpaper in the preview to see the theme background. Your wallpaper stays in place."),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Options(s.studio("背景渐变方向", "Backdrop gradient"), v.backdropGradient, ThemeBackdropGradient.entries) { option ->
        change { it.copy(backdropGradient = option) }
    }
    Art(StudioAsset.Background, s.studio("选择背景图（PNG / WebP / GIF）", "Pick a backdrop (PNG / WebP / GIF)"), v.backdropImage, pick)
    if (v.backdropImage != null) {
        Tune(s.studio("背景图不透明度", "Backdrop opacity"), v.backdropOpacity, 0.0, 1.0) { a -> change { it.copy(backdropOpacity = a) } }
        Toggle(s.studio("小图平铺", "Tile the image"), v.backdropRepeat) { a -> change { it.copy(backdropRepeat = a) } }
        Tune(s.studio("背景图模糊", "Backdrop blur"), v.backdropBlur, 0.0, 40.0, step = 1.0) { a -> change { it.copy(backdropBlur = a) } }
        Options(s.studio("背景图对齐", "Backdrop alignment"), v.backdropAlign, ThemeBackdropAlign.entries) { a ->
            change { it.copy(backdropAlign = a) }
        }
        Toggle(s.studio("动图保持播放", "Keep animated images playing"), v.backdropAnimate) { a -> change { it.copy(backdropAnimate = a) } }
    }
    Options(s.studio("背景纹理", "Backdrop pattern"), v.pattern, ThemeBackdropPattern.entries) { a -> change { it.copy(pattern = a) } }
    more()
    if (open) {
        Tune(s.studio("纹理深浅", "Pattern strength"), v.patternOpacity, 0.0, 1.0) { a -> change { it.copy(patternOpacity = a) } }
        Tune(s.studio("纹理疏密", "Pattern spacing"), v.patternScale, .5, 3.0) { a -> change { it.copy(patternScale = a) } }
        Options(s.studio("光晕位置", "Glow position"), v.glowLayout, ThemeGlowLayout.entries) { a -> change { it.copy(glowLayout = a) } }
        Text(s.studio("材质微调（没动过的跟着材质走）", "Material tuning (untouched values follow the material)"))
        Tune(s.studio("顶栏模糊", "Top bar blur"), v.chromeBlur, 0.0, 40.0, glass.chrome.blurSigmaDp, step = 1.0,
            reset = { change { it.copy(chromeBlur = null) } }) { a -> change { it.copy(chromeBlur = a) } }
        // Standalone modal windows cannot sample the chat backdrop.
        Tune(s.studio("面板模糊（仅导出）", "Sheet blur (export only)"), v.sheetBlur, 0.0, 40.0, glass.sheet.blurSigmaDp, step = 1.0,
            reset = { change { it.copy(sheetBlur = null) } }) { a -> change { it.copy(sheetBlur = a) } }
        Tune(s.studio("描边粗细", "Edge width"), v.hairlineWidth, 0.0, 3.0, glass.chrome.hairlineWidthDp, step = .1,
            reset = { change { it.copy(hairlineWidth = null) } }) { a -> change { it.copy(hairlineWidth = a) } }
        if (v.preset == ThemeSurfacePreset.glass || v.preset == ThemeSurfacePreset.elevated) {
            Tune(s.studio("边缘高光", "Edge highlight"), v.rimOpacity, 0.0, 1.0, 1.0,
                reset = { change { it.copy(rimOpacity = null) } }) { a -> change { it.copy(rimOpacity = a) } }
            Tune(s.studio("阴影", "Shadow"), v.shadowOpacity, 0.0, 1.0, 1.0,
                reset = { change { it.copy(shadowOpacity = null) } }) { a -> change { it.copy(shadowOpacity = a) } }
        } else Text(s.studio("磨砂玻璃和浮雕卡片可以调整高光和阴影。",
            "Glass and elevated cards support highlights and shadows."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Store per-mode tint in the existing ARGB fields so exported packs stay compatible. */
@Composable
private fun ThemeStudioDraft.ControlTints(
    dark: Boolean, raw: DshSurfaces, glass: DshSurfaces, scheme: ColorScheme, style: DshThemeStyle,
) {
    val custom = if (dark) pack.palette.dark else pack.palette.light
    val mode = if (dark) s.studio("深色", "Dark") else s.studio("浅色", "Light")
    val header = pack.components.headerStyle
    if (header == ThemeHeaderStyle.glass || header == ThemeHeaderStyle.outlined) {
        val tint = raw.chrome.fill
        val initial = (style.headerGlass(scheme, raw) ?: raw.chrome).fill.alpha
        Tune(s.studio("顶栏底色 · $mode", "Header tint · $mode"),
            custom.chromeFill?.let { Color(it).alpha.toDouble() }, 0.0, 1.0, initial,
            reset = { colors(dark) { it.copy(chromeFill = null) } }, percent = true, tag = "chrome-tint",
            sample = { MaterialSample("header", style.headerGlass(scheme, glass) ?: glass.chrome, style.pillShape(30f), scheme) }) { a ->
            colors(dark) { it.copy(chromeFill = tint.copy(alpha = a.toFloat()).toArgb()) }
        }
    }
    val fill = style.composerGlass(scheme, raw).fill
    Tune(s.studio("输入框底色 · $mode", "Composer tint · $mode"),
        custom.composerFill?.let { Color(it).alpha.toDouble() }, 0.0, 1.0, fill.alpha,
        reset = { colors(dark) { it.copy(composerFill = null) } }, percent = true, tag = "composer-tint",
        sample = { MaterialSample("composer", style.composerGlass(scheme, glass),
            DshShapeTokens.cornerShape(style.composerRadius, style = style.shapes.cornerStyle), scheme) }) { a ->
        val color = custom.composerFill?.let { Color(it) } ?: fill
        colors(dark) { it.copy(composerFill = color.copy(alpha = a.toFloat()).toArgb()) }
    }
}

@Composable
private fun ThemeStudioDraft.Font(
    label: String, slot: StudioAsset, value: String, pick: (StudioAsset) -> Unit,
) {
    val code = slot == StudioAsset.Code
    val shown = when {
        code && value == "mono" -> "monospace"
        !code && value in listOf("monospace", "JetBrainsMono") -> "mono"
        else -> value
    }
    val standard = if (code) listOf("JetBrainsMono" to s.studio("跟随代码字体", "Follow code font"),
        "monospace" to s.studio("系统等宽", "System mono"))
        else listOf("system" to s.studio("系统", "System"), "serif" to s.studio("衬线", "Serif"),
            "mono" to s.studio("等宽", "Mono"))
    Choices(label, shown, standard + fonts.map { it to it }) { asset(slot, it) }
    if (value in missing) Text(value, color = MaterialTheme.colorScheme.error)
    OutlinedButton({ pick(slot) }, Modifier.testTag("theme-studio-font-${slot.stem}")) {
        Text(s.studio("选字体文件", "Pick a font file"))
    }
}

@Composable
private fun ThemeStudioDraft.Fonts(open: Boolean, more: @Composable () -> Unit, pick: (StudioAsset) -> Unit) {
    val v = pack.typography
    fun change(write: (ThemeTypographySpec) -> ThemeTypographySpec) = update { it.copy(typography = write(it.typography)) }
    Font(s.studio("回复字体（.ttf / .otf 也可以）", "Reply font (.ttf / .otf work too)"), StudioAsset.Reading, v.readingFont, pick)
    Choices(s.studio("回复行距", "Reply line spacing"), v.readingLineHeight, listOf(1.45 to s.studio("紧凑", "Compact"),
        1.55 to s.studio("标准", "Standard"), 1.68 to s.studio("舒展", "Open"))) { a -> change { it.copy(readingLineHeight = a) } }
    more()
    if (open) {
        Font(s.studio("界面字体", "Interface font"), StudioAsset.Ui, v.uiFont, pick)
        Font(s.studio("标题字体", "Heading font"), StudioAsset.Heading, v.headingFont, pick)
        Font(s.studio("代码字体", "Code font"), StudioAsset.Code, v.codeFont, pick)
        Toggle(s.studio("回复正文用回复字体", "Use the reply font for replies"), pack.components.useReadingFontForReply) { a ->
            update { it.copy(components = it.components.copy(useReadingFontForReply = a)) }
        }
        Tune(s.studio("回复字号", "Reply size"), v.readingScale, .85, 1.25) { a -> change { it.copy(readingScale = a) } }
        Tune(s.studio("回复行距（精确）", "Reply line spacing (exact)"), v.readingLineHeight, 1.2, 2.0) { a -> change { it.copy(readingLineHeight = a) } }
        Tune(s.studio("回复字距", "Reply letter spacing"), v.readingLetterSpacing, -.5, 2.0) { a -> change { it.copy(readingLetterSpacing = a) } }
        Tune(s.studio("标题字号", "Heading size"), v.headingScale, .85, 1.35) { a -> change { it.copy(headingScale = a) } }
        Tune(s.studio("标题字距", "Heading letter spacing"), v.headingLetterSpacing, -1.0, 4.0) { a -> change { it.copy(headingLetterSpacing = a) } }
        Tune(s.studio("代码字号", "Code size"), v.codeScale, .85, 1.2) { a -> change { it.copy(codeScale = a) } }
        Choices(s.studio("标题粗细", "Heading weight"), v.headingWeight,
            listOf(null to s.commonDefault) + (300..900 step 100).map { it to it.toString() }) { a ->
            change { it.copy(headingWeight = a) }
        }
    }
}

@Composable
private fun ThemeStudioDraft.Shapes(open: Boolean, more: @Composable () -> Unit) {
    val v = pack.shapes
    fun change(write: (ThemeShapeSpec) -> ThemeShapeSpec) = update { it.copy(shapes = write(it.shapes)) }
    Choices(s.studio("圆角", "Corners"), v.cornerScale, listOf(.28 to s.studio("硬朗", "Sharp"),
        .85 to s.studio("微圆", "Gentle"), 1.0 to s.studio("标准", "Standard"), 1.32 to s.studio("圆润", "Soft"))) { a ->
        change { it.copy(cornerScale = a) }
    }
    Choices(s.studio("疏密", "Density"), v.turnGap, listOf(16.0 to s.studio("紧凑", "Compact"),
        24.0 to s.studio("标准", "Standard"), 30.0 to s.studio("宽松", "Airy"))) { a ->
        change { it.copy(turnGap = a, inTurnGap = if (a <= 18) 6.0 else if (a >= 28) 10.0 else 8.0,
            gutter = if (a <= 18) 14.0 else 16.0) }
    }
    more()
    if (open) {
        Options(s.studio("角型", "Corner style"), v.cornerStyle, ThemeCornerStyle.entries) { a -> change { it.copy(cornerStyle = a) } }
        Options(s.studio("气泡四角", "Bubble corners"), v.bubbleCorners, ThemeBubbleCorners.entries) { a -> change { it.copy(bubbleCorners = a) } }
        Tune(s.studio("整体圆角", "Overall roundness"), v.cornerScale, 0.0, 1.6) { a -> change { it.copy(cornerScale = a) } }
        Tune(s.studio("气泡圆角", "Bubble radius"), v.bubbleRadius, 0.0, 36.0, 20.0 * v.cornerScale, step = 1.0,
            reset = { change { it.copy(bubbleRadius = null) } }) { a -> change { it.copy(bubbleRadius = a) } }
        Tune(s.studio("卡片圆角", "Card radius"), v.cardRadius, 0.0, 36.0, 14.0 * v.cornerScale, step = 1.0,
            reset = { change { it.copy(cardRadius = null) } }) { a -> change { it.copy(cardRadius = a) } }
        Tune(s.studio("代码块圆角", "Code block radius"), v.codeRadius, 0.0, 36.0, 14.0 * v.cornerScale, step = 1.0,
            reset = { change { it.copy(codeRadius = null) } }) { a -> change { it.copy(codeRadius = a) } }
        Tune(s.studio("输入框圆角", "Composer radius"), v.composerRadius, 0.0, 36.0, 28.0 * v.cornerScale, step = 1.0,
            reset = { change { it.copy(composerRadius = null) } }) { a -> change { it.copy(composerRadius = a) } }
        Tune(s.studio("气泡左右留白", "Bubble side padding"), v.bubblePadH, 10.0, 24.0, step = 1.0) { a -> change { it.copy(bubblePadH = a) } }
        Tune(s.studio("气泡上下留白", "Bubble top and bottom padding"), v.bubblePadV, 6.0, 16.0, step = 1.0) { a -> change { it.copy(bubblePadV = a) } }
        Tune(s.studio("气泡最大宽度", "Bubble max width"), v.bubbleMaxWidth, .65, .92) { a -> change { it.copy(bubbleMaxWidth = a) } }
        Tune(s.studio("描边粗细", "Border width"), v.borderWidth, 0.0, 2.5, step = .1) { a -> change { it.copy(borderWidth = a) } }
        Tune(s.studio("两轮对话之间", "Between turns"), v.turnGap, 12.0, 40.0, step = 1.0) { a -> change { it.copy(turnGap = a) } }
        Tune(s.studio("同一轮里的消息之间", "Within a turn"), v.inTurnGap, 4.0, 20.0, step = 1.0) { a -> change { it.copy(inTurnGap = a) } }
        Tune(s.studio("左右页边距", "Side margin"), v.gutter, 10.0, 28.0, step = 1.0) { a -> change { it.copy(gutter = a) } }
    }
}

@Composable
private fun ThemeStudioDraft.Components(open: Boolean, more: @Composable () -> Unit, pick: (StudioAsset) -> Unit) {
    val v = pack.components
    fun change(write: (ThemeComponentSpec) -> ThemeComponentSpec) = update { it.copy(components = write(it.components)) }
    Options(s.studio("顶栏", "Top bar"), v.headerStyle, ThemeHeaderStyle.entries) { a ->
        change { it.copy(headerStyle = a) }
    }
    Options(s.studio("输入框", "Composer"), v.composerStyle, ThemeComposerStyle.entries) { a ->
        change { it.copy(composerStyle = a) }
    }
    Options(s.studio("发送键", "Send button"), v.sendButtonStyle, ThemeSendButtonStyle.entries) { a ->
        change { it.copy(sendButtonStyle = a) }
    }
    Options(s.studio("我的消息", "My messages"), v.userBubbleStyle, ThemeUserBubbleStyle.entries) { a ->
        change { it.copy(userBubbleStyle = a) }
    }
    Options(s.studio("助手回复", "Replies"), v.assistantStyle, ThemeAssistantStyle.entries) { a ->
        change { it.copy(assistantStyle = a) }
    }
    Options(s.studio("代码块", "Code blocks"), v.codeBlockStyle, ThemeCodeBlockStyle.entries) { a ->
        change { it.copy(codeBlockStyle = a) }
    }
    more()
    if (open) {
        Options(s.studio("发送键形状", "Send button shape"), v.sendButtonShape, ThemeSendButtonShape.entries) { a ->
            change { it.copy(sendButtonShape = a) }
        }
        Options(s.studio("代码块标题条", "Code block header"), v.codeHeaderStyle, ThemeCodeHeaderStyle.entries) { a ->
            change { it.copy(codeHeaderStyle = a) }
        }
        Options(s.studio("两轮对话之间的分隔", "Divider between turns"), v.turnDivider, ThemeTurnDivider.entries) { a ->
            change { it.copy(turnDivider = a) }
        }
        Options(s.studio("回复里的标题", "Headings in replies"), v.headingStyle, ThemeHeadingStyle.entries) { a ->
            change { it.copy(headingStyle = a) }
        }
        Options(s.studio("列表符号", "List bullets"), v.bulletStyle, ThemeBulletStyle.entries) { a ->
            change { it.copy(bulletStyle = a) }
        }
        Options(s.studio("顶栏标题用哪种字体", "Top bar title font"), v.headerTitleFont, ThemeHeaderTitleFont.entries) { a ->
            change { it.copy(headerTitleFont = a) }
        }
        Localized(s.studio("我的小标签", "My label"), v.userLabel, 16) { a -> change { it.copy(userLabel = a) } }
        Localized(s.studio("助手小标签", "Assistant label"), v.assistantLabel, 16) { a -> change { it.copy(assistantLabel = a) } }
        Localized(s.studio("输入框提示语", "Composer hint"), v.composerHint, 30) { a -> change { it.copy(composerHint = a) } }
        Art(StudioAsset.Assistant, s.studio("选择助手头像", "Pick an assistant avatar"), v.assistantAvatar, pick)
        Art(StudioAsset.User, s.studio("选择我的头像", "Pick my avatar"), v.userAvatar, pick)
    }
}

@Composable
private fun ThemeStudioDraft.NewChat(open: Boolean, more: @Composable () -> Unit, pick: (StudioAsset) -> Unit) {
    val v = pack.emptyState
    fun change(write: (ThemeEmptyStateSpec) -> ThemeEmptyStateSpec) = update { it.copy(emptyState = write(it.emptyState)) }
    Options(s.studio("版式", "Layout"), v.layout, ThemeEmptyLayout.entries) { a -> change { it.copy(layout = a) } }
    Options(s.studio("主视觉", "Hero"), v.heroStyle, ThemeHeroStyle.entries) { a ->
        if (a == ThemeHeroStyle.customImage && v.heroImage == null) pick(StudioAsset.Hero)
        else change { it.copy(heroStyle = a) }
    }
    if (v.heroStyle == ThemeHeroStyle.glyph || v.heroStyle == ThemeHeroStyle.seal)
        Field(s.studio("主视觉上的字（1–4 个）", "Hero characters (1–4)"), v.heroGlyph, 4, "hero-glyph") { text ->
            change { it.copy(heroGlyph = text.ifBlank { null }) }
        }
    if (v.heroStyle == ThemeHeroStyle.customImage)
        Art(StudioAsset.Hero, s.studio("选择主视觉图", "Pick a hero image"), v.heroImage, pick)
    Options(s.studio("建议卡", "Suggestions"), v.suggestionsDisplay, ThemeSuggestionsDisplay.entries) { a ->
        change { it.copy(suggestionsDisplay = a) }
    }
    more()
    if (open) {
        Tune(s.studio("主视觉大小", "Hero size"), v.heroScale, .6, 2.0) { a -> change { it.copy(heroScale = a) } }
        Localized(s.studio("问候语", "Greeting"), v.greeting, 40) { a -> change { it.copy(greeting = a) } }
        Localized(s.studio("副标题", "Subtitle"), v.subtitle, 60) { a -> change { it.copy(subtitle = a) } }
        Toggle(s.studio("问候语用回复字体", "Use the reply font for the greeting"), v.useReadingFontForGreeting) { a ->
            change { it.copy(useReadingFontForGreeting = a) }
        }
        Toggle(s.studio("连上后显示副标题", "Show the subtitle once connected"), v.showConnectedSubtitle) { a ->
            change { it.copy(showConnectedSubtitle = a) }
        }
        Options(s.studio("建议卡样式", "Suggestion card style"), pack.components.suggestionCardStyle,
            ThemeSuggestionCardStyle.entries) { a -> update { it.copy(components = it.components.copy(suggestionCardStyle = a)) } }
    }
}
