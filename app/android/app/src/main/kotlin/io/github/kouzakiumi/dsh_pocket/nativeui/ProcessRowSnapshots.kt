package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec

/** One unattached renderer per engine. No platform view, surface or per-row task queue. */
internal class ProcessRowSnapshots(binding: FlutterPlugin.FlutterPluginBinding) {
    private val context = binding.applicationContext
    private val fonts = NativePanelFonts(context, binding)
    private val main = Handler(Looper.getMainLooper())
    private val channel = MethodChannel(
        binding.binaryMessenger, "dsh/native/process_snapshot", StandardMethodCodec.INSTANCE,
        binding.binaryMessenger.makeBackgroundTaskQueue(),
    )
    private var row: NativeProcessRow? = null
    private var configuration: android.content.res.Configuration? = null
    private var disposed = false

    init {
        channel.setMethodCallHandler { call, reply ->
            val data = call.arguments as? Map<*, *>
            if (call.method != "draw" || data == null) {
                reply.notImplemented()
                return@setMethodCallHandler
            }
            try {
                val font = fonts.settingsTypeface(data)
                val icons = fonts.typeface("DshIcons")
                val mono = (data["monoFont"] as? Map<*, *>)?.let(fonts::uiTypeface) ?: Typeface.MONOSPACE
                main.post {
                    if (disposed) return@post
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
                        reply.success(renderer.snapshot(data, font, icons, mono))
                    } catch (_: RuntimeException) {
                        reply.error("draw_failed", "Cannot draw process row", null)
                    }
                }
            } catch (_: Exception) {
                reply.error("prepare_failed", "Cannot prepare process row", null)
            }
        }
    }

    fun dispose() {
        disposed = true
        channel.setMethodCallHandler(null)
        row?.dispose()
        row = null
    }
}
