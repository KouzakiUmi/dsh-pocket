package io.github.kouzakiumi.dsh_pocket.shell

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.floor

internal fun communityQr(data: String): BitMatrix = QRCodeWriter().encode(
    data, BarcodeFormat.QR_CODE, 1, 1, mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.MARGIN to 1,
    ),
)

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
            group.qrData?.let { data ->
                val code by produceState<Result<BitMatrix>?>(null, data) {
                    value = withContext(Dispatchers.Default) { runCatching { communityQr(data) } }
                }
                val matrix = code?.getOrNull()
                val label = strings.botsQrCodeLabel(group.title)
                Box(
                    Modifier.background(Color.White, MaterialTheme.shapes.large).padding(12.dp).size(208.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (matrix != null) {
                        Canvas(Modifier.fillMaxSize().semantics { contentDescription = label }) {
                            val cell = floor(size.minDimension / matrix.width).coerceAtLeast(1f)
                            val origin = floor((size.minDimension - cell * matrix.width) / 2f)
                            for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
                                if (matrix[x, y]) drawRect(Color.Black, Offset(origin + x * cell, origin + y * cell), Size(cell, cell))
                            }
                        }
                    } else if (code?.isFailure == true) Text(strings.commonFailedTryAgain, color = Color.Black)
                    else CircularProgressIndicator()
                }
            }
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
