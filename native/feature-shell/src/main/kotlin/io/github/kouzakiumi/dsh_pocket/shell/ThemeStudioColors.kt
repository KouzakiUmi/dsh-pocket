package io.github.kouzakiumi.dsh_pocket.shell

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlin.math.roundToInt

private class StudioSwatches(pack: ThemePack, dark: Boolean) {
    private val accent = DshAccent.fromThemePack(pack)
    private val scheme = applyThemePackScheme(
        if (dark) DshPalette.darkScheme(accent) else DshPalette.lightScheme(accent), pack, dark)
    private val surface = applyThemePackSurfaces(
        if (dark) DshSurfaces.dark(accent) else DshSurfaces.light(accent), pack, dark, blurEnabled = true)
    private val colors = applyThemePackColors(DshColors.forAccent(dark, accent), pack, dark)
    private val syntax = MistSyntaxPalette.forBrightness(dark)
    private val style = DshThemeStyle.build(pack, dark)
    private val send = pack.components.sendButtonStyle
    val custom = if (dark) pack.palette.dark else pack.palette.light
    operator fun get(key: String) = custom[key] ?: when (key) {
        "backdropTop" -> surface.backdropTop
        "backdropBottom" -> surface.backdropBottom
        "glowPrimary" -> surface.glowPrimary
        "glowSecondary" -> surface.glowSecondary
        "surface" -> scheme.surface
        "onSurface", "heading", "patternInk", "onAssistantBubble" -> scheme.onSurface
        "onSurfaceVariant" -> scheme.onSurfaceVariant
        "outline" -> scheme.outline
        "outlineVariant", "userBubbleBorder", "assistantBorder" -> scheme.outlineVariant
        "primary", "link", "rule" -> scheme.primary
        "onPrimary" -> scheme.onPrimary
        "primaryContainer" -> scheme.primaryContainer
        "onPrimaryContainer" -> scheme.onPrimaryContainer
        "userBubble" -> surface.userBubble
        "onUserBubble" -> surface.onUserBubble
        "assistantBubble", "cardFill" -> surface.card.fill
        "codeWellBg", "inlineCodeBg" -> colors.codeWellBg
        "codeWellHeader" -> colors.codeWellHeader
        "codeWellFg", "inlineCodeFg" -> colors.codeWellFg
        "codeWellBorder" -> colors.codeWellBorder
        "chromeFill" -> (style.headerGlass(scheme, surface) ?: surface.chrome).fill
        "composerFill" -> style.composerGlass(scheme, surface).fill
        "composerBorder" -> style.composerGlass(scheme, surface).hairline
        "hairline" -> surface.chrome.hairline
        "sheetFill" -> surface.sheet.fill
        "textTertiary" -> colors.textTertiary
        "success" -> colors.success
        "warning" -> colors.warning
        "danger" -> colors.danger
        "info" -> colors.info
        "sendButton" -> when (send) {
            ThemeSendButtonStyle.ink -> scheme.onSurface
            ThemeSendButtonStyle.tonal -> scheme.primaryContainer
            ThemeSendButtonStyle.outlined -> Color.Transparent
            ThemeSendButtonStyle.primary -> scheme.primary
        }
        "onSendButton" -> when (send) {
            ThemeSendButtonStyle.ink -> scheme.surface
            ThemeSendButtonStyle.tonal -> scheme.onPrimaryContainer
            ThemeSendButtonStyle.outlined -> scheme.primary
            ThemeSendButtonStyle.primary -> scheme.onPrimary
        }
        "syntaxKeyword" -> syntax.keyword
        "syntaxString" -> syntax.string
        "syntaxNumber" -> syntax.number
        "syntaxComment" -> syntax.comment
        "syntaxFunction" -> syntax.function
        "syntaxType" -> syntax.type
        else -> colors.codeWellFg
    }.toArgb()
}

private class Seed(val argb: Long, val zh: String, val en: String, val hue: Int)
private val seeds = listOf(
    Seed(0xffa14732, "赤陶", "Terracotta", 74), Seed(0xff2b6a58, "青瓷", "Celadon", 162),
    Seed(0xff4b67b4, "雾蓝", "Mist Blue", 260), Seed(0xff0d736a, "矩阵青", "Matrix Teal", 192),
    Seed(0xff9a5b1f, "琥珀", "Amber", 52), Seed(0xff5f7a55, "苔绿", "Moss", 140),
    Seed(0xff726291, "暮紫", "Dusk", 295), Seed(0xffb85a7c, "落樱", "Sakura", 342),
    Seed(0xff4e525b, "石墨", "Graphite", 262),
)

@Composable
internal fun ThemeStudioDraft.Colors(dark: Boolean, open: Boolean, more: @Composable () -> Unit) {
    val v = pack.palette
    val light = remember(pack) { StudioSwatches(pack, false) }
    val night = remember(pack) { StudioSwatches(pack, true) }
    @Composable fun bubbleSwatch(id: String, nightMode: Boolean) {
        val swatches = if (nightMode) night else light
        val label = if (nightMode) s.studio("我的气泡 · 深色", "My bubble · Dark")
            else s.studio("我的气泡 · 浅色", "My bubble · Light")
        Swatch(s, id, label, swatches.custom.userBubble, swatches["userBubble"]) { bubble(it, nightMode) }
    }
    var palette by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (option in seeds) FilterChip(v.seed == option.argb.toInt(), { seed(option.argb.toInt(), option.hue.toDouble()) },
            label = { Text(s.studio(option.zh, option.en)) }, shape = CircleShape,
            leadingIcon = { Box(Modifier.size(14.dp).background(Color(option.argb), CircleShape)) })
    }
    Swatch(s, "accent", s.studio("自定义主色", "Custom accent"), v.seed, v.seed, false) { if (it != null) seed(it) }
    bubbleSwatch("bubble", dark)
    Swatch(s, "light-top", s.studio("浅色背景（可选）", "Light page (optional)"), v.light.backdropTop, light["backdropTop"]) {
        backdrop(it, false)
    }
    Swatch(s, "dark-top", s.studio("深色背景（可选）", "Dark page (optional)"), v.dark.backdropTop, night["backdropTop"]) {
        backdrop(it, true)
    }
    Choices(s.studio("背景光晕", "Backdrop glow"), v.glowOpacity, listOf(0.0 to s.studio("没有", "None"),
        .45 to s.studio("柔和", "Soft"), 1.0 to s.studio("明显", "Full"))) { value ->
        update { it.copy(palette = it.palette.copy(glowOpacity = value)) }
    }
    val keys = ThemeColorOverrides.TOKEN_KEYS
    val changed = keys.count { v.light[it] != null } + keys.count { v.dark[it] != null }
    val all = s.studio("全部颜色", "All colors")
    OutlinedButton({ palette = true }, Modifier.fillMaxWidth().testTag("theme-studio-colors")) {
        Text(if (changed == 0) all else "$all · " + s.studio("已改 $changed 项", "$changed changed"))
    }
    TextButton(::harmonize) { Text(s.studio("按主色自动协调", "Harmonize from accent")) }
    if (palette) AllColors(dark, all) { palette = false }
    more()
    if (open) {
        Swatch(s, "dark-accent", s.studio("深色主色（可选）", "Dark accent"), v.seedDark, night["primary"]) { value ->
            update { it.copy(palette = it.palette.copy(seedDark = value)) }
        }
        bubbleSwatch(if (dark) "light-bubble" else "dark-bubble", !dark)
        Swatch(s, "light-end", s.studio("浅色渐变底端（可选）", "Light bottom end"), v.light.backdropBottom, light["backdropBottom"]) { a ->
            colors(false) { it.copy(backdropBottom = a) }
        }
        Swatch(s, "dark-end", s.studio("深色渐变底端（可选）", "Dark bottom end"), v.dark.backdropBottom, night["backdropBottom"]) { a ->
            colors(true) { it.copy(backdropBottom = a) }
        }
        Tune(s.studio("背景和文字偏向的色调", "Tint of backgrounds and text"), v.tintHue, 0.0, 360.0,
            DshAccent.fromThemePack(pack).tintHue, 1.0, reset = { update { it.copy(palette = it.palette.copy(tintHue = null)) } }) { a ->
            update { it.copy(palette = it.palette.copy(tintHue = a)) }
        }
        Tune(s.studio("色调的浓淡", "Tint strength"), v.tintChroma, 0.0, 2.0) { a ->
            update { it.copy(palette = it.palette.copy(tintChroma = a)) }
        }
        Tune(s.studio("光晕强度", "Glow strength"), v.glowOpacity, 0.0, 1.0) { a ->
            update { it.copy(palette = it.palette.copy(glowOpacity = a)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeStudioDraft.AllColors(startDark: Boolean, title: String, close: () -> Unit) {
    var dark by remember { mutableStateOf(startDark) }
    val swatches = remember(dark, pack) { StudioSwatches(pack, dark) }
    DshBottomSheet(close, title = title) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!dark, { dark = false }, label = { Text(s.studio("浅色", "Light")) })
            FilterChip(dark, { dark = true }, label = { Text(s.studio("深色", "Dark")) })
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { colors(dark) { ThemeColorOverrides() } },
                enabled = !swatches.custom.isEmpty) { Text(s.commonClear) }
        }
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(.84f), contentPadding = PaddingValues(horizontal = 16.dp)) {
            items(ThemeColorOverrides.TOKEN_KEYS, key = { it }) { key ->
                val opacity = pack.surfaces.cardOpacity
                if (opacity != null && (key == "cardFill" || key == "assistantBubble")) {
                    val pct = (opacity * 100).roundToInt()
                    TextButton({ update { it.copy(surfaces = it.surfaces.copy(cardOpacity = null)) } },
                        Modifier.testTag("theme-use-alpha-$key")) {
                        Text(s.studio("材质已统一为 $pct% · 改用颜色的不透明度",
                            "Material overrides opacity at $pct% · Use color opacity"))
                    }
                }
                Swatch(s, key, s.studioColor(key), swatches.custom[key], swatches[key]) { value ->
                    colors(dark) { it.withToken(key, value) }
                }
            }
        }
    }
}

@Composable
private fun Swatch(
    s: L10n, key: String, label: String, custom: Int?, color: Int, optional: Boolean = true,
    set: (Int?) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).testTag("theme-color-$key").clickable { picking = true }.padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(30.dp).background(Color(color), CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(formatThemeHexColor(color), style = MaterialTheme.typography.labelSmall,
                color = if (custom == null) DshThemeTokens.colors.textTertiary else LocalContentColor.current)
        }
        if (optional && custom != null) IconButton({ set(null) }, Modifier.testTag("theme-color-clear-$key")) {
            Icon(DshIcons.Close, s.commonClear, Modifier.size(16.dp))
        }
    }
    if (picking) ColorEditor(s, color, label, optional, { picking = false }) { value ->
        picking = false
        set(value)
    }
}

@Composable
private fun ColorEditor(s: L10n, initial: Int, title: String, opacity: Boolean, close: () -> Unit, save: (Int) -> Unit) {
    var hsv by remember { mutableStateOf(FloatArray(3).also { AndroidColor.colorToHSV(initial, it) }) }
    var alpha by remember { mutableIntStateOf(if (opacity) AndroidColor.alpha(initial) else 255) }
    var hex by remember { mutableStateOf(formatThemeHexColor(initial)) }
    val parsed = parseThemeHexColor("#" + hex.trim().removePrefix("#"))
    val valid = parsed != null && (opacity || AndroidColor.alpha(parsed) == 255)
    fun change(index: Int, value: Float) {
        if (index == 3) alpha = (value * 255).roundToInt() else hsv = hsv.copyOf().also { it[index] = value }
        hex = formatThemeHexColor(AndroidColor.HSVToColor(alpha, hsv))
    }
    AlertDialog(onDismissRequest = close, title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(hex, { value ->
                    hex = value.take(9)
                    val next = parseThemeHexColor("#" + hex.trim().removePrefix("#"))
                    if (next != null) {
                        hsv = FloatArray(3).also { AndroidColor.colorToHSV(next, it) }
                        alpha = if (opacity) AndroidColor.alpha(next) else 255
                    }
                }, singleLine = true, isError = !valid, modifier = Modifier.testTag("theme-color-hex"),
                    leadingIcon = { Box(Modifier.size(24.dp).background(Color(parsed ?: initial), CircleShape)) })
                Text(s.studio("色相", "Hue"))
                Box(Modifier.fillMaxWidth().height(8.dp).background(Brush.horizontalGradient((0..6).map {
                    Color.hsv((it * 60f) % 360, 1f, 1f)
                }), CircleShape))
                Slider(hsv[0], { change(0, it) }, valueRange = 0f..360f)
                Text(s.studio("饱和度", "Saturation"))
                Slider(hsv[1], { change(1, it) })
                Text(s.studio("亮度", "Brightness"))
                Slider(hsv[2], { change(2, it) })
                if (opacity) {
                    Text(s.studio("不透明度", "Opacity"))
                    Slider(alpha / 255f, { change(3, it) })
                }
            }
        },
        confirmButton = { TextButton({ if (parsed != null && valid) save(parsed) }, enabled = valid,
            modifier = Modifier.testTag("theme-color-save")) { Text(s.commonSave) } },
        dismissButton = { TextButton(close) { Text(s.commonCancel) } })
}
