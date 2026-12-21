package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory

/**
 * Zero-arg plugin registering the Android-native usage stats section
 * (`dsh/native/usage_stats`).
 *
 * Mirrors [NativeEnginePlugin] and [PerformanceViewPlugin]: each PlatformView
 * owns its own `dsh/native/usage_stats/$viewId` [MethodChannel] so stale or
 * failed views can never mutate state after retry or navigation.
 */
class NativeUsageStatsPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = "dsh/native/usage_stats"
        binding.platformViewRegistry.registerViewFactory(
            name,
            object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
                override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
                    val channel = MethodChannel(binding.binaryMessenger, "$name/$viewId")
                    val panel = NativeUsageStatsPanel(
                        context,
                        action = { method, value -> channel.invokeMethod(method, value) },
                        onHeightChanged = { heightDp -> channel.invokeMethod("height", heightDp) },
                    )
                    channel.setMethodCallHandler { call, result ->
                        if (call.method == "render" && call.arguments is Map<*, *>) {
                            try {
                                panel.render(call.arguments as Map<*, *>)
                                result.success(null)
                            } catch (_: RuntimeException) {
                                result.error("render_failed", "Cannot render usage stats settings", null)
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
