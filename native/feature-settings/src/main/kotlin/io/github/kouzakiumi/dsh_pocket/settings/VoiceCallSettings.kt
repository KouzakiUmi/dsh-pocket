package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonPrimitive

private suspend fun copyCallImage(app: Context, uri: Uri): File {
    require(uri.scheme == "content")
    val folder = File(app.filesDir.canonicalFile, "call")
    require(folder.canonicalFile == folder && (folder.isDirectory || folder.mkdirs()))
    val file = File.createTempFile("backdrop-", ".image", folder)
    try {
        val job = currentCoroutineContext().job
        requireNotNull(app.contentResolver.openInputStream(uri)).use { input ->
            file.outputStream().use { stream ->
                val buffer = ByteArray(65536)
                var total = 0
                while (true) {
                    job.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 30 * 1024 * 1024)
                    stream.write(buffer, 0, count)
                }
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        require(bounds.outWidth in 1..16384 && bounds.outHeight in 1..16384)
        return file
    } catch (failure: Exception) {
        file.delete()
        throw failure
    }
}

@Composable
internal fun CallChoiceRow(
    label: String, choices: List<Pair<String, String>>, selected: String, enabled: Boolean, choose: (String) -> Unit,
) {
    Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 14.dp))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { (key, text) ->
            FilterChip(selected == key, { choose(key) }, { Text(text) }, enabled = enabled)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceCallSettings(
    s: L10n, voice: VoiceSession, choices: CallChoices, beforeVoice: () -> Unit,
    inCall: Boolean = true, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun save(key: String, value: JsonPrimitive, uri: Uri? = null) {
        if (busy || !voice.current()) return
        busy = true
        error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val previous = voice.prefs.string(CALL_KEY)
                    var next = editVoiceField(previous, key, value)
                    val copy = uri?.let { copyCallImage(voice.app, it) }
                    ensureActive()
                    if (!voice.current()) {
                        copy?.delete()
                        return@withContext
                    }
                    if (copy != null) next = editVoiceField(next, "image", JsonPrimitive(copy.path))
                    check(voice.prefs.putString(CALL_KEY, next))
                    if (copy != null) callImage(voice.app.filesDir, CallChoices.parse(previous).image)?.delete()
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                error = if (uri != null) s.speechBackdropPickFailed else s.commonSaveFailedRetry
            } finally { busy = false }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) save("backdrop", JsonPrimitive("image"), uri)
    }
    fun picture() {
        try { pick.launch("image/*") } catch (_: RuntimeException) { error = s.speechBackdropPickFailed }
    }
    DshBottomSheet(close, title = if (inCall) s.speechCallSettings else s.speechBackdropTitle) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 18.dp)) {
            Column(Modifier.padding(horizontal = DshSheetGutter)) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                CallChoiceRow(s.speechBackdropTitle, listOf("sea" to s.speechBackdropSea,
                    "image" to if (choices.image.isEmpty()) s.speechBackdropImagePick else s.speechBackdropImage),
                    choices.backdrop, !busy) {
                    if (it == "image" && (choices.image.isEmpty() || choices.backdrop == it)) picture()
                    else save("backdrop", JsonPrimitive(it))
                }
                if (choices.image.isNotEmpty()) TextButton(onClick = ::picture, enabled = !busy) { Text(s.speechBackdropReplace) }
                CallChoiceRow(s.speechCallVisual, listOf("glass" to s.speechCallVisualGlass,
                    "ring" to s.speechCallVisualRing, "mono" to s.speechCallVisualMono), choices.visual, !busy) {
                    save("visual", JsonPrimitive(it))
                }
                if (inCall) {
                    CallChoiceRow(s.speechCallPause, listOf("quick" to s.speechCallPauseQuick, "normal" to s.speechCallPauseNormal,
                        "patient" to s.speechCallPausePatient), choices.pause, !busy) { save("pause", JsonPrimitive(it)) }
                    Text(s.speechCallPauseHint, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (inCall) {
                DshSheetGroup {
                    DshSettingsSwitchRow(s.speechCallBackground, choices.background, { save("background", JsonPrimitive(it)) },
                        Modifier.testTag("call-background"), subtitle = s.speechCallBackgroundHint, enabled = !busy)
                }
                DshSheetGroup(title = s.speechCallSpeechSection) {
                    DshSettingsRow(s.speechCallVoice, onClick = { beforeVoice(); detail = "voice-reading" })
                    DshSettingsRow(s.voiceModeSection, onClick = { detail = "voice" })
                }
                Text(s.speechCallSpeechHint, Modifier.padding(horizontal = DshSheetGutter), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    detail?.let { page ->
        Dialog(onDismissRequest = { detail = null }, properties = DialogProperties(usePlatformDefaultWidth = false,
            securePolicy = SecureFlagPolicy.SecureOn)) {
            VoiceSettings(s, page, voice.localCarrier, voice.remoteCarrier, voice.account, voice.current) { detail = null }
        }
    }
}
