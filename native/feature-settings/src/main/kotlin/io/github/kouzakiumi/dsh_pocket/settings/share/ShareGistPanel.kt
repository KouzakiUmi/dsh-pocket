package io.github.kouzakiumi.dsh_pocket.settings.share

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.settings.ShareQr
import kotlinx.coroutines.*

private enum class OutAction { Copy, Share, Save, Upload }

@Composable
internal fun ProfileSharePanel(
    s: L10n, output: ProfileOutput, approval: GistSession, current: () -> Boolean,
    publisher: GistPublisher = remember { GistPublisher() }, back: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val live = { scope.isActive && current() }
    var link by remember(output) { mutableStateOf(output.inline) }
    var open by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf(approval.token.orEmpty()) }
    var busy by remember { mutableStateOf<OutAction?>(null) }
    var picking by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var consent by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf<OutAction?>(null) }
    var flash by remember { mutableLongStateOf(0L) }
    var qr by remember { mutableStateOf<String?>(null) }
    val enabled = busy == null && !picking && live()
    fun close() {
        if (busy != null || picking) return
        if (open && link == null && token.isNotBlank() && token.trim() != approval.token) discard = true
        else back()
    }
    BackHandler(onBack = ::close)
    LaunchedEffect(flash) {
        if (done != null) {
            delay(1600)
            done = null
        }
    }
    fun act(action: OutAction, perform: suspend () -> Unit) {
        if (busy != null || !live() || picking) return
        busy = action
        problem = null
        scope.launch {
            try {
                if (live()) {
                    perform()
                    if (live() && action in listOf(OutAction.Copy, OutAction.Save)) {
                        done = action
                        flash++
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (live()) problem = when (action) {
                    OutAction.Save -> s.commonSaveFailed
                    OutAction.Upload -> {
                        if (error is GistFailure && error.status in listOf(401, 403) && token.trim() == approval.token)
                            approval.clear()
                        s.gistProblem(error, true)
                    }
                    else -> s.pluginsShareSheetOpenFailed
                }
            } finally { busy = null }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(SHARE_MIME)) { uri ->
        if (picking) {
            picking = false
            if (uri != null) act(OutAction.Save) {
                withContext(Dispatchers.IO) {
                    check(live() && uri.scheme == "content")
                    val data = output.envelope().encodeToByteArray()
                    check(live())
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                        check(live())
                        it.write(data)
                    }
                }
            }
        }
    }
    fun ask() {
        if (live() && busy == null && open && link == null && token.isNotBlank()) consent = true
    }
    if (discard) DshConfirmDialog(s.botsDiscardTitle, s.pluginsGitHubToken, s.botsDiscard, s.botsKeepEditing,
        onConfirm = { discard = false; back() }, onDismiss = { discard = false }, destructive = true)
    if (consent) DshConfirmDialog(s.pluginsGenerateGistLink, "api.github.com\n${output.file}\n${output.title}",
        s.pluginsGenerateGistLink, s.commonCancel, onConfirm = {
            if (consent && link == null && open && token.isNotBlank()) {
                consent = false
                val input = token.trim()
                act(OutAction.Upload) {
                    val url = publisher.create(output, s.pluginsProfileTitle, input, live)
                    if (live()) {
                        approval.accepted(input)
                        link = url
                        token = ""
                        open = false
                    }
                }
            }
        }, onDismiss = { consent = false })
    qr?.let { value ->
        AlertDialog(onDismissRequest = { qr = null }, title = { Text(output.title) },
            text = { ShareQr(value, s.pluginsShareQrCode, s) },
            confirmButton = { TextButton(onClick = { qr = null }) { Text(s.commonClose) } })
    }
    DshSettingsScaffold(output.title, onNavigateBack = ::close, backContentDescription = s.commonBack) {
        if (output.inline == null) item {
            DshSettingsSection {
                if (link != null) DshSettingsRow(s.pluginsGistLinkReady)
                else {
                    DshSettingsRow(s.pluginsTooLargeShareFile, modifier = Modifier.testTag("share-code-gist"),
                        value = if (open) s.commonCollapse else s.pluginsGenerateLink, showChevron = false,
                        enabled = enabled, onClick = { open = !open })
                    if (open) {
                        OutlinedTextField(token, { token = it; problem = null }, enabled = enabled, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                            keyboardActions = KeyboardActions(onDone = { ask() }),
                            label = { Text(s.pluginsGitHubToken) }, placeholder = { Text(s.pluginsGistPermissionNeeded) },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("share-code-gist-token"))
                        OutlinedButton(onClick = ::ask, enabled = enabled && token.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("share-code-gist-make")) {
                            if (busy == OutAction.Upload) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Text(s.pluginsGenerateGistLink)
                        }
                    }
                }
            }
        }
        item {
            val url = link
            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                ShareKey("copy", 0xe03d, if (done == OutAction.Copy) s.commonCopied else s.commonCopyLink,
                    enabled && url != null, done = done == OutAction.Copy) {
                    if (url != null) act(OutAction.Copy) { copyLink(context, url) }
                }
                ShareKey("qr", 0xe021, s.pluginsQrCode, enabled && url != null) { qr = url }
                ShareKey("share", 0xe020, s.commonShare, enabled, busy = busy == OutAction.Share) {
                    act(OutAction.Share) {
                        if (url == null) shareProfile(context, s, output.title, output.code, true, live)
                        else shareText(context, s, "「${output.title}」· ${s.pluginsProfileTitle}\n$url")
                    }
                }
                ShareKey("save", 0xe02d, if (done == OutAction.Save) s.commonSaved else s.pluginsSaveAsFile,
                    enabled, done = done == OutAction.Save, busy = picking || busy == OutAction.Save) {
                    if (!picking && live() && busy == null) {
                        picking = true
                        try { save.launch(output.file) } catch (_: Exception) {
                            picking = false
                            problem = s.commonSaveFailed
                        }
                    }
                }
            }
            problem?.let { Text(it, color = DshThemeTokens.colors.danger, modifier = Modifier.padding(16.dp)) }
        }
    }
}

@Composable
private fun RowScope.ShareKey(
    key: String, icon: Int, label: String, enabled: Boolean, done: Boolean = false,
    busy: Boolean = false, click: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val disabled = DshThemeTokens.colors.textDisabled
    val background = colors.onSurface.copy(alpha = if (colors.surface.luminance() < .5f) .10f else .06f)
    Column(Modifier.weight(1f).testTag("share-code-$key").clickable(enabled = enabled, role = Role.Button, onClick = click),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(52.dp).background(background, CircleShape), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else ChatGlyph(if (done) 0xe02f else icon, color = if (enabled) colors.onSurface else disabled)
        }
        BasicText(label, Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp), maxLines = 1, softWrap = false,
            style = MaterialTheme.typography.labelMedium.copy(color = if (enabled) colors.onSurfaceVariant else disabled),
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 12.sp))
    }
}
