package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.embedding.engine.plugins.FlutterPlugin

class NativeQuickPanelItemsPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        binding.registerSettingsList("dsh/native/quick_panel_items") { context, action, onHeightChanged ->
            val panel = NativeQuickPanelItems(context, action = action, onHeightChanged = onHeightChanged)
            SettingsListBinding(panel, panel::render, panel::dispose)
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
