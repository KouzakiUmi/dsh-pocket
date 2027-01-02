package io.github.kouzakiumi.dsh_pocket.agent

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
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
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdownLabels
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentQuestionAnswer

@Composable
private fun AgentPromptCard(tag: String, title: String, question: String, content: @Composable ColumnScope.() -> Unit) {
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).testTag(tag),
        shape = style.groupShape(),
        color = surfaces.card.effectiveFill(surfaces.blurEnabled),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(style.borderWidth, surfaces.card.hairline),
    ) {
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
        val style = DshThemeTokens.style
        val button = style.pillShape(44f)
        item.detail?.trim()?.takeIf { it.isNotEmpty() }?.let { text ->
            // Keep the collapse target and decision buttons outside the plan's scroller.
            TextButton({ expanded = !expanded }, Modifier.testTag("agent-plan-toggle"), shape = button) {
                Text(if (expanded) s.agentPlanReviewCollapse else s.agentPlanReviewExpand)
            }
            val surfaces = DshThemeTokens.surfaces
            val colors = DshThemeTokens.colors
            Surface(
                Modifier.fillMaxWidth(),
                color = if (surfaces.hasWallpaper) colors.codeWellBg.copy(alpha = 0.72f) else colors.codeWellBg,
                border = BorderStroke(
                    style.borderWidth,
                    if (surfaces.hasWallpaper) colors.codeWellBorder.copy(alpha = 0.55f) else colors.codeWellBorder,
                ),
                shape = style.cardShape(),
            ) {
                if (expanded) ChatMarkdown(text, Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())
                    .padding(10.dp).testTag("agent-plan-detail"),
                    labels = ChatMarkdownLabels.fromL10n(s, s.chatWrapLines, s.chatUnwrapLines))
                else Text(text, Modifier.padding(10.dp), maxLines = 6, overflow = TextOverflow.Ellipsis)
            }
        }
        val revise = plan.decline?.takeIf { it.isNotBlank() }
        if (revising && revise != null) {
            // The plan sits in a short scrolling request list. Keep editing and
            // confirmation together even while the keyboard changes its height.
            val focus = remember { FocusRequester() }
            AlertDialog(
                onDismissRequest = { revising = false },
                title = { Text(s.agentPlanReviewTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                text = {
                    OutlinedTextField(note, { note = it },
                        Modifier.fillMaxWidth().focusRequester(focus).testTag("agent-plan-note"),
                        enabled = enabled, placeholder = { Text(s.agentPlanReviewNoteHint) },
                        minLines = 2, maxLines = 4, shape = style.cardShape())
                    LaunchedEffect(focus) { focus.requestFocus() }
                },
                dismissButton = {
                    TextButton({ revising = false }, shape = button) { Text(s.commonCancel) }
                },
                confirmButton = {
                    Button({
                        if (enabled) {
                            revising = false
                            submit(revise, note.trim().ifEmpty { null })
                        }
                    }, enabled = enabled, shape = button) { Text(s.agentPlanReviewSendNote) }
                },
            )
        } else {
            plan.approve?.takeIf { it.isNotBlank() }?.let { choice ->
                Button({ submit(choice) }, Modifier.fillMaxWidth().heightIn(min = 44.dp), enabled, shape = button) { Text(choice) }
            }
            for (choice in plan.alternatives) {
                OutlinedButton({ submit(choice) }, Modifier.fillMaxWidth().heightIn(min = 44.dp), enabled, shape = button) { Text(choice) }
            }
            if (revise != null) TextButton({ revising = true }, Modifier.fillMaxWidth(), enabled, shape = button) { Text(revise) }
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
        val style = DshThemeTokens.style
        val button = style.pillShape(44f)
        item.detail?.trim()?.takeIf { it.isNotEmpty() }?.let { SelectionContainer { Text(it) } }
        request.link?.takeIf { it.startsWith("https://") && ChatMarkdownParser.isSafeLinkUrl(it) }?.let { link ->
            val context = LocalContext.current
            OutlinedButton({
                if (current()) runCatching { urls.openUri(link) }.onFailure {
                    Toast.makeText(context, s.stateLinkOpenFailed, Toast.LENGTH_SHORT).show()
                }
            }, Modifier.fillMaxWidth(), enabled, shape = button) { Text(s.agentAuthOpenLink) }
        }
        for (option in item.options) {
            OutlinedButton({ submit(option.label) }, Modifier.fillMaxWidth(), enabled, shape = button) {
                Column {
                    Text(option.label)
                    option.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        if (free) {
            OutlinedTextField(entry, { entry = it }, Modifier.fillMaxWidth().testTag("agent-auth-input"),
                enabled = enabled, placeholder = { Text(s.agentAuthInputHint) }, singleLine = true, shape = style.cardShape(),
                visualTransformation = if (request.secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (request.secret) KeyboardType.Password else KeyboardType.Text,
                    autoCorrectEnabled = !request.secret, imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({ answer(null) }, Modifier.weight(1f), enabled, shape = button) { Text(s.commonCancel) }
            if (free) Button({ submit() }, Modifier.weight(1f), enabled && entry.isNotBlank(), shape = button) {
                Text(s.agentAuthSubmit)
            }
        }
    }
}
