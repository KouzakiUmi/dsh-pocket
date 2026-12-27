package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.ThemeModePreference
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.*

private val diagnosticVersion = Regex("""v?\d[\dA-Za-z.+_-]{0,95}""")
private val localAddress = Regex("""http://127\.0\.0\.1:([0-9]{1,5})""")

/** The clipboard never gets the device map, runtime logs, host name, IME evidence or credential values. */
internal class DiagnosticSummary(
    report: DeviceReport, engine: EngineReport?, origin: String?, private val hasApiKey: Boolean?,
    private val theme: ThemeModePreference?, private val autoStart: Boolean?, s: L10n,
) {
    private val app: String?
    val phase = engine?.phase?.takeIf {
        it in setOf("notInstalled", "installing", "installed", "starting", "running", "stopping", "error")
    }
    val status = engine?.statusLabel(s)
    val abi: String?
    val bundled: String?
    val installed: String?
    val dsh: String?
    val node: String?
    val address = origin?.takeIf {
        localAddress.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull()?.let { port -> port in 1..65535 } == true
    }
    val connection = if (address != null) s.pluginsConnectedHost(s.pluginsThisDevice) else s.commonNotConnected
    val keyStatus = when (hasApiKey) {
        true -> s.pluginsConfigured
        false -> s.commonNotSet
        null -> "—"
    }
    private val lineCount = report.logs.size

    init {
        val pkg = report.info["app"] as? Map<*, *>
        val manifest = report.info["manifest"] as? Map<*, *>
        fun version(raw: Any?) = (raw as? String)?.takeIf(diagnosticVersion::matches)
        app = version(pkg?.get("versionName"))
        abi = listOf(engine?.abi, manifest?.get("abi"), pkg?.get("abi")).filterIsInstance<String>()
            .firstOrNull { it in setOf("arm64-v8a", "armeabi-v7a", "arm64", "arm", "x86_64", "x86", "riscv64") }
        bundled = version(engine?.bundled) ?: version(manifest?.get("runtimeVersion"))
        installed = version(engine?.installed)
        dsh = version(manifest?.get("dshVersion"))
        node = version(manifest?.get("nodeVersion"))
    }

    fun clipboardText(): String = Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("app", app)
        putJsonObject("runtime") {
            put("phase", phase)
            put("abi", abi)
            put("bundledVersion", bundled)
            put("installedVersion", installed)
            put("dshVersion", dsh)
            put("nodeVersion", node)
            put("baseUrl", address)
            put("logLines", lineCount)
        }
        put("connection", connection)
        putJsonObject("settings") {
            put("hasApiKey", hasApiKey)
            put("themeMode", theme?.wireValue)
            put("autoStartLocal", autoStart)
        }
    })
}

@Composable
internal fun DiagnosticSummaryRows(s: L10n, summary: DiagnosticSummary) {
    DshSettingsSection(title = s.pluginsRuntime) {
        DshSettingsRow(s.commonStatus, value = summary.status ?: "—")
        DshSettingsRow(s.pluginsArchitecture, value = summary.abi ?: "—")
        DshSettingsRow(s.pluginsBundledVersion, subtitle = summary.bundled ?: "—")
        DshSettingsRow(s.pluginsInstalledVersion, subtitle = summary.installed ?: "—")
        DshSettingsRow("DSH", value = summary.dsh ?: "—")
        DshSettingsRow("Node.js", value = summary.node ?: "—")
    }
    DshSettingsSection(title = s.pluginsConnection) {
        DshSettingsRow(s.pluginsAddress, subtitle = summary.address ?: "—")
        DshSettingsRow(s.pluginsClient, subtitle = summary.connection)
        DshSettingsRow("API Key", value = summary.keyStatus)
    }
}

@Composable
internal fun DiagnosticCopyRow(s: L10n, summary: DiagnosticSummary, working: Boolean, copy: (String) -> Unit) {
    var result by remember(summary) { mutableStateOf<String?>(null) }
    DshSettingsRow(s.pluginsCopyDiagnostics, Modifier.testTag("diagnostics-copy-summary"),
        subtitle = result ?: s.pluginsDiagnosticsContents, enabled = !working, onClick = {
            result = try {
                copy(summary.clipboardText())
                s.pluginsDiagnosticsCopied
            } catch (_: Exception) {
                s.commonFailedTryAgain
            }
        })
}

@Composable
internal fun ImeEvidenceRows(
    s: L10n, ime: Map<String, Any?>?, capturing: Boolean, working: Boolean,
    onPhone: () -> Unit, collect: () -> Unit, clear: () -> Unit,
) {
    DshSettingsSection(title = s.systemImeTitle) {
        val status = if (capturing) s.systemImeCollecting else when (ime?.get("code")) {
            "ok" -> s.systemImeRetained
            "noEvents" -> s.systemImeNoEvents
            "denied" -> s.systemImeDenied
            "busy" -> s.systemImeBusy
            "unsupported" -> s.systemImeUnsupported
            "unavailable" -> s.systemImeUnavailable
            "cancelled" -> s.systemImeCancelled
            "timeout" -> s.systemImeTimeout
            "limitExceeded" -> s.systemImeLimitExceeded
            null -> s.systemImeNotCollected
            else -> s.systemImeFailed
        }
        DshSettingsRow(s.systemImeCollect, subtitle = s.systemImePrivacy,
            enabled = !capturing && !working, onClick = collect)
        DshSettingsRow(status, subtitle = s.systemImeEvidenceLimits)
        val count = (ime?.get("events") as? List<*>)?.size ?: 0
        DshSettingsRow(s.systemImeEventCount, value = "$count / 64")
        (ime?.get("capturedAt") as? Number)?.let { captured ->
            val time = remember(captured) {
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
                    .format(Instant.ofEpochMilli(captured.toLong()))
            }
            DshSettingsRow(s.systemImeCapturedAt, value = time)
        }
        if (ime?.get("code") == "unavailable") DshSettingsRow(s.systemImePermissions,
            subtitle = s.systemImePermissionsHint, enabled = !working, onClick = onPhone)
        DshSettingsRow(s.systemImeClear, subtitle = s.systemImeMemory,
            enabled = !working && (ime != null || capturing), onClick = clear)
    }
}
