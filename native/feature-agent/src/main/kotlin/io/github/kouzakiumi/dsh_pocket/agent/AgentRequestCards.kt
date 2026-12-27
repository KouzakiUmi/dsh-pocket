package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdown
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdownParser
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentQuestionAnswer

@Composable
private fun AgentPromptCard(tag: String, title: String, question: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).testTag(tag)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (question.isNotBlank()) Text(question, style = MaterialTheme.typography.bodyMedium)
            content()
        }
    }
}

@Composable
internal fun AgentPlanReviewCard(
    request: AgentQuestionRequest, plan: AgentPlanReview, s: L10n, enabled: Boolean,
    answer: (List<AgentQuestionAnswer>?) -> Unit,
) {
    val item = request.questions.firstOrNull() ?: return
    var expanded by remember { mutableStateOf(false) }
    var revising by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    fun submit(label: String, custom: String? = null) {
        if (enabled) answer(listOf(AgentQuestionAnswer(listOf(label), custom)))
    }
    AgentPromptCard("agent-plan-review", item.header?.takeIf { it.isNotBlank() } ?: s.agentPlanReviewTitle, item.question) {
        item.detail?.trim()?.takeIf { it.isNotEmpty() }?.let { text ->
            Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium) {
                if (expanded) ChatMarkdown(text, Modifier.padding(10.dp))
                else Text(text, Modifier.padding(10.dp), maxLines = 6, overflow = TextOverflow.Ellipsis)
            }
            TextButton({ expanded = !expanded }) {
                Text(if (expanded) s.agentPlanReviewCollapse else s.agentPlanReviewExpand)
            }
        }
        val revise = plan.decline?.takeIf { it.isNotBlank() }
        if (revising && revise != null) {
            OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth().testTag("agent-plan-note"),
                enabled = enabled, placeholder = { Text(s.agentPlanReviewNoteHint) }, maxLines = 5)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton({ revising = false }, Modifier.weight(1f), enabled) { Text(s.commonCancel) }
                Button({ submit(revise, note.trim().ifEmpty { null }) }, Modifier.weight(1f), enabled) {
                    Text(s.agentPlanReviewSendNote)
                }
            }
        } else {
            plan.approve?.takeIf { it.isNotBlank() }?.let { choice ->
                Button({ submit(choice) }, Modifier.fillMaxWidth().heightIn(min = 44.dp), enabled) { Text(choice) }
            }
            for (choice in plan.alternatives) {
                OutlinedButton({ submit(choice) }, Modifier.fillMaxWidth().heightIn(min = 44.dp), enabled) { Text(choice) }
            }
            if (revise != null) TextButton({ revising = true }, Modifier.fillMaxWidth(), enabled) { Text(revise) }
        }
    }
}

@Composable
internal fun AgentAuthCard(
    request: AgentQuestionRequest, s: L10n, enabled: Boolean, current: () -> Boolean,
    answer: (List<AgentQuestionAnswer>?) -> Unit,
) {
    val item = request.questions.firstOrNull() ?: return
    val free = request.allowsFreeText && (request.secret || item.options.isEmpty())
    // Never save these fields with the composer or in Android instance state.
    var entry by remember { mutableStateOf("") }
    val urls = LocalUriHandler.current
    fun submit(label: String? = null) {
        if (!enabled || !current()) return
        val custom = if (label == null) {
            entry.trim().takeIf { it.isNotEmpty() } ?: return
        } else null
        answer(request.questions.map { AgentQuestionAnswer(listOfNotNull(label), custom) })
        if (request.secret) entry = ""
    }
    AgentPromptCard("agent-auth", item.header?.takeIf { it.isNotBlank() } ?: s.agentAuthTitle, item.question) {
        item.detail?.trim()?.takeIf { it.isNotEmpty() }?.let { SelectionContainer { Text(it) } }
        request.link?.takeIf { it.startsWith("https://") && ChatMarkdownParser.isSafeLinkUrl(it) }?.let { link ->
            OutlinedButton({
                if (current()) runCatching { urls.openUri(link) }
            }, Modifier.fillMaxWidth(), enabled) { Text(s.agentAuthOpenLink) }
        }
        for (option in item.options) {
            OutlinedButton({ submit(option.label) }, Modifier.fillMaxWidth(), enabled) {
                Column {
                    Text(option.label)
                    option.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        if (free) {
            OutlinedTextField(entry, { entry = it }, Modifier.fillMaxWidth().testTag("agent-auth-input"),
                enabled = enabled, placeholder = { Text(s.agentAuthInputHint) }, singleLine = true,
                visualTransformation = if (request.secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (request.secret) KeyboardType.Password else KeyboardType.Text,
                    autoCorrectEnabled = !request.secret, imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({ answer(null) }, Modifier.weight(1f), enabled) { Text(s.commonCancel) }
            if (free) Button({ submit() }, Modifier.weight(1f), enabled && entry.isNotBlank()) { Text(s.agentAuthSubmit) }
        }
    }
}
