package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** Local only. A single answer is checked on tap, a multi-select waits for the check button.
 * The saved mask has one bit per visible option and survives switching to the source and back. */
@Composable
internal fun ReplyQuiz(part: ReplyPart.Options, s: L10n) {
    val answers = requireNotNull(part.answer)
    var mask by rememberSaveable(part) { mutableIntStateOf(0) }
    var checked by rememberSaveable(part) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val theme = DshThemeTokens.colors
    val shape = DshThemeTokens.style.cardShape()
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(part.question.orEmpty(), style = type.titleSmall)
        if (part.multi) Text(s.viewUiQuizPickAll, style = type.bodySmall, color = theme.textTertiary)
        part.choices.forEachIndexed { index, choice ->
            val bit = 1 shl index
            val picked = mask and bit != 0
            val right = checked && index in answers
            val wrong = checked && picked && !right
            val color = when {
                right -> theme.success
                wrong -> theme.danger
                picked -> colors.primary
                else -> null
            }
            val description = when {
                right -> s.viewUiQuizCorrect
                wrong -> s.viewUiQuizWrong
                else -> null
            }
            val surfaces = DshThemeTokens.surfaces
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("dsh-ui-quiz-$index")
                    .alpha(if (checked && color == null) .55f else 1f)
                    .clip(shape)
                    .background(color?.copy(alpha = .14f) ?: surfaces.card.effectiveFill(surfaces.blurEnabled))
                    .border(1.dp, color?.copy(alpha = .42f) ?: surfaces.card.hairline, shape)
                    .semantics { if (description != null) stateDescription = description }
                    .toggleable(picked, enabled = !checked, role = if (part.multi) Role.Checkbox else Role.RadioButton) {
                        mask = if (part.multi) mask xor bit else bit
                        if (!part.multi) checked = true
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val badge = if (part.multi) MaterialTheme.shapes.extraSmall else CircleShape
                Box(Modifier.size(28.dp).background(color?.copy(alpha = .16f) ?: colors.onSurface.copy(alpha = .06f), badge),
                    contentAlignment = Alignment.Center) {
                    Text(when { right -> "✓"; wrong -> "×"; else -> ('A' + index).toString() },
                        color = color ?: colors.onSurfaceVariant, style = type.labelMedium)
                }
                Text(choice.label, style = type.bodyMedium)
            }
        }
        if (checked) {
            val correct = mask == answers.fold(0) { n, i -> n or (1 shl i) }
            val tone = if (correct) theme.success else theme.warning
            Surface(shape = shape, color = tone.copy(alpha = .12f)) {
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, top = 6.dp, end = 6.dp, bottom = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val labels = answers.sorted().joinToString(" · ") { part.choices[it].label }
                        Text(if (correct) s.viewUiQuizCorrect else s.viewUiQuizAnswerIs(labels),
                            Modifier.weight(1f), color = tone, style = type.titleSmall)
                        TextButton(onClick = { mask = 0; checked = false }) { Text(s.viewUiQuizRetry) }
                    }
                    part.explain?.let { ChatMarkdown(it, selectable = false, secondary = true) }
                }
            }
        } else if (part.multi && mask != 0) {
            Button(modifier = Modifier.fillMaxWidth(), onClick = { checked = true }) { Text(s.viewUiQuizCheck) }
        }
    }
}
