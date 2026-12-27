package io.github.kouzakiumi.dsh_pocket.settings

import android.net.ConnectivityManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.*

val LocalVoiceModel = staticCompositionLocalOf<VoiceEngineModel?> { null }

private fun EngineVoiceState.reason(s: L10n) = when (failure) {
    "delete" -> s.voiceModelDeleteFailed
    "storage" -> s.voiceModelFailStorage(megabytes(needed ?: total))
    "network", "dns" -> s.voiceModelFailNetwork
    "timeout" -> s.voiceModelFailTimeout
    "certificate" -> s.voiceModelFailCertificate
    "http" -> s.voiceModelFailServer
    "integrity" -> s.voiceModelFailIntegrity
    "engine" -> s.voiceModelFailEngine
    else -> s.voiceModelFailUnknown
}

@Composable
private fun downloadAction(s: L10n, model: VoiceEngineModel, enabled: Boolean): (Boolean) -> Unit {
    val context = LocalContext.current
    var confirm by remember(model) { mutableStateOf<Boolean?>(null) }
    val replace = confirm
    if (replace != null && enabled) {
        val state = model.state.value
        val size = if (replace || state.done >= state.total) state.total else state.total - state.done
        DshConfirmDialog(s.voiceModelMeteredTitle, s.voiceModelMeteredBody(megabytes(size)),
            s.voiceModelDownload, s.commonCancel, { confirm = null; model.download(replace) }, { confirm = null })
    }
    return { again ->
        if (enabled) {
            val limited = runCatching {
                context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered
            }.getOrNull() != false
            if (limited) confirm = again else model.download(again)
        }
    }
}

@Composable
internal fun VoiceEngineSettings(s: L10n, model: VoiceEngineModel, enabled: Boolean) {
    val state by model.state.collectAsState()
    val download = downloadAction(s, model, enabled)
    var remove by remember(model) { mutableStateOf(false) }
    val total = megabytes(state.total)
    val progress = s.voiceModelBytes(megabytes(state.done), total)
    val partial = state.done > 0 && state.done < state.total
    val (label, note) = when (state.phase) {
        EngineVoicePhase.Waiting -> s.voiceModelWaiting to null
        EngineVoicePhase.Unsupported -> s.voiceModelUnsupported to null
        EngineVoicePhase.Absent -> s.voiceModelAbsent to if (partial) progress else s.voiceModelAbsentNote(total)
        EngineVoicePhase.Downloading -> (state.percent.toString() + "%") to progress
        EngineVoicePhase.Preparing -> s.voiceModelPreparing to null
        EngineVoicePhase.Ready -> s.voiceModelReady to if (state.failure != null) state.reason(s) else s.voiceModelReadyNote(total)
        EngineVoicePhase.Stopping -> s.commonStopping to null
        EngineVoicePhase.Failed -> s.voiceModelFailed to state.reason(s)
    }
    DshSettingsSection(title = s.voiceModelSection, footer = s.voiceModelFooter) {
        DshSettingsRow("SenseVoice", Modifier.testTag("voice-model-status"), value = label, subtitle = note)
        if (state.phase == EngineVoicePhase.Downloading) {
            LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter))
        }
        when (state.phase) {
            EngineVoicePhase.Absent -> DshSettingsRow(if (partial) s.voiceModelResume else s.voiceModelDownload,
                Modifier.testTag("voice-model-download"), enabled = enabled, onClick = { download(false) })
            EngineVoicePhase.Downloading, EngineVoicePhase.Preparing -> DshSettingsRow(s.commonCancel,
                Modifier.testTag("voice-model-cancel"), enabled = enabled, onClick = { model.cancel() })
            EngineVoicePhase.Ready -> {
                DshSettingsRow(if (state.retryReplacement) s.commonRetry else s.voiceModelRedownload,
                    Modifier.testTag("voice-model-redownload"), enabled = enabled, onClick = { download(true) })
                DshSettingsRow(s.commonDelete, Modifier.testTag("voice-model-delete"), danger = true, enabled = enabled,
                    onClick = { remove = true })
            }
            EngineVoicePhase.Failed -> DshSettingsRow(s.commonRetry, Modifier.testTag("voice-model-retry"),
                enabled = enabled, onClick = { download(false) })
            else -> Unit
        }
    }
    if (remove) DshConfirmDialog(s.voiceModelDeleteTitle, s.voiceModelDeleteBody, s.commonDelete, s.commonCancel,
        { remove = false; if (enabled) model.delete() }, { remove = false }, destructive = true)
}

/** The ongoing line belongs to the engine service even while its Activity is stopped. */
@Composable
fun VoiceModelNotices(s: L10n, model: VoiceEngineModel) {
    val context = LocalContext.current.applicationContext
    val platform = context as? VoicePlatform ?: return
    var visible by remember { mutableStateOf(false) }
    val foreground by rememberUpdatedState(visible)
    val strings by rememberUpdatedState(s)
    val snacks = remember(model) { SnackbarHostState() }
    val download by rememberUpdatedState(downloadAction(s, model, visible))
    LifecycleStartEffect(model) {
        visible = true
        if (!model.state.value.running) platform.voiceNotice(context, null, null)
        model.refresh()
        onStopOrDispose { visible = false }
    }
    DisposableEffect(model) {
        onDispose { platform.voiceNotice(context, null, null) }
    }
    LaunchedEffect(model) {
        var wasRunning = false
        var lastPercent = -2
        var lastLine = 0L
        var snack: Job? = null
        model.state.collect { state ->
            val text = strings
            val running = state.running
            val failed = state.failure != null
            val ready = state.phase == EngineVoicePhase.Ready
            if (running) {
                val percent = if (state.phase == EngineVoicePhase.Downloading) state.percent else -1
                val now = System.nanoTime()
                if (!wasRunning || (percent != lastPercent && (percent < 0 || now - lastLine >= 500_000_000L))) {
                    platform.voiceNotice(context, if (percent < 0) text.voiceModelNoticePreparing
                        else text.voiceModelNoticeDownloading(percent.toLong()), percent)
                    lastPercent = percent
                    lastLine = now
                }
            } else if (wasRunning) {
                platform.voiceNotice(context, when {
                    foreground -> null
                    failed -> text.voiceModelNoticeFailed
                    ready -> text.voiceModelReadyToast
                    else -> null
                }, null)
            }
            if (foreground && running != wasRunning) {
                snack?.cancel()
                val left = state.total - state.done
                val line = when {
                    running && state.phase == EngineVoicePhase.Downloading && left > 0 ->
                        if (state.done > 0) text.voiceModelResumedToast(megabytes(left)) else text.voiceModelStartedToast(megabytes(left))
                    failed -> text.voiceModelFailedToast(state.reason(text))
                    ready -> text.voiceModelReadyToast
                    else -> null
                }
                if (line != null) snack = launch {
                    val result = snacks.showSnackbar(line, actionLabel = if (failed) text.commonRetry else null,
                        duration = if (failed) SnackbarDuration.Long else SnackbarDuration.Short)
                    if (result == SnackbarResult.ActionPerformed && foreground && state == model.state.value)
                        download(state.retryReplacement)
                }
            }
            wasRunning = running
        }
    }
    if (snacks.currentSnackbarData != null) Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        SnackbarHost(snacks, Modifier.align(Alignment.BottomCenter))
    }
}
