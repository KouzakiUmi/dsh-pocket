package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec
import io.flutter.plugin.platform.PlatformView
import java.io.File

/** Build indices and resolve bundled resources in order, off the UI thread. */
internal abstract class NativeQueuedPanelView(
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
    private var disposed = false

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
                result.error("prepare_failed", "Cannot prepare native panel", null)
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

/** Load only the faces needed by this view, in render order, off the UI thread. */
internal abstract class NativeFontPanelView(
    context: Context,
    binding: FlutterPlugin.FlutterPluginBinding,
    channelName: String,
) : NativeQueuedPanelView(binding, channelName) {
    private val fonts = NativePanelFonts(context, binding)
    protected fun settingsTypeface(data: Map<*, *>) = fonts.settingsTypeface(data)
    protected fun uiTypeface(colors: Map<*, *>) = fonts.uiTypeface(colors)
    protected fun typeface(family: String) = fonts.typeface(family)
}

/** Owned by a single serial channel queue. */
internal class NativePanelFonts(context: Context, binding: FlutterPlugin.FlutterPluginBinding) {
    private val assets = context.assets
    private val flutterAssets = binding.flutterAssets
    private val bundled = mutableMapOf<String, Typeface>()

    private val themes = File(context.filesDir, "themes")
    private var lastFont: Pair<Triple<String, String, Long>, Typeface>? = null

    fun settingsTypeface(data: Map<*, *>): Typeface =
        (data["uiFont"] as? Map<*, *>)?.let(::uiTypeface) ?: Typeface.DEFAULT

    // Only the active pack's validated local filename is sent by Flutter.
    // Resolve it on the serial channel queue, never in ListView.getView.
    fun uiTypeface(colors: Map<*, *>): Typeface {
        val custom = colors["themeFont"] as? Map<*, *>
            ?: return typeface(colors["family"] as? String ?: "system")
        val id = custom["id"] as String
        val file = custom["file"] as String
        val revision = (custom["revision"] as Number).toLong()
        val key = Triple(id, file, revision)
        lastFont?.let { if (it.first == key) return it.second }
        require(id.matches(Regex("user-[a-z0-9]+(-[a-z0-9]+)*")))
        require(file.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")) && ".." !in file)
        require(file.substringAfterLast('.').lowercase() in setOf("ttf", "otf"))
        val folder = File(themes.canonicalFile, id)
        val path = File(folder, file)
        require(path.canonicalFile == path)
        val face = checkNotNull(Typeface.Builder(path).build())
        lastFont = key to face
        return face
    }

    fun typeface(family: String): Typeface = when (family) {
        "system" -> Typeface.DEFAULT
        "monospace" -> Typeface.MONOSPACE
        "serif" -> Typeface.SERIF
        else -> bundled.getOrPut(family) {
            NativeBundledFont.load(assets, family) { flutterAssets.getAssetFilePathByName(it) }
        }
    }
}
