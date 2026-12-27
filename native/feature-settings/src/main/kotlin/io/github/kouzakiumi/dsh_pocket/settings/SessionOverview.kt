package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*

@Composable
fun SessionOverviewCard(
    title: String, summary: String?, open: () -> Unit, tag: String, content: @Composable ColumnScope.() -> Unit,
) {
    val muted = DshThemeTokens.colors.textTertiary
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth().testTag(tag).clickable(role = Role.Button, onClick = open)
            .semantics { heading() }.heightIn(min = 36.dp).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (summary != null) Text(summary, Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(DshIcons.ChevronRight, null, Modifier.size(16.dp), tint = muted)
        }
        DshSettingsSection(content = content)
    }
}
