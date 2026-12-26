package io.github.kouzakiumi.dsh_pocket.runtime

import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel

internal class PocketGithubPlugin : FlutterPlugin {
    private lateinit var bridge: PocketGithubBridge
    private lateinit var channel: MethodChannel

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        bridge = RuntimeController.get(binding.applicationContext).pocketGithub
        channel = MethodChannel(binding.binaryMessenger, "dsh/pocket_github")
        channel.setMethodCallHandler { call, result ->
            if (call.method == "setAccount") result.success(bridge.setAccount(call.arguments))
            else result.notImplemented()
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel.setMethodCallHandler(null)
        bridge.setAccount(null)
    }
}
