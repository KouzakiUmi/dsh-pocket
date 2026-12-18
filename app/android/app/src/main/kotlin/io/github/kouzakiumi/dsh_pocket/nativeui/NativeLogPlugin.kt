package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.view.View
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory

/**
 * Registers `dsh/native/log` platform views for the engine log list.
 *
 * Creation params carry the initial snapshot + translated style; later updates
 * use the per-view `dsh/native/log/<viewId>` channel and send only deltas.
 * [DshFlutterEngine] registers this no-arg plugin with the shared engine.
 */
class NativeLogPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val messenger = binding.binaryMessenger
        binding.platformViewRegistry.registerViewFactory(VIEW_TYPE, object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
                val params: Map<*, *> = args as? Map<*, *> ?: emptyMap<Any?, Any?>()
                val channel = MethodChannel(messenger, "$VIEW_TYPE/$viewId")
                val view = NativeLogView(context, params) { channel.invokeMethod("scrollable", it) }
                channel.setMethodCallHandler { call, result ->
                    try {
                        when (call.method) {
                            "canScroll" -> result.success(view.canScroll())
                            "update" -> {
                                view.update(call.arguments)
                                result.success(null)
                            }
                            "setFilter" -> {
                                view.setFilter(call.arguments as? String)
                                result.success(null)
                            }
                            "copyAll" -> result.success(view.copyAll())
                            else -> result.notImplemented()
                        }
                    } catch (error: Throwable) {
                        result.error("bad_args", error.message, null)
                    }
                }
                return object : PlatformView {
                    override fun getView(): View = view
                    override fun dispose() {
                        channel.setMethodCallHandler(null)
                        view.dispose()
                    }
                }
            }
        })
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit

    companion object {
        const val VIEW_TYPE = "dsh/native/log"
    }
}
