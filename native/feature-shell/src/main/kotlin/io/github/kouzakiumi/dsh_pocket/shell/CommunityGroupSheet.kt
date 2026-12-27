package io.github.kouzakiumi.dsh_pocket.shell

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.zxing.common.BitMatrix
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.settings.ShareQr
import io.github.kouzakiumi.dsh_pocket.settings.shareQrMatrix
import kotlinx.coroutines.delay

internal fun communityQr(data: String): BitMatrix = shareQrMatrix(data)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CommunityGroupSheet(group: CommunityGroup, strings: L10n, dismiss: () -> Unit) {
    val context = LocalContext.current
    var copied by remember(group) { mutableIntStateOf(0) }
    var error by remember(group) { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) {
        if (copied > 0) {
            delay(1600)
            copied = 0
        }
    }
    DshBottomSheet(onDismissRequest = dismiss, title = group.title) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 12.dp, top = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            group.qrData?.let { ShareQr(it, strings.botsQrCodeLabel(group.title), strings) }
            group.subtitle?.let {
                Text(it, Modifier.padding(top = 16.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                group.copy?.let { text ->
                    OutlinedButton(
                        onClick = {
                            val success = runCatching {
                                checkNotNull(context.getSystemService(ClipboardManager::class.java))
                                    .setPrimaryClip(ClipData.newPlainText(group.title, text))
                            }.isSuccess
                            if (success) {
                                error = null
                                copied++
                            } else error = strings.commonFailedTryAgain
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("group-copy"),
                    ) {
                        ChatGlyph(if (copied > 0) 0xe02f else 0xe01e, size = 18, color = LocalContentColor.current)
                        Spacer(Modifier.width(6.dp))
                        Text(when {
                            copied > 0 -> strings.commonCopied
                            group.kind == "qq" -> strings.botsCopyGroupNumber
                            else -> strings.commonCopy
                        })
                    }
                }
                group.url?.let { url ->
                    Button(
                        onClick = {
                            if (!context.openCommunityUrl(url)) error = strings.botsLinkOpenFailed(Uri.parse(url).host ?: strings.botsLink)
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("group-open"),
                    ) {
                        ChatGlyph(0xe00a, size = 18, color = LocalContentColor.current)
                        Spacer(Modifier.width(6.dp))
                        Text(strings.commonOpen)
                    }
                }
            }
        }
    }
}
