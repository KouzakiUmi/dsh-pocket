package io.github.kouzakiumi.dsh_pocket.diagnostics

import android.content.Context
import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlin.concurrent.thread

/**
 * Facts for the diagnostics bundle that only Android knows: MethodChannel `dsh/diagnostics`.
 *
 * - `info` → `{app: {versionName, versionCode, abi}, device: {manufacturer, brand, model,
 *   android, sdkInt, abis, memoryMb, freeStorageMb, display: {widthPx, heightPx, density,
 *   densityDpi, fontScale}}, manifest: {runtimeVersion, abi,
 *   dshVersion, nodeVersion, pnpmVersion, ubuntuVersion, prootVersion, rootfsBytes,
 *   uncompressedBytes, files}}` (the bundled runtime's `assets/runtime/manifest.json`).
 * - `engineLog {maxBytes}` → the last lines of the engine's log file (`dsh.log`, and the
 *   rotated `dsh.log.1` before it), which outlives the app process. Lines were already
 *   masked when written (`CrashClassifier.redact`); Dart masks them again.
 *
 * - `info.evidence` contains bounded persisted app errors/voice stages and this app's
 *   system exit metadata, with per-source availability. No exception bodies or exit traces.
 * - `recordAppError` / `recordVoiceStage` validate fixed fields and acknowledge after
 *   background durable storage; invalid_evidence / evidence_unavailable do not affect app handlers.
 *
 * System IME capture returns only allowlisted events; raw lines are confined to the
 * privileged parser and are never returned, persisted or sent to the engine log.
 */
class DiagnosticsPlugin : FlutterPlugin, io.flutter.embedding.engine.plugins.activity.ActivityAware, MethodChannel.MethodCallHandler {

    private val systemIme = SystemImePrompt()

    override fun onAttachedToActivity(binding: io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding) = systemIme.attach(binding.activity)
    override fun onReattachedToActivityForConfigChanges(binding: io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding) = systemIme.attach(binding.activity)
    override fun onDetachedFromActivityForConfigChanges() = systemIme.detach()
    override fun onDetachedFromActivity() = systemIme.detach()

    private var methods: MethodChannel? = null
    private lateinit var context: Context
    private val main = Handler(Looper.getMainLooper())

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        context = binding.applicationContext
        methods = MethodChannel(binding.binaryMessenger, CHANNEL).also { it.setMethodCallHandler(this) }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        systemIme.detach()
        methods?.setMethodCallHandler(null)
        methods = null
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "info" -> background(result) { AndroidDiagnostics(context).info() }
            "recordAppError" -> record("appErrors", call.arguments, result)
            "recordVoiceStage" -> record("voiceStages", call.arguments, result)
            "collectSystemIme" -> systemIme.collect { result.success(it) }
            "cancelSystemIme" -> { systemIme.cancel(); result.success(null) }
            "engineLog" -> {
                val maxBytes = (call.argument<Int>("maxBytes") ?: DEFAULT_LOG_BYTES).coerceIn(1024, MAX_LOG_BYTES)
                background(result) { AndroidDiagnostics(context).engineLog(maxBytes) }
            }
            else -> result.notImplemented()
        }
    }

    private fun background(result: MethodChannel.Result, work: () -> Any?) {
        thread(name = "dsh-diagnostics") {
            val outcome = runCatching(work)
            main.post {
                outcome.fold(
                    onSuccess = { result.success(it) },
                    onFailure = { result.error("failed", it.message, null) },
                )
            }
        }
    }

    private fun record(kind: String, value: Any?, result: MethodChannel.Result) {
        DiagnosticsEvidence.record(context, kind, value) { code, message ->
            if (code == null) result.success(null) else result.error(code, message, null)
        }
    }

    companion object {
        const val CHANNEL = "dsh/diagnostics"
        private const val DEFAULT_LOG_BYTES = 512 * 1024
        private const val MAX_LOG_BYTES = 4 * 1024 * 1024
    }
}
