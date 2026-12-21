package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.common.StandardMethodCodec
import io.flutter.plugin.platform.PlatformView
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
) : PlatformView {
    private val main = Handler(Looper.getMainLooper())
    private val channel = MethodChannel(
        binding.binaryMessenger,
        "$FONT_PICKER/$viewId",
        StandardMethodCodec.INSTANCE,
        binding.binaryMessenger.makeBackgroundTaskQueue(),
    )
    private val assets = context.assets
    private val flutterAssets = binding.flutterAssets
    private var disposed = false
    private var faces = emptyMap<String, Typeface>()
    private val panel = NativeFontPickerPanel(
        context,
        action = { method, value -> channel.invokeMethod(method, value) },
        onHeightChanged = { height -> channel.invokeMethod("height", height) },
        typefaceFor = { kind, id -> faces.getValue("$kind/$id") },
    )

    // The large CJK assets are opened only for the requested list. The serial
    // channel queue keeps font construction off the UI thread and renders ordered.
    private fun bundled(file: String): Typeface {
        val path = flutterAssets.getAssetFilePathByName("assets/fonts/$file")
        return checkNotNull(Typeface.Builder(assets, path).build())
    }

    private val uiFaces by lazy {
        mapOf("ui/system" to Typeface.DEFAULT, "ui/sourceHan" to bundled("NotoSansSC-VF.ttf"))
    }
    private val monoFaces by lazy {
        mapOf(
            "mono/jetBrains" to bundled("JetBrainsMono-Regular.ttf"),
            "mono/maple" to bundled("MapleMono-NF-CN-Regular.ttf"),
            "mono/system" to Typeface.MONOSPACE,
        )
    }

    init {
        channel.setMethodCallHandler { call, result ->
            val data = call.arguments as? Map<*, *>
            if (call.method != "render" || data == null) {
                result.notImplemented()
                return@setMethodCallHandler
            }
            val loaded = try {
                when (data["kind"]) {
                    "ui" -> uiFaces
                    "mono" -> monoFaces
                    else -> error("Invalid font category")
                }
            } catch (_: RuntimeException) {
                result.error("font_load_failed", "Cannot load font previews", null)
                return@setMethodCallHandler
            }
            main.post {
                if (!disposed) {
                    try {
                        faces = loaded
                        panel.render(data)
                    } catch (_: RuntimeException) {
                        result.error("render_failed", "Cannot render font picker", null)
                        return@post
                    }
                }
                result.success(null)
            }
        }
    }

    override fun getView() = panel

    override fun dispose() {
        disposed = true
        channel.setMethodCallHandler(null)
        panel.dispose()
    }
}
