package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.embedding.engine.plugins.FlutterPlugin

/** One bridge per view so a stale route cannot change a newly opened page. */
class PerformanceViewPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        binding.registerSettingsList("dsh/native/performance") { context, action, _ ->
            val panel = PerformancePanel(context, action)
            SettingsListBinding(panel, panel::render) {}
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
