package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** A surface with a live reply callback submits an explicit choice independently of its draft. */
val LocalVisualReplyImmediate = staticCompositionLocalOf { false }
internal val LocalVisualRepair = staticCompositionLocalOf { false }

@Composable
internal fun VisualReplyCard(
    card: VisualReply, strings: L10n, draft: ((String) -> Unit)?, source: @Composable () -> Unit,
) {
    var raw by remember { mutableStateOf(false) }
    val memory = rememberSaveableStateHolder()
    Column(Modifier.fillMaxWidth().testTag("chat-visual-reply"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(card.title.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { raw = !raw }) { Text(if (raw) strings.commonClose else strings.viewShowSource) }
        }
        if (raw) source() else memory.SaveableStateProvider("visual") {
            VisualBody(card, strings, draft)
        }
    }
}

@Composable
internal fun tone(name: String?): Color = with(DshThemeTokens.colors) {
    when (name) {
        "good", "positive", "success", "tip" -> success
        "warn", "warning", "caution" -> warning
        "bad", "negative", "danger", "error" -> danger
        "info" -> info
        "muted" -> textTertiary
        else -> MaterialTheme.colorScheme.onSurface
    }
}

@Composable
internal fun VisualPart(part: ReplyPart, s: L10n, draft: ((String, String?) -> Unit)?, title: String? = null) {
    val type = MaterialTheme.typography
    when (part) {
        is ReplyInput -> LiveInput(part, s)
        is ReplyForm -> LiveForm(part, s, draft, title)
        is ReplyDisplay -> VisualControlDisplay(part.kind, part.raw, s)
        is ReplyLayout -> Column(Modifier.fillMaxWidth()) {
            VisualContainer(part.kind, part.labels, s, part.expanded, part.columns) { i -> VisualPart(part.items[i], s, draft, title) }
            if (part.hidden > 0) Text(s.viewUiHiddenItems(part.hidden.toLong()), style = type.labelSmall)
        }
        is ReplyPart.Group -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val comparison = part.row && part.items.all { it is ReplyPart.Rows && it.title != null }
            if (comparison) ReplyCompare(part, s)
            else if (part.row) {
                for (pair in part.items.chunked(2)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { child -> Box(Modifier.weight(1f)) { VisualPart(child, s, draft, title) } }
                    }
                }
            } else part.items.forEach { VisualPart(it, s, draft, title) }
            if (!comparison && part.hidden > 0) Text(s.viewUiHiddenItems(part.hidden.toLong()), style = type.labelSmall)
        }
        is ReplyPart.Note -> ReplyNote(part, s)
        is ReplyPart.Metric -> Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(part.label, style = type.labelLarge)
                Text(part.shown(s), color = tone(part.tone), style = type.headlineSmall)
                part.caption?.let { Text(it, style = type.bodySmall) }
            }
        }
        is ReplyPart.Rows -> if (part.items.firstOrNull()?.status != null) ReplySteps(part, s)
        else Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                part.title?.let { title ->
                    Text(listOfNotNull(title, part.badge).joinToString(" · "), style = type.titleSmall)
                }
                part.items.forEachIndexed { index, entry ->
                    if (index > 0) HorizontalDivider()
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.label, style = type.bodyMedium)
                            entry.detail?.let { Text(it, style = type.bodySmall) }
                        }
                        entry.value?.let { Text(it, Modifier.weight(1f), style = type.labelLarge) }
                    }
                }
            }
        }
        is ReplyPart.Chart, is ReplyPart.Table, is ReplyPlot, is ReplyGraph -> VisualFigure(part, title, s)
        is ReplyPart.Timer -> ReplyTimer(part, title, s)
        is ReplyPart.Checklist -> ReplyChecklist(part, s)
        is ReplyPart.Options -> if (part.answer != null) ReplyQuiz(part, s) else ReplyChoices(part, s, draft)
        is ReplyPart.Confirm -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val positive = part.yes ?: s.commonConfirm
            val negative = part.no ?: s.commonCancel
            val mode = LocalVisualInteraction.current
            val accepted = (mode as? VisualInteraction.Answered)?.takeIf { it.part === part }?.confirmed
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(enabled = draft != null, modifier = Modifier.weight(1f).semantics { selected = accepted == false },
                    onClick = { draft?.invoke(if (negative == s.commonCancel) negative else s.viewUiReplyCancel(negative), null) }
                ) { Text(if (accepted == false) "✓ $negative" else negative) }
                Button(enabled = draft != null, modifier = Modifier.weight(1f).semantics { selected = accepted == true },
                    onClick = { draft?.invoke(if (positive == s.commonConfirm) positive else s.viewUiReplyConfirm(positive), null) }
                ) { Text(if (accepted == true) "✓ $positive" else positive) }
            }
            val caption = mode.caption(s) ?: if (draft != null && !LocalVisualReplyImmediate.current) s.pullRequestDraft else null
            if (caption != null) Text(caption, style = type.labelMedium)
        }
    }
}

@Composable
private fun ReplyChoices(part: ReplyPart.Options, s: L10n, draft: ((String, String?) -> Unit)?) {
    var selected by remember(part) { mutableStateOf(emptySet<Int>()) }
    var typed by remember(part) { mutableStateOf("") }
    val mode = LocalVisualInteraction.current
    val saved = (mode as? VisualInteraction.Answered)?.takeIf { it.part === part }
    val settled = mode is VisualInteraction.Answered || mode == VisualInteraction.Expired
    val enabled = draft != null
    val immediate = LocalVisualReplyImmediate.current
    val sendSingle = immediate && !part.multi && part.freeText == null
    val canSubmit = enabled && (selected.isNotEmpty() || typed.isNotBlank())
    fun submit() {
        if (!canSubmit) return
        val labels = selected.sorted().joinToString("、") { part.choices[it].label }
        draft?.invoke(if (labels.isBlank()) "" else s.viewUiReplyChoice(labels),
            typed.trim().takeIf { it.isNotEmpty() }?.let { s.viewUiReplyOther(it) })
    }
    Column(Modifier.fillMaxWidth()) {
        if (part.multi && !settled) Text(s.viewUiMultiple, style = MaterialTheme.typography.labelMedium)
        part.choices.forEachIndexed { index, choice ->
            val picked = if (settled) index in saved?.selected.orEmpty() else index in selected
            Row(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(picked, enabled = enabled, role = if (part.multi) Role.Checkbox else Role.RadioButton) {
                    if (sendSingle) draft?.invoke(s.viewUiReplyChoice(choice.label), null)
                    else selected = when {
                        !part.multi && part.freeText != null && picked -> emptySet()
                        !part.multi -> setOf(index)
                        it -> selected + index
                        else -> selected - index
                    }
                }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (part.multi) Checkbox(picked, null, enabled = enabled)
                else RadioButton(picked, null, enabled = enabled)
                Column(Modifier.weight(1f)) {
                    Text(choice.label)
                    choice.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                if (sendSingle && enabled) Text(s.commonSend, style = MaterialTheme.typography.labelMedium)
            }
        }
        if (part.truncated) Text(s.viewUiFirstOptions(8), style = MaterialTheme.typography.labelSmall)
        if (!sendSingle && draft != null) {
            part.freeText?.let { hint ->
                OutlinedTextField(
                    value = typed, onValueChange = { typed = it }, enabled = enabled,
                    modifier = Modifier.fillMaxWidth().testTag("dsh-ui-freetext"),
                    placeholder = { Text(hint.ifEmpty { s.viewUiFreeTextHint }) }, maxLines = 3,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submit() }),
                )
            }
            OutlinedButton(enabled = canSubmit, onClick = ::submit, modifier = Modifier.testTag("dsh-ui-choice-submit")) {
                Text(if (immediate) s.commonSend else "→ ${s.pullRequestDraft}")
            }
        } else {
            saved?.typed?.let { Text(s.viewUiChosenOther(it), style = MaterialTheme.typography.bodyMedium) }
            mode.caption(s)?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
        }
    }
}

@Composable
internal fun ReplyChart(chart: ReplyPart.Chart, s: L10n, fullHeight: Dp? = null, capture: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val palette = visualPalette()
    val geo = remember(chart) { chart.geometry() }
    val kind = when {
        chart.kind == "radar" -> s.viewChartRadar
        chart.kind == "line" -> s.viewChartLine
        chart.kind == "donut" -> s.viewChartDonut
        chart.kind == "area" -> if (chart.stacked) s.viewChartStackedArea else s.viewChartArea
        chart.kind == "hbar" -> if (chart.stacked) s.viewChartStackedHorizontalBar else s.viewChartHorizontalBar
        chart.series.any { it.line } -> s.viewChartCombo
        chart.stacked -> s.viewChartStackedBar
        else -> s.viewChartBar
    }
    val donut = chart.kind == "donut"
    val count = chart.categories.size
    val horizontal = chart.kind == "hbar"
    val wide = fullHeight != null && !horizontal && count > 12
    var picked by remember(chart) { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val heading = buildList {
            add(kind)
            if (chart.unit.isNotBlank()) add(s.viewChartUnit(chart.unit))
            if (chart.rightUnit.isNotBlank()) add(s.viewChartUnitRight(chart.rightUnit))
        }
        Text(heading.joinToString(" · "), style = MaterialTheme.typography.labelLarge)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fit = maxWidth.value / count
            val initial = maxOf(fit, 24f, if (chart.kind == "bar") geo.lanes * 8f + 12f else 0f)
            var slot by remember(chart) { mutableFloatStateOf(initial) }
            val scale = rememberTransformableState { factor, _, _ ->
                slot = (factor * slot).coerceIn(fit, maxOf(fit, 96f))
            }
            val width = if (wide) maxOf(maxWidth, (slot * count).dp) else maxWidth
            val height = when {
                fullHeight == null && chart.kind == "radar" -> 225.dp
                fullHeight == null -> 150.dp
                horizontal -> maxOf(32.dp, (geo.lanes * 10 + 14).dp, minOf(56.dp, fullHeight / count)).times(count)
                else -> fullHeight
            }
            val gestures = if (wide) Modifier.transformable(scale, canPan = { false })
                .preferHorizontalChild().horizontalScroll(rememberScrollState()) else Modifier
            val readout = if (capture || donut) Modifier else Modifier.pointerInput(chart) {
                detectTapGestures { tap ->
                    val hit = chart.hit(tap.x, tap.y, size.width.toFloat(), size.height.toFloat())
                    picked = if (picked == hit) null else hit
                }
            }
            val scrub = if (wide || capture || donut || horizontal) Modifier else Modifier.pointerInput(chart) {
                detectHorizontalDragGestures { change, _ ->
                    picked = chart.hit(change.position.x, change.position.y, size.width.toFloat(), size.height.toFloat())
                }
            }
            Box(gestures) {
                Canvas(Modifier.width(width).height(height).padding(4.dp).then(readout).then(scrub).testTag("dsh-ui-chart")) {
                    drawCategoryChart(chart, geo, palette, scheme, picked)
                }
            }
        }
        if (wide && picked == null) Text(s.viewFullChartHint, style = MaterialTheme.typography.labelSmall)
        picked?.let { j ->
            Text(chart.categories[j] + "   " + chart.series.joinToString("   ") { line ->
                (line.name?.let { "$it " } ?: "") + chart.label(line, j)
            }, style = MaterialTheme.typography.labelLarge, modifier = Modifier.testTag("dsh-ui-readout"))
        }
        fun dot(index: Int) = palette[index % palette.size]
        if (chart.series.size > 1 || chart.series.first().name != null) {
            Text(buildAnnotatedString {
                chart.series.forEachIndexed { i, series ->
                    withStyle(SpanStyle(color = dot(i))) { append("● ") }
                    append(series.name ?: s.viewChartSeries(i.toLong() + 1))
                    append("  ")
                }
            }, style = MaterialTheme.typography.labelMedium)
        }
        // Exact values remain selectable and available to accessibility services without canvas hit targets.
        Column(if (fullHeight != null || capture) Modifier else Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
            chart.categories.forEachIndexed { j, category ->
                Text(buildAnnotatedString {
                    if (donut) withStyle(SpanStyle(color = dot(j))) { append("● ") }
                    append(category)
                    chart.series.forEachIndexed { i, series ->
                        val value = chart.label(series, j)
                        append("   ")
                        if (!donut && chart.series.size > 1) withStyle(SpanStyle(color = dot(i))) { append("● ") }
                        append(value)
                    }
                }, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (chart.trimmedPoints || chart.trimmedSeries) {
            val notes = buildList {
                if (chart.trimmedPoints) add(s.viewUiFirstPoints(chart.categories.size.toLong()))
                if (chart.trimmedSeries) add(if (donut) s.viewUiFirstSeries else s.viewUiFirstSeriesCount(chart.series.size.toLong()))
            }
            Text(s.viewUiTruncated(notes.joinToString(s.viewListSeparator)), style = MaterialTheme.typography.labelSmall)
        }
        chart.caption?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
