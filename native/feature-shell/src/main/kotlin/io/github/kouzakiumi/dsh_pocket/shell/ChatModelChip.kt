package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.ReasoningEffort
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlinx.coroutines.CancellationException

internal val LocalHeaderCatalog = compositionLocalOf<ModelCatalog?> { null }

/** Shared by the title and keyboard. Never pin the host's displayed default as the user's choice. */
@Composable
internal fun rememberHeaderCatalog(model: ChatHostModel): ModelCatalog? {
    val directory = model.chatDirectory ?: return null
    val carrier = model.carrier ?: return null
    var catalog by remember(directory) { mutableStateOf<ModelCatalog?>(null) }
    LaunchedEffect(directory, model.modelRevision) {
        if (!carrier.allowsEndpoint("models/catalog")) return@LaunchedEffect
        val value = try { directory.listModels() }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null } // The picker owns the explicit retry if the catalogue is unavailable.
        if (model.owns(carrier) && directory === model.chatDirectory) catalog = value
    }
    return catalog
}

@Composable
internal fun ModelPickerButton(selection: ModelSelection?, strings: L10n, enabled: Boolean, onClick: () -> Unit) {
    val catalog = LocalHeaderCatalog.current
    val active = selection ?: catalog?.defaultSelection
    val name = remember(active, catalog, strings) {
        if (active == null) strings.viewModelSelect else shortModelName(catalog?.models?.firstOrNull {
            it.provider == active.provider && it.id == active.model
        }?.name ?: active.model)
    }
    val effort = active?.reasoningEffort?.let {
        if (active.provider == "trae" && it == "low") strings.pickerTraeLight
        else resolveEffortLabel(ReasoningEffort(it, it), strings)
    }
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp)
    val muted = colors.onSurfaceVariant
    val full = buildAnnotatedString {
        append(name)
        if (effort != null) {
            val start = length
            append(" · " + effort)
            addStyle(androidx.compose.ui.text.SpanStyle(color = muted, fontWeight = FontWeight.Normal), start, length)
        }
    }
    val measure = rememberTextMeasurer()
    val em = with(LocalDensity.current) { 13.sp.toDp() }
    Row(Modifier.widthIn(max = 180.dp).heightIn(min = 36.dp).testTag("chat-model-picker")
        .semantics { contentDescription = full.text }
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(start = 6.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f, fill = false).widthIn(max = em * 10f)) {
            if (maxWidth >= em * 2.5f) {
                val label = if (effort != null && measure.measure(full, style, maxLines = 1).size.width > constraints.maxWidth)
                    AnnotatedString(name) else full
                Text(label, style = style, color = if (enabled) colors.onSurface else muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 3.dp))
            }
        }
        ChatGlyph(0xe007, size = 16, color = muted)
    }
}
