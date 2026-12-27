package io.github.kouzakiumi.dsh_pocket.settings

import android.net.ConnectivityManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

internal fun megabytes(bytes: Long) = ((bytes + 500000L) / 1000000L).toString() + " MB"

@Composable
internal fun VoiceCaptionSettings(s: L10n, enabled: Boolean) {
    val context = LocalContext.current
    val model = remember(context) { captionStore(context.applicationContext ?: context) }
    val status by model.state.collectAsState()
    val total = megabytes(model.total)
    val partial = status.bytes > 0L
    val downloading = status.phase == CaptionPhase.Downloading || status.phase == CaptionPhase.Verifying
    var metered by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    LaunchedEffect(model) { model.refresh() }
    DshSettingsSection(title = s.speechLiveSection, footer = s.speechLiveFooter) {
        val progress = s.voiceModelBytes(megabytes(status.bytes), total)
        val (label, details) = when (status.phase) {
            CaptionPhase.Absent -> s.voiceModelAbsent to if (partial) progress else s.speechLiveAbsentNote(total)
            CaptionPhase.Downloading -> s.voiceModelDownloading to progress
            CaptionPhase.Verifying -> s.voiceModelPreparing to progress
            CaptionPhase.Blocked -> s.speechLiveBlocked to s.speechLiveBlockedNote
            CaptionPhase.Ready -> s.voiceModelReady to s.speechLiveReadyNote(total)
            CaptionPhase.Removing -> s.commonStopping to null
            CaptionPhase.Failed -> s.voiceModelFailed to if (status.integrity) s.voiceModelFailIntegrity else s.voiceModelFailUnknown
        }
        DshSettingsRow(s.speechLiveName, value = label, subtitle = details)
        if (downloading) LinearProgressIndicator(progress = { status.bytes.toFloat() / model.total },
            modifier = Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter))
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (downloading) {
                TextButton(onClick = model::cancel, enabled = enabled) { Text(s.commonCancel) }
            } else if (status.phase != CaptionPhase.Removing) {
                if (status.phase != CaptionPhase.Ready && status.phase != CaptionPhase.Blocked) {
                    Button(modifier = Modifier.testTag("voice-live-download"), enabled = enabled, onClick = {
                        val limited = runCatching {
                            context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered
                        }.getOrNull() != false
                        if (limited) metered = true else model.download()
                    }) { Text(if (partial) s.voiceModelResume else s.voiceModelDownload) }
                }
                if (partial) TextButton(onClick = { remove = true }, enabled = enabled) { Text(s.commonDelete) }
            }
        }
    }
    if (remove) DshConfirmDialog(s.speechLiveDeleteTitle, s.speechLiveDeleteBody, s.commonDelete, s.commonCancel,
        { remove = false; if (enabled) model.remove() }, { remove = false }, destructive = true)
    if (metered) DshConfirmDialog(s.voiceModelMeteredTitle, s.voiceModelMeteredBody(megabytes(model.total - status.bytes)),
        s.voiceModelDownload, s.commonCancel, { metered = false; if (enabled) model.download() }, { metered = false })
}
