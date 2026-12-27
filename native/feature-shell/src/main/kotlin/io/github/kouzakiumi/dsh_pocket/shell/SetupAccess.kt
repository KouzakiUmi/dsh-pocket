package io.github.kouzakiumi.dsh_pocket.shell

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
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
    fun readDevice(): PhoneDevice = PhoneDevice()
    fun storageGranted(): Boolean
    fun storageFallback(): Intent?
    fun vendorPages(switch: String): List<Intent>
    /** A first-run engine already launched before the access summary used the previous mounts. */
    suspend fun refreshMounts()
}

internal enum class AccessFeature { files, phone, background, voice }
internal const val voiceSetupMb = (239233841L + 315894L + 1807522L + 500000L) / 1000000L
internal enum class AccessItem(val vendorKey: String? = null) {
    mic, storage, notifications, battery, vendorBackground("background"),
    autostart("autostart"), accessibility, popup("popup")
}

internal data class AccessWalk(
    val features: Set<AccessFeature>, val skipped: Set<AccessItem> = emptySet(),
    val mountsPending: Boolean = false,
) {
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
        .put("skipped", JSONArray(skipped.map { it.name }))
        .apply { if (mountsPending) put("mountsPending", true) }.toString()

    companion object {
        const val key = "onboarding_access"
        fun parse(raw: String?): AccessWalk? {
            if (raw == null) return null
            val row = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            fun JSONArray.names() = (0 until length()).mapNotNull { opt(it) as? String }.toSet()
            val features = row.optJSONArray("features")?.names() ?: return null
            val skipped = row.optJSONArray("skipped")?.names().orEmpty()
            return AccessWalk(AccessFeature.entries.filter { it.name in features }.toSet(),
                AccessItem.entries.filter { it.name in skipped }.toSet(), row.optBoolean("mountsPending", false))
        }
    }
}

internal fun AccessItem.labels(s: L10n, vendor: String? = null) = when (this) {
    AccessItem.mic -> s.accessMicTitle to s.accessMicWhy
    AccessItem.storage -> s.accessStorageTitle to s.accessStorageWhy
    AccessItem.notifications -> s.accessNotifyTitle to s.accessNotifyWhy
    AccessItem.battery -> s.accessBatteryTitle to s.accessBatteryWhy
    AccessItem.vendorBackground -> when (vendor) {
        "vivo" -> s.pluginsAllowHighPower
        "xiaomi" -> s.pluginsXiaomiBatterySetting
        "oppo" -> s.pluginsOppoBatterySetting
        "samsung" -> s.pluginsSamsungBatterySetting
        else -> s.pluginsHuaweiBatterySetting
    } to s.accessVendorBackgroundWhy
    AccessItem.autostart -> s.accessAutostartTitle to s.accessAutostartWhy
    AccessItem.accessibility -> s.accessA11yTitle to s.accessA11yWhy
    AccessItem.popup -> s.accessPopupTitle to s.accessPopupWhy
}

internal fun AccessFeature.labels(s: L10n) = when (this) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SetupPhoneMode(s: L10n, dismiss: () -> Unit, choose: (Confirmation) -> Unit) {
    var choice by remember { mutableStateOf<Confirmation?>(null) }
    val auto = choice == Confirmation.Always
    DshBottomSheet(onDismissRequest = dismiss, title = s.phoneModeTitle, subtitle = s.phoneModeMessage,
        closeContentDescription = s.commonClose, showDragHandle = false) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = DshSheetGutter)) {
            DshSettingsSection(Modifier.testTag("phone-mode-choices")) {
                for (mode in listOf(Confirmation.Ask, Confirmation.Always)) {
                    val ask = mode == Confirmation.Ask
                    DshSettingsRow(if (ask) s.phoneModeAsk else s.phoneModeAuto,
                        Modifier.testTag(if (ask) "phone-mode-ask" else "phone-mode-auto"),
                        subtitle = if (ask) s.phoneModeAskHint else s.phoneModeAutoHint, showChevron = false,
                        trailing = { RadioButton(mode == choice, null) }, onClick = { choice = mode })
                }
            }
            if (auto) DshSettingsSection(Modifier.testTag("phone-mode-auto-note")) {
                Column(Modifier.padding(16.dp)) {
                    Text(s.phoneModeAutoNoteTitle, style = MaterialTheme.typography.titleSmall)
                    Text(s.phoneModeAutoNote + "\n" + s.phoneModeAutoUnlockNote, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Column(Modifier.padding(horizontal = DshSheetGutter, vertical = 12.dp)) {
            SetupButton(if (auto) s.phoneModeConfirmAuto else s.commonContinue, "phone-mode-confirm", choice != null) {
                choice?.let(choose)
            }
        }
    }
}

@Composable
internal fun AccessDisclosure(s: L10n, phone: Boolean, dismiss: () -> Unit, accept: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = {
        Text(if (phone) s.phoneDisclosureTitle else s.hubSettingsStorageTitle)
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
    }, confirmButton = {
        TextButton(onClick = accept, modifier = Modifier.testTag("access-agree")) {
            Text(if (phone) s.phoneDisclosureAgreeEnable else s.hubSettingsStorageAllow)
        }
    }, dismissButton = { TextButton(onClick = dismiss) { Text(s.commonCancel) } })
}

internal fun Context.openAccess(item: AccessItem, host: SetupAccessHost?, first: Boolean, details: Boolean,
                                ask: (Array<String>) -> Unit): Boolean = runCatching {
    when {
        details -> startActivity(appInfo(this))
        item == AccessItem.mic && first -> ask(arrayOf(Manifest.permission.RECORD_AUDIO))
        item == AccessItem.storage && first && host?.storageFallback() == null ->
            ask(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        else -> check(accessDestinations(item, host).any { runCatching { startActivity(it) }.isSuccess })
    }
}.isSuccess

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
    var disclosed by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<Confirmation?>(null) }
    var choosingMode by remember { mutableStateOf(false) }
    var openFailed by remember { mutableStateOf(false) }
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
                Triple(OnboardingPrefs(store).resumeAccess(), store.stringList("system_access_visited").orEmpty(),
                    store.boolean("phone_disclosure_v1") == true)
            }
            walk = stored.first
            confirmed = AccessItem.entries.filter { it.vendorKey != null && it.name in stored.second }.toSet()
            disclosed = stored.third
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
        var changes = value
        suspend fun markPending() {
            val current = checkNotNull(changes)
            if (current.mountsPending) return
            val pending = current.copy(mountsPending = true)
            withContext(Dispatchers.IO) { check(store.putString(AccessWalk.key, pending.record())) }
            walk = pending
            changes = pending
        }
        // Re-read real grants after returning from Settings. A selection alone never grants storage.
        if (value != null && AccessFeature.files in value.features && host?.storageGranted() == true &&
            withContext(Dispatchers.IO) { store.boolean("phone_storage") != true }) {
            markPending()
            withContext(Dispatchers.IO) {
                check(host.storageGranted() && store.putBoolean("phone_storage", true))
            }
        }
        if (value != null && AccessFeature.phone in value.features) {
            val service = checkNotNull(app?.phoneSettings())
            val state = service.read()
            if (!state.status.enabled) {
                markPending()
                check(state.options.disclosureAccepted && !state.engine.safeMode && service.apply(PhoneChange.Master(true)).ok)
            }
        }
        if (changes?.mountsPending == true) withContext(Dispatchers.IO) { checkNotNull(host).refreshMounts() }
        next()
    }
    if (!loaded) {
        if (loadFailed) SetupButton(s.commonRetry, "setup-access-retry") { load++ }
        else CircularProgressIndicator()
        return
    }
    if (error) Text(s.accessFinishFailed, color = MaterialTheme.colorScheme.error)
    if (openFailed) Text(s.accessOpenFailed, color = MaterialTheme.colorScheme.error)
    val selected = walk
    if (selected == null) {
        val metered = remember(revision) {
            runCatching { context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered }.getOrNull() == true
        }
        SetupHeader(0xe085, s.accessPickTitle, s.accessPickMessage)
        DshSettingsSection {
            for (feature in AccessFeature.entries) {
                val (title, why) = feature.labels(s)
                Row(Modifier.fillMaxWidth().testTag("access-" + feature.name)
                    .toggleable(feature in picked, enabled = canAct, role = Role.Checkbox) {
                        when {
                            feature in picked -> {
                                picked -= feature
                                if (feature == AccessFeature.phone) confirmation = null
                            }
                            feature == AccessFeature.phone && disclosed -> choosingMode = true
                            feature == AccessFeature.files || feature == AccessFeature.phone -> disclose = feature
                            else -> picked += feature
                        }
                    }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(title, style = MaterialTheme.typography.bodyLarge)
                        Text(why, style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.textTertiary)
                        if (feature == AccessFeature.voice) {
                            Text(s.accessVoiceModel(voiceSetupMb), style = MaterialTheme.typography.bodySmall)
                            if (metered) Text(s.accessVoiceMetered, color = DshThemeTokens.colors.warning,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Checkbox(feature in picked, null, enabled = canAct)
                }
            }
        }
        Spacer(Modifier.height(22.dp))
        SetupButton(s.accessPickConfirm, "access-enable", canAct && picked.isNotEmpty()) {
            val start = AccessWalk(picked)
            val mode = confirmation
            update {
                withContext(Dispatchers.IO) {
                    OnboardingPrefs(store).chooseAccess(start, mode)
                }
                walk = start
            }
        }
        TextButton(onClick = { finish(null) }, enabled = canAct, modifier = Modifier.testTag("access-skip-all")) {
            Text(s.accessSkip)
        }
        disclose?.let { feature ->
            AccessDisclosure(s, feature == AccessFeature.phone, dismiss = { disclose = null }) {
                disclose = null
                if (feature != AccessFeature.phone) picked += feature else update {
                    withContext(Dispatchers.IO) { check(store.putBoolean("phone_disclosure_v1", true)) }
                    disclosed = true
                    choosingMode = true
                }
            }
        }
        if (choosingMode) SetupPhoneMode(s, dismiss = { choosingMode = false }) {
            confirmation = it
            picked += AccessFeature.phone
            choosingMode = false
        }
        return
    }
    val items = selected.items(host?.vendor)
    val done = remember(revision, items, confirmed) {
        items.filter { it in confirmed || context.accessGranted(it, host) }
    }
    fun open(target: AccessItem, summary: Boolean = false) {
        val first = opened != target && !summary
        openFailed = !activity.openAccess(target, host, first, false) { ask.launch(it) }
        if (!openFailed) opened = target
    }
    val item = items.firstOrNull { it !in done && it !in selected.skipped }
    if (item == null) {
        val left = items.size - done.size
        SetupHeader(0xe085, if (left == 0) s.accessSummaryAllSet else s.accessSummaryLeft(left.toLong()), s.accessSummaryMessage)
        DshSettingsSection(Modifier.testTag("access-summary-card"),
            footer = s.accessVoiceDownload(voiceSetupMb).takeIf { AccessFeature.voice in selected.features }) {
            for (row in items) DshSettingsRow(row.labels(s, host?.vendor).first, Modifier.testTag("access-summary-" + row.name),
                value = when {
                    row in confirmed -> s.accessStateVisited
                    row in done -> s.accessStateOn
                    row.vendorKey != null -> s.accessStateUnknown
                    else -> s.accessStateOff
                }, enabled = canAct, onClick = { open(row, summary = true) })
        }
        Spacer(Modifier.height(24.dp))
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 12.dp))
        SetupButton(s.commonContinue, "access-finish", canAct) { finish(selected) }
        return
    }
    val (title, why) = item.labels(s, host?.vendor)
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
    if (opened == item && item.vendorKey != null) {
        TextButton(onClick = { open(item) }, enabled = canAct, modifier = Modifier.testTag("access-open-" + item.name)) {
            Text(s.accessOpenAgain)
        }
    } else SetupButton(when {
        item.vendorKey != null -> s.accessOpenSettings
        opened == item -> s.commonRetry
        else -> s.accessTurnOn
    }, "access-open-" + item.name, canAct) { open(item) }
    TextButton(enabled = canAct, onClick = {
        update {
            val after = selected.copy(skipped = selected.skipped + item)
            withContext(Dispatchers.IO) { check(store.putString(AccessWalk.key, after.record())) }
            walk = after
        }
    }) { Text(s.accessSkip) }
}
