package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.sessionSpanLabel
import io.github.kouzakiumi.dsh_pocket.chat.sessionTokenLabel
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

@Composable
internal fun AgentGoalEditor(goal: AgentGoal?, s: L10n, dismiss: () -> Unit, save: (String) -> Unit) {
    var objective by remember(goal?.ticket) {
        mutableStateOf(goal?.takeUnless { it.phase == "complete" }?.objective.orEmpty())
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(s.chatEditGoal) },
        shape = DshThemeTokens.style.groupShape(),
        containerColor = DshThemeTokens.surfaces.sheet.fallbackFill,
        tonalElevation = 0.dp,
        text = {
            OutlinedTextField(objective, { objective = it }, Modifier.fillMaxWidth().testTag("agent-goal-text"),
                shape = DshShapeTokens.radiusMd, minLines = 3, maxLines = 8, placeholder = { Text(s.chatGoalHint) })
        },
        confirmButton = {
            Button({ save(objective.trim()) }, enabled = objective.isNotBlank(), shape = DshShapeTokens.radiusMd) {
                Text(s.commonSave)
            }
        },
        dismissButton = { TextButton(dismiss) { Text(s.commonCancel) } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentGoalStrip(
    chat: AgentChat, goal: AgentGoal, s: L10n, actions: AgentScreenActions, edit: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val paused = goal.phase == "paused" || goal.phase == "blocked"
    val blocked = goal.blocked?.trim()?.takeIf { goal.phase == "blocked" && it.isNotEmpty() }
    val budget = goal.budget?.takeIf { it > 0 }
    val used = goal.used?.takeIf { it >= 0 }
    val colors = DshThemeTokens.colors
    val (glyph, color, state) = when (goal.phase) {
        "paused" -> Triple(0xe066, colors.textTertiary, s.commonPaused)
        "blocked" -> Triple(0xe060, colors.warning, s.chatGoalBlocked)
        "complete" -> Triple(0xe042, colors.success, s.commonCompleted)
        else -> Triple(0xe0a5, MaterialTheme.colorScheme.onSurfaceVariant, null)
    }
    val label = if (state == null) s.chatGoalSemantics(goal.objective)
        else s.chatGoalStateSemantics(goal.objective, state)
    val height = minOf(190.dp, LocalConfiguration.current.screenHeightDp.dp * 0.28f)
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), shape = style.cardShape(),
        color = surfaces.card.effectiveFill(surfaces.blurEnabled),
        border = BorderStroke(style.borderWidth, surfaces.card.hairline)) {
        Column(Modifier.animateContentSize()) {
            Row(Modifier.fillMaxWidth().testTag("agent-goal")
                .clickable(role = Role.Button, onClickLabel = if (open) s.commonCollapse else s.commonDetails) { open = !open }
                .clearAndSetSemantics { contentDescription = label }
                .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ChatGlyph(glyph, size = 18, color = color)
                Text(s.chatGoal, style = MaterialTheme.typography.labelMedium)
                Text((blocked ?: goal.objective).trim().lineSequence().first(), Modifier.weight(1f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                if (state != null) Text(state, color = color, style = MaterialTheme.typography.labelMedium)
                else if (budget != null && used != null) LinearProgressIndicator(
                    progress = { (used.toFloat() / budget).coerceIn(0f, 1f) }, modifier = Modifier.width(48.dp))
                ChatGlyph(if (open) 0xe008 else 0xe007, size = 16, color = colors.textTertiary)
            }
            if (open) Column(Modifier.fillMaxWidth().heightIn(max = height).verticalScroll(rememberScrollState())
                .padding(start = 36.dp, end = 12.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(goal.objective.trim(), maxLines = 8, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall)
                blocked?.let { Text(it, color = colors.warning, style = MaterialTheme.typography.bodySmall) }
                val detail = listOfNotNull(
                    if (budget != null && used != null) s.agentControlGoalBudget(sessionTokenLabel(used), sessionTokenLabel(budget)) else null,
                    goal.seconds?.takeIf { it > 0 && it <= Long.MAX_VALUE / 1000 }?.let { sessionSpanLabel(it * 1000, s) },
                )
                if (detail.isNotEmpty()) Text(detail.joinToString(" · "), color = colors.textTertiary,
                    style = MaterialTheme.typography.labelSmall)
                if (chat.capabilities.goals && actions.onGoal != null) {
                    val enabled = !chat.configuring && !chat.stopping && !chat.sending &&
                        chat.connection == AgentConnection.Connected
                    FlowRow {
                        TextButton(edit, enabled = enabled) { Text(s.commonEdit) }
                        if (goal.phase != "complete") TextButton({
                            actions.onGoal.invoke(chat, if (paused) AgentGoalAction.Resume else AgentGoalAction.Pause, null)
                        }, Modifier.testTag("agent-goal-pause"), enabled = enabled) {
                            Text(if (paused) s.commonContinue else s.agentGoalPause)
                        }
                        TextButton({ actions.onGoal.invoke(chat, AgentGoalAction.Clear, null) }, enabled = enabled) {
                            Text(s.commonClear)
                        }
                    }
                }
            }
        }
    }
}
