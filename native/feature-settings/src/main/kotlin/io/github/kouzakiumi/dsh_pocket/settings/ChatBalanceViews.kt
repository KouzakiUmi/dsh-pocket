package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val LocalBalance = compositionLocalOf<BalanceController?> { null }

/** Only the managed phone engine can read its local wallet. Remote hosts never get the vault. */
@Composable
fun WithHostBalance(
    carrier: DshCarrier, localOrigin: String?, revision: Int, strings: L10n,
    current: () -> Boolean, content: @Composable () -> Unit,
) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val owner = remember(PresetOwnerKey(carrier), localOrigin, revision, strings.locale) {
        if (localOrigin == null || accountOrigin(localOrigin) == null || carrier.kind != "http" || !current()) null
        else {
            val prefs = FlutterSharedPrefsStore(app)
            val vault = FlutterSecureSecretStore(app)
            val host = PresetHost(carrier, current)
            @Suppress("DEPRECATION")
            val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName?.substringBefore('+').orEmpty()
            val api = AccountService(host, localOrigin, version, strings.locale.tag)
            BalanceController(
                scope, current = host::live,
                readKey = { host.verify(); vault.read("deepseek_api_key") },
                account = {
                    if (!api.supported || !api.state().signedIn) BalanceReply(BalanceStatus.NoKey)
                    else api.balance()?.balance?.let { BalanceReply(BalanceStatus.Ready, it) }
                        ?: BalanceReply(BalanceStatus.NoKey)
                },
                readThreshold = { withContext(Dispatchers.IO) { prefs.double(BALANCE_THRESHOLD_KEY) } },
                saveThreshold = { withContext(Dispatchers.IO) { prefs.putDouble(BALANCE_THRESHOLD_KEY, it) } },
                clock = SystemClock::elapsedRealtime,
            )
        }
    }
    DisposableEffect(owner) { onDispose { owner?.retire() } }
    CompositionLocalProvider(LocalBalance provides owner, content = content)
}

@Composable
private fun TopUp(s: L10n, compact: Boolean = false) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    TextButton({
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BALANCE_TOP_UP)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: Exception) { failed = true }
    }, Modifier.testTag("balance-top-up")) {
        Text(if (compact) s.viewBalanceGoTopUp else s.viewBalanceTopUp)
    }
    if (failed) AlertDialog(onDismissRequest = { failed = false },
        text = { Text(s.engineAccountBrowserFailed) },
        confirmButton = { TextButton({ failed = false }) { Text(s.commonClose) } })
}

@Composable
fun LowBalanceBanner(s: L10n, running: Boolean) {
    val owner = LocalBalance.current ?: return
    var entered by remember(owner) { mutableStateOf(false) }
    LaunchedEffect(owner, running) {
        if (!entered || !running) owner.refresh(BalanceRead.Reminder)
        entered = true
    }
    val state = owner.state
    var hideNotice by remember(owner) { mutableStateOf(false) }
    if (hideNotice && state.dismissed) {
        Snackbar(
            action = { TextButton({ hideNotice = false; owner.setThreshold(0.0) }, Modifier.testTag("balance-turn-off")) {
                Text(s.viewBalanceTurnOff)
            } },
            dismissAction = { IconButton({ hideNotice = false }) { DshGlyph(0xe002, s.commonClose) } },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        ) { Text(s.viewBalanceBannerHidden) }
        return
    }
    val balance = state.balance ?: return
    if (!state.showBanner) return
    val title = if (balance.available) s.viewBalanceRemaining(balance.money()) else s.viewBalanceModelDisabled
    val detail = if (balance.available) s.viewBalanceBelow(state.thresholdText(state.threshold)) else s.viewBalanceRestore
    val surfaces = DshThemeTokens.surfaces
    val shape = DshThemeTokens.style.pillShape(44f)
    Surface(shape = shape, color = androidx.compose.ui.graphics.Color.Transparent,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
            .dshGlassSurface(shape, surfaces.pill, surfaces.blurEnabled)
            .testTag("balance-warning").semantics { liveRegion = LiveRegionMode.Polite }) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 16.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            DshGlyph(0xe0bc, size = 18, color = DshThemeTokens.colors.warning)
            Text("$title · $detail", Modifier.weight(1f).padding(start = 8.dp), maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            TopUp(s, compact = true)
            IconButton({ owner.dismiss(); hideNotice = true }, Modifier.size(40.dp).testTag("balance-dismiss")) {
                DshGlyph(0xe002, s.commonClose, 18, DshThemeTokens.colors.textTertiary)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BalanceSettingsLine(s: L10n) {
    val owner = LocalBalance.current ?: return
    LaunchedEffect(owner) { owner.refresh(BalanceRead.AccountKey) }
    val state = owner.state
    if (!state.hasKey) return
    var sheet by remember(owner) { mutableStateOf(false) }
    val amount = state.balance
    val label = when {
        state.status == BalanceStatus.Invalid -> s.viewBalanceInvalidKey
        amount == null -> return
        else -> s.viewBalancePrefix + amount.money() + when {
            !state.low -> ""
            amount.available -> s.viewBalanceLowSuffix
            else -> s.viewBalanceUnavailableSuffix
        }
    }
    Row(Modifier.fillMaxWidth().testTag("account-balance-line").clickable { sheet = true }
        .padding(start = 60.dp, end = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = if (state.low || state.status == BalanceStatus.Invalid) DshThemeTokens.colors.warning
            else MaterialTheme.colorScheme.onSurfaceVariant)
        if (amount != null) Text(s.viewBalanceTopUp, color = MaterialTheme.colorScheme.primary)
        DshGlyph(0xe008, size = 18)
    }
    if (sheet) DshBottomSheet({ sheet = false }, title = s.viewBalanceTitle) {
        Box(Modifier.padding(horizontal = 16.dp)) { BalanceCard(s, title = false) }
    }
}

@Composable
internal fun BalanceCard(s: L10n, title: Boolean = true) {
    val owner = LocalBalance.current ?: return
    LaunchedEffect(owner) { owner.refresh() }
    val state = owner.state
    val amount = state.balance
    val color = if (state.low || state.status == BalanceStatus.Invalid) DshThemeTokens.colors.warning
        else MaterialTheme.colorScheme.onSurface
    Column(Modifier.fillMaxWidth().testTag("chat-balance"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title) Text(s.activityUsageBalance, style = MaterialTheme.typography.titleMedium)
        Surface(shape = DshThemeTokens.style.groupShape(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 14.dp, end = 8.dp, bottom = 4.dp)) {
                if (amount != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(amount.money(), style = MaterialTheme.typography.headlineMedium, color = color)
                            val parts = listOfNotNull(
                                amount.paid?.let { s.viewBalancePaid(amount.money(it)) },
                                amount.granted?.takeIf { it.signum() > 0 }?.let { s.viewBalanceGranted(amount.money(it)) },
                                if (state.low) { if (amount.available) s.viewBalanceLow else s.viewBalanceUnavailable } else null,
                            )
                            if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                                color = if (state.low) color else DshThemeTokens.colors.textTertiary)
                        }
                        TopUp(s)
                    }
                } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(when {
                        state.status == BalanceStatus.Invalid -> s.viewBalanceKeyInvalid
                        state.status == BalanceStatus.NoKey -> s.viewBalanceKeyRequired
                        state.loading || state.status == BalanceStatus.Unknown -> s.viewBalanceChecking
                        else -> s.viewBalanceCheckFailed
                    }, Modifier.weight(1f), color = color)
                    if (state.status == BalanceStatus.Unavailable && !state.loading) {
                        TextButton({ owner.refresh() }, Modifier.testTag("balance-retry")) { Text(s.commonRetry) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.viewBalanceAlert, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Box {
                        fun label(value: Double) = if (value == 0.0) s.viewBalanceNoAlert else s.viewBalanceBelow(state.thresholdText(value))
                        var menu by remember { mutableStateOf(false) }
                        TextButton({ menu = true }, Modifier.testTag("balance-threshold")
                            .semantics { contentDescription = s.viewBalanceThreshold }) {
                            Text(label(state.threshold))
                            DshGlyph(0xe007, size = 16)
                        }
                        DropdownMenu(menu, { menu = false }) {
                            for (choice in balanceThresholds) DropdownMenuItem(
                                text = { Text(label(choice)) },
                                trailingIcon = { if (choice == state.threshold) DshGlyph(0xe003, size = 18) },
                                modifier = Modifier.testTag("balance-threshold-" + choice.toInt()),
                                onClick = { menu = false; owner.setThreshold(choice) },
                            )
                        }
                    }
                }
            }
        }
    }
}
