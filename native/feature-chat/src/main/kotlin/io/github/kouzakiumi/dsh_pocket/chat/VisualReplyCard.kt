package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlin.math.abs

/** DS Bot sends an explicitly selected answer as a separate message. Ordinary chats stage a draft. */
val LocalVisualReplyImmediate = staticCompositionLocalOf { false }

// Based on app/lib/ui/chat/dsh_ui/dsh_ui_reply.dart, © 2026 Fei2411 and DS Bot contributors,
// Apache-2.0. Recognise replies written by the other client regardless of the current UI locale.
private val replyLine = Regex("""^(选择|确认|取消|提交|Select|Confirm|Cancel|Submit)\s*(?:[：:]\s*(.*))?$""")
private val otherLine = Regex("""^(?:其他|Other)\s*[：:]\s*(.*)$""")

fun visualReplyChip(text: String, s: L10n): String? {
    val input = text.trimStart()
    if (!input.startsWith("[dsh-ui reply]")) return null
    val lines = input.lineSequence().drop(1).map { it.trim() }.filter { it.isNotEmpty() }.take(2).toList()
    val first = lines.firstOrNull() ?: return s.viewUiReplied
    fun other(line: String?) = line?.let { otherLine.matchEntire(it)?.groupValues?.get(1) }
        ?.trim()?.takeIf { it.isNotEmpty() }?.let { s.viewUiChosenOther(it) }
    other(first)?.let { return it }
    val match = replyLine.matchEntire(first) ?: return first
    val value = match.groupValues[2].trim().ifEmpty { null }
    return when (match.groupValues[1]) {
        "选择", "Select" -> listOfNotNull(value?.let { s.viewUiChosen(it) }, other(lines.getOrNull(1)))
            .joinToString(" · ").ifEmpty { s.viewUiChosen("") }
        "确认", "Confirm" -> value?.let { s.viewUiConfirmedValue(it) } ?: s.viewUiConfirmed
        "取消", "Cancel" -> value?.let { s.viewUiCancelledValue(it) } ?: s.commonCancelled
        else -> value?.let { s.viewUiSubmittedValue(it) } ?: s.viewUiSubmitted
    }
}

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
            VisualPart(card.body, strings, draft?.let { add ->
                { answer: String, other: String? -> add(card.answer(answer, other)) }
            }, card.title)
        }
    }
}

@Composable
private fun tone(name: String?): Color = with(DshThemeTokens.colors) {
    when (name) {
        "good" -> success
        "warn" -> warning
        "bad" -> danger
        "info" -> info
        "muted" -> textTertiary
        else -> MaterialTheme.colorScheme.onSurface
    }
}

@Composable
internal fun VisualPart(part: ReplyPart, s: L10n, draft: ((String, String?) -> Unit)?, title: String? = null) {
    val type = MaterialTheme.typography
    when (part) {
        is ReplyPart.Group -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (part.row) {
                for (pair in part.items.chunked(2)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { child -> Box(Modifier.weight(1f)) { VisualPart(child, s, draft, title) } }
                    }
                }
            } else part.items.forEach { VisualPart(it, s, draft, title) }
        }
        is ReplyPart.Note -> {
            if (part.tone == null || part.tone == "muted") Text(part.text, color = tone(part.tone))
            else Surface(shape = MaterialTheme.shapes.medium, color = tone(part.tone).copy(alpha = .12f)) {
                Text(part.text, Modifier.fillMaxWidth().padding(12.dp), color = MaterialTheme.colorScheme.onSurface)
            }
        }
        is ReplyPart.Metric -> Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(part.label, style = type.labelLarge)
                Text(part.value, color = tone(part.tone), style = type.headlineSmall)
                part.caption?.let { Text(it, style = type.bodySmall) }
            }
        }
        is ReplyPart.Rows -> Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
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
                        val status = when (entry.status) {
                            "done" -> s.commonCompleted to "good"
                            "current" -> s.commonInProgress to "info"
                            "failed" -> s.commonFailed to "bad"
                            "todo" -> s.viewUiNotStarted to "muted"
                            else -> entry.value?.let { it to null }
                        }
                        if (status != null) Text(status.first, Modifier.weight(1f),
                            color = tone(status.second), style = type.labelLarge)
                    }
                }
            }
        }
        is ReplyPart.Chart, is ReplyPart.Table -> VisualFigure(part, title, s)
        is ReplyPart.Timer -> ReplyTimer(part, title, s)
        is ReplyPart.Checklist -> ReplyChecklist(part, s)
        is ReplyPart.Options -> ReplyChoices(part, s, draft)
        is ReplyPart.Confirm -> Column {
            val positive = part.yes ?: s.commonConfirm
            val negative = part.no ?: s.commonCancel
            val destination = if (LocalVisualReplyImmediate.current) s.commonSend else s.pullRequestDraft
            OutlinedButton(enabled = draft != null, onClick = {
                draft?.invoke(if (positive == s.commonConfirm) positive else s.viewUiReplyConfirm(positive), null)
            }) { Text("$positive → $destination") }
            TextButton(enabled = draft != null, onClick = {
                draft?.invoke(if (negative == s.commonCancel) negative else s.viewUiReplyCancel(negative), null)
            }) { Text("$negative → $destination") }
        }
    }
}

@Composable
private fun ReplyChoices(part: ReplyPart.Options, s: L10n, draft: ((String, String?) -> Unit)?) {
    var selected by remember(part) { mutableStateOf(emptySet<Int>()) }
    var checked by remember(part) { mutableStateOf(false) }
    var typed by remember(part) { mutableStateOf("") }
    val answer = part.answer
    val enabled = !checked && (answer != null || draft != null)
    val immediate = LocalVisualReplyImmediate.current && answer == null
    val sendSingle = immediate && !part.multi && part.freeText == null
    val canSubmit = enabled && (selected.isNotEmpty() || typed.isNotBlank())
    fun submit() {
        if (!canSubmit) return
        val labels = selected.sorted().joinToString("、") { part.choices[it].label }
        draft?.invoke(if (labels.isBlank()) "" else s.viewUiReplyChoice(labels),
            typed.trim().takeIf { it.isNotEmpty() }?.let { s.viewUiReplyOther(it) })
    }
    Column(Modifier.fillMaxWidth()) {
        part.question?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
        if (part.multi) Text(s.viewUiMultiple, style = MaterialTheme.typography.labelMedium)
        part.choices.forEachIndexed { index, choice ->
            val picked = index in selected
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
                if (sendSingle) Text(s.commonSend, style = MaterialTheme.typography.labelMedium)
            }
        }
        if (answer == null && !sendSingle) {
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
        } else if (answer != null) {
            if (checked) {
                val correct = selected == answer
                Text(if (correct) s.viewUiQuizCorrect else s.viewUiQuizWrong,
                    color = tone(if (correct) "good" else "bad"))
                Text(s.viewUiQuizAnswerIs(answer.sorted().joinToString("、") { part.choices[it].label }))
                part.explain?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
            OutlinedButton(enabled = selected.isNotEmpty(), onClick = {
                if (checked) selected = emptySet()
                checked = !checked
            }) { Text(if (checked) s.viewUiQuizRetry else s.viewUiQuizCheck) }
        }
    }
}

@Composable
internal fun ReplyChart(chart: ReplyPart.Chart, s: L10n, fullHeight: Dp? = null, capture: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val colors = DshThemeTokens.colors
    val palette = listOf(scheme.primary, colors.success, colors.warning, scheme.tertiary, colors.danger, colors.info)
    val kind = when (chart.kind) {
        "line" -> s.viewChartLine
        "area" -> s.viewChartArea
        "donut" -> s.viewChartDonut
        "hbar" -> s.viewChartHorizontalBar
        else -> s.viewChartBar
    }
    val donut = chart.kind == "donut"
    val count = chart.categories.size
    val horizontal = chart.kind == "hbar"
    val wide = fullHeight != null && !horizontal && count > 12
    var picked by remember(chart) { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (chart.unit.isBlank()) kind else "$kind · ${s.viewChartUnit(chart.unit)}",
            style = MaterialTheme.typography.labelLarge)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fit = maxWidth.value / count
            val initial = maxOf(fit, 24f, if (chart.kind == "bar") chart.series.size * 8f + 12f else 0f)
            var slot by remember(chart) { mutableFloatStateOf(initial) }
            val scale = rememberTransformableState { factor, _, _ ->
                slot = (factor * slot).coerceIn(fit, maxOf(fit, 96f))
            }
            val width = if (wide) maxOf(maxWidth, (slot * count).dp) else maxWidth
            val height = when {
                fullHeight == null -> 150.dp
                horizontal -> maxOf(32.dp, (chart.series.size * 10 + 14).dp, minOf(56.dp, fullHeight / count)).times(count)
                else -> fullHeight
            }
            val gestures = if (wide) Modifier.transformable(scale, canPan = { false })
                .horizontalScroll(rememberScrollState()) else Modifier
            val readout = if (capture || donut) Modifier else Modifier.pointerInput(chart) {
                detectTapGestures { tap ->
                    val ratio = if (horizontal) tap.y / size.height else tap.x / size.width
                    val hit = (ratio * count).toInt().coerceIn(0, count - 1)
                    picked = if (picked == hit) null else hit
                }
            }
            Box(gestures) {
                Canvas(Modifier.width(width).height(height).padding(4.dp).then(readout).testTag("dsh-ui-chart")) {
                    drawReplyChart(chart, palette, scheme, picked)
                }
            }
        }
        if (wide && picked == null) Text(s.viewFullChartHint, style = MaterialTheme.typography.labelSmall)
        picked?.let { j ->
            Text(chart.categories[j] + "   " + chart.series.joinToString("   ") { line ->
                (line.name?.let { "$it " } ?: "") + line.values[j].toString().removeSuffix(".0") + chart.unit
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
                        val value = series.values[j].toString().removeSuffix(".0")
                        append("   ")
                        if (!donut && chart.series.size > 1) withStyle(SpanStyle(color = dot(i))) { append("● ") }
                        append(value + chart.unit)
                    }
                }, style = MaterialTheme.typography.bodySmall)
            }
        }
        chart.caption?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawReplyChart(
    chart: ReplyPart.Chart, palette: List<Color>, scheme: ColorScheme, picked: Int?,
) {
    val donut = chart.kind == "donut"
    val horizontal = chart.kind == "hbar"
    val count = chart.categories.size
    val low = minOf(0.0, chart.series.minOf { it.values.min() })
    val high = maxOf(0.0, chart.series.maxOf { it.values.max() })
    fun ratio(v: Double) = if (high == low) 0f else ((v - low) / (high - low)).toFloat()
    val w = size.width
    val h = size.height
    val n = chart.series.size
    fun point(index: Int, value: Double): Offset {
        val a = (index + .5f) / count
        return if (horizontal) Offset(w * ratio(value), h * a) else Offset(w * a, h * (1 - ratio(value)))
    }
    if (!donut) {
        picked?.let { selected ->
            if (horizontal) drawRect(scheme.primary.copy(alpha = .12f),
                Offset(0f, selected * h / count), Size(w, h / count))
            else drawRect(scheme.primary.copy(alpha = .12f),
                Offset(selected * w / count, 0f), Size(w / count, h))
        }
        val zero = point(0, 0.0)
        if (horizontal) drawLine(scheme.outlineVariant, Offset(zero.x, 0f), Offset(zero.x, h))
        else drawLine(scheme.outlineVariant, Offset(0f, zero.y), Offset(w, zero.y))
    }
    chart.series.forEachIndexed { i, series ->
        val color = palette[i]
        when (chart.kind) {
            "donut" -> {
                val radius = size.minDimension * .39f
                val origin = center - Offset(radius, radius)
                val total = series.values.sum()
                var angle = -90f
                series.values.forEachIndexed { j, v ->
                    val sweep = (360 * v / total).toFloat()
                    drawArc(palette[j % palette.size], angle, sweep, false, origin, Size(radius * 2, radius * 2),
                        style = Stroke(radius * .44f))
                    angle += sweep
                }
            }
            "line", "area" -> {
                val points = series.values.mapIndexed { j, value -> point(j, value) }
                val path = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    for (j in 1 until count) lineTo(points[j].x, points[j].y)
                }
                drawPath(path, color, style = Stroke(2.dp.toPx()))
                if (chart.kind == "area") {
                    val y = point(0, 0.0).y
                    path.lineTo(points.last().x, y)
                    path.lineTo(points.first().x, y)
                    path.close()
                    drawPath(path, color.copy(alpha = .12f))
                }
                points.forEach { drawCircle(color, 3.dp.toPx(), it) }
            }
            else -> {
                val slot = (if (horizontal) h else w) * .78f / count / n
                series.values.forEachIndexed { j, value ->
                    val p = point(j, value)
                    val zero = point(j, 0.0)
                    val delta = slot * (i - n / 2f)
                    if (horizontal) drawRect(color, Offset(minOf(p.x, zero.x), p.y + delta),
                        Size(abs(p.x - zero.x), slot * .92f))
                    else drawRect(color, Offset(p.x + delta, minOf(p.y, zero.y)),
                        Size(slot * .92f, abs(p.y - zero.y)))
                }
            }
        }
    }
}
