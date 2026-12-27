package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.foundation.layout.size
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp

/** In-process only. Pages may request an editable question, never a send or arbitrary attachment. */
enum class GuideTopic(val page: String) {
    Overview("10-settings"), PhoneControl("04-phone-control"), PhoneAlways("04-phone-control"),
    AppRules("04-phone-control"), FullAccess("10-settings"), PhoneFiles("10-settings"),
    AllowForChat("01-chat"), Plugins("08-plugins"), Remote("03-engine-hosts"),
}

fun interface AskGuide {
    fun question(topic: GuideTopic, query: String?)
    fun open(topic: GuideTopic) = question(topic, null)
}

val LocalAskGuide = staticCompositionLocalOf<AskGuide?> { null }

/** Code points come from app/lib/ui/theme/dsh_glyphs.dart and the same bundled typeface. */
@Composable
fun DshGlyph(code: Int, label: String? = null, size: Int = 22, color: Color = MaterialTheme.colorScheme.onSurface) {
    val assets = LocalContext.current.assets
    val icons = remember(assets) { DshBundledFontLoader.loadBundledFontFamily(assets, FontResolver.FAMILY_DSH_ICONS) }
    val unit = with(androidx.compose.ui.platform.LocalDensity.current) { size.dp.toSp() }
    Text(code.toChar().toString(), fontFamily = icons, fontSize = unit, lineHeight = unit,
        color = color, maxLines = 1, modifier = Modifier.clearAndSetSemantics {
            if (label != null) contentDescription = label
        })
}

@Composable
fun AskGuideButton(topic: GuideTopic, label: String, enabled: Boolean = true) {
    val guide = LocalAskGuide.current ?: return
    IconButton(onClick = { guide.open(topic) }, enabled = enabled,
        modifier = Modifier.size(44.dp).testTag("ask-ai-" + topic.name)) {
        DshGlyph(0xe09e, label, color = LocalContentColor.current)
    }
}

@Composable
fun AskGuideLink(topic: GuideTopic, label: String, dismiss: () -> Unit) {
    val guide = LocalAskGuide.current ?: return
    TextButton(onClick = { dismiss(); guide.open(topic) }, modifier = Modifier.testTag("ask-ai-" + topic.name)) {
        DshGlyph(0xe09e, size = 16, color = LocalContentColor.current)
        Text(" " + label)
    }
}
