package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** No environment, access token, log text or login URL crosses this screen boundary. */
data class EngineReport(
    val phase: String,
    val abi: String?,
    val installed: String?,
    val bundled: String?,
    val safe: Boolean,
    val automatic: Boolean,
    val maintenance: Boolean,
) {
    companion object {
        fun from(status: Map<String, Any?>): EngineReport = EngineReport(
            phase = status["phase"] as? String ?: error("Missing runtime phase"),
            abi = status["abi"] as? String,
            installed = status["installedVersion"] as? String,
            bundled = status["bundledVersion"] as? String,
            safe = status["mode"] == "safe",
            automatic = status["autoSafe"] as? Boolean ?: error("Missing recovery preference"),
            maintenance = status["rootMaintenanceEnabled"] == true,
        )
    }
}

/** Calls may block during the initial probe and are always dispatched off the main thread. */
interface EngineSettingsHost {
    fun read(): EngineReport
    fun automaticSafeMode(enabled: Boolean)
}

@Composable
internal fun EngineStatus(host: EngineSettingsHost, strings: L10n, back: () -> Unit) {
    var revision by remember(host) { mutableIntStateOf(0) }
    var requested by remember(host) { mutableStateOf<Boolean?>(null) }
    var report by remember(host) { mutableStateOf<EngineReport?>(null) }
    var failed by remember(host) { mutableStateOf(false) }
    var busy by remember(host) { mutableStateOf(true) }

    LaunchedEffect(host, revision) {
        val write = requested
        try {
            val current = withContext(Dispatchers.IO) {
                if (write != null) host.automaticSafeMode(write)
                host.read()
            }
            report = current
            failed = write != null && current.automatic != write
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        } finally {
            requested = null
            busy = false
        }
    }
    fun refresh() {
        if (busy) return
        busy = true
        revision++
    }
    DshSettingsScaffold(
        title = strings.phoneEngineTitle,
        onNavigateBack = back,
        backContentDescription = strings.commonBack,
    ) {
        item {
            DshSettingsSection {
                if (busy) LinearProgressIndicator()
                DshSettingsRow(if (failed) strings.commonRetry else strings.webRefresh,
                    subtitle = if (failed) strings.phoneEngineError else null, enabled = !busy,
                    showChevron = false, onClick = ::refresh)
            }
        }
        val current = report ?: return@DshSettingsScaffold
        item {
            DshSettingsSection(title = strings.phoneEngineRuntime) {
                val state = when (current.phase) {
                    "notInstalled" -> strings.phoneEngineNotInstalled
                    "installing" -> strings.phoneEngineInstalling
                    "installed" -> if (current.safe) strings.phoneEngineStoppedSafe else strings.commonStopped
                    "starting" -> if (current.safe) strings.phoneEngineStartingSafe else strings.phoneEngineStarting
                    "running" -> if (current.safe) strings.phoneSafeMode else strings.shellCurrentlyRunning
                    "stopping" -> strings.commonStopping
                    else -> strings.phoneEngineError
                }
                DshSettingsValueRow(strings.webEngineStatus, state, Modifier.testTag("engine-phase"))
                current.abi?.let { DshSettingsValueRow(strings.phoneEngineArchitecture, it) }
                current.installed?.let { DshSettingsValueRow(strings.hubPluginInstalledVersion, it) }
                current.bundled?.let { DshSettingsValueRow(strings.commonVersion, it) }
                if (current.maintenance) DshSettingsRow(strings.fileSharingEngineLocked)
            }
        }
        item {
            DshSettingsSection {
                DshSettingsRow(
                    strings.phoneSafeAutoSettings, modifier = Modifier.testTag("engine-auto-safe"),
                    subtitle = strings.phoneSafeAutoSettingsHint,
                    trailing = { Switch(checked = current.automatic, onCheckedChange = null, enabled = !busy) },
                    enabled = !busy && !failed,
                    onClick = {
                        if (!busy) {
                            requested = !current.automatic
                            refresh()
                        }
                    },
                )
            }
        }
    }
}
