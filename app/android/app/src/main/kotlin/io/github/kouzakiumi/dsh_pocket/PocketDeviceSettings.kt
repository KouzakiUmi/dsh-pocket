package io.github.kouzakiumi.dsh_pocket

import android.content.Context
import android.content.Intent
import android.provider.Settings
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.diagnostics.AndroidDiagnostics
import io.github.kouzakiumi.dsh_pocket.diagnostics.SystemImePrompt
import io.github.kouzakiumi.dsh_pocket.notify.LiveActivity
import io.github.kouzakiumi.dsh_pocket.notify.LiveContent
import io.github.kouzakiumi.dsh_pocket.performance.DevicePerformance
import io.github.kouzakiumi.dsh_pocket.performance.PerformancePolicy
import io.github.kouzakiumi.dsh_pocket.runtime.AndroidBackgroundProtection
import io.github.kouzakiumi.dsh_pocket.runtime.DshService
import io.github.kouzakiumi.dsh_pocket.runtime.LogRedactor
import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController
import io.github.kouzakiumi.dsh_pocket.shell.DeviceReport
import io.github.kouzakiumi.dsh_pocket.shell.AutomaticDiagnosticHost
import io.github.kouzakiumi.dsh_pocket.shell.DeviceSettingsHost
import io.github.kouzakiumi.dsh_pocket.shell.PhoneTraceHost
import io.github.kouzakiumi.dsh_pocket.shell.PhoneTraceEntry
import io.github.kouzakiumi.dsh_pocket.shell.PhoneTraceReport
import io.github.kouzakiumi.dsh_pocket.phone.PhoneControl
import io.github.kouzakiumi.dsh_pocket.shell.RemoteProtectionHost
import io.github.kouzakiumi.dsh_pocket.shell.RemoteLocation
import io.github.kouzakiumi.dsh_pocket.remote.RemoteBackgroundService
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject

internal class PocketDeviceSettings(private val app: Context) : DeviceSettingsHost, PhoneTraceHost, AutomaticDiagnosticHost {
    init {
        RuntimeController.withReady(app) { it.attachDiagnosticsRefresh(::publishDiagnostics) }
    }

    private val profile by lazy { DevicePerformance.read(app) }
    private val guard get() = AndroidBackgroundProtection.get(app)

    override val remoteProtection = object : RemoteProtectionHost {
        override fun active(enabled: Boolean) = RemoteBackgroundService.setRemoteActive(app, enabled)
        override fun work(running: Boolean) = RemoteBackgroundService.setRemoteWorkActive(running)
        override fun visible(started: Boolean) {
            if (started) RemoteBackgroundService.onHostStarted(app)
            else RemoteBackgroundService.onHostStopped()
        }
        override fun preferences(audio: Boolean, location: Boolean) {
            RemoteBackgroundService.setRemoteAudio(audio)
            RemoteBackgroundService.setRemoteLocation(location)
        }
        override fun location() = when {
            !guard.hasCoarseLocation() -> RemoteLocation.Unknown
            !guard.hasBackgroundLocation() -> RemoteLocation.Foreground
            !guard.locationEnabledInSystem -> RemoteLocation.Disabled
            else -> RemoteLocation.Ready
        }
    }

    override fun lightweight(mode: String) = PerformancePolicy.lightweight(app, profile, mode)
    override fun background() = guard.status()

    override fun protection(audio: Boolean?, location: Boolean?) {
        if (location == true) check(guard.hasBackgroundLocation() && guard.locationEnabledInSystem)
        guard.setEnabled(audio, location)
    }

    override val localServiceRunning get() = DshService.foregroundRunning
    override fun localTurn(running: Boolean) = guard.setTurnRunning(running)

    // Main thread. A late disposal must never clear the turn that replaced it.
    private var liveOwner: Any? = null
    private var turn: LiveContent? = null
    private var liveAllowed = false

    override fun liveEnabled(enabled: Boolean) {
        liveAllowed = enabled
        LiveActivity.update(app, enabled, turn, forceRefresh = true)
    }

    override fun liveTurn(owner: Any, running: Boolean, strings: L10n) {
        if (running) {
            liveOwner = owner
            turn = LiveContent.running(strings, System.currentTimeMillis())
            if (liveAllowed) LiveActivity.update(app, true, turn)
        } else if (liveOwner === owner) {
            liveOwner = null
            turn = null
            LiveActivity.clear(app)
        }
    }

    override fun liveStatus() = LiveActivity.status(app, fresh = true).also { LiveActivity.refresh(app, immediate = true) }

    override fun liveSettings(): Intent = runCatching {
        LiveActivity.blockedChannelSettingsIntent(app)
            ?: LiveActivity.settingsIntent(app).takeIf { it.resolveActivity(app.packageManager) != null }
    }.getOrNull() ?: Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)

    override val diagnosticForeground get() = io.github.kouzakiumi.dsh_pocket.phone.AppVisibility.diagnosticForeground

    override fun diagnosticFacts(): Map<String, Any?> {
        val status = RuntimeController.get(app).statusSnapshot()
        val failure = status["failure"] as? Map<*, *>
        // Keep even the intermediate map free of login tokens, user paths and crash text.
        val runtime = mapOf(
            "phase" to status["phase"], "mode" to status["mode"],
            "failure" to failure?.filterKeys { it == "at" || it == "kind" || it == "exitCode" },
        )
        return AndroidDiagnostics(app).analysisInfo() + ("runtime" to runtime)
    }

    override fun diagnostics(): DeviceReport {
        val source = AndroidDiagnostics(app)
        val guard = LogRedactor()
        val logs = source.engineLog(192 * 1024).takeLast(1000).map {
            LogRedactor.redact(guard.line(it)).take(4096)
        }
        return DeviceReport(source.info(), logs)
    }

    private suspend fun <T> traceRead(project: (List<Map<String, Any?>>) -> T): T =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val phone = PhoneControl.get(app)
            suspendCancellableCoroutine { pending ->
                phone.traceIo.execute {
                    if (pending.isActive) pending.resumeWith(runCatching { project(phone.traceRecords()) })
                }
            }
        }

    override suspend fun phoneTraces() = traceRead { rows -> rows.map { PhoneTraceEntry.from(it) } }
    override suspend fun phoneTrace(id: String) = traceRead { rows ->
        rows.singleOrNull { it["trace_id"] == id }?.let {
            PhoneTraceReport.from(it, PhoneControl.peek()?.operatorRequests)
        }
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
