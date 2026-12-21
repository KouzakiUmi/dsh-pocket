package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec
import io.flutter.plugin.platform.PlatformView

/** Load only the faces needed by this view, in render order, off the UI thread. */
internal abstract class NativeFontPanelView(
    context: Context,
    binding: FlutterPlugin.FlutterPluginBinding,
    channelName: String,
) : PlatformView {
    private val main = Handler(Looper.getMainLooper())
    protected val channel = MethodChannel(
        binding.binaryMessenger,
        channelName,
        StandardMethodCodec.INSTANCE,
        binding.binaryMessenger.makeBackgroundTaskQueue(),
    )
    private val assets = context.assets
    private val flutterAssets = binding.flutterAssets
    private val bundled = mutableMapOf<String, Typeface>()
    private var disposed = false

    protected fun typeface(family: String): Typeface = when (family) {
        "system" -> Typeface.DEFAULT
        "monospace" -> Typeface.MONOSPACE
        "serif" -> Typeface.SERIF
        else -> bundled.getOrPut(family) {
            val file = when (family) {
                "DshIcons" -> "DshIcons.ttf"
                "NotoSansSC" -> "NotoSansSC-VF.ttf"
                "JetBrainsMono" -> "JetBrainsMono-Regular.ttf"
                "MapleMonoNF" -> "MapleMono-NF-CN-Regular.ttf"
                else -> error("Unknown font family")
            }
            val path = flutterAssets.getAssetFilePathByName("assets/fonts/$file")
            checkNotNull(Typeface.Builder(assets, path).build())
        }
    }

    /** Called on the serial channel queue. Only the returned action may touch views. */
    protected abstract fun prepare(data: Map<*, *>): () -> Unit

    init {
        channel.setMethodCallHandler { call, result ->
            val data = call.arguments as? Map<*, *>
            if (call.method != "render" || data == null) {
                result.notImplemented()
                return@setMethodCallHandler
            }
            val render = try {
                prepare(data)
            } catch (_: Exception) {
                result.error("font_load_failed", "Cannot load panel font", null)
                return@setMethodCallHandler
            }
            main.post {
                try {
                    if (!disposed) render()
                } catch (_: RuntimeException) {
                    result.error("render_failed", "Cannot render settings panel", null)
                    return@post
                }
                result.success(null)
            }
        }
    }

    override fun dispose() {
        disposed = true
        channel.setMethodCallHandler(null)
    }
}
