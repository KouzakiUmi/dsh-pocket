package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.embedding.engine.plugins.FlutterPlugin

class NativeTableTintPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        binding.registerSettingsList("dsh/native/table_tint") { context, action, onHeightChanged ->
            val panel = NativeTableTintPanel(context, action = action, onHeightChanged = onHeightChanged)
            SettingsListBinding(panel, panel::render, panel::dispose)
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
