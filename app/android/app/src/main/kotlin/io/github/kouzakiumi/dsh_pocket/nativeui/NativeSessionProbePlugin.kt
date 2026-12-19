package io.github.kouzakiumi.dsh_pocket.nativeui

import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionOwner

/** Isolated test channel. No native session is opened on engine startup. */
class NativeSessionProbePlugin : FlutterPlugin {
    private var channel: MethodChannel? = null
    private var owner: SessionOwner? = null

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val main = Handler(Looper.getMainLooper())
        val methods = MethodChannel(binding.binaryMessenger, "dsh/native/session_probe", StandardMethodCodec.INSTANCE)
        val probe = SessionOwner(
            publishExecutor = { task -> main.post { task() } },
            onPublish = { generation, session, cursor ->
                methods.invokeMethod("published", mapOf(
                    "generation" to generation, "session" to session, "cursor" to cursor,
                ))
            },
            onAuthRequired = { methods.invokeMethod("authRequired", mapOf("generation" to it)) },
            onStopped = { generation, session, reason ->
                methods.invokeMethod("stopped", mapOf(
                    "generation" to generation, "session" to session, "reason" to reason.name,
                ))
            },
        )
        channel = methods
        owner = probe
        methods.setMethodCallHandler { call, result -> handle(probe, call, result) }
    }

    private fun handle(probe: SessionOwner, call: MethodCall, result: MethodChannel.Result) {
        val args = call.arguments as? Map<*, *>
        fun string(key: String) = requireNotNull((args?.get(key) as? String)?.takeIf { it.isNotBlank() })
        try {
            when (call.method) {
                "open" -> {
                    val cookie = args?.get("cookie")?.let { string("cookie") }
                    val generation = probe.open(string("host"), cookie, string("session"))
                    return result.success(mapOf("generation" to generation))
                }
                "close" -> probe.close(string("session"))
                "resume" -> probe.resume(string("cookie"))
                "background", "foreground", "dispose", "stats" -> {
                    require(call.arguments == null || args?.isEmpty() == true)
                    when (call.method) {
                        "background" -> probe.background()
                        "foreground" -> probe.foreground()
                        "dispose" -> probe.close()
                        "stats" -> return result.success(probe.stats())
                    }
                }
                else -> return result.notImplemented()
            }
            result.success(null)
        } catch (_: IllegalArgumentException) {
            result.error("bad_args", "Invalid session probe arguments", null)
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel?.setMethodCallHandler(null)
        channel = null
        owner?.close()
        owner = null
    }
}
