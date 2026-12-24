package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec

/** One unattached renderer per engine. No platform view, surface or per-row task queue. */
internal class ProcessRowSnapshots(
    binding: FlutterPlugin.FlutterPluginBinding,
    sharedFonts: NativePanelFonts? = null,
    taskQueue: BinaryMessenger.TaskQueue? = null,
) {
    private val context = binding.applicationContext
    private val fonts = sharedFonts ?: NativePanelFonts(context, binding)
    private val main = Handler(Looper.getMainLooper())
    private val channel = MethodChannel(
        binding.binaryMessenger, "dsh/native/process_snapshot", StandardMethodCodec.INSTANCE,
        taskQueue ?: binding.binaryMessenger.makeBackgroundTaskQueue(),
    )
    private var row: NativeProcessRow? = null
    private var configuration: android.content.res.Configuration? = null
    @Volatile
    private var disposed = false

    init {
        channel.setMethodCallHandler { call, reply ->
            if (disposed) {
                runCatching { reply.success(null) }
                return@setMethodCallHandler
            }
            val data = call.arguments as? Map<*, *>
            if (call.method != "draw" || data == null) {
                runCatching { reply.notImplemented() }
                return@setMethodCallHandler
            }
            try {
                val font = fonts.settingsTypeface(data)
                val icons = fonts.typeface("DshIcons")
                val mono = (data["monoFont"] as? Map<*, *>)?.let(fonts::uiTypeface) ?: Typeface.MONOSPACE
                if (!main.post {
                        if (disposed) {
                            runCatching { reply.error("draw_failed", "Process snapshot renderer disposed", null) }
                            return@post
                        }
                        var replied = false
                        try {
                            val current = context.resources.configuration
                            if (configuration != current) {
                                row?.dispose()
                                configuration = android.content.res.Configuration(current)
                                row = null
                            }
                            val renderer = row ?: NativeProcessRow(
                                ContextThemeWrapper(context, android.R.style.Theme_Material_Light), { _, _ -> }, {},
                            ).also { row = it }
                            val pixels = renderer.snapshot(data, font, icons, mono)
                            reply.success(pixels)
                            replied = true
                        } catch (_: Throwable) {
                            runCatching { row?.dispose() }
                            row = null
                            if (!replied) {
                                runCatching { reply.error("draw_failed", "Cannot draw process row", null) }
                            }
                            return@post
                        }
                    }) {
                    runCatching { reply.error("draw_failed", "Cannot schedule process row draw", null) }
                }
            } catch (_: Throwable) {
                runCatching { reply.error("prepare_failed", "Cannot prepare process row", null) }
            }
        }
    }

    fun dispose() {
        disposed = true
        channel.setMethodCallHandler(null)
        runCatching { row?.dispose() }
        row = null
    }
}
