package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.embedding.engine.plugins.FlutterPlugin

/**
 * Zero-arg plugin registering the Android-native overlay voice editor
 * (`dsh/native/pet_voice`).
 *
 * Each PlatformView owns an isolated `dsh/native/pet_voice/$viewId` channel
 * so retired or failed views cannot emit into newer attempts.
 */
class NativePetVoicePlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        binding.registerSettingsList(NativePetVoicePanel.VIEW_TYPE) { context, action, _ ->
            val panel = NativePetVoicePanel(context, action)
            SettingsListBinding(panel, panel::render, panel::dispose)
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
