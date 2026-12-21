package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.embedding.engine.plugins.FlutterPlugin

class NativeUiModePlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        binding.registerSettingsList("dsh/native/ui_mode") { context, action, onHeightChanged ->
            val panel = NativeUiModePanel(context, action = action, onHeightChanged = onHeightChanged)
            SettingsListBinding(panel, panel::render, panel::dispose)
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
