package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.embedding.engine.plugins.FlutterPlugin

/**
 * Zero-arg plugin registering the Android-native language picker list
 * (`dsh/native/language`).
 *
 * Each PlatformView owns an isolated `dsh/native/language/$viewId` channel so
 * stale or retired sheets cannot change language state or close another route.
 */
class NativeLanguagePlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        binding.registerSettingsList("dsh/native/language") { context, action, onHeightChanged ->
            val panel = NativeLanguagePanel(context, action = action, onHeightChanged = onHeightChanged)
            SettingsListBinding(panel, panel::render, panel::dispose)
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
