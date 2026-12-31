package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

internal fun L10n.studio(zh: String, en: String) = if (locale.tag.startsWith("zh")) zh else en
internal fun String.runes(max: Int): String =
    if (codePointCount(0, length) <= max) this else substring(0, offsetByCodePoints(0, max))

internal enum class StudioAsset(val stem: String, val font: Boolean = false) {
    Background("backdrop"), Hero("hero"), Assistant("avatar-assistant"), User("avatar-user"),
    Ui("ui", true), Reading("reading", true), Heading("heading", true), Code("code", true),
}

internal data class ThemeJsonCheck(val pack: ThemePack? = null, val error: String? = null, val offset: Int? = null)

internal fun checkThemeJson(text: String): ThemeJsonCheck {
    if (text.length > 131072 || text.encodeToByteArray().size > 131072) return ThemeJsonCheck(error = "128 KiB")
    return try {
        ThemeJsonCheck(ThemePackParser.parse(text))
    } catch (e: ThemePackFormatException) {
        val error = e.message.orEmpty()
        val offset = Regex("""offset (\d+)""").find(error)?.groupValues?.get(1)?.toIntOrNull()
        ThemeJsonCheck(error = error.lineSequence().first().take(180), offset = offset?.coerceIn(0, text.length))
    }
}

internal class ThemeStudioDraft(
    val initial: ThemePack, val editing: Boolean, private val existing: Set<String>, val s: L10n,
) {
    companion object {
        val blank = ThemePack("blank-canvas", "纯净空白", titleZh = "纯净空白", titleEn = "Blank Canvas",
            description = "Clean default surfaces with no pre-filled overrides.")
        val templates = listOf(blank) + ThemePack.BUILT_INS
    }
    private data class Revision(val pack: ThemePack, val titlesEdited: Boolean, val assets: Set<String>)
    private fun remix(base: ThemePack): ThemePack {
        val stem = base.publicId.take(30).trimEnd('-')
        var id = "$stem-custom"
        var index = 2
        while (id in existing || ThemePack.builtInById(id) != null) id = "$stem-custom-${index++}"
        return base.copy(id = id, name = (base.displayName(s.locale.tag) + s.studio(" · 自定义", " · Custom")).runes(120),
            titleZh = null, titleEn = null, tags = emptyList(), author = null, license = null, source = null)
    }
    private val history = ArrayDeque<Revision>()
    private val future = ArrayDeque<Revision>()
    private val original = Revision(if (editing) initial.copy(id = initial.publicId) else remix(initial), false,
        initial.referencedImages + initial.referencedFonts)
    private var state by mutableStateOf(original)
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    val pack get() = state.pack
    // Picked files have unique names and remain staged for undo. Removing the last
    // reference should not prompt to discard a change that would never be saved.
    val dirty get() = state.pack != original.pack
    val fonts get() = (state.assets + pack.referencedFonts).filter {
        isSafeThemeAssetName(it, THEME_FONT_EXTENSIONS)
    }.sorted()
    val forSave: ThemePack get() {
        val p = pack
        return p.copy(id = p.id.trim().lowercase(), name = p.name.trim(), description = p.description.trim(),
            emptyState = if (p.emptyState.heroStyle == ThemeHeroStyle.customImage) p.emptyState
                else p.emptyState.copy(heroImage = null))
    }
    val replacing get() = initial.takeIf { editing && forSave.id == it.publicId }
    val missing get() = (forSave.referencedImages + forSave.referencedFonts) - state.assets
    fun error(): String? {
        val p = forSave
        val empty = p.emptyState
        return when {
            p.name.isBlank() -> s.studio("请填写主题名称。", "Please enter a theme name.")
            !isValidThemeId(p.id) || ThemePack.builtInById(p.id) != null -> s.studio(
                "主题 ID 只能用小写字母、数字和连字符，且不能和内置主题重名。",
                "Use a unique ID with lower-case letters, digits and hyphens.")
            replacing == null && p.id in existing -> s.studio("主题 ID「${p.id}」已经有了，请换一个。", "This theme ID is in use.")
            empty.heroStyle in listOf(ThemeHeroStyle.glyph, ThemeHeroStyle.seal) && empty.heroGlyph.isNullOrBlank() ->
                s.studio("文字和印章样式要先填 1–4 个字。", "The glyph and seal styles need 1–4 characters.")
            empty.heroStyle == ThemeHeroStyle.customImage && empty.heroImage == null ->
                s.studio("请先选一张主视觉图。", "Pick a hero image first.")
            missing.isNotEmpty() -> s.studio("请重新选择缺少的素材 ", "Pick the missing files again ") + missing.joinToString()
            else -> checkThemeJson(ThemePackParser.encodeToString(p)).error?.let { s.themeProblem(it) }
        }
    }

    fun json() = Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), ThemePackParser.toJson(pack))

    private var slider: Any? = null
    private var lastSlider: Any? = null

    /** The preview sees each value, but a complete drag occupies one undo step. */
    fun slide(id: Any, write: () -> Unit) {
        slider = id
        try { write() } finally { slider = null }
    }
    fun endSlide() { lastSlider = null }

    private fun change(next: Revision) {
        if (state == next) return
        future.clear()
        canRedo = false
        if (slider == null || slider !== lastSlider) {
            history.addLast(state)
            if (history.size > 30) history.removeFirst()
        }
        lastSlider = slider
        state = next
        canUndo = true
    }
    fun undo() {
        endSlide()
        val previous = history.removeLastOrNull() ?: return
        future.addLast(state)
        state = previous
        canUndo = history.isNotEmpty()
        canRedo = true
    }
    fun redo() {
        endSlide()
        val next = future.removeLastOrNull() ?: return
        history.addLast(state)
        state = next
        canUndo = true
        canRedo = future.isNotEmpty()
    }
    fun update(edit: (ThemePack) -> ThemePack) = change(state.copy(pack = edit(pack)))
    fun name(value: String) = update {
        if (state.titlesEdited) it.copy(name = value) else it.copy(name = value, titleZh = null, titleEn = null)
    }
    fun titles(zh: String?, en: String?) =
        change(state.copy(pack = pack.copy(titleZh = zh, titleEn = en), titlesEdited = true))

    fun replace(p: ThemePack) {
        change(state.copy(pack = p.copy(id = if (editing) pack.id else p.id,
            folderPath = pack.folderPath, assetRevision = pack.assetRevision), titlesEdited = true))
    }
    fun applyTemplate(p: ThemePack) = update {
        it.copy(palette = p.palette, surfaces = p.surfaces, typography = p.typography,
            shapes = p.shapes, components = p.components, emptyState = p.emptyState)
    }
    fun colors(dark: Boolean, edit: (ThemeColorOverrides) -> ThemeColorOverrides) = update {
        val p = it.palette
        it.copy(palette = if (dark) p.copy(dark = edit(p.dark)) else p.copy(light = edit(p.light)))
    }
    fun seed(argb: Int, hue: Double? = null) = update {
        val p = it.palette
        it.copy(palette = if (argb == p.seed) p.copy(tintHue = hue ?: p.tintHue)
            else p.copy(seed = argb, seedDark = null, tintHue = hue ?: p.tintHue,
                light = p.light.copy(primary = null), dark = p.dark.copy(primary = null)))
    }
    fun bubble(argb: Int?, dark: Boolean) = colors(dark) { p ->
        val ink = argb?.let {
            val value = Color(it).luminance() + .05
            if (value * value > .15) 0xff1f1e1b.toInt() else 0xfff7f7f7.toInt()
        }
        p.copy(userBubble = argb, onUserBubble = ink)
    }
    fun backdrop(argb: Int?, dark: Boolean) = colors(dark) {
        it.copy(backdropTop = argb, backdropBottom = if (it.backdropTop == it.backdropBottom) argb else it.backdropBottom)
    }
    fun harmonize() = update {
        it.copy(palette = it.palette.copy(seedDark = null, light = ThemeColorOverrides(), dark = ThemeColorOverrides()))
    }
    private fun surface(preset: ThemeSurfacePreset) = pack.surfaces.copy(preset = preset, chromeBlur = null,
        sheetBlur = null, cardOpacity = null, pillOpacity = null, hairlineWidth = null, rimOpacity = null, shadowOpacity = null)
    private val ThemeSurfacePreset.crisp get() = this == ThemeSurfacePreset.paper || this == ThemeSurfacePreset.outlined
    private fun ThemePack.withMaterialControls(): ThemePack {
        fun clear(tint: ThemeColorOverrides) = tint.copy(chromeFill = null, composerFill = null, composerBorder = null)
        return copy(
            palette = palette.copy(light = clear(palette.light), dark = clear(palette.dark)),
            components = components.copy(headerStyle = ThemeHeaderStyle.glass,
                composerStyle = ThemeComposerStyle.floatingGlass),
        )
    }

    val hasFixedControls: Boolean get() = pack.components.headerStyle != ThemeHeaderStyle.glass ||
        pack.components.composerStyle != ThemeComposerStyle.floatingGlass ||
        listOf(pack.palette.light, pack.palette.dark).any { it.chromeFill != null || it.composerFill != null || it.composerBorder != null }

    // Compare only the affected fields: a renamed or re-seeded starter still inherits
    // its controls, while a custom colour or border must survive a preset change.
    private fun ThemePack.hasStarterControls(): Boolean {
        fun ThemeColorOverrides.matches(other: ThemeColorOverrides) =
            chromeFill == other.chromeFill && composerFill == other.composerFill && composerBorder == other.composerBorder
        return ThemePack.BUILT_INS.any {
            components.headerStyle == it.components.headerStyle &&
                components.composerStyle == it.components.composerStyle &&
                palette.light.matches(it.palette.light) && palette.dark.matches(it.palette.dark)
        }
    }

    fun followMaterial() = update { it.withMaterialControls() }

    fun preset(value: ThemeSurfacePreset) {
        if (pack.surfaces.preset != value) update {
            val base = if (it.hasStarterControls()) it.withMaterialControls() else it
            base.copy(surfaces = surface(value), shapes = it.shapes.copy(borderWidth = if (value.crisp) 1.0 else .6))
        }
    }
    fun randomize(random: Random = Random.Default) = update {
        val hue = random.nextInt(360).toDouble()
        val accent = DshAccent.derive(Oklch(.54, .08 + random.nextDouble() * .05, hue).toArgb())
        val preset = ThemeSurfacePreset.entries.filterNot { it == ThemeSurfacePreset.flat }.random(random)
        val pattern = listOf(ThemeBackdropPattern.none, ThemeBackdropPattern.dots,
            ThemeBackdropPattern.cross, ThemeBackdropPattern.waves, ThemeBackdropPattern.grain).random(random)
        it.copy(
            palette = ThemePaletteSpec(accent.seed.toArgb(), accent.seedDark.toArgb(), hue,
                .35 + random.nextDouble() * .45, if (preset == ThemeSurfacePreset.paper) 0.0 else .35 + random.nextDouble() * .45),
            surfaces = surface(preset).copy(pattern = pattern, patternOpacity = if (pattern == ThemeBackdropPattern.grain) .045 else .07,
                backdropGradient = ThemeBackdropGradient.entries.random(random), glowLayout = ThemeGlowLayout.entries.random(random)),
            shapes = it.shapes.copy(cornerScale = if (preset.crisp) .75 else .95 + random.nextDouble() * .35,
                borderWidth = if (preset.crisp) 1.0 else .6, bubbleCorners = ThemeBubbleCorners.entries.random(random)),
            components = it.components.copy(
                userBubbleStyle = ThemeUserBubbleStyle.entries.filterNot { it == ThemeUserBubbleStyle.minimal }.random(random),
                assistantStyle = ThemeAssistantStyle.entries.filterNot { it == ThemeAssistantStyle.quote }.random(random),
                turnDivider = ThemeTurnDivider.entries.filterNot { it == ThemeTurnDivider.dashed }.random(random)))
    }

    fun asset(slot: StudioAsset, value: String?, picked: Boolean = false) {
        val p = pack
        val t = p.typography
        val next = when (slot) {
            StudioAsset.Background -> p.copy(surfaces = p.surfaces.copy(backdropImage = value))
            StudioAsset.Assistant -> p.copy(components = p.components.copy(assistantAvatar = value))
            StudioAsset.User -> p.copy(components = p.components.copy(userAvatar = value))
            StudioAsset.Hero -> p.copy(emptyState = p.emptyState.copy(heroImage = value,
                heroStyle = if (value != null) ThemeHeroStyle.customImage else
                    if (p.emptyState.heroStyle == ThemeHeroStyle.customImage) ThemeHeroStyle.badge else p.emptyState.heroStyle))
            StudioAsset.Ui -> p.copy(typography = t.copy(uiFont = requireNotNull(value)))
            StudioAsset.Code -> p.copy(typography = t.copy(codeFont = requireNotNull(value)))
            StudioAsset.Heading -> p.copy(typography = t.copy(headingFont = requireNotNull(value)))
            StudioAsset.Reading -> {
                requireNotNull(value)
                p.copy(typography = t.copy(readingFont = value, headingFont = value),
                    components = p.components.copy(useReadingFontForReply = value != "system"),
                    emptyState = if (ThemeTypographySpec.isCustomFontAsset(value)) p.emptyState
                        else p.emptyState.copy(useReadingFontForGreeting = value == "serif"))
            }
        }
        change(state.copy(pack = next, assets = if (picked && value != null) state.assets + value else state.assets))
    }
}

internal fun L10n.themeProblem(raw: String): String = when {
    raw.startsWith("Invalid JSON") -> studio("JSON 格式有误，请检查引号、逗号和括号。", "Check the JSON quotes, commas and brackets.")
    raw.contains("theme.json id") -> studio("请检查主题 ID，最多 40 个字符。", "Check the theme ID, up to 40 characters.")
    raw.contains("theme.json name") -> studio("请填写主题名称，最多 120 个字。", "Enter a theme name, up to 120 characters.")
    raw.contains("theme.json source") -> studio("来源链接必须是有效的 HTTPS 地址。", "Use a valid HTTPS source link.")
    raw.contains("theme.json tag") -> studio("最多 8 个标签，不可重复，每个最多 32 个字。", "Use up to eight distinct tags of up to 32 characters.")
    raw.contains("heroGlyph") -> studio("文字或印章需要 1–4 个字。", "Enter 1–4 characters for a glyph or seal.")
    raw.contains("heroImage") -> studio("请先选择有效的主视觉图。", "Choose a valid hero image first.")
    else -> raw
}
