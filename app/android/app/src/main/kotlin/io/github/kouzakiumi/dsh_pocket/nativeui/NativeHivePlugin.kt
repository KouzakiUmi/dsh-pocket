package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.view.TextureRegistry

/** Each mounted map owns one texture, updated on layout or palette changes only. */
class NativeHivePlugin : FlutterPlugin {
    private lateinit var channel: MethodChannel
    private val grounds = mutableMapOf<Long, Ground>()

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel = MethodChannel(binding.binaryMessenger, "dsh/native/hive_ground")
        channel.setMethodCallHandler { call, result ->
            when (call.method) {
                "render" -> {
                    val data = call.arguments as Map<*, *>
                    val id = (data["texture"] as? Number)?.toLong()
                    var target = id?.let { grounds[it] }
                    try {
                        val scene = NativeHiveCanvas(data)
                        val ground = if (id == null) {
                            Ground(binding.textureRegistry.createSurfaceProducer()) { failedId ->
                                MethodChannel(binding.binaryMessenger, "dsh/native/hive_ground/$failedId")
                                    .invokeMethod("unavailable", null)
                            }.also {
                                target = it
                                grounds[it.id] = it
                                it.attach()
                            }
                        } else checkNotNull(target)
                        ground.render(scene)
                        result.success(ground.id)
                    } catch (_: RuntimeException) {
                        target?.let { grounds.remove(it.id)?.close() }
                        result.success(null) // Keep the Flutter fallback on unsupported surfaces.
                    }
                }
                "release" -> {
                    grounds.remove((call.arguments as Number).toLong())?.close()
                    result.success(null)
                }
                else -> result.notImplemented()
            }
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel.setMethodCallHandler(null)
        grounds.values.forEach { it.close() }
        grounds.clear()
    }

    private class Ground(
        private val producer: TextureRegistry.SurfaceProducer,
        private val unavailable: (Long) -> Unit,
    ) : TextureRegistry.SurfaceProducer.Callback {
        val id = producer.id()
        private var scene: NativeHiveCanvas? = null

        fun attach() = producer.setCallback(this)

        fun render(content: NativeHiveCanvas) {
            scene = content
            producer.setSize(content.pixelWidth, content.pixelHeight)
            val surface = producer.surface
            val canvas = surface.lockHardwareCanvas()
            try {
                content.draw(canvas)
            } finally {
                surface.unlockCanvasAndPost(canvas)
            }
        }

        override fun onSurfaceCleanup() = Unit // No Surface retained across frames.

        override fun onSurfaceAvailable() {
            // SurfaceProducer can discard its image while the screen is locked.
            val content = scene ?: return
            try {
                render(content)
            } catch (_: RuntimeException) {
                unavailable(id)
            }
        }

        fun close() {
            scene = null
            producer.setCallback(null)
            producer.release()
        }
    }
}
