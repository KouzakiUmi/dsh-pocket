package io.github.kouzakiumi.dsh_pocket.nativeui

import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionOwner

/** Production passive session channel. No native session is opened on engine startup. */
class NativeSessionPlugin : FlutterPlugin {
    private var channel: MethodChannel? = null
    private var owner: SessionOwner? = null
    private val pendingRows = mutableSetOf<MethodChannel.Result>()

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val main = Handler(Looper.getMainLooper())
        val methods = MethodChannel(binding.binaryMessenger, "dsh/native/session", StandardMethodCodec.INSTANCE)
        val sessionOwner = SessionOwner(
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
            loopbackOnly = false,
        )
        channel = methods
        owner = sessionOwner
        methods.setMethodCallHandler { call, result -> handle(sessionOwner, call, result) }
    }

    private fun handle(sessionOwner: SessionOwner, call: MethodCall, result: MethodChannel.Result) {
        val args = call.arguments as? Map<*, *>
        fun string(key: String) = requireNotNull((args?.get(key) as? String)?.takeIf { it.isNotBlank() })
        try {
            when (call.method) {
                "open" -> {
                    val cookie = args?.get("cookie")?.let { string("cookie") }
                    val generation = sessionOwner.open(string("host"), cookie, string("session"))
                    return result.success(mapOf("generation" to generation))
                }
                "close" -> sessionOwner.close(string("session"))
                "rows" -> {
                    val session = string("session")
                    pendingRows.add(result)
                    sessionOwner.rows(session) { rows ->
                        if (!pendingRows.remove(result)) return@rows
                        if (rows == null) {
                            result.error("no_session", "No readable native session", null)
                        } else {
                            result.success(rows)
                        }
                    }
                    return
                }
                "resume" -> sessionOwner.resume(string("cookie"))
                "background", "foreground", "dispose", "stats" -> {
                    require(call.arguments == null || args?.isEmpty() == true)
                    when (call.method) {
                        "background" -> sessionOwner.background()
                        "foreground" -> sessionOwner.foreground()
                        "dispose" -> sessionOwner.close()
                        "stats" -> return result.success(sessionOwner.stats())
                    }
                }
                else -> return result.notImplemented()
            }
            result.success(null)
        } catch (_: IllegalArgumentException) {
            result.error("bad_args", "Invalid native session arguments", null)
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel?.setMethodCallHandler(null)
        channel = null
        pendingRows.forEach { it.error("detached", "Native session plugin detached", null) }
        pendingRows.clear()
        owner?.close()
        owner = null
    }
}
