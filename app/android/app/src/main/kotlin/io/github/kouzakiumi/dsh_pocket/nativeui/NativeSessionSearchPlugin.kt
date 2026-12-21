package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.embedding.engine.plugins.FlutterPlugin

/** A view-local channel keeps the field and its result callbacks on the same route. */
class NativeSessionSearchPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        binding.registerSettingsList("dsh/native/session_search") { context, action, _ ->
            val page = NativeSessionSearchPage(context, action)
            SettingsListBinding(page, page::render, page::dispose)
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
