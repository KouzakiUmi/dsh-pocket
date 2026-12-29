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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.ReasoningEffort
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionModelSnapshot
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary

internal class ConfirmedModel(val selection: ModelSelection, val previous: SessionModelSnapshot?)

internal fun resolveSessionModel(
    confirmed: ConfirmedModel?, live: SessionModelSnapshot?, listed: ModelSelection?,
): ModelSelection? = when {
    // Do not let the pre-write event undo a confirmation. A subsequent event (including
    // a remote change or an explicit clear) always wins over the local choice.
    confirmed != null && (live == null || confirmed.previous === live) -> confirmed.selection
    live != null -> live.selection
    else -> listed
}

/** Only current can be used for usage, capabilities and the active picker highlight. */
internal data class SessionModelDisplay(val current: ModelSelection?, val pending: ModelSelection? = null)

internal class ConversationModels {
    private class Observation(val source: Any, val reading: ChatModelReading, val pending: Boolean)
    private var observed by mutableStateOf<Observation?>(null)
    private var confirmed by mutableStateOf<ConfirmedModel?>(null)
    val chosen get() = confirmed?.selection

    fun choose(value: ModelSelection?, previous: SessionModelSnapshot?) {
        confirmed = value?.let { ConfirmedModel(it, previous) }
        observed = null
    }

    // Keep just the source flow's identity. A different registration or live event wins.
    fun observe(source: Any, live: SessionModelSnapshot?, reading: ChatModelReading, pending: Boolean) {
        if (reading.previous === live) observed = Observation(source, reading, pending)
    }

    fun display(source: Any?, live: SessionModelSnapshot?, listed: ModelSelection?): SessionModelDisplay {
        val same = observed?.takeIf { it.source === source && it.reading.previous === live }
        return if (same != null && !same.pending) SessionModelDisplay(same.reading.selection)
        else SessionModelDisplay(resolveSessionModel(confirmed, live, listed), same?.reading?.selection)
    }
}

@Composable
internal fun Conversation.observeModelDisplay(actions: SessionActions?, row: SessionSummary? = null): SessionModelDisplay {
    val source = actions?.takeIf { it.sessionId == id }?.currentModel
    val live = key(this, actions) { source?.collectAsStateWithLifecycle()?.value }
    return models.display(source, live, row?.takeIf { it.sessionId == id }?.projections?.nextModel)
}

@Composable
internal fun Conversation.observeModel(actions: SessionActions?, row: SessionSummary? = null): ModelSelection? =
    observeModelDisplay(actions, row).current

internal val LocalHeaderCatalog = compositionLocalOf<ModelCatalog?> { null }

/** Shared by the title and keyboard. Never pin the host's displayed default as the user's choice. */
@Composable
internal fun rememberHeaderCatalog(model: ChatHostModel): ChatModelCatalog? {
    val catalog = model.chatCatalog ?: return null
    val session = model.selection?.session
    LifecycleStartEffect(catalog) {
        catalog.start()
        onStopOrDispose {
            // Do not reuse a draft's catalog after a visit to provider settings.
            if (model.selection == null) catalog.invalidate()
        }
    }
    LaunchedEffect(catalog, session) {
        session?.modelCatalogRevision?.collect(catalog::hostChanged)
    }
    return catalog
}

internal fun modelControlName(active: ModelSelection?, catalog: ModelCatalog?, strings: L10n): String {
    if (active == null) return strings.viewModelSelect
    return modelSelectionLabel(catalog?.groups?.firstOrNull { it.id == active.provider }, active)
}

internal fun modelControlEffort(active: ModelSelection?, strings: L10n): String? =
    active?.reasoningEffort?.let {
        if (active.provider == "trae" && it == "low") strings.pickerTraeLight
        else resolveEffortLabel(ReasoningEffort(it, it), strings)
    }

@Composable
internal fun ModelPickerButton(
    selection: ModelSelection?, strings: L10n, enabled: Boolean,
    pending: ModelSelection? = null, onClick: () -> Unit,
) {
    val catalog = LocalHeaderCatalog.current
    val active = pending ?: selection ?: catalog?.defaultSelection
    val name = remember(active, catalog, strings) { modelControlName(active, catalog, strings) }
    val effort = modelControlEffort(active, strings)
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
        .semantics { contentDescription = if (pending == null) full.text else "${full.text} · ${strings.shellPending}" }
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(start = 6.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f, fill = false).padding(end = 3.dp).widthIn(max = em * 10f)) {
            if (maxWidth >= em * 2.5f) {
                val label = if (effort != null && measure.measure(full, style, maxLines = 1).size.width > constraints.maxWidth)
                    AnnotatedString(name) else full
                Column {
                    ChatMotionLabel(label, style = style, color = if (enabled) colors.onSurface else muted)
                    if (pending != null) Text(strings.shellPending, color = colors.tertiary,
                        style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
        ChatGlyph(0xe007, size = 16, color = muted)
    }
}
