package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** The menu only advertises an actual device directory. A tunnel allowing presence alone
 * cannot be used to infer support for listing or logging out other devices. */
@Composable
fun rememberDevicesAvailable(carrier: DshCarrier?, current: () -> Boolean): Boolean {
    val owns by rememberUpdatedState(current)
    var available by remember(carrier) { mutableStateOf(false) }
    var resumed by remember(carrier) { mutableStateOf(false) }
    LifecycleResumeEffect(carrier) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    var checked by remember(carrier) { mutableStateOf(false) }
    val visible = resumed && owns()
    LaunchedEffect(carrier, visible) {
        if (carrier != null && visible && !checked) {
            val list = try { carrier.signedDevices { resumed && owns() } }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
            ensureActive()
            if (resumed && owns()) {
                available = list != null
                checked = true
            }
        }
    }
    return available && current()
}

@Composable
fun DevicesPage(
    carrier: DshCarrier?,
    strings: L10n,
    onBack: () -> Unit,
    current: () -> Boolean,
    hostName: String? = null,
) {
    key(carrier) { DevicesContent(carrier, strings, onBack, current, hostName) }
}

private class DeviceConfirmation(val list: SignedDevices, val device: SignedDevice)

@Composable
private fun DevicesContent(
    carrier: DshCarrier?, s: L10n, onBack: () -> Unit, current: () -> Boolean, name: String?,
) {
    val scope = rememberCoroutineScope()
    val owns by rememberUpdatedState(current)
    val notices = remember { SnackbarHostState() }
    var resumed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(carrier != null) }
    var failed by remember { mutableStateOf(false) }
    var directory by remember { mutableStateOf<SignedDevices?>(null) }
    var removed by remember { mutableStateOf(emptySet<String>()) }
    var confirmation by remember { mutableStateOf<DeviceConfirmation?>(null) }
    var signingOut by remember { mutableStateOf<SignedDevice?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    fun active() = scope.isActive && resumed && owns()
    fun accepts(list: SignedDevices, row: SignedDevice) = active() && !loading && directory === list &&
        signingOut == null && list.allows(row) && row.id !in removed

    LifecycleResumeEffect(carrier) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }

    // One timer per successful read. A poll missed behind a dialog or while paused
    // runs once when visible. It never races a logout or starts a second mux reader.
    LaunchedEffect(revision) {
        if (carrier != null) {
            while (isActive) {
                snapshotFlow { active() && confirmation == null && signingOut == null }.first { it }
                loading = true
                failed = false
                var result: SignedDevices? = null
                try {
                    result = try { carrier.signedDevices(::active) }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { if (active()) failed = true; null }
                    ensureActive()
                    if (!active()) continue
                    if (result != null) {
                        if (directory?.host != result.host) removed = emptySet()
                        if (confirmation?.list !== result) confirmation = null
                        directory = result
                    } else if (!failed) {
                        if (confirmation?.list !== null) confirmation = null
                        directory = null
                    }
                } finally {
                    loading = false
                }
                if (result == null) break
                delay(result.intervalMs)
            }
        }
    }

    fun confirm(ticket: DeviceConfirmation) {
        val row = ticket.device
        if (confirmation !== ticket || !accepts(ticket.list, row)) return
        confirmation = null
        signingOut = row
        scope.launch {
            try {
                if (!active() || directory !== ticket.list) return@launch
                val outcome = try { ticket.list.signOut(row) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { DeviceSignOut.Failed }
                ensureActive()
                if (owns() && directory === ticket.list) {
                    if (outcome == DeviceSignOut.Completed) removed = removed + row.id
                    if (signingOut === row) signingOut = null
                    // An issuer may have revoked part of the login even on a failed receipt.
                    // Always re-read. Never replay the sign-out itself.
                    revision++
                    notices.currentSnackbarData?.dismiss()
                    notices.showSnackbar(outcome.message(s, row.label(s)))
                }
            } finally {
                if (signingOut === row) signingOut = null
            }
        }
    }

    val snapshot = directory.takeIf { owns() }
    val host = name?.takeIf { it.isNotBlank() } ?: s.commonRemoteHost
    val rows = snapshot?.devices.orEmpty().filterNot { it.id in removed }
    DshSettingsScaffold(
        title = s.devicesTitle, modifier = Modifier.testTag("devices-page"),
        onNavigateBack = onBack, backContentDescription = s.commonBack,
        bottomBar = { SnackbarHost(notices, modifier = Modifier.navigationBarsPadding()) },
    ) {
        item {
            Text(s.devicesHint, Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (failed) item {
            DshSettingsSection {
                DshSettingsRow(s.commonRetry, modifier = Modifier.testTag("devices-retry"),
                    subtitle = s.devicesLoadFailed, onClick = {
                        if (active() && failed && !loading) { loading = true; failed = false; revision++ }
                    })
            }
        }
        when {
            snapshot != null -> {
                if (rows.isEmpty()) item {
                    DshSettingsSection(title = host) {
                        DshSettingsRow(s.commonNoResults)
                    }
                }
                // Keep the identity private. Both semantics and lazy-list keys are positional.
                itemsIndexed(rows, contentType = { _, row -> row }) { index, row ->
                    val self = row.id == snapshot.currentId
                    val enabled = !loading && signingOut == null && snapshot.allows(row) && resumed
                    DshSettingsSection(title = if (index == 0) host else null) {
                        val action = when {
                            self -> Modifier
                            !enabled -> Modifier.semantics { disabled() }
                            else -> Modifier.clickable(role = Role.Button) {
                                if (confirmation == null && accepts(snapshot, row)) {
                                    confirmation = DeviceConfirmation(snapshot, row)
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().testTag("devices-item-$index").then(action)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            DeviceGlyph(row.kind, self || row.live)
                            Column(Modifier.weight(1f)) {
                                Text(row.label(s), style = MaterialTheme.typography.titleSmall)
                                val detail = row.details(s, self, signingOut === row)
                                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall,
                                    color = if (row.secure) MaterialTheme.colorScheme.onSurfaceVariant
                                        else DshThemeTokens.colors.warning)
                            }
                            if (!self) Icon(DshIcons.ChevronRight, null, tint = DshThemeTokens.colors.textTertiary)
                        }
                    }
                }
            }
            loading -> item {
                DshSettingsSection(title = host) {
                    DshSettingsRow(s.stateLoading, Modifier.testTag("devices-loading"))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            !failed -> item {
                DshSettingsSection {
                    DshSettingsRow(s.devicesUnavailable, Modifier.testTag("devices-unavailable"))
                }
            }
        }
    }
    val ticket = confirmation.takeIf { owns() }
    if (ticket != null) key(ticket) {
        fun cancel() { if (confirmation === ticket) confirmation = null }
        DshConfirmDialog(
            title = s.devicesSignOutTitle(ticket.device.label(s)),
            message = s.devicesSignOutBody,
            confirmLabel = s.devicesSignOut,
            dismissLabel = s.commonCancel,
            destructive = true,
            confirmEnabled = accepts(ticket.list, ticket.device),
            confirmModifier = Modifier.testTag("devices-confirm"),
            dismissModifier = Modifier.testTag("devices-cancel"),
            onConfirm = { confirm(ticket) },
            onDismiss = ::cancel,
        )
    }
}

@Composable
private fun DeviceGlyph(kind: String, online: Boolean) {
    val colors = DshThemeTokens.colors
    val color = if (online) colors.success else colors.textTertiary
    Canvas(Modifier.size(24.dp)) {
        val px = size.width / 24
        val stroke = Stroke(1.7f * px)
        fun point(x: Int, y: Int) = Offset(x * px, y * px)
        fun line(x: Int, y: Int, end: Int, bottom: Int) =
            drawLine(color, point(x, y), point(end, bottom), strokeWidth = stroke.width)
        fun frame(x: Int, y: Int, width: Int, height: Int) = drawRoundRect(color, point(x, y),
            Size(width * px, height * px), CornerRadius(2 * px), style = stroke)
        when (kind) {
            "phone" -> { frame(6, 2, 12, 20); line(10, 19, 14, 19) }
            "desktop" -> { frame(2, 4, 20, 13); line(12, 17, 12, 21); line(7, 21, 17, 21) }
            "browser" -> { frame(2, 4, 20, 16); line(2, 9, 22, 9); line(5, 6, 7, 6) }
            else -> { frame(3, 3, 18, 7); frame(3, 14, 18, 7); line(6, 6, 8, 6); line(6, 17, 8, 17) }
        }
    }
}
