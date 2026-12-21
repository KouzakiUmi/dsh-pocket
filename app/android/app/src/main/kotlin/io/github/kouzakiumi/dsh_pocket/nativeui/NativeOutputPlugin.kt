package io.github.kouzakiumi.dsh_pocket.nativeui

import android.app.Activity
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.lang.ref.WeakReference

/**
 * Native long-text output page plugin (`io.github.kouzakiumi.dsh_pocket/native_output`).
 *
 * Registered on the shared [FlutterEngine]; opens a fullscreen [NativeOutputDialog] on the
 * attached [Activity]. Returning `false` asks Dart to keep its retry/close error gate; the
 * Flutter document page is not an Android fallback.
 */
class NativeOutputPlugin : FlutterPlugin, ActivityAware, MethodChannel.MethodCallHandler {
    private var methods: MethodChannel? = null
    private var activityRef: WeakReference<Activity>? = null
    private var activeDialog: NativeOutputDialog? = null
    private var activeOwner: Long? = null

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        methods = MethodChannel(binding.binaryMessenger, CHANNEL).also { it.setMethodCallHandler(this) }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        methods?.setMethodCallHandler(null)
        methods = null
        dismissActiveDialog()
    }

    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        activityRef = WeakReference(binding.activity)
    }

    override fun onDetachedFromActivityForConfigChanges() = onDetachedFromActivity()

    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) =
        onAttachedToActivity(binding)

    override fun onDetachedFromActivity() {
        activityRef = null
        dismissActiveDialog()
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "open" -> open(call, result)
            "close" -> close(call, result)
            else -> result.notImplemented()
        }
    }

    private fun open(call: MethodCall, result: MethodChannel.Result) {
        val activity = activityRef?.get()
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            result.success(false)
            return
        }
        val args = call.arguments as? Map<*, *>
        if (args == null) {
            result.error("bad_args", "Expected a map of output arguments", null)
            return
        }
        val owner = (args["owner"] as? Number)?.toLong()
        if (owner == null) {
            result.error("bad_args", "Expected an output owner", null)
            return
        }
        val payload = parsePayload(args, owner)
        if (payload == null) {
            result.error("bad_args", "Missing required output arguments", null)
            return
        }
        dismissActiveDialog()
        try {
            val dialog = NativeOutputDialog(activity, payload)
            dialog.setOnDismissListener {
                if (activeDialog === dialog) {
                    activeDialog = null
                    activeOwner = null
                    notifyDismissed(owner)
                }
            }
            activeDialog = dialog
            activeOwner = owner
            dialog.show()
            result.success(true)
        } catch (_: Throwable) {
            dismissActiveDialog()
            result.success(false)
        }
    }

    private fun close(call: MethodCall, result: MethodChannel.Result) {
        val owner = (call.arguments as? Number)?.toLong()
        if (owner == null) {
            result.error("bad_args", "Expected an output owner", null)
            return
        }
        if (activeOwner == owner) dismissActiveDialog()
        result.success(true)
    }

    private fun dismissActiveDialog() {
        val dialog = activeDialog ?: return
        val owner = activeOwner
        activeDialog = null
        activeOwner = null
        try {
            if (dialog.isShowing) dialog.dismiss()
        } catch (_: Throwable) {
        } finally {
            if (owner != null) notifyDismissed(owner)
        }
    }

    private fun notifyDismissed(owner: Long) {
        methods?.invokeMethod("dismissed", owner)
    }

    private fun parsePayload(args: Map<*, *>, owner: Long): NativeOutputDialog.Payload? {
        val title = args["title"] as? String ?: return null
        val text = args["text"] as? String ?: return null
        val ansi = args["ansi"] as? Boolean ?: false
        val backTooltip = args["backTooltip"] as? String ?: "Back"
        val toEndTooltip = args["toEndTooltip"] as? String ?: "To end"
        val toStartTooltip = args["toStartTooltip"] as? String ?: "To start"
        val copyAllTooltip = args["copyAllTooltip"] as? String ?: "Copy all"
        val copiedNotice = args["copiedNotice"] as? String ?: "Copied"
        val dark = args["dark"] as? Boolean ?: false

        val bgTop = intArg(args, "bgTop") ?: if (dark) 0xFF1D222C.toInt() else 0xFFEBF1FE.toInt()
        val bgBottom = intArg(args, "bgBottom") ?: if (dark) 0xFF1B1C23.toInt() else 0xFFF6F7FC.toInt()
        val titleColor = intArg(args, "titleColor") ?: if (dark) 0xFFE6E9F0.toInt() else 0xFF1E232E.toInt()
        val summaryColor = intArg(args, "summaryColor") ?: if (dark) 0xFF9A9EA9.toInt() else 0xFF646974.toInt()
        val buttonBg = intArg(args, "buttonBg") ?: if (dark) 0x1AFFFFFF else 0xB8FFFFFF.toInt()
        val buttonBorder = intArg(args, "buttonBorder") ?: if (dark) 0x24FFFFFF else 0x14000000
        val buttonFg = intArg(args, "buttonFg") ?: titleColor
        val wellBg = intArg(args, "wellBg") ?: if (dark) 0xFF14171E.toInt() else 0xFFEDF0F6.toInt()
        val wellBorder = intArg(args, "wellBorder") ?: if (dark) 0xFF2F333A.toInt() else 0xFFDBDEE5.toInt()
        val textColor = intArg(args, "textColor") ?: if (dark) 0xFFE6E9F0.toInt() else 0xFF1E232E.toInt()

        val rawPalette = args["ansiPalette"] as? List<*>
        val palette = IntArray(16) { index ->
            (rawPalette?.getOrNull(index) as? Number)?.toInt() ?: DEFAULT_ANSI_LIGHT[index]
        }

        return NativeOutputDialog.Payload(
            title = title,
            text = text,
            ansi = ansi,
            formatSummary = { lines, chars, display ->
                methods?.invokeMethod("formatSummary", listOf(owner, lines, chars), object : MethodChannel.Result {
                    override fun success(result: Any?) { if (activeOwner == owner && result is String) display(result) }
                    override fun error(code: String, message: String?, details: Any?) = Unit
                    override fun notImplemented() = Unit
                })
            },
            backTooltip = backTooltip,
            toEndTooltip = toEndTooltip,
            toStartTooltip = toStartTooltip,
            copyAllTooltip = copyAllTooltip,
            copiedNotice = copiedNotice,
            dark = dark,
            bgTop = bgTop,
            bgBottom = bgBottom,
            titleColor = titleColor,
            summaryColor = summaryColor,
            buttonBg = buttonBg,
            buttonBorder = buttonBorder,
            buttonFg = buttonFg,
            wellBg = wellBg,
            wellBorder = wellBorder,
            textColor = textColor,
            ansiPalette = palette,
            codeShape = args["codeShape"] as? String,
            cornerRadius = (args["cornerRadius"] as? Number)?.toFloat() ?: 12f,
            borderWidth = (args["borderWidth"] as? Number)?.toFloat() ?: 0.5f,
            noticeBg = intArg(args, "noticeBg"),
            noticeFg = intArg(args, "noticeFg"),
        )
    }

    private fun intArg(args: Map<*, *>, key: String): Int? = (args[key] as? Number)?.toInt()

    companion object {
        const val CHANNEL = "io.github.kouzakiumi.dsh_pocket/native_output"

        private val DEFAULT_ANSI_LIGHT = intArrayOf(
            0xFF1E232E.toInt(),
            0xFF903C39.toInt(),
            0xFF1B6C36.toInt(),
            0xFF775300.toInt(),
            0xFF2E5A9A.toInt(),
            0xFF774382.toInt(),
            0xFF006770.toInt(),
            0xFF494D55.toInt(),
            0xFF666970.toInt(),
            0xFFA14B46.toInt(),
            0xFF2D7B44.toInt(),
            0xFF876114.toInt(),
            0xFF3C69AA.toInt(),
            0xFF865192.toInt(),
            0xFF007781.toInt(),
            0xFF2A2E36.toInt(),
        )
    }
}
