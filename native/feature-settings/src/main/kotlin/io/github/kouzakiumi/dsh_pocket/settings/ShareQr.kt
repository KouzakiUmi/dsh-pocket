package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonFailedTryAgain
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Community groups and market shares use the same encoder and integer-aligned modules. */
fun shareQrMatrix(data: String): BitMatrix = QRCodeWriter().encode(
    data, BarcodeFormat.QR_CODE, 1, 1, mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.MARGIN to 1,
    ),
)

@Composable
fun ShareQr(data: String, label: String, strings: L10n) = key(data) {
    val code by produceState<Result<BitMatrix>?>(null, data) {
        value = withContext(Dispatchers.Default) { runCatching { shareQrMatrix(data) } }
    }
    val matrix = code?.getOrNull()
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
