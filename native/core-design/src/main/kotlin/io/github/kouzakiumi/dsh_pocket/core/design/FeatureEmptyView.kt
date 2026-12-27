package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Shared EmptyView geometry for full feature pages and compact sheets. */
@Composable
fun FeatureEmptyView(
    kind: FeatureKind,
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    compact: Boolean = false,
    action: Pair<String, () -> Unit>? = null,
    enabled: Boolean = true,
) {
    val type = MaterialTheme.typography
    Column(modifier.fillMaxWidth().padding(horizontal = if (compact) 24.dp else 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        FeatureTile(kind, if (compact) 48.dp else 64.dp)
        Spacer(Modifier.height(if (compact) 14.dp else 18.dp))
        Text(title, style = if (compact) type.titleSmall else type.titleMedium, textAlign = TextAlign.Center)
        if (message != null) {
            Spacer(Modifier.height(4.dp))
            Text(message, Modifier.widthIn(max = 300.dp), style = if (compact) type.bodySmall else type.bodyMedium,
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (action != null) {
            Spacer(Modifier.height(if (compact) 14.dp else 20.dp))
            OutlinedButton(action.second, Modifier.heightIn(min = if (compact) 38.dp else 44.dp), enabled = enabled,
                contentPadding = PaddingValues(horizontal = 20.dp)) { Text(action.first) }
        }
    }
}
