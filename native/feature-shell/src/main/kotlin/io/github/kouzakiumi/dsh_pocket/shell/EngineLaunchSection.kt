package io.github.kouzakiumi.dsh_pocket.shell

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.*

private fun L10n.methodLabel(mode: String?) = when (mode) {
    "direct-chroot" -> "Root"
    "direct" -> phoneLaunchDirect
    "tawcroot" -> phoneLaunchTawcroot
    "proot" -> phoneLaunchCompatible
    else -> phoneLaunchNotObserved
}

@Composable
internal fun EngineLaunchSection(
    host: EngineLaunchHost, strings: L10n, onTrace: (() -> Unit)? = null, traceEnabled: Boolean = true,
) = key(host) {
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var options by remember { mutableStateOf<EngineLaunchOptions?>(null) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var readFailed by remember { mutableStateOf(false) }
    LifecycleStartEffect(host) {
        val close = host.observe { revision++ }
        revision++
        onStopOrDispose { close() }
    }
    LaunchedEffect(host, revision, saving) {
        if (saving) return@LaunchedEffect
        try {
            options = withContext(Dispatchers.IO) { host.launchOptions() }
            readFailed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            options = null
            readFailed = true
        }
    }

    val snapshot = options
    fun change(method: LaunchMethod, enabled: Boolean) {
        if (snapshot == null || saving || options != snapshot || !snapshot.canChange(method) ||
            snapshot.checked(method) == enabled) return
        saving = true
        failed = false
        scope.launch {
            try {
                val next = withContext(Dispatchers.IO) { host.changeLaunch(snapshot, method, enabled) }
                check(next.checked(method) == enabled)
                options = next
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                saving = false
                revision++
            }
        }
    }

    DshSettingsSection(title = strings.phoneDeveloperOptions) {
        if (onTrace != null) DshSettingsRow(strings.phoneControlTitle + " · " + strings.activityTraceTitle,
            Modifier.testTag("engine-trace"), enabled = traceEnabled && !saving, onClick = onTrace)
        if (saving || snapshot == null && !readFailed) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed || readFailed) DshSettingsRow(strings.commonRetry, subtitle = strings.phoneDirectChangeFailed,
            danger = true, enabled = !saving, onClick = { failed = false; readFailed = false; revision++ })
        if (snapshot != null) {
            DshSettingsRow(strings.phoneActualLaunchMode, Modifier.testTag("engine-current-mode"),
                value = strings.methodLabel(snapshot.actual),
                subtitle = if (snapshot.actual == null && snapshot.selected != null)
                    strings.phoneLastLaunchSelection + " · " + strings.methodLabel(snapshot.selected) else null)
            if (snapshot.returnCompatible) DshSettingsRow(strings.phoneReturnCompatible,
                Modifier.testTag("return-compatible"),
                subtitle = if (snapshot.stopped) null else strings.phoneDirectStopFirst,
                enabled = !saving && snapshot.canChange(LaunchMethod.Direct),
                onClick = { change(LaunchMethod.Direct, false) })
            DshSettingsSwitchRow(strings.phonePersonalRootStart, snapshot.root,
                { change(LaunchMethod.Root, it) }, Modifier.testTag("personal-root-enabled"),
                subtitle = snapshot.hint(strings, LaunchMethod.Root),
                enabled = !saving && snapshot.canChange(LaunchMethod.Root))
        }
        GuardianExportRow(strings)
        if (snapshot != null) {
            DshSettingsSwitchRow(strings.phoneDirectEngine, snapshot.direct,
                { change(LaunchMethod.Direct, it) }, Modifier.testTag("ordinary-direct-enabled"),
                subtitle = snapshot.hint(strings, LaunchMethod.Direct),
                enabled = !saving && snapshot.canChange(LaunchMethod.Direct))
            DshSettingsSwitchRow(strings.phoneTawcEngine, snapshot.tawc,
                { change(LaunchMethod.Tawc, it) }, Modifier.testTag("tawc-engine"),
                subtitle = snapshot.hint(strings, LaunchMethod.Tawc),
                enabled = !saving && snapshot.canChange(LaunchMethod.Tawc))
        }
    }
}

private suspend fun Context.saveGuardian(): String? = withContext(Dispatchers.IO) {
    exportGuardian(cacheDir, { assets.open("guardian/dsh-pocket-guardian.zip") }) { file ->
        publishDownload(file) { isActive }
    }
}

@Composable
private fun GuardianExportRow(strings: L10n) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    fun save() {
        scope.launch {
            try {
                val saved = context.saveGuardian()
                message = if (saved == null) strings.phoneGuardianMissing else strings.chatSavedToPath(saved)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = strings.phoneGuardianSaveFailed
            } finally { saving = false }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (saving) {
            if (granted) save() else {
                saving = false
                message = strings.phoneGuardianSaveFailed
            }
        }
    }
    DshSettingsRow(strings.phoneGuardianExport, Modifier.testTag("export-root-guardian"),
        subtitle = if (saving) strings.commonInProgress else message ?: strings.phoneGuardianHint,
        enabled = !saving, onClick = { confirm = true })
    if (confirm) DshConfirmDialog(strings.phoneGuardianExport, strings.phoneGuardianHint,
        strings.pluginsExport, strings.commonCancel, onConfirm = {
            if (confirm && !saving) {
                confirm = false
                saving = true
                message = null
                val write = Manifest.permission.WRITE_EXTERNAL_STORAGE
                if (Build.VERSION.SDK_INT >= 29 || context.checkSelfPermission(write) == PackageManager.PERMISSION_GRANTED) {
                    save()
                } else {
                    runCatching { permission.launch(write) }.onFailure {
                        saving = false
                        message = strings.phoneGuardianSaveFailed
                    }
                }
            }
        }, onDismiss = { confirm = false }, modifier = Modifier.testTag("export-root-confirm"))
}
