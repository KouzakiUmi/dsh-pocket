package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformViewFactory

class NativeActionPanelPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = "dsh/native/action_panel"
        binding.platformViewRegistry.registerViewFactory(name, object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?) =
                object : NativeFontPanelView(context, binding, "$name/$viewId") {
                    private val panel = NativeActionPanel(
                        context,
                        { method, data -> channel.invokeMethod(method, data) },
                        { height -> channel.invokeMethod("height", height) },
                    )

                    override fun prepare(data: Map<*, *>): () -> Unit {
                        val font = settingsTypeface(data)
                        val icons = typeface("DshIcons")
                        return { panel.render(data, font, icons) }
                    }

                    override fun getView() = panel

                    override fun dispose() {
                        super.dispose()
                        panel.dispose()
                    }
                }
        })
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
