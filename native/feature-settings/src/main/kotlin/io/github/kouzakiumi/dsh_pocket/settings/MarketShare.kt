package io.github.kouzakiumi.dsh_pocket.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.settings.share.*
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.*

private const val PROJECT = "https://github.com/KouzakiUmi/dsh-pocket"

internal fun marketShareLink(entry: MarketEntry, code: String): String? {
    if (entry.listed) return "$ORIGIN/p/" + Uri.encode(entry.name)
    return "$ORIGIN/share/#p=$code".takeIf { it.length <= 1800 }
}

private fun marketCaption(s: L10n, entry: MarketEntry, link: String?): String {
    val page = link?.takeIf { entry.listed } ?: entry.homepage ?:
        if (entry.target.spec.startsWith("git+")) null else "https://www.npmjs.com/package/" + entry.name
    return listOfNotNull(
        s.viewSharePluginTitle(entry.title.limit(80)),
        entry.summary.limit(200).takeIf(String::isNotBlank),
        s.viewShareInstallCommand(if (entry.listed) entry.target.spec else entry.name),
        page, s.viewSharePhoneInstall(PROJECT),
    ).joinToString("\n")
}

/** The page layout of Flutter's ShareCard, 390 logical pixels exported at 3x. */
internal fun marketImage(entry: MarketEntry, link: String?, s: L10n, colors: ColorScheme): Bitmap {
    val qr = runCatching { shareQrMatrix(link ?: PROJECT) }.getOrNull()?.takeIf { 72f / (it.width + 4) >= 1.5f }
    val ink = colors.onSurface.toArgb()
    val muted = colors.onSurfaceVariant.toArgb()
    fun lines(
        value: String, size: Int, width: Int, max: Int = 1, color: Int = ink, face: Typeface = Typeface.DEFAULT,
    ): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size * 3f
            typeface = face
            this.color = color
        }
        return StaticLayout.Builder.obtain(value, 0, value.length, paint, width * 3)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(max).setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(0f, if (max > 2) 1.35f else 1f).setIncludePad(false).build()
    }
    val summary = lines(entry.summary.limit(3000), 14, 342, 8)
    val name = lines(entry.name, 13, 318, 2, ink, Typeface.MONOSPACE)
    val codeTop = 182 + if (entry.summary.isBlank()) 0 else 16 + summary.height / 3
    val divider = codeTop + 48 + name.height / 3
    val result = Bitmap.createBitmap(1170, (divider + if (qr == null) 92 else 116) * 3, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(result)
    canvas.drawColor(colors.surface.toArgb())
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    fun draw(text: StaticLayout, x: Int, y: Int) {
        canvas.save()
        canvas.translate(3f * x, 3f * y)
        text.draw(canvas)
        canvas.restore()
    }
    fill.color = colors.primaryContainer.toArgb()
    canvas.drawRoundRect(72f, 96f, 264f, 288f, 48f, 48f, fill)
    val initial = entry.title.limit(1).ifBlank { entry.name.take(1) }
    draw(lines(initial, 27, 40, 1, colors.onPrimaryContainer.toArgb(), Typeface.DEFAULT_BOLD), 44, 47)
    draw(lines(entry.title.limit(160), 19, 260, 2, ink, Typeface.DEFAULT_BOLD), 104, 31)
    draw(lines((entry.author ?: entry.name).limit(160), 12, 260, color = muted), 104, 80)
    val date = Instant.ofEpochSecond(entry.target.published).atZone(ZoneId.systemDefault()).toLocalDate()
    val facts = listOfNotNull(
        entry.stars?.let { it.toString() to s.viewShareStars },
        entry.version to s.commonVersion, date.toString().replace('-', '.') to s.commonUpdate,
    )
    val width = 342 / facts.size
    for ((i, fact) in facts.withIndex()) {
        draw(lines(fact.first, 16, width - 6, face = Typeface.DEFAULT_BOLD), 24 + i * width, 116)
        draw(lines(fact.second, 12, width - 6, color = muted), 24 + i * width, 142)
    }
    if (entry.summary.isNotBlank()) draw(summary, 24, 178)
    fill.color = colors.surfaceContainerHigh.toArgb()
    canvas.drawRoundRect(72f, codeTop * 3f, 1098f, (divider - 28) * 3f, 28f, 28f, fill)
    draw(name, 36, codeTop + 10)
    fill.color = colors.outlineVariant.toArgb()
    canvas.drawRect(72f, 3f * divider, 1098f, 3f * divider + 2f, fill)
    val y = divider + if (qr == null) 24 else 34
    draw(lines("DSH Pocket", 17, 240, face = Typeface.DEFAULT_BOLD), 24, y)
    draw(lines(if (qr == null) s.viewShareBrandLineNoQr else s.viewShareBrandLine, 12, 245, color = muted), 24, y + 26)
    if (qr != null) {
        val top = (divider + 20) * 3f
        fill.color = android.graphics.Color.WHITE
        canvas.drawRect(882f, top, 1098f, top + 216f, fill)
        val cell = 216 / (qr.width + 4)
        val pad = (216 - cell * qr.width) / 2
        fill.color = android.graphics.Color.BLACK
        for (row in 0 until qr.height) for (col in 0 until qr.width) if (qr[col, row]) {
            val x0 = 882f + pad + col * cell
            val y0 = top + pad + row * cell
            canvas.drawRect(x0, y0, x0 + cell, y0 + cell, fill)
        }
    }
    return result
}

private enum class MarketShareMode { Options, Qr, Image }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarketShareSheet(s: L10n, entry: MarketEntry, code: String, dismiss: () -> Unit) {
    val context = LocalContext.current
    val jobs = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var mode by remember { mutableStateOf(MarketShareMode.Options) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var image by remember { mutableStateOf<Bitmap?>(null) }
    val link = remember(entry, code) { marketShareLink(entry, code) }
    fun perform(failure: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        notice = null
        jobs.launch {
            try { action() } catch (e: Exception) {
                if (e is CancellationException) throw e
                notice = failure
            } finally { busy = false }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) perform(s.commonSaveFailedRetry) {
            val bitmap = checkNotNull(image)
            withContext(Dispatchers.IO) {
                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            notice = s.commonSaved
        }
    }
    val filename = entry.name.replace('/', '-').limit(60) + ".png"
    fun back() {
        if (busy) return
        notice = null
        if (mode == MarketShareMode.Options) dismiss() else mode = MarketShareMode.Options
    }
    DshBottomSheet({ if (!busy) dismiss() }, title = entry.title, subtitle = entry.name) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            when (mode) {
                MarketShareMode.Options -> {
                    DshSettingsRow(s.pluginsSource, subtitle = entry.target.spec)
                    DshSettingsRow(s.commonVersion, value = entry.version)
                    if (link == null) Text(s.pluginsTooLargeShareFile)
                    DshSettingsRow(s.commonCopyLink, enabled = !busy && link != null, onClick = {
                        perform(s.commonFailedTryAgain) {
                            copyLink(context, checkNotNull(link))
                            notice = s.commonCopied
                        }
                    })
                    DshSettingsRow(s.pluginsQrCode, enabled = !busy && link != null, modifier = Modifier.testTag("share-code-qr"),
                        onClick = { notice = null; mode = MarketShareMode.Qr })
                    DshSettingsRow(s.viewShareAsImage, enabled = !busy, modifier = Modifier.testTag("share-code-image"),
                        onClick = { perform(s.viewShareImageFailed) {
                            image = withContext(Dispatchers.Default) { marketImage(entry, link, s, colors) }
                            mode = MarketShareMode.Image
                        } })
                    DshSettingsRow(s.commonShare, enabled = !busy, onClick = {
                        perform(s.pluginsShareSheetOpenFailed) {
                            if (link == null) sharePluginFile(context, s, entry.title, code) { jobs.isActive }
                            else shareText(context, s, "「" + entry.title.limit(80) + "」· " + s.pluginsPluginShareTitle + "\n$link")
                        }
                    })
                }
                MarketShareMode.Qr -> ShareQr(checkNotNull(link), s.pluginsShareQrCode, s)
                MarketShareMode.Image -> image?.let { bitmap ->
                    Image(bitmap.asImageBitmap(), s.viewShareImagePreview,
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp).aspectRatio(bitmap.width.toFloat() / bitmap.height))
                    DshSettingsRow(s.viewShareSaveImage, enabled = !busy, onClick = {
                        perform(s.commonSaveFailedRetry) { save.launch(filename) }
                    })
                    DshSettingsRow(s.commonShare, enabled = !busy, onClick = { perform(s.pluginsShareSheetOpenFailed) {
                        val bytes = withContext(Dispatchers.Default) {
                            val output = ByteArrayOutputStream()
                            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                            output.toByteArray()
                        }
                        sharePluginImage(context, s, entry.title, marketCaption(s, entry, link), bytes) { jobs.isActive }
                    } })
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            notice?.let { Text(it) }
            if (mode != MarketShareMode.Options) TextButton(onClick = ::back, enabled = !busy) { Text(s.commonBack) }
        }
    }
}
