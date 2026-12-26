package io.github.kouzakiumi.dsh_pocket.shell

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.phoneui.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

interface SetupAccessHost {
    val vendor: String?
    fun storageGranted(): Boolean
    fun storageFallback(): Intent?
    fun vendorPages(switch: String): List<Intent>
}

internal enum class AccessFeature { files, phone, background, voice }
internal enum class AccessItem(val vendorKey: String? = null) {
    mic, storage, notifications, battery, vendorBackground("background"),
    autostart("autostart"), accessibility, popup("popup")
}

internal data class AccessWalk(val features: Set<AccessFeature>, val skipped: Set<AccessItem> = emptySet()) {
    fun items(vendor: String?): List<AccessItem> {
        val phone = AccessFeature.phone in features
        val background = AccessFeature.background in features
        val extra = vendor == "vivo" || vendor == "xiaomi"
        return AccessItem.entries.filter {
            when (it) {
                AccessItem.mic -> AccessFeature.voice in features
                AccessItem.storage -> AccessFeature.files in features
                AccessItem.notifications -> phone || background
                AccessItem.battery -> background
                AccessItem.vendorBackground -> background && (extra || vendor in setOf("huawei", "honor", "oppo"))
                AccessItem.autostart -> background && extra
                AccessItem.accessibility -> phone
                AccessItem.popup -> phone && extra
            }
        }
    }
    fun record(): String = JSONObject().put("features", JSONArray(features.map { it.name }))
        .put("skipped", JSONArray(skipped.map { it.name })).toString()

    companion object {
        const val key = "onboarding_access"
        fun parse(raw: String?): AccessWalk? {
            if (raw == null) return null
            val row = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            fun JSONArray.names() = (0 until length()).mapNotNull { opt(it) as? String }.toSet()
            val features = row.optJSONArray("features")?.names() ?: return null
            val skipped = row.optJSONArray("skipped")?.names().orEmpty()
            return AccessWalk(AccessFeature.entries.filter { it.name in features }.toSet(),
                AccessItem.entries.filter { it.name in skipped }.toSet())
        }
    }
}

internal fun AccessItem.labels(s: L10n) = when (this) {
    AccessItem.mic -> s.accessMicTitle to s.accessMicWhy
    AccessItem.storage -> s.accessStorageTitle to s.accessStorageWhy
    AccessItem.notifications -> s.accessNotifyTitle to s.accessNotifyWhy
    AccessItem.battery -> s.accessBatteryTitle to s.accessBatteryWhy
    AccessItem.vendorBackground -> s.accessBatteryTitle to s.accessVendorBackgroundWhy
    AccessItem.autostart -> s.accessAutostartTitle to s.accessAutostartWhy
    AccessItem.accessibility -> s.accessA11yTitle to s.accessA11yWhy
    AccessItem.popup -> s.accessPopupTitle to s.accessPopupWhy
}

private fun AccessFeature.labels(s: L10n) = when (this) {
    AccessFeature.files -> s.accessFeatureFiles to s.accessFeatureFilesNeeds
    AccessFeature.phone -> s.accessFeaturePhone to s.accessFeaturePhoneNeeds
    AccessFeature.background -> s.accessFeatureBackground to s.accessFeatureBackgroundNeeds
    AccessFeature.voice -> s.accessFeatureVoice to s.accessFeatureVoiceNeeds
}

internal fun Context.accessGranted(item: AccessItem, host: SetupAccessHost?): Boolean = when (item) {
    AccessItem.mic -> checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    AccessItem.storage -> host?.storageGranted() == true
    AccessItem.notifications -> getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
    AccessItem.battery -> getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true
    AccessItem.accessibility -> getSystemService(AccessibilityManager::class.java)
        ?.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        ?.any { it.resolveInfo.serviceInfo.packageName == packageName } == true
    else -> false
}

internal fun Context.accessDestinations(item: AccessItem, host: SetupAccessHost?): List<Intent> {
    val info = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
    return when (item) {
        AccessItem.mic -> listOf(info)
        AccessItem.storage -> listOfNotNull(host?.storageFallback(), info)
        AccessItem.notifications -> listOf(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName), info)
        AccessItem.battery -> listOf(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, info.data),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        AccessItem.accessibility -> listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        else -> host?.vendorPages(checkNotNull(item.vendorKey)).orEmpty() + info
    }
}

@Composable
internal fun SetupAccess(s: L10n, enabled: Boolean, next: () -> Unit) {
    val activity = LocalContext.current
    val context = activity.applicationContext
    val app = context as? StandaloneChatHost
    val host = app?.setupAccess
    val store = remember(context) { FlutterSharedPrefsStore(context) }
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var load by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<AccessFeature>()) }
    var walk by remember { mutableStateOf<AccessWalk?>(null) }
    var confirmed by remember { mutableStateOf(emptySet<AccessItem>()) }
    var disclose by remember { mutableStateOf<AccessFeature?>(null) }
    var confirmation by remember { mutableStateOf(Confirmation.Ask) }
    var always by remember { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf<AccessItem?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val canAct = enabled && !busy
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { revision++ }
    LifecycleResumeEffect(context) {
        revision++
        onPauseOrDispose {}
    }
    LaunchedEffect(load) {
        loadFailed = false
        try {
            val stored = withContext(Dispatchers.IO) {
                AccessWalk.parse(store.string(AccessWalk.key)) to store.stringList("system_access_visited").orEmpty()
            }
            walk = stored.first
            confirmed = AccessItem.entries.filter { it.vendorKey != null && it.name in stored.second }.toSet()
            loaded = true
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { loadFailed = true }
    }
    fun update(change: suspend () -> Unit) {
        if (!canAct) return
        busy = true
        error = false
        scope.launch {
            try { change() } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { error = true }
            finally { busy = false }
        }
    }
    fun finish(value: AccessWalk?) = update {
        // Re-read real grants after returning from Settings. A selection alone never grants storage.
        if (value != null && AccessFeature.files in value.features && host?.storageGranted() == true) {
            withContext(Dispatchers.IO) { check(store.putBoolean("phone_storage", true)) }
        }
        if (value != null && AccessFeature.phone in value.features) {
            val service = checkNotNull(app?.phoneSettings())
            val state = service.read()
            if (!state.status.enabled) {
                check(!state.engine.safeMode && service.apply(PhoneChange.Master(true, consent = true)).ok)
            }
        }
        withContext(Dispatchers.IO) { if (store.contains(AccessWalk.key)) check(store.remove(AccessWalk.key)) }
        next()
    }
    if (!loaded) {
        if (loadFailed) SetupButton(s.commonRetry, "setup-access-retry") { load++ }
        else CircularProgressIndicator()
        return
    }
    if (error) Text(s.accessFinishFailed, color = MaterialTheme.colorScheme.error)
    val selected = walk
    if (selected == null) {
        SetupHeader(0xe085, s.accessPickTitle, s.accessPickMessage)
        DshSettingsSection {
            for (feature in AccessFeature.entries) {
                val (title, why) = feature.labels(s)
                DshSettingsRow(title, subtitle = why, showChevron = false,
                    enabled = canAct, modifier = Modifier.testTag("access-" + feature.name),
                    trailing = { Checkbox(feature in picked, null) }, onClick = {
                        when {
                            feature in picked -> picked -= feature
                            feature == AccessFeature.files || feature == AccessFeature.phone -> disclose = feature
                            else -> picked += feature
                        }
                    })
            }
        }
        if (AccessFeature.phone in picked) DshSettingsSection(title = s.phoneConfirmTitle) {
            for ((mode, label) in listOf(Confirmation.Ask to s.phoneConfirmAsk, Confirmation.Task to s.phoneConfirmTask,
                Confirmation.Always to s.phoneConfirmAlways)) {
                DshSettingsRow(label, showChevron = false, enabled = canAct,
                    trailing = { RadioButton(confirmation == mode, null) },
                    onClick = { if (mode == Confirmation.Always) always = true else confirmation = mode })
            }
        }
        Spacer(Modifier.height(22.dp))
        SetupButton(s.accessPickConfirm, "access-enable", canAct && picked.isNotEmpty()) {
            val start = AccessWalk(picked)
            update {
                withContext(Dispatchers.IO) {
                    if (AccessFeature.phone in start.features) check(store.putString("phone_confirm_pending", confirmation.wire))
                    check(store.putBoolean("onboarding_wants_voice", AccessFeature.voice in start.features))
                    check(store.putString(AccessWalk.key, start.record()))
                }
                walk = start
            }
        }
        TextButton(onClick = { finish(null) }, enabled = canAct, modifier = Modifier.testTag("access-skip-all")) {
            Text(s.accessSkip)
        }
        disclose?.let { feature ->
            val phone = feature == AccessFeature.phone
            AlertDialog(onDismissRequest = { disclose = null }, title = {
                Text(if (phone) s.phoneDisclosureTitle else s.accessFeatureFiles)
            }, text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (!phone) Text(s.accessFilesRiskBody) else {
                        Text(s.phoneDisclosureIntro)
                        listOf(s.phoneDisclosureWhatTitle to s.phoneDisclosureWhatBody,
                            s.phoneDisclosureWhenTitle to s.phoneDisclosureWhenBody,
                            s.phoneDisclosureWhoTitle to s.phoneDisclosureWhoBody,
                            s.phoneDisclosureNeverTitle to s.phoneDisclosureNeverBody,
                            s.phoneDisclosureStopTitle to s.phoneDisclosureStopBody).forEach { (title, note) ->
                            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp))
                            Text(note)
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = { picked += feature; disclose = null }) {
                Text(if (phone) s.phoneDisclosureAgreeEnable else s.commonContinue)
            } }, dismissButton = { TextButton(onClick = { disclose = null }) { Text(s.commonCancel) } })
        }
        if (always) DshConfirmDialog(s.phoneConfirmAlwaysTitle, s.phoneConfirmAlwaysBody, s.commonContinue,
            s.commonCancel, destructive = true, onDismiss = { always = false },
            onConfirm = { confirmation = Confirmation.Always; always = false })
        return
    }
    val items = selected.items(host?.vendor)
    val done = remember(revision, items, confirmed) {
        items.filter { it in confirmed || context.accessGranted(it, host) }
    }
    val item = items.firstOrNull { it !in done && it !in selected.skipped }
    if (item == null) {
        val left = items.size - done.size
        SetupHeader(0xe085, if (left == 0) s.accessSummaryAllSet else s.accessSummaryLeft(left.toLong()), s.accessSummaryMessage)
        DshSettingsSection {
            for (row in items) DshSettingsValueRow(row.labels(s).first, if (row in done) s.accessStateOn else s.accessStateOff)
        }
        Spacer(Modifier.height(24.dp))
        SetupButton(s.commonContinue, "access-finish", canAct) { finish(selected) }
        return
    }
    val (title, why) = item.labels(s)
    Text(s.accessStepCount(items.indexOf(item).toLong() + 1, items.size.toLong()))
    Spacer(Modifier.height(24.dp))
    SetupHeader(0xe085, title, why)
    if (opened == item && item.vendorKey != null) {
        Text(s.accessDidYouSet)
        SetupButton(s.accessItsSet, "access-vendor-ack", canAct) {
            update {
                withContext(Dispatchers.IO) {
                    val list = store.stringList("system_access_visited").orEmpty()
                    check(store.putStringList("system_access_visited", (list + item.name).distinct()))
                }
                confirmed += item
            }
        }
    }
    SetupButton(if (opened == item) s.accessOpenAgain else s.accessTurnOn, "access-open-" + item.name, canAct) {
        val first = opened != item
        opened = item
        error = runCatching {
            when {
                item == AccessItem.mic && first -> ask.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                item == AccessItem.storage && first && host?.storageFallback() == null ->
                    ask.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
                else -> check(context.accessDestinations(item, host).any { runCatching { activity.startActivity(it) }.isSuccess })
            }
        }.isFailure
    }
    TextButton(enabled = canAct, onClick = {
        update {
            val after = selected.copy(skipped = selected.skipped + item)
            withContext(Dispatchers.IO) { check(store.putString(AccessWalk.key, after.record())) }
            walk = after
        }
    }) { Text(s.accessSkip) }
}
