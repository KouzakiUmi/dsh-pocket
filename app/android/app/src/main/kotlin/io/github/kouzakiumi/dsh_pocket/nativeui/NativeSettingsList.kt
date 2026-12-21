package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.view.View
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory

internal class SettingsListBinding(
    val view: View,
    val render: (Map<*, *>) -> Unit,
    val dispose: () -> Unit,
)

/** Native lists that can render immediately on the UI thread without loading assets. */
internal fun FlutterPlugin.FlutterPluginBinding.registerSettingsList(
    name: String,
    build: (Context, (String, Map<String, Any>) -> Unit, (Double) -> Unit) -> SettingsListBinding,
) {
    platformViewRegistry.registerViewFactory(
        name,
        object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
                val channel = MethodChannel(binaryMessenger, "$name/$viewId")
                val panel = build(
                    context,
                    { method, value -> channel.invokeMethod(method, value) },
                    { heightDp -> channel.invokeMethod("height", heightDp) },
                )
                channel.setMethodCallHandler { call, result ->
                    val data = call.arguments as? Map<*, *>
                    if (call.method != "render" || data == null) {
                        result.notImplemented()
                        return@setMethodCallHandler
                    }
                    try {
                        panel.render(data)
                        result.success(null)
                    } catch (_: RuntimeException) {
                        result.error("render_failed", "Cannot render $name", null)
                    }
                }
                return object : PlatformView {
                    override fun getView() = panel.view

                    override fun dispose() {
                        channel.setMethodCallHandler(null)
                        panel.dispose()
                    }
                }
            }
        },
    )
}
