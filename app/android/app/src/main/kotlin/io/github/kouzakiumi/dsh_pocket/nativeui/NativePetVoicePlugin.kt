package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory

/**
 * Zero-arg plugin registering the Android-native overlay voice editor
 * (`dsh/native/pet_voice`).
 *
 * Each PlatformView owns an isolated `dsh/native/pet_voice/$viewId` channel
 * so retired or failed views cannot emit into newer attempts.
 */
class NativePetVoicePlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = NativePetVoicePanel.VIEW_TYPE
        binding.platformViewRegistry.registerViewFactory(
            name,
            object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
                override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
                    val channel = MethodChannel(binding.binaryMessenger, "$name/$viewId")
                    var disposed = false
                    val panel = NativePetVoicePanel(
                        context,
                        action = { method, value ->
                            if (!disposed) channel.invokeMethod(method, value)
                        },
                    )
                    channel.setMethodCallHandler { call, result ->
                        if (call.method == "render" && call.arguments is Map<*, *>) {
                            try {
                                panel.render(call.arguments as Map<*, *>)
                                result.success(null)
                            } catch (_: RuntimeException) {
                                result.error("render_failed", "Cannot render pet voice panel", null)
                            }
                        } else {
                            result.notImplemented()
                        }
                    }
                    return object : PlatformView {
                        override fun getView() = panel

                        override fun dispose() {
                            disposed = true
                            channel.setMethodCallHandler(null)
                            panel.dispose()
                        }
                    }
                }
            },
        )
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
