package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformViewFactory

class NativeComposerPalettePlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = "dsh/native/composer_palette"
        binding.platformViewRegistry.registerViewFactory(name, object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?) =
                ComposerPaletteView(context, binding, "$name/$viewId")
        })
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}

private class ComposerPaletteView(
    context: Context,
    binding: FlutterPlugin.FlutterPluginBinding,
    channelName: String,
) : NativeFontPanelView(context, binding, channelName) {
    private val palette = NativeComposerPalette(
        context,
        action = { method, args -> channel.invokeMethod(method, args) },
        height = { channel.invokeMethod("height", it) },
    )

    override fun prepare(data: Map<*, *>): () -> Unit {
        val icons = typeface("DshIcons")
        val font = uiTypeface(data)
        return { palette.render(data, icons, font) }
    }

    override fun getView() = palette

    override fun dispose() {
        super.dispose()
        palette.dispose()
    }
}
