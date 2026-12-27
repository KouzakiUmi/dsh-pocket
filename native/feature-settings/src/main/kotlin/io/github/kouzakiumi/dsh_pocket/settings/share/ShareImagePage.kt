package io.github.kouzakiumi.dsh_pocket.settings.share

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Flutter remembers the most recently chosen template for this process only.
private var lastTemplate: ShareTemplate? = null

@Composable
internal fun ShareImagePage(
    replay: Replay, s: L10n, enabled: Boolean, canSave: Boolean, notice: String?,
    back: () -> Unit, export: (ShareCard, Boolean) -> Unit,
) = with(s) {
    val colors = MaterialTheme.colorScheme
    val accent = colors.primary.toArgb()
    var style by remember(replay) {
        mutableStateOf(CardStyle(lastTemplate ?: if (colors.surface.luminance() < .5f) ShareTemplate.Dark else ShareTemplate.Light))
    }
    val questions = remember(replay) { replay.entries.any { it.type == "user" } }
    val replies = remember(replay) { replay.entries.any { it.type == "reply" && it.text.isNotBlank() } }
    val meta = remember(replay) { replay.cardFacts(s).isNotBlank() || replay.entries.any { it.type == "tool" } }
    BackHandler { if (enabled) back() }
    key(replay, style, accent) {
        val card by produceState<Result<ShareCard>?>(null) {
            value = withContext(Dispatchers.Default) { runCatching { ShareCard(replay, style, s, accent) } }
        }
        val ready = card?.getOrNull()
        DshSettingsScaffold(
            title = viewShareAsImage, onNavigateBack = { if (enabled) back() }, backContentDescription = commonBack,
            bottomBar = {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    if (!enabled) LinearProgressIndicator(Modifier.fillMaxWidth())
                    notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (canSave) OutlinedButton(onClick = { if (ready != null) export(ready, true) },
                            enabled = enabled && ready != null, modifier = Modifier.weight(1f)) { Text(viewShareSaveImage) }
                        Button(onClick = { if (ready != null) export(ready, false) },
                            enabled = enabled && ready != null, modifier = Modifier.weight(1f)) { Text(commonShare) }
                    }
                }
            },
        ) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (template in ShareTemplate.entries) {
                        FilterChip(style.template == template, {
                            lastTemplate = template
                            style = style.copy(template = template)
                        }, { Text(template.label(s)) }, enabled = enabled)
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (questions && replies) FilterChip(style.questions, {
                        style = style.copy(questions = !style.questions)
                    }, { Text(viewShareQuestion) }, enabled = enabled)
                    if (meta) FilterChip(style.meta, { style = style.copy(meta = !style.meta) },
                        { Text(viewShareModelSteps) }, enabled = enabled)
                }
            }
            when {
                card == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                ready == null -> item {
                    Text(if (card?.exceptionOrNull() is TooLarge) pluginsTooLargeShareFile else viewShareImageFailed,
                        Modifier.padding(16.dp))
                }
                else -> {
                    // The image can exceed Canvas texture limits. A viewport only needs adjacent tiles.
                    val tile = 768
                    items((ready.height + tile - 1) / tile) { index ->
                        val top = index * tile
                        val rows = minOf(tile, ready.height - top)
                        val image by produceState<Result<Bitmap>?>(null, ready, top) {
                            value = withContext(Dispatchers.Default) { runCatching { ready.strip(top, rows, 1) } }
                        }
                        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                            Box(Modifier.widthIn(max = 390.dp).fillMaxWidth().aspectRatio(390f / rows)) {
                                val bitmap = image?.getOrNull()
                                if (bitmap != null) Image(bitmap.asImageBitmap(), if (index == 0) viewShareImagePreview else null,
                                    Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                                else if (image?.isFailure == true) Text(viewShareImageFailed)
                                else LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
    }
}
