package io.github.kouzakiumi.dsh_pocket.shell

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

internal class LocalProtection(private val raw: Map<String, Any?>) {
    val supported = raw["supported"] == true
    val audio = raw["audioEnabled"] == true
    val location = raw["locationEnabled"] == true
    val permission = when {
        raw["error"] == "android_background_location_services_disabled" -> RemoteLocation.Disabled
        raw["locationAuthorization"] == "authorizedAlways" -> RemoteLocation.Ready
        raw["locationAuthorization"] == "authorizedWhenInUse" -> RemoteLocation.Foreground
        else -> RemoteLocation.Unknown
    }

    fun description(s: L10n, issue: RemoteLocation?): String {
        val issueText = when (issue) {
            RemoteLocation.Disabled -> s.backgroundProtectionLocationServicesOff
            RemoteLocation.Foreground -> s.androidBackgroundProtectionNeedsAlways
            RemoteLocation.Unknown -> s.androidBackgroundProtectionNeedsLocation
            else -> null
        }
        val active = when {
            raw["audioActive"] == true && raw["locationActive"] == true -> s.backgroundProtectionBothActive
            raw["audioActive"] == true -> s.backgroundProtectionAudioActive
            raw["locationActive"] == true -> s.backgroundProtectionLocationActive
            else -> null
        }
        val error = s.backgroundProtectionUnavailable.takeIf {
            raw["error"] != null && permission != RemoteLocation.Disabled
        }
        return listOfNotNull(active, issueText, error).joinToString(" · ").ifEmpty {
            if (audio || location) s.backgroundProtectionReady else s.backgroundProtectionOff
        }
    }
}

private fun vendorLabel(s: L10n, vendor: String?) = when (vendor) {
    "vivo" -> "vivo / iQOO"
    "xiaomi" -> s.brandXiaomi
    "oppo" -> s.brandOppo
    "huawei" -> s.brandHuawei
    "honor" -> s.brandHonor
    "samsung" -> s.brandSamsung
    else -> null
}

internal fun batteryGuides(s: L10n, app: String, vendor: String?) = buildList {
    if (vendor != "vivo") add(s.brandVivoOs to (s.pluginsVivoBatteryPath(app) + "\n" + s.pluginsVivoBatteryStep))
    if (vendor != "xiaomi") add(s.brandXiaomiOs to (s.pluginsXiaomiBatteryFullPath(app) + "\n" + s.pluginsXiaomiAutostart))
    if (vendor != "huawei" && vendor != "honor") {
        add(s.brandHuaweiOs to (s.pluginsHuaweiBatteryPath(app) + "\n" + s.pluginsHuaweiBatteryStep))
    }
    if (vendor != "oppo") add(s.brandOppoOs to (s.pluginsOppoBatteryPath(app) + "\n" + s.pluginsOppoBatteryStep))
    if (vendor != "samsung") add(s.brandSamsungOs to (s.pluginsSamsungBatteryPath(app) + "\n" + s.pluginsSamsungBatteryStep))
}

@Composable
internal fun BackgroundSettings(s: L10n, device: DeviceSettingsHost, launch: (Intent) -> Unit) {
    val context = LocalContext.current
    val host = (context.applicationContext as? StandaloneChatHost)?.setupAccess
    val vendor = host?.vendor
    val app = remember(context) { context.applicationInfo.loadLabel(context.packageManager).toString() }
    var exempt by remember { mutableStateOf<Boolean?>(null) }
    var alerts by remember { mutableStateOf<Boolean?>(null) }
    var failed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        exempt = runCatching { context.accessGranted(AccessItem.battery, host) }.getOrNull()
        alerts = blockedAlerts(context) == null
        onPauseOrDispose {}
    }
    fun open(row: AccessItem) {
        failed = !context.openAccess(row, host, false, false) { error("Settings page only") }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(s.pluginsBackgroundDescription, Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (failed) Text(s.accessOpenFailed, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error)
        val mine = vendorLabel(s, vendor)
        if (mine != null) DshSettingsSection(title = mine) {
            val row = AccessItem.vendorBackground
            DshSettingsRow(row.labels(s, vendor).first, Modifier.testTag("vendor-settings"),
                subtitle = row.path(s, vendor, app), onClick = { open(row) })
        }
        exempt?.let { on ->
            DshSettingsSection(title = s.pluginsSystem) {
                DshSettingsRow(s.pluginsSystemBatteryOptimization, Modifier.testTag("battery-optimization"),
                    value = if (on) s.pluginsTurnedOff else s.pluginsNotTurnedOff,
                    onClick = if (on) null else ({ open(AccessItem.battery) }))
            }
        }
        LocalProtectionRows(s, read = { LocalProtection(device.background()) },
            location = { status -> device.remoteProtection?.location() ?: status.permission },
            save = { audio, location -> device.protection(audio, location) }, launch = launch)
        device.remoteProtection?.let { RemoteProtectionRows(s, it, launch) }
        DshSettingsSection(title = s.pluginsNotifications) {
            DshSettingsRow(s.pluginsNotifications, Modifier.testTag("background-notifications"),
                value = alerts?.let { if (it) s.accessStateOn else s.accessStateOff },
                onClick = { open(AccessItem.notifications) })
        }
        DshSettingsSection(title = s.pluginsStayOnline) {
            DshSettingsRow("1", subtitle = s.pluginsKeepEngineNotification)
            DshSettingsRow("2", subtitle = s.pluginsLockInRecents(app))
        }
        DshSettingsSection(title = if (mine == null) s.pluginsPhoneBrands else s.pluginsOtherBrands) {
            for ((brand, steps) in batteryGuides(s, app, vendor)) DshSettingsRow(brand, subtitle = steps)
        }
    }
}

@Composable
internal fun LocalProtectionRows(
    s: L10n, read: () -> LocalProtection, location: (LocalProtection) -> RemoteLocation,
    save: (Boolean?, Boolean?) -> Unit, launch: (Intent) -> Unit,
) {
    val context = LocalContext.current
    var state by remember { mutableStateOf<LocalProtection?>(null) }
    var failed by remember { mutableStateOf(false) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var waiting by rememberSaveable { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf(false) }
    var issue by remember { mutableStateOf<RemoteLocation?>(null) }
    fun refresh() {
        failed = runCatching {
            val result = read()
            state = result
            issue = if (result.location || pending) location(result).takeUnless { it == RemoteLocation.Ready } else null
        }.isFailure
    }
    LifecycleResumeEffect(Unit) {
        refresh()
        onPauseOrDispose {}
    }
    fun update(audio: Boolean? = null, on: Boolean? = null) {
        val successful = runCatching { save(audio, on) }.isSuccess
        refresh()
        if (!successful || audio != null && state?.audio != audio || on != null && state?.location != on) failed = true
    }
    fun settings(problem: RemoteLocation) {
        launch(if (problem == RemoteLocation.Disabled) Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS) else appInfo(context))
    }
    val request = rememberLauncherForActivityResult(RequestPermission()) {
        if (waiting) {
            waiting = false
            requested = true
            refresh()
            if (!failed && issue == null && pending) {
                pending = false
                update(on = true)
            }
        }
    }
    val current = state
    if (current?.supported == true) {
        DshSettingsSection(title = s.androidBackgroundProtectionTitle, footer = s.backgroundProtectionDescription) {
            DshSettingsSwitchRow(s.backgroundProtectionAudio, current.audio, { update(audio = it) },
                Modifier.testTag("background-protection-audio"), subtitle = s.androidBackgroundProtectionAudioHint,
                enabled = !waiting)
            DshSettingsSwitchRow(s.backgroundProtectionLocation, current.location, { on ->
                pending = on
                refresh()
                val problem = issue
                if (!failed) {
                    val permission = Manifest.permission.ACCESS_COARSE_LOCATION
                    val rationale = context.findComponentActivity()?.shouldShowRequestPermissionRationale(permission) == true
                    when {
                        !on || problem == null -> { pending = false; update(on = on) }
                        problem.action(requested, rationale) == LocationAction.Request -> {
                            waiting = true
                            try { request.launch(permission) }
                            catch (_: RuntimeException) { waiting = false; failed = true }
                        }
                        else -> settings(problem)
                    }
                }
            }, Modifier.testTag("background-protection-location"),
                subtitle = s.androidBackgroundProtectionLocationHint, enabled = !waiting)
            val problem = issue
            DshSettingsRow(s.backgroundProtectionStatus, Modifier.testTag("background-protection-status"),
                subtitle = if (failed) s.backgroundProtectionUnavailable else current.description(s, problem),
                onClick = if (problem == null || failed || waiting) null else ({ settings(problem) }))
        }
    }
    if (failed) DshSettingsRow(s.backgroundProtectionUpdateFailed, Modifier.testTag("background-protection-retry"),
        onClick = ::refresh)
}
