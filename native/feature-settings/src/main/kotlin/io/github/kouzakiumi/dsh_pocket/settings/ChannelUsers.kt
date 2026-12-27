package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

internal class ChannelSubmission(
    val name: String,
    val endpoints: Map<String, String>,
    val models: List<String>,
    val key: String,
    val note: String,
    val transport: String,
    val authHeader: String,
    val mapping: ChannelMapping,
    val options: ChannelOptions,
    val users: ChannelUsers,
)

/** A selected destination is bound to the target presented by this particular login. */
internal class ChannelUsers(
    val selected: Map<String, ChannelTarget> = emptyMap(),
    val credential: String? = null,
    val giveToDsh: Boolean? = null,
)

internal fun ChannelTarget.accepts(
    endpoints: Map<String, String>, transport: String, models: List<String>, mapping: ChannelMapping,
): Boolean {
    if (endpoints.none { (key, url) -> key == "gemini" || url.isNotBlank() }) return false
    if (many) {
        val named = models.isNotEmpty() || !mapping.slots["default"].isNullOrBlank()
        return named || transport == "direct" && channelPreset(endpoints)?.piProvider != null
    }
    if (transport == "gateway" || nativeProtocol == "multi") return true
    return endpoints[nativeProtocol]?.let { it.isNotBlank() || nativeProtocol == "gemini" } == true
}

@Composable
internal fun ChannelUsersEditor(
    s: L10n, targets: Map<String, ChannelTarget>, endpoints: Map<String, String>, gateway: Boolean,
    selected: Set<String>, enabled: Boolean, onSelect: (Set<String>) -> Unit,
) {
    Text(s.channelUsers, style = MaterialTheme.typography.labelLarge)
    if (targets.isEmpty()) Text(s.modelChannelNoUsers, style = MaterialTheme.typography.bodySmall)
    targets.forEach { (id, target) ->
        val on = id in selected
        val translated = gateway && target.nativeProtocol != "multi" && target.nativeProtocol !in endpoints
        val details = if (!target.installed) s.agentBackendNotInstalled else listOfNotNull(
            s.modelChannelSwitches.takeUnless { target.many }, s.channelTranslatedNote.takeIf { translated },
        ).joinToString(" · ")
        FilterChip(
            selected = on,
            modifier = Modifier.testTag("channel-user-$id"),
            enabled = enabled && target.installed,
            onClick = { onSelect(if (on) selected - id else selected + id) },
            label = { Text(target.label) },
        )
        if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall)
    }
    Text(s.channelUsersNote, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 4.dp))
}
