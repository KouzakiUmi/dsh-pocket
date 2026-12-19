package io.github.kouzakiumi.dsh_pocket.nativeui

import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionOwner

/** Isolated test channel. No native session is opened on engine startup.
 * The probe keeps the pre-lifetime protocol: one owner lifetime attached at
 * engine start, one fixed binding (host switches still follow the URL), and
 * `dispose` closes the owner for good. */
class NativeSessionProbePlugin : FlutterPlugin {
    private var channel: MethodChannel? = null
    private var owner: SessionOwner? = null
    private var lifetime = 0
    private val registrations = mutableMapOf<String, Int>()

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val main = Handler(Looper.getMainLooper())
        val methods = MethodChannel(binding.binaryMessenger, "dsh/native/session_probe", StandardMethodCodec.INSTANCE)
        val probe = SessionOwner(
            publishExecutor = { task -> main.post { task() } },
            onPublish = { event ->
                methods.invokeMethod("published", mapOf(
                    "generation" to event.generation, "session" to event.session, "cursor" to event.cursor,
                ))
            },
            onAuthRequired = { _, generation -> methods.invokeMethod("authRequired", mapOf("generation" to generation)) },
            onStopped = { event ->
                methods.invokeMethod("stopped", mapOf(
                    "generation" to event.generation, "session" to event.session, "reason" to event.reason.name,
                ))
            },
        )
        channel = methods
        owner = probe
        lifetime = probe.attach().lifetime
        methods.setMethodCallHandler { call, result -> handle(probe, call, result) }
    }

    private fun handle(probe: SessionOwner, call: MethodCall, result: MethodChannel.Result) {
        val args = call.arguments as? Map<*, *>
        fun string(key: String) = requireNotNull((args?.get(key) as? String)?.takeIf { it.isNotBlank() })
        try {
            when (call.method) {
                "open" -> {
                    val cookie = args?.get("cookie")?.let { string("cookie") }
                    val session = string("session")
                    val generation = try {
                        val opened = probe.open(lifetime, PROBE_BINDING, string("host"), null, cookie, session)
                        // A host switch drops every other registration with the old transport.
                        val live = (probe.stats()["sessions"] as List<*>).filterIsInstance<String>().toSet()
                        registrations.keys.retainAll(live)
                        registrations[session] = opened.registration
                        opened.generation
                    } catch (_: SessionOwner.StaleLifetimeException) {
                        // Disposed: legal calls stay no-ops, as before.
                        probe.stats()["generation"] as Int
                    }
                    return result.success(mapOf("generation" to generation))
                }
                "close" -> {
                    val session = string("session")
                    registrations.remove(session)?.let { ignoreStale { probe.close(lifetime, session, it) } }
                }
                "resume" -> {
                    val cookie = string("cookie")
                    ignoreStale { probe.resume(lifetime, cookie) }
                }
                "background", "foreground", "dispose", "stats" -> {
                    require(call.arguments == null || args?.isEmpty() == true)
                    when (call.method) {
                        "background" -> ignoreStale { probe.background(lifetime) }
                        "foreground" -> ignoreStale { probe.foreground(lifetime) }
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

    private inline fun ignoreStale(action: () -> Unit) {
        try {
            action()
        } catch (_: SessionOwner.StaleLifetimeException) {
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel?.setMethodCallHandler(null)
        channel = null
        owner?.close()
        owner = null
        registrations.clear()
    }

    private companion object {
        const val PROBE_BINDING = 1
    }
}
