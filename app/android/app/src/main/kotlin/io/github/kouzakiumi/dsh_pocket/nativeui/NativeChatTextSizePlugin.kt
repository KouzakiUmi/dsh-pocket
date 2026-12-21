package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory

class NativeChatTextSizePlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = "dsh/native/chat_text_size"
        binding.platformViewRegistry.registerViewFactory(
            name,
            object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
                override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
                    val channel = MethodChannel(binding.binaryMessenger, "$name/$viewId")
                    val panel = NativeChatTextSizePanel(
                        context,
                        action = { method, value -> channel.invokeMethod(method, value) },
                    )
                    channel.setMethodCallHandler { call, result ->
                        if (call.method == "render" && call.arguments is Map<*, *>) {
                            try {
                                panel.render(call.arguments as Map<*, *>)
                                result.success(null)
                            } catch (_: RuntimeException) {
                                result.error("render_failed", "Cannot render chat text size editor", null)
                            }
                        } else {
                            result.notImplemented()
                        }
                    }
                    return object : PlatformView {
                        override fun getView() = panel

                        override fun dispose() {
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
