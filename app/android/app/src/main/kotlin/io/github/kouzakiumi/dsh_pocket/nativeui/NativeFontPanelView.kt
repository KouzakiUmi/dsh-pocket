package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec
import io.flutter.plugin.platform.PlatformView
import java.io.File

/** Build indices and resolve bundled resources in order, off the UI thread. */
internal abstract class NativeQueuedPanelView(
    binding: FlutterPlugin.FlutterPluginBinding,
    channelName: String,
    protected val sharedFonts: NativePanelFonts? = null,
    taskQueue: BinaryMessenger.TaskQueue? = null,
) : PlatformView {
    private val main = Handler(Looper.getMainLooper())
    protected val channel = MethodChannel(
        binding.binaryMessenger,
        channelName,
        StandardMethodCodec.INSTANCE,
        taskQueue ?: binding.binaryMessenger.makeBackgroundTaskQueue(),
    )
    @Volatile
    private var disposed = false

    /** Called on the serial channel queue. Only the returned action may touch views. */
    protected abstract fun prepare(data: Map<*, *>): () -> Unit

    init {
        channel.setMethodCallHandler { call, result ->
            if (disposed) {
                runCatching { result.success(null) }
                return@setMethodCallHandler
            }
            val data = call.arguments as? Map<*, *>
            if (call.method != "render" || data == null) {
                runCatching { result.notImplemented() }
                return@setMethodCallHandler
            }
            val render = try {
                prepare(data)
            } catch (_: Throwable) {
                runCatching { result.error("prepare_failed", "Cannot prepare native panel", null) }
                return@setMethodCallHandler
            }
            try {
                val posted = main.post {
                    if (disposed) {
                        runCatching { result.error("render_failed", "Native panel disposed before render", null) }
                        return@post
                    }
                    var replied = false
                    try {
                        render()
                        result.success(null)
                        replied = true
                    } catch (_: Throwable) {
                        if (!replied) {
                            runCatching { result.error("render_failed", "Cannot render settings panel", null) }
                        }
                        return@post
                    }
                }
                if (!posted) {
                    runCatching { result.error("render_failed", "Cannot schedule native panel render", null) }
                }
            } catch (_: Throwable) {
                runCatching { result.error("render_failed", "Cannot schedule native panel render", null) }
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
    fonts: NativePanelFonts? = null,
    taskQueue: BinaryMessenger.TaskQueue? = null,
) : NativeQueuedPanelView(binding, channelName, fonts, taskQueue) {
    private val fonts = sharedFonts ?: NativePanelFonts(context, binding)
    protected fun settingsTypeface(data: Map<*, *>) = fonts.settingsTypeface(data)
    protected fun uiTypeface(colors: Map<*, *>) = fonts.uiTypeface(colors)
    protected fun typeface(family: String) = fonts.typeface(family)
}

/** Engine-shared, thread-safe font cache. Callers may use independent queues. */
internal class NativePanelFonts(context: Context, binding: FlutterPlugin.FlutterPluginBinding) {
    private val assets = context.assets
    private val flutterAssets = binding.flutterAssets
    private val bundled = mutableMapOf<String, Typeface>()

    private val themes = File(context.filesDir, "themes")
    private val customFonts = object : LinkedHashMap<Triple<String, String, Long>, Typeface>(
        4, 0.75f, true,
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<Triple<String, String, Long>, Typeface>?,
        ): Boolean = size > 4
    }

    @Synchronized
    fun settingsTypeface(data: Map<*, *>): Typeface =
        (data["uiFont"] as? Map<*, *>)?.let(::uiTypeface) ?: Typeface.DEFAULT

    // Only the active pack's validated local filename is sent by Flutter.
    // Resolve it on the serial channel queue, never in ListView.getView.
    @Synchronized
    fun uiTypeface(colors: Map<*, *>): Typeface {
        val custom = colors["themeFont"] as? Map<*, *>
            ?: return typeface(colors["family"] as? String ?: "system")
        val id = custom["id"] as String
        val file = custom["file"] as String
        val revision = (custom["revision"] as Number).toLong()
        val key = Triple(id, file, revision)
        customFonts[key]?.let { return it }
        require(id.matches(Regex("user-[a-z0-9]+(-[a-z0-9]+)*")))
        require(file.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")) && ".." !in file)
        require(file.substringAfterLast('.').lowercase() in setOf("ttf", "otf"))
        val folder = File(themes.canonicalFile, id)
        val path = File(folder, file)
        require(path.canonicalFile == path)
        val face = checkNotNull(Typeface.Builder(path).build())
        customFonts[key] = face
        return face
    }

    @Synchronized
    fun typeface(family: String): Typeface = when (family) {
        "system" -> Typeface.DEFAULT
        "monospace" -> Typeface.MONOSPACE
        "serif" -> Typeface.SERIF
        else -> bundled.getOrPut(family) {
            NativeBundledFont.load(assets, family) { flutterAssets.getAssetFilePathByName(it) }
        }
    }
}
