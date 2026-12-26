package io.github.kouzakiumi.dsh_pocket

import android.content.Context
import io.github.kouzakiumi.dsh_pocket.diagnostics.AndroidDiagnostics
import io.github.kouzakiumi.dsh_pocket.diagnostics.SystemImePrompt
import io.github.kouzakiumi.dsh_pocket.performance.DevicePerformance
import io.github.kouzakiumi.dsh_pocket.performance.PerformancePolicy
import io.github.kouzakiumi.dsh_pocket.runtime.AndroidBackgroundProtection
import io.github.kouzakiumi.dsh_pocket.runtime.LogRedactor
import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController
import io.github.kouzakiumi.dsh_pocket.shell.DeviceReport
import io.github.kouzakiumi.dsh_pocket.shell.DeviceSettingsHost
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject

internal class PocketDeviceSettings(private val app: Context) : DeviceSettingsHost {
    init {
        RuntimeController.withReady(app) { it.attachDiagnosticsRefresh(::publishDiagnostics) }
    }

    private val profile by lazy { DevicePerformance.read(app) }
    private val guard get() = AndroidBackgroundProtection.get(app)

    override fun lightweight(mode: String) = PerformancePolicy.lightweight(app, profile, mode)
    override fun background() = guard.status()

    override fun protection(audio: Boolean?, location: Boolean?) {
        if (location == true) check(guard.hasBackgroundLocation() && guard.locationEnabledInSystem)
        guard.setEnabled(audio, location)
    }

    override fun localTurn(running: Boolean) = guard.setTurnRunning(running)

    override fun diagnostics(): DeviceReport {
        val source = AndroidDiagnostics(app)
        val guard = LogRedactor()
        val logs = source.engineLog(192 * 1024).takeLast(1000).map {
            LogRedactor.redact(guard.line(it)).take(4096)
        }
        return DeviceReport(source.info(), logs)
    }

    /** The AI receives only app-owned facts, never log text, user messages or manual IME captures. */
    override fun publishDiagnostics(): Boolean {
        val info = AndroidDiagnostics(app).info()
        val sections = mapOf(
            "summary" to JSONObject(info.filterKeys { it == "app" || it == "device" }).toString(2),
            "engine" to JSONObject(info.getValue("manifest")).toString(2),
            "evidence" to JSONObject(info.getValue("evidence")).toString(2),
            "voice" to JSONObject(info.getValue("voice")).toString(2),
        ).mapValues { it.value.take(4000) }
        val markdown = sections.entries.joinToString("\n\n") { "## ${it.key}\n\n${it.value}" }
        return RuntimeController.get(app).publishDiagnostics(
            markdown, collectedAt = java.time.Instant.now().toString(), sections = sections,
        ) != null
    }

    override suspend fun collectIme(activity: android.app.Activity): Map<String, Any?> {
        val prompt = SystemImePrompt()
        prompt.attach(activity)
        return try {
            suspendCancellableCoroutine { pending ->
                prompt.collect { if (pending.isActive) pending.resume(it) }
            }
        } finally {
            prompt.detach()
        }
    }
}
