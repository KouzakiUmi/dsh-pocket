package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.embedding.engine.plugins.FlutterPlugin

/**
 * Zero-arg plugin registering the Android-native multiline chat composer editor
 * (`dsh/native/composer_editor`).
 *
 * Each PlatformView owns an isolated `dsh/native/composer_editor/$viewId` channel
 * so retired, retried or failed views cannot emit into newer attempts.
 */
class NativeComposerEditorPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        binding.registerSettingsList(NativeComposerEditor.VIEW_TYPE) { context, action, _ ->
            val panel = NativeComposerEditor(context, action)
            SettingsListBinding(panel, panel::render, panel::dispose)
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
