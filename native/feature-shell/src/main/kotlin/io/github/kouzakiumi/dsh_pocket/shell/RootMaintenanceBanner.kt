package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Activity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Only the local runtime can revoke a previously opened rootfs share. */
interface RootMaintenanceHost : ManagedEngineHost {
    suspend fun disableMaintenance(expected: EngineReport)
    fun openMaintenanceFiles(activity: Activity): Boolean
}

internal suspend fun RootMaintenanceHost.leaveMaintenance(expected: EngineReport): EngineReport {
    check(expected.maintenance && expected == read())
    currentCoroutineContext().ensureActive()
    disableMaintenance(expected)
    currentCoroutineContext().ensureActive()
    // Never apply the click to another profile or runtime that arrived during revocation.
    return read().also { check(it == expected.copy(maintenance = false)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RootMaintenanceBanner(
    host: RootMaintenanceHost, strings: L10n, busy: Boolean, failed: Boolean, onExit: (restart: Boolean) -> Unit,
) {
    val colors = DshThemeTokens.colors
    val foreground = colors.onWarningContainer
    val activity = LocalContext.current.findComponentActivity()
    var guide by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth().testTag("root-maintenance-banner")
        .semantics { liveRegion = LiveRegionMode.Polite },
        color = colors.warningContainer, contentColor = foreground, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(start = 14.dp, top = 10.dp, end = 6.dp, bottom = 6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ChatGlyph(0xe0b4, size = 20, color = foreground)
                Column(Modifier.weight(1f)) {
                    Text(strings.fileSharingBannerTitle, style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(2.dp))
                    Text(strings.fileSharingBannerBody, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (failed) Text(strings.fileSharingErrorFailed, style = MaterialTheme.typography.bodySmall)
            val tint = ButtonDefaults.textButtonColors(contentColor = foreground)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, androidx.compose.ui.Alignment.End)) {
                TextButton({
                    guide = activity == null || !runCatching { host.openMaintenanceFiles(activity) }.getOrDefault(false)
                }, Modifier.testTag("root-maintenance-banner-open"), enabled = !busy, colors = tint) {
                    Text(strings.fileSharingBannerOpen)
                }
                TextButton({ onExit(false) }, Modifier.testTag("root-maintenance-banner-exit-only"),
                    enabled = !busy, colors = tint) { Text(strings.fileSharingBannerExitOnly) }
                TextButton({ onExit(true) }, Modifier.testTag("root-maintenance-banner-exit"),
                    enabled = !busy, colors = tint) {
                    Text(if (busy) strings.fileSharingWorking else strings.fileSharingBannerExitAndStart)
                }
            }
        }
    }
    if (guide) AlertDialog(
        onDismissRequest = { guide = false },
        title = { Text(strings.fileSharingMountGuideTitle) },
        text = { Text(strings.fileSharingMountGuideBody) },
        confirmButton = { TextButton({ guide = false }) { Text(strings.commonClose) } },
    )
}
