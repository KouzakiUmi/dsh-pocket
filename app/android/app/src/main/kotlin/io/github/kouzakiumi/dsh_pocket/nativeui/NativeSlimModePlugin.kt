package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformViewFactory

class NativeSlimModePlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = "dsh/native/slim_mode"
        binding.platformViewRegistry.registerViewFactory(
            name,
            object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
                override fun create(context: Context, viewId: Int, args: Any?) =
                    SlimModeView(context, binding, "$name/$viewId")
            },
        )
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}

private class SlimModeView(
    context: Context,
    binding: FlutterPlugin.FlutterPluginBinding,
    channelName: String,
) : NativeFontPanelView(context, binding, channelName) {
    private val panel = NativeSlimModePanel(
        context,
        action = { method, value -> channel.invokeMethod(method, value) },
        onHeightChanged = { height -> channel.invokeMethod("height", height) },
    )

    override fun prepare(data: Map<*, *>): () -> Unit {
        val icons = typeface("DshIcons")
        val font = settingsTypeface(data)
        return { panel.render(data, icons, font) }
    }

    override fun getView() = panel

    override fun dispose() {
        super.dispose()
        panel.dispose()
    }
}
