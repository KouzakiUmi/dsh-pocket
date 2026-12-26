package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory

class NativeDiffPlugin : FlutterPlugin {
    private var availability: MethodChannel? = null

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = "dsh/native/change_diff"
        val registered = binding.platformViewRegistry.registerViewFactory(name, object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
                val channel = MethodChannel(binding.binaryMessenger, "$name/$viewId")
                lateinit var view: NativeDiffView
                view = NativeDiffView(context) { method, index, wrap ->
                    channel.invokeMethod(method, mapOf("index" to index, "wrap" to wrap, "revision" to view.revision))
                }
                channel.setMethodCallHandler { call, result ->
                    when (call.method) {
                        "render" -> result.success(runCatching { view.render(call.arguments) }.getOrDefault(false))
                        "rows" -> result.success(runCatching { view.append(call.arguments) }.getOrDefault(false))
                        else -> result.notImplemented()
                    }
                }
                return object : PlatformView {
                    override fun getView() = view
                    override fun dispose() {
                        channel.setMethodCallHandler(null)
                    }
                }
            }
        })
        availability = MethodChannel(binding.binaryMessenger, name).also {
            it.setMethodCallHandler { call, result ->
                if (call.method == "available") result.success(registered) else result.notImplemented()
            }
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        availability?.setMethodCallHandler(null)
        availability = null
    }
}
