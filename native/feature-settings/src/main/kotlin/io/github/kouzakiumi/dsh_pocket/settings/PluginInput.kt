package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.Composable
import io.github.kouzakiumi.dsh_pocket.chat.VisualInput

@Composable
internal fun PluginInput(node: ControlNode, drafts: PluginDrafts) {
    val label = drafts.resolve(node.raw["label"]).panelText(200).orEmpty()
    VisualInput(node, drafts.strings, label, drafts.value(node), drafts.data, drafts.errors[node.path], locked = !drafts.enabled) {
        drafts.edit(node, it)
    }
}
