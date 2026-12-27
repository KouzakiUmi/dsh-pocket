package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.phoneui.PhoneDevice
import io.github.kouzakiumi.dsh_pocket.phoneui.RestrictedDiagram
import kotlinx.coroutines.*

private const val visitsKey = "system_access_visited"
private const val disclosureKey = "phone_disclosure_v1"

internal fun PhoneDevice.restrictedStep(tried: Boolean, wasRestricted: Boolean, visitedInfo: Boolean) =
    when (restricted) {
        "guarded" -> 1
        "acknowledged" -> 2
        "clear" -> if (wasRestricted) 3 else null
        else -> if (!showGuide || !tried) null else if (visitedInfo) 3 else 2
    }

internal fun AccessItem.path(s: L10n, vendor: String?, app: String) = when (this) {
    AccessItem.vendorBackground -> when (vendor) {
        "vivo" -> s.pluginsVivoBatteryPath(app)
        "xiaomi" -> s.pluginsXiaomiBatteryPath(app)
        "oppo" -> s.pluginsOppoBatteryPath(app)
        "samsung" -> s.pluginsSamsungBatteryPath(app)
        else -> s.pluginsHuaweiBatteryPath(app)
    }
    AccessItem.autostart -> if (vendor == "vivo") s.accessVivoAutostartPath(app) else s.accessXiaomiAutostartPath(app)
    AccessItem.popup -> if (vendor == "vivo") s.accessVivoPopupPath(app) else s.accessXiaomiPopupPath(app)
    else -> null
}

internal data class AccessReadings(
    val vendor: String?, val app: String, val device: PhoneDevice,
    val granted: Map<AccessItem, Boolean>,
) {
    fun items(feature: AccessFeature) = AccessWalk(setOf(feature)).items(vendor)
        .filter { it.vendorKey != null || it in granted }
}

@Composable
internal fun SystemAccessPage(s: L10n, back: () -> Unit) {
    val activity = LocalContext.current
    val context = activity.applicationContext
    val host = (context as? StandaloneChatHost)?.setupAccess
    val store = remember(context) { FlutterSharedPrefsStore(context) }
    var revision by remember { mutableIntStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { revision++ }
    SystemAccessContent(s, back, store, revision, read = {
        val grants = buildMap {
            for (row in AccessItem.entries) {
                if (row.vendorKey != null || row == AccessItem.storage && host == null) continue
                runCatching { context.accessGranted(row, host) }.getOrNull()?.let { put(row, it) }
            }
        }
        AccessReadings(host?.vendor, context.applicationInfo.loadLabel(context.packageManager).toString(),
            runCatching { host?.readDevice() }.getOrNull() ?: PhoneDevice(), grants)
    }, open = { item, first, details ->
        activity.openAccess(item, host, first, details) { ask.launch(it) }
    })
}

@Composable
internal fun SystemAccessContent(
    s: L10n, back: () -> Unit, store: PrefsStore, revision: Int,
    read: () -> AccessReadings, open: (AccessItem, Boolean, Boolean) -> Boolean,
) {
    val scope = rememberCoroutineScope()
    var readings by remember { mutableStateOf<AccessReadings?>(null) }
    var visits by remember { mutableStateOf(emptySet<String>()) }
    var current by rememberSaveable { mutableStateOf<AccessItem?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var disclosure by rememberSaveable { mutableStateOf(false) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var visitedInfo by rememberSaveable { mutableStateOf(false) }
    var restricted by rememberSaveable { mutableStateOf(false) }
    fun select(item: AccessItem?) {
        current = item
        tried = false
        visitedInfo = false
        disclosure = false
        failure = null
        restricted = item == AccessItem.accessibility && readings?.device?.restricted in setOf("guarded", "acknowledged")
    }
    fun leave() {
        if (current == null) back() else if (!saving) select(null)
    }
    BackHandler(current != null) { leave() }
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose {}
    }
    LaunchedEffect(refresh, revision) {
        try {
            val (data, seen) = withContext(Dispatchers.IO) { read() to store.stringList(visitsKey).orEmpty().toSet() }
            readings = data
            visits = seen
            current?.let { row ->
                if (row == AccessItem.accessibility && data.device.restricted in setOf("guarded", "acknowledged")) {
                    restricted = true
                }
                if (data.granted[row] == true || AccessFeature.entries.none { row in data.items(it) }) select(null)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failure = s.commonFailedTryAgain
        }
    }
    val data = readings
    val item = current
    val step = if (item == AccessItem.accessibility) data?.device?.restrictedStep(tried, restricted, visitedInfo) else null
    fun act(confirm: Boolean = false, accept: Boolean = false) {
        if (saving || item == null) return
        failure = null
        saving = true
        scope.launch {
            try {
                if (confirm && item.vendorKey != null) {
                    visits = withContext(Dispatchers.IO) {
                        val seen = store.stringList(visitsKey).orEmpty().toSet() + item.name
                        check(store.putStringList(visitsKey, seen.toList()))
                        seen
                    }
                    select(null)
                    return@launch
                }
                val fresh = withContext(Dispatchers.IO) { read() }
                if (current != item) return@launch
                readings = fresh
                if (fresh.granted[item] == true || AccessFeature.entries.none { item in fresh.items(it) }) {
                    select(null)
                    return@launch
                }
                val details = item == AccessItem.accessibility &&
                    fresh.device.restrictedStep(tried, restricted, visitedInfo) == 2
                if (item == AccessItem.accessibility) {
                    val agreed = withContext(Dispatchers.IO) {
                        if (accept) check(store.putBoolean(disclosureKey, true))
                        store.boolean(disclosureKey) == true
                    }
                    if (!agreed) {
                        disclosure = true
                        return@launch
                    }
                }
                if (current != item) return@launch
                if (open(item, !tried, details)) {
                    tried = true
                    if (details) visitedInfo = true
                } else failure = s.accessOpenFailed
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failure = s.commonSaveFailedRetry
            } finally {
                saving = false
            }
        }
    }
    DshSettingsScaffold(title = s.accessPageTitle, onNavigateBack = ::leave, backContentDescription = s.commonBack,
        modifier = Modifier.testTag("page-SystemAccess")) {
        if (data == null) item {
            if (failure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else TextButton(onClick = { failure = null; refresh++ }) { Text(s.commonRetry) }
        } else if (item == null) {
            if (failure != null) item {
                TextButton(onClick = { failure = null; refresh++ }) { Text(s.commonRetry) }
            }
            for (feature in AccessFeature.entries) {
                val rows = data.items(feature)
                if (rows.isNotEmpty()) item(feature.name) {
                    DshSettingsSection(title = feature.labels(s).first) {
                        for (row in rows) {
                            val on = data.granted[row] == true
                            DshSettingsRow(row.labels(s, data.vendor).first,
                                Modifier.testTag("access-${feature.name}.${row.name}"),
                                value = when {
                                    on -> s.accessStateOn
                                    row.vendorKey == null -> s.accessStateOff
                                    row.name in visits -> s.accessStateVisited
                                    else -> s.accessStateUnknown
                                }, onClick = if (on) null else ({ select(row) }))
                        }
                    }
                }
            }
        } else item(item.name) {
            val (title, why) = item.labels(s, data.vendor)
            val confirm = item.vendorKey != null && tried
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                SetupHeader(0xe085, title, why)
                item.path(s, data.vendor, data.app)?.let { Text(s.accessWhere(it)) }
                if (step != null) AccessRestrictionSteps(s, data.vendor, step)
                val note = failure ?: when {
                    confirm -> s.accessDidYouSet
                    tried && step == null -> s.accessNotOnYet
                    else -> null
                }
                if (note != null) Text(note, Modifier.padding(vertical = 10.dp))
                SetupButton(when {
                    confirm -> s.accessItsSet
                    item.vendorKey != null -> s.accessOpenSettings
                    step == 2 -> s.accessOpenAppInfo
                    step != null -> s.accessOpenA11y
                    tried -> s.commonRetry
                    else -> s.accessTurnOn
                }, "access-open", !saving) { act(confirm) }
                if (confirm) TextButton(onClick = { act() }, enabled = !saving) { Text(s.accessOpenAgain) }
                TextButton(onClick = ::leave, enabled = !saving, modifier = Modifier.testTag("access-skip")) {
                    Text(s.accessSkip)
                }
            }
        }
    }
    if (disclosure && item == AccessItem.accessibility) {
        AccessDisclosure(s, true, dismiss = { disclosure = false }) {
            disclosure = false
            act(accept = true)
        }
    }
}

@Composable
private fun AccessRestrictionSteps(s: L10n, vendor: String?, step: Int) {
    val advanced = vendor == "xiaomi"
    var help by rememberSaveable { mutableStateOf(false) }
    DshSettingsSection(title = s.accessRestrictedTitle) {
        listOf(s.accessRestrictedTap, if (advanced) s.accessRestrictedAdvanced else s.accessRestrictedMenu,
            s.accessRestrictedBack).forEachIndexed { index, text ->
            Text("${index + 1}. $text", Modifier.padding(10.dp),
                color = if (step == index + 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    TextButton(onClick = { help = true }) { Text(s.accessRestrictedHelp) }
    if (help) AlertDialog(onDismissRequest = { help = false }, title = { Text(s.accessRestrictedTitle) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) { RestrictedDiagram(s, advanced) }
    }, confirmButton = { TextButton(onClick = { help = false }) { Text(s.commonClose) } })
}
