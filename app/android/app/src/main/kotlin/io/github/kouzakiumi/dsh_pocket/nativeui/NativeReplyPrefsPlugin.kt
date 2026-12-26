package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.embedding.engine.plugins.FlutterPlugin

/**
 * Zero-arg plugin registering the Android-native personal preferences editor
 * (`dsh/native/reply_prefs`).
 *
 * Each PlatformView owns an isolated `dsh/native/reply_prefs/$viewId` channel
 * so retired or failed views cannot mutate newer attempts.
 */
class NativeReplyPrefsPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        binding.registerSettingsList("dsh/native/reply_prefs") { context, action, _ ->
            val panel = NativeReplyPrefsPanel(context, action = action)
            SettingsListBinding(panel, panel::render, panel::dispose)
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
