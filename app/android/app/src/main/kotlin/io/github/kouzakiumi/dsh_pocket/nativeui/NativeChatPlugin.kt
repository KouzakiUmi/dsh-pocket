package io.github.kouzakiumi.dsh_pocket.nativeui

import android.app.Activity
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.lang.ref.WeakReference

class NativeChatPlugin : FlutterPlugin, ActivityAware, MethodChannel.MethodCallHandler {
    private var methods: MethodChannel? = null
    private var activityRef: WeakReference<Activity>? = null
    private class Window(val feed: NativeChatFeed, val reader: NativeChatReader)
    private var active: Window? = null

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        methods = MethodChannel(binding.binaryMessenger, "io.github.kouzakiumi.dsh_pocket/native_chat_reader")
            .also { it.setMethodCallHandler(this) }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        methods?.setMethodCallHandler(null)
        methods = null
        onDetachedFromActivity()
    }

    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        activityRef = WeakReference(binding.activity)
    }

    override fun onDetachedFromActivityForConfigChanges() = onDetachedFromActivity()

    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) =
        onAttachedToActivity(binding)

    override fun onDetachedFromActivity() {
        activityRef = null
        close()
    }

    private fun close(selection: Map<String, Any> = emptyMap()) {
        val previous = active ?: return
        active = null
        previous.reader.setOnDismissListener(null)
        runCatching { previous.reader.dismiss() }
        methods?.invokeMethod("closed", mapOf("token" to previous.feed.token) + selection)
    }

    private fun open(args: Map<*, *>, token: Int): Boolean {
        val host = activityRef?.get() ?: return false
        if (host.isFinishing || host.isDestroyed) return false
        val payload = NativeChatPayload.parse(args) ?: return false
        val feed = NativeChatFeed(token, payload)
        val quoteByIndex = args["quoteByIndex"] == true
        fun quote(row: NativeChatRow) {
            if (active?.feed !== feed) return
            val selection = feed.quoteSelection(row) ?: return
            close(if (quoteByIndex) selection else mapOf("quote" to row.text))
        }
        close()
        val reader = NativeChatReader(host, payload, if ("quote" in payload.labels) ::quote else null)
        reader.setOnDismissListener { if (active?.feed === feed) close() }
        active = Window(feed, reader)
        reader.show()
        return true
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        val args = call.arguments as? Map<*, *>
        val token = args?.get("token") as? Int
        if (args == null || token == null) {
            result.success(false)
            return
        }
        val accepted = try {
            val current = active
            when (call.method) {
                "open" -> open(args, token)
                "close" -> {
                    if (current?.feed?.token == token) close()
                    true
                }
                "update" -> {
                    if (current == null || current.feed.token != token) false
                    else if (current.reader.isShowing && current.feed.update(args)) {
                        current.reader.render(current.feed.rows, current.feed.subtitle, current.feed.changedFrom)
                        true
                    } else {
                        close()
                        false
                    }
                }
                else -> return result.notImplemented()
            }
        } catch (_: RuntimeException) {
            if (active?.feed?.token == token) close()
            false
        }
        result.success(accepted)
    }
}
