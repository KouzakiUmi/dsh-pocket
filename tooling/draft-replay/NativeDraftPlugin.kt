package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeDraftReplay

/**
 * Draft replay reduction on Flutter's serial background task queue so large
 * record lists never block the platform thread. Record content is never logged;
 * unsupported or malformed requests resolve to null and Dart keeps its fallback.
 */
class NativeDraftPlugin : FlutterPlugin {
    private var channel: MethodChannel? = null

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val messenger = binding.binaryMessenger
        channel = MethodChannel(
            messenger,
            "dsh/native/draft_replay",
            StandardMethodCodec.INSTANCE,
            messenger.makeBackgroundTaskQueue(),
        ).also { methods ->
            methods.setMethodCallHandler { call, result ->
                if (call.method != "reduce") {
                    result.notImplemented()
                    return@setMethodCallHandler
                }
                val records = call.arguments as? List<*>
                result.success(
                    if (records == null) {
                        null
                    } else {
                        try {
                            NativeDraftReplay.reduce(records)
                        } catch (_: Exception) {
                            null
                        }
                    },
                )
            }
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel?.setMethodCallHandler(null)
        channel = null
    }
}
