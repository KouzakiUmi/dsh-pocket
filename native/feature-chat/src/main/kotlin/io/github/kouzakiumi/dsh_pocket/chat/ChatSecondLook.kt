package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem

val LocalChatSecondLook = compositionLocalOf<ChatSecondLook?> { null }

class ChatSecondLook(
    val canReview: ((AssistantChatItem) -> Boolean)? = null,
    val onSecondLook: (AssistantChatItem) -> Unit,
)

data class SecondLookAgent(val id: String, val name: String)

/** The existing conversation requests a review. No scan, new chat or attachment transfer. */
fun secondLookAgents(
    self: String, backends: List<AgentBackendInfo>, disabled: Set<String> = emptySet(),
): List<SecondLookAgent> = buildList<SecondLookAgent> {
    if (self != "dsh") add(SecondLookAgent("dsh", "DSH"))
    for (agent in backends) {
        if (!agent.installed || agent.signInMissing || agent.id == self || agent.id == "acp:gemini" ||
            agent.id in disabled || agent.id.isBlank()) continue
        val name = when (agent.id) {
            "dsh", "acp:dsh" -> "DSH"
            "claude" -> "Claude"
            "codex" -> "Codex"
            else -> agent.label.trim()
        }
        if (name.isNotEmpty() && name.none(Char::isISOControl)) add(SecondLookAgent(agent.id, name))
    }
}.distinctBy { it.id }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SecondLookSheet(
    agents: List<SecondLookAgent>, strings: L10n, onDismiss: () -> Unit, onConfirm: (String) -> Unit,
) {
    var focus by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(agents.take(1).map { it.id }.toSet()) }
    val names = agents.filter { it.id in picked }.joinToString("、") { it.name }
    var closed by remember { mutableStateOf(false) }
    DshBottomSheet(onDismissRequest = { closed = true; onDismiss() },
        title = strings.hiveLook, modifier = Modifier.testTag("second-look-sheet")) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (agent in agents) key(agent.id) {
                    FilterChip(selected = agent.id in picked, onClick = {
                        picked = if (agent.id in picked) picked - agent.id else picked + agent.id
                    }, leadingIcon = { ChatAgentMark(agent.id, agent.name, 20) },
                        label = { Text(agent.name) }, modifier = Modifier.testTag("second-look-${agent.id}"))
                }
            }
            OutlinedTextField(focus, { focus = it }, Modifier.fillMaxWidth().testTag("second-look-focus"),
                placeholder = { Text(strings.hiveLookFocus) }, minLines = 1, maxLines = 4)
            Button(onClick = {
                if (names.isNotEmpty() && !closed) {
                    closed = true
                    val detail = focus.trim()
                    onConfirm(if (detail.isEmpty()) strings.hiveLookAsk(names) else strings.hiveLookAskFocus(names, detail))
                }
            }, enabled = !closed && names.isNotEmpty(), modifier = Modifier.fillMaxWidth().testTag("second-look-confirm")) {
                Text(strings.hiveLookGo)
            }
            Text(strings.hiveLookHint, Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}
