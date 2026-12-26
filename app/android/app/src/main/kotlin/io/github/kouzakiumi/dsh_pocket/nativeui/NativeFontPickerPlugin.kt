package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformViewFactory

private const val FONT_PICKER = "dsh/native/font_picker"

class NativeFontPickerPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        binding.platformViewRegistry.registerViewFactory(
            FONT_PICKER,
            object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
                override fun create(context: Context, viewId: Int, args: Any?) =
                    FontPickerView(context, binding, viewId)
            },
        )
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}

private class FontPickerView(
    context: Context,
    binding: FlutterPlugin.FlutterPluginBinding,
    viewId: Int,
) : NativeFontPanelView(context, binding, "$FONT_PICKER/$viewId") {
    private var faces = emptyMap<String, Typeface>()
    private val panel = NativeFontPickerPanel(
        context,
        action = { method, value -> channel.invokeMethod(method, value) },
        onHeightChanged = { height -> channel.invokeMethod("height", height) },
        typefaceFor = { kind, id -> faces.getValue("$kind/$id") },
    )

    override fun prepare(data: Map<*, *>): () -> Unit {
        val followPreview = data["followThemeFont"] as? Map<*, *>
        val loaded = when (data["kind"]) {
            "ui" -> mapOf(
                "ui/followTheme" to (followPreview?.let(::uiTypeface) ?: Typeface.DEFAULT),
                "ui/system" to typeface("system"),
                "ui/sourceHan" to typeface("NotoSansSC"),
            )
            "mono" -> mapOf(
                "mono/followTheme" to (followPreview?.let(::uiTypeface) ?: typeface("JetBrainsMono")),
                "mono/jetBrains" to typeface("JetBrainsMono"),
                "mono/maple" to typeface("MapleMonoNF"),
                "mono/system" to typeface("monospace"),
            )
            else -> error("Invalid font category")
        }
        return {
            faces = loaded
            panel.render(data)
        }
    }

    override fun getView() = panel

    override fun dispose() {
        super.dispose()
        panel.dispose()
    }
}
