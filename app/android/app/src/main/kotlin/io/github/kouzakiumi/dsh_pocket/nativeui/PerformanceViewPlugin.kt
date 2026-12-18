package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory

/** One bridge per view so a stale route cannot change a newly opened page. */
class PerformanceViewPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = "dsh/native/performance"
        binding.platformViewRegistry.registerViewFactory(name, object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
                val channel = MethodChannel(binding.binaryMessenger, "$name/$viewId")
                val panel = PerformancePanel(context) { key, value -> channel.invokeMethod(key, value) }
                panel.render(args as Map<*, *>)
                channel.setMethodCallHandler { call, result ->
                    if (call.method == "render" && call.arguments is Map<*, *>) {
                        panel.render(call.arguments as Map<*, *>)
                        result.success(null)
                    } else result.notImplemented()
                }
                return object : PlatformView {
                    override fun getView() = panel
                    override fun dispose() = channel.setMethodCallHandler(null)
                }
            }
        })
    }
    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
