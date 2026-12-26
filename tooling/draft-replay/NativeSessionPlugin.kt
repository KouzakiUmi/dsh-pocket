package io.github.kouzakiumi.dsh_pocket.nativeui

import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec
import io.github.kouzakiumi.dsh_pocket.nativeclient.CodecPayloadBudget
import io.github.kouzakiumi.dsh_pocket.nativeclient.HistoryMode
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionOwner

/** Production passive session channel. No native session is opened on engine startup.
 * A Dart bridge instance calls `attach` first and passes the returned lifetime
 * on every call; `detach` ends that lifetime, and the next `attach` may start
 * another one in the same engine. Every [MethodChannel.Result] is answered
 * exactly once, including rows and sync reads still pending at attach, detach
 * or engine detach. Runs on the platform thread only. */
class NativeSessionPlugin : FlutterPlugin {
    private var channel: MethodChannel? = null
    private var owner: SessionOwner? = null
    private val pendingRows = mutableSetOf<MethodChannel.Result>()

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val main = Handler(Looper.getMainLooper())
        val methods = MethodChannel(binding.binaryMessenger, "dsh/native/session", StandardMethodCodec.INSTANCE)
        val sessionOwner = SessionOwner(
            publishExecutor = { task -> main.post { task() } },
            onPublish = { event ->
                methods.invokeMethod("published", mapOf(
                    "lifetime" to event.lifetime, "generation" to event.generation, "session" to event.session,
                    "cursor" to event.cursor, "registration" to event.registration,
                ))
            },
            onAuthRequired = { lifetime, generation ->
                methods.invokeMethod("authRequired", mapOf("lifetime" to lifetime, "generation" to generation))
            },
            onStopped = { event ->
                methods.invokeMethod("stopped", mapOf(
                    "lifetime" to event.lifetime, "generation" to event.generation, "session" to event.session,
                    "registration" to event.registration, "reason" to event.reason.name,
                    "code" to event.code,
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
        fun optionalString(key: String) = args?.get(key)?.let { string(key) }
        fun int(key: String): Int = when (val value = args?.get(key)) {
            is Int -> value
            is Long -> value.toInt().also { require(it.toLong() == value) }
            else -> throw IllegalArgumentException(key)
        }
        fun only(vararg keys: String) = require(call.arguments == null || args?.keys?.all { it in keys } == true)
        try {
            when (call.method) {
                "attach" -> {
                    only()
                    val attached = sessionOwner.attach()
                    failPendingRows("stale_lifetime", "Native session lifetime was replaced")
                    return result.success(mapOf("lifetime" to attached.lifetime, "generation" to attached.generation))
                }
                "detach" -> {
                    only("lifetime")
                    sessionOwner.detach(int("lifetime"))
                    failPendingRows("detached", "Native session lifetime detached")
                }
                "open" -> {
                    only("lifetime", "binding", "host", "hostHeader", "cookie", "session", "quiet", "attempt")
                    val quiet = args?.get("quiet")?.let { requireNotNull(it as? Boolean) } ?: false
                    val attempt = args?.get("attempt")?.let { int("attempt") }
                    val lifetime = int("lifetime")
                    val session = string("session")
                    val opened = sessionOwner.open(
                        lifetime, int("binding"), string("host"), optionalString("hostHeader"),
                        optionalString("cookie"), session, quiet, attempt,
                    )
                    // A late joiner missed the transport's auth notification.
                    // Retire only its own registration before reporting failure.
                    sessionOwner.pausedGeneration(lifetime, session, opened.registration)?.let { generation ->
                        sessionOwner.close(lifetime, session, opened.registration)
                        return result.error("auth_required", "Native session authorization required", generation)
                    }
                    return result.success(mapOf("generation" to opened.generation, "registration" to opened.registration))
                }
                "close" -> {
                    only("lifetime", "session", "registration")
                    return result.success(sessionOwner.close(int("lifetime"), string("session"), int("registration")))
                }
                "abandon" -> {
                    only("lifetime", "session", "attempt")
                    return result.success(sessionOwner.abandon(int("lifetime"), string("session"), int("attempt")))
                }
                "rows" -> {
                    only("lifetime", "session")
                    val lifetime = int("lifetime")
                    val session = string("session")
                    pendingRows.add(result)
                    try {
                        sessionOwner.rows(lifetime, session) { rows ->
                            if (!pendingRows.remove(result)) return@rows
                            if (rows == null) {
                                result.error("no_session", "No readable native session", null)
                            } else {
                                successBounded(result, rows)
                            }
                        }
                    } catch (error: RuntimeException) {
                        // Rejected before enqueueing: the outer handler answers instead.
                        pendingRows.remove(result)
                        throw error
                    }
                    return
                }
                "history" -> {
                    only("lifetime", "session", "registration", "beforeSeq", "throughSeq", "lookupOnly", "receiptLookup", "transfer", "offset")
                    fun flag(key: String) = if (args?.containsKey(key) == true) {
                        requireNotNull(args[key] as? Boolean)
                    } else false
                    val fork = flag("lookupOnly")
                    val receipts = flag("receiptLookup")
                    require(!(fork && receipts))
                    val mode = when {
                        fork -> HistoryMode.FORK
                        receipts -> HistoryMode.RECEIPTS
                        else -> HistoryMode.SCROLLBACK
                    }
                    pendingRows.add(result)
                    try {
                        sessionOwner.history(
                            int("lifetime"), string("session"), int("registration"), int("beforeSeq"), int("throughSeq"),
                            mode = mode,
                            transfer = optionalString("transfer"),
                            offset = args?.get("offset")?.let { int("offset") } ?: 0,
                        ) { page ->
                            if (!pendingRows.remove(result)) return@history
                            if (page == null) result.error("history_unavailable", "History page unavailable", null)
                            else successBounded(result, page)
                        }
                    } catch (error: RuntimeException) {
                        pendingRows.remove(result)
                        throw error
                    }
                    return
                }
                "sync" -> {
                    only("lifetime", "session", "registration", "sinceSeq", "baseline")
                    val lifetime = int("lifetime")
                    val session = string("session")
                    val registration = int("registration")
                    val sinceSeq = int("sinceSeq")
                    val baseline = args?.get("baseline")?.let { requireNotNull(it as? Boolean) } ?: false
                    pendingRows.add(result)
                    try {
                        sessionOwner.sync(lifetime, session, registration, sinceSeq, baseline, onAwaitingSnapshot = {
                            if (pendingRows.remove(result)) {
                                result.error("awaiting_snapshot", "Native session is reconnecting", null)
                            }
                        }) { synced ->
                            if (!pendingRows.remove(result)) return@sync
                            if (synced != null) {
                                successBounded(result, synced)
                                return@sync
                            }
                            // A queued sync can reach the UI thread before authRequired.
                            val generation = sessionOwner.pausedGeneration(lifetime, session, registration)
                            if (generation != null) {
                                result.error("auth_required", "Native session authorization required", generation)
                            } else {
                                result.error("no_session", "No readable native session", null)
                            }
                        }
                    } catch (error: RuntimeException) {
                        // Rejected before enqueueing: the outer handler answers instead.
                        pendingRows.remove(result)
                        throw error
                    }
                    return
                }
                "resume" -> {
                    only("lifetime", "cookie")
                    sessionOwner.resume(int("lifetime"), string("cookie"))
                }
                "background", "foreground", "stats" -> {
                    only("lifetime")
                    val lifetime = int("lifetime")
                    when (call.method) {
                        "background" -> sessionOwner.background(lifetime)
                        "foreground" -> sessionOwner.foreground(lifetime)
                        "stats" -> return result.success(sessionOwner.stats(lifetime) + ("lifetime" to lifetime))
                    }
                }
                else -> return result.notImplemented()
            }
            result.success(null)
        } catch (_: SessionOwner.StaleLifetimeException) {
            result.error("stale_lifetime", "Native session lifetime is no longer attached", null)
        } catch (_: IllegalArgumentException) {
            result.error("bad_args", "Invalid native session arguments", null)
        }
    }

    private fun failPendingRows(code: String, message: String) {
        val pending = pendingRows.toList()
        pendingRows.clear()
        pending.forEach { it.error(code, message, null) }
    }

    private fun payloadTooLarge(result: MethodChannel.Result) =
        result.error("payload_too_large", "Native session payload exceeds safe channel limit", null)

    private fun successBounded(result: MethodChannel.Result, value: Any?) {
        if (CodecPayloadBudget.fits(value)) result.success(value) else payloadTooLarge(result)
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel?.setMethodCallHandler(null)
        channel = null
        failPendingRows("detached", "Native session plugin detached")
        owner?.close()
        owner = null
    }
}
