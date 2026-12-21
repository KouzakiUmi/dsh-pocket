package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory

class NativeModelPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = "dsh/native/session_models"
        binding.platformViewRegistry.registerViewFactory(name, object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
                val channel = MethodChannel(binding.binaryMessenger, "$name/$viewId")
                val picker = NativeModelPicker(context, { revision, id ->
                    channel.invokeMethod("pick", mapOf("revision" to revision, "id" to id))
                })
                // Keep the sheet background until the first themed frame is ready.
                picker.alpha = 0f
                channel.setMethodCallHandler { call, result ->
                    val state = call.arguments
                    if (call.method != "render" || state !is Map<*, *>) {
                        result.notImplemented()
                    } else {
                        try {
                            picker.render(state)
                            picker.alpha = 1f
                            result.success(null)
                        } catch (e: IllegalArgumentException) {
                            result.error("invalid_state", e.message, null)
                        } catch (e: IndexOutOfBoundsException) {
                            result.error("invalid_visible", e.message, null)
                        }
                    }
                }
                return object : PlatformView {
                    override fun getView() = picker
                    override fun dispose() {
                        channel.setMethodCallHandler(null)
                        picker.dispose()
                    }
                }
            }
        })
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
