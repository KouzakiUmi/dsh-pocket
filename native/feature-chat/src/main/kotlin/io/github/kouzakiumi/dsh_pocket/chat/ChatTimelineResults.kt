package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatQuestionAnswered
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun TimelineChanges(
    key: String, tools: List<ToolChatItem>, labels: ChatTimelineLabels, onFileChange: ((ChatFileChange) -> Unit)?,
    timeline: ChatTimelineState,
) {
    // Derive diffs only for turns in the reading window. An older turn's file selection cannot
    // outlive its inputs or be presented while the replacement is still loading.
    var files by remember(key) { mutableStateOf(emptyList<ChatFileChange>()) }
    LaunchedEffect(key, tools) {
        files = withContext(Dispatchers.Default) { sessionChanges(tools, emptyList()).map { it.change } }
    }
    if (files.isNotEmpty()) Box(Modifier.widthIn(max = DshSpace.readingWidth).fillMaxWidth()
        .padding(vertical = 4.dp).testTag("chat-changes-" + key)) {
        FileChangeCard(key, files, labels, onFileChange, timeline)
    }
}

internal class QuestionReceiptRow(val question: String, val answer: String)

/** Only the successful, persisted tool result proves an answer. Never infer one from the draft. */
internal fun questionReplies(tool: ToolChatItem): List<QuestionReceiptRow> {
    if (tool.name != "ask_user_question" || tool.status != ToolStatus.SUCCEEDED) return emptyList()
    val questions = runCatching { JSONObject(tool.arguments).optJSONArray("questions") }.getOrNull() ?: return emptyList()
    val answers = runCatching { JSONObject(tool.resultText).optJSONArray("answers") }.getOrNull() ?: return emptyList()
    if (answers.length() == 0 || answers.length() > questions.length()) return emptyList()
    val labels = mutableMapOf<String, String>()
    for (i in 0 until questions.length()) {
        val question = questions.optJSONObject(i) ?: return emptyList()
        val id = question.opt("id") as? String ?: return emptyList()
        val text = question.opt("question") as? String ?: return emptyList()
        if (id.isEmpty() || id in labels || text.isBlank()) return emptyList()
        labels[id] = (question.opt("header") as? String)?.takeIf { it.isNotBlank() } ?: text
    }
    val result = mutableListOf<QuestionReceiptRow>()
    for (i in 0 until answers.length()) {
        val row = answers.optJSONObject(i) ?: return emptyList()
        val id = row.opt("id") as? String ?: return emptyList()
        val label = labels.remove(id) ?: return emptyList()
        val choices = row.optJSONArray("selected") ?: return emptyList()
        val lines = mutableListOf<String>()
        for (j in 0 until choices.length()) {
            val text = choices.opt(j) as? String ?: return emptyList()
            if (text.isBlank()) return emptyList()
            lines.add(text)
        }
        if (!row.isNull("custom")) {
            val custom = row.opt("custom") as? String ?: return emptyList()
            if (custom.isNotBlank()) lines.add(custom)
        }
        if (lines.isEmpty()) return emptyList()
        result.add(QuestionReceiptRow(label, lines.joinToString("\n")))
    }
    return result
}

@Composable
internal fun QuestionReceipt(replies: List<QuestionReceiptRow>, labels: ChatTimelineLabels) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("chat-question-receipt"),
        color = colors.primary.copy(alpha = .08f), shape = DshThemeTokens.style.bubbleShape()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ChatGlyph(0xe053, size = 16, color = colors.primary)
                Text(labels.visualStrings?.chatQuestionAnswered ?: labels.tool,
                    style = MaterialTheme.typography.labelLarge, color = colors.primary)
            }
            for (reply in replies) {
                Spacer(Modifier.height(8.dp))
                val question = remember(reply) { chatMaskedText(reply.question) }
                val answer = remember(reply) { chatMaskedText(reply.answer) }
                BoundedMessage(question, labels) {
                    Text(question, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(2.dp))
                BoundedMessage(answer, labels) {
                    SelectionContainer { Text(answer, color = colors.onSurface, style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }
    }
}
