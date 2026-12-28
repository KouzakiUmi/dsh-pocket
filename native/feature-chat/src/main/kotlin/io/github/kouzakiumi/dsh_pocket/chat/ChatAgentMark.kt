package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

fun chatAgentMarkName(id: String, label: String): String? = when (id) {
    "dsh", "acp:dsh" -> "dsh"
    "claude", "codex" -> id
    "acp:agy" -> "antigravity"
    "acp:qwen", "acp:opencode", "acp:pi", "acp:kiro", "acp:perch", "acp:devin" -> id.substringAfter(':')
    else -> "goose".takeIf { label.trim().equals(it, ignoreCase = true) }
}

@Composable
fun ChatAgentMark(id: String, label: String, size: Int = 30, tint: Color? = null) {
    val name = chatAgentMarkName(id, label)
    if (name != null) {
        val mono = name == "opencode" || name == "pi" || name == "goose" || name == "devin"
        AsyncImage(
            model = "file:///android_asset/agents/$name.png", contentDescription = null,
            modifier = Modifier.size(size.dp),
            colorFilter = if (mono) ColorFilter.tint(tint ?: MaterialTheme.colorScheme.onSurface) else null,
        )
    } else {
        val letters = remember(label) {
            label.filter { it in 'a'..'z' || it in 'A'..'Z' }.take(2).uppercase().ifEmpty {
                val trimmed = label.trim().ifEmpty { "?" }
                trimmed.substring(0, trimmed.offsetByCodePoints(0, 1))
            }
        }
        Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
            Text(letters, style = MaterialTheme.typography.titleMedium, color = tint ?: Color.Unspecified)
        }
    }
}
