package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

private fun echoDate(time: Long) = SimpleDateFormat("yyyy.MM.dd", Locale.ROOT).format(Date(time))

@Composable
internal fun BoardingPass(s: L10n, data: AboutKeepsakes, version: String, open: () -> Unit, close: () -> Unit) {
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val quiet = DshThemeTokens.colors.textTertiary
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(horizontal = 22.dp, vertical = 24.dp).widthIn(max = 368.dp)
            .fillMaxWidth().testTag("easter-egg-ticket-dialog"), shape = DshShapeTokens.radiusXl) {
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                SonarHeader(s.easterEggTicketEyebrow, checkNotNull(data.callsign))
                Text(s.easterEggTicketTitle, Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp)
                    .semantics { heading() }.testTag("easter-egg-ticket-title"), style = type.titleLarge,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text(s.easterEggTicketBody, Modifier.padding(start = 24.dp, end = 24.dp, top = 10.dp),
                    style = type.bodyMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                Text("— $POCKET_AUTHOR · DSH Pocket", Modifier.padding(top = 12.dp, bottom = 14.dp),
                    style = type.labelMedium, color = quiet)
                val dark = colors.surface.luminance() < .5f
                Canvas(Modifier.fillMaxWidth().height(20.dp).clipToBounds()) {
                    val notch = Color.Black.copy(alpha = if (dark) .52f else .24f)
                    drawCircle(notch, 8.dp.toPx(), Offset(0f, center.y))
                    drawCircle(notch, 8.dp.toPx(), Offset(size.width, center.y))
                    var x = 18.dp.toPx()
                    val limit = size.width - x
                    while (x < limit) {
                        drawLine(colors.outlineVariant.copy(alpha = .65f), Offset(x, center.y),
                            Offset(minOf(limit, x + 4.5.dp.toPx()), center.y), 1.1.dp.toPx(), StrokeCap.Round)
                        x += 9.5.dp.toPx()
                    }
                }
                Row(Modifier.padding(start = 20.dp, top = 10.dp, end = 20.dp, bottom = 18.dp)) {
                    for ((label, value) in listOf(
                        s.easterEggTicketFirstEcho to echoDate(checkNotNull(data.unlocked)),
                        s.easterEggTicketHull to version, s.easterEggTicketBadges to data.count,
                    )) Column(Modifier.weight(1f).padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label, color = quiet, style = type.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(value, Modifier.padding(top = 3.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = type.labelLarge, fontWeight = FontWeight.Bold,
                            color = if (label == s.easterEggTicketBadges) colors.primary else colors.onSurface)
                    }
                }
                Button(open, Modifier.fillMaxWidth().padding(horizontal = 24.dp).testTag("easter-egg-open-cabinet")) {
                    ChatGlyph(0xe0d9, size = 18, color = colors.onPrimary)
                    Text(s.easterEggOpenCabinet, Modifier.padding(start = 8.dp), textAlign = TextAlign.Center)
                }
                TextButton(close, Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 6.dp, bottom = 16.dp)
                    .testTag("easter-egg-keep-ticket")) { Text(s.easterEggKeepTicket, color = quiet) }
            }
        }
    }
}

private val motes = listOf(
    Triple(.16f, .36f, 1.6f), Triple(.27f, .74f, 1.3f), Triple(.76f, .34f, 1.8f),
    Triple(.85f, .68f, 1.4f), Triple(.64f, .80f, 1.2f), Triple(.35f, .28f, 1.2f),
)

@Composable
private fun SonarHeader(eyebrow: String, code: String) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(1400, easing = CubicBezierEasing(.215f, .61f, .355f, 1f))) }
    Box(Modifier.fillMaxWidth().height(168.dp).clipToBounds()) {
        Canvas(Modifier.matchParentSize()) {
            val wave = progress.value * 1.35f % 1f
            val origin = Offset(center.x, size.height * .58f)
            val maxRadius = size.width * .48f
            val base = if (dark) Color(0xff7dd3fc) else Color(0xff2563eb)
            drawRect(Brush.linearGradient(if (dark) listOf(Color(0xff0a1d37), Color(0xff102a4c), Color(0xff191d3a))
                else listOf(Color(0xffe3f0ff), Color(0xffedf4ff), Color(0xfff3eeff))))
            drawCircle(Brush.radialGradient(if (dark) listOf(Color(0x5238bdf8), Color(0x28a78bfa), Color(0x00102a4c))
                else listOf(Color(0x403b82f6), Color(0x248b5cf6), Color(0x00edf4ff)), origin, maxRadius * .78f),
                maxRadius * .78f, origin)
            repeat(3) {
                val phase = (wave + it / 3f) % 1f
                val start = 26.dp.toPx()
                drawCircle(base.copy(alpha = (1f - phase) * if (dark) .30f else .22f),
                    start + (maxRadius - start) * phase, origin, style = Stroke(1.1.dp.toPx()))
            }
            for (direction in listOf(Offset(1f, 0f), Offset(-1f, 0f), Offset(0f, 1f), Offset(0f, -1f))) {
                drawLine(base.copy(alpha = if (dark) .34f else .26f), origin + direction * 40.dp.toPx(),
                    origin + direction * 48.dp.toPx(), 1.2.dp.toPx(), StrokeCap.Round)
            }
            motes.forEachIndexed { i, (x, y, r) ->
                val alpha = (.45f + .55f * sin(wave * 2 * PI + i * 1.3).toFloat()).coerceAtLeast(0f)
                drawCircle((if (dark) Color(0xffbae6fd) else Color(0xff3b82f6)).copy(alpha = alpha * if (dark) .55f else .36f),
                    r.dp.toPx(), Offset(size.width * x, size.height * y))
            }
            drawLine(base.copy(alpha = if (dark) .16f else .12f), Offset(0f, size.height), Offset(size.width, size.height))
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(eyebrow, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (dark) Color(0xff93b4e2) else Color(0xff426799),
                    fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelSmall)
                Text("#$code", Modifier.padding(start = 8.dp).testTag("easter-egg-callsign"),
                    color = if (dark) Color(0xffe2eeff) else Color(0xff17345c),
                    fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                AsyncImage("file:///android_asset/pocket/umi.png", "DSH Pocket", Modifier.offset(y = (-2.6).dp).size(52.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KeepsakeCabinet(s: L10n, data: AboutKeepsakes, reopen: () -> Unit, close: () -> Unit) {
    DshBottomSheet(close, Modifier.testTag("easter-egg-cabinet-sheet")) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.easterEggCabinetTitle, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Text(data.count, Modifier.padding(horizontal = 8.dp), fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            }
            Text(s.easterEggCabinetSubtitle, Modifier.padding(top = 6.dp, bottom = 14.dp),
                style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.textTertiary)
            for (badge in KeepsakeBadge.entries) {
                if (badge.ordinal > 0) Spacer(Modifier.height(10.dp))
                val info = when (badge) {
                    KeepsakeBadge.Stargazer -> BadgeDetail(0xe058, 2, s.stargazerBadgeTitle,
                        data.starLogin?.let { s.stargazerBadgeDesc(it) } ?: s.stargazerBadgeHint, s.stargazerBadgeHint)
                    KeepsakeBadge.Knocker -> BadgeDetail(0xe09e, 2, s.easterEggBadgeKnockerTitle,
                        s.easterEggBadgeKnockerDesc, s.easterEggBadgeKnockerDesc)
                    KeepsakeBadge.Night -> BadgeDetail(0xe018, 5, s.easterEggBadgeNightTitle,
                        s.easterEggBadgeNightDesc, s.easterEggBadgeNightHint)
                    KeepsakeBadge.Voyager -> BadgeDetail(0xe07c, 0, s.easterEggBadgeVoyagerTitle,
                        s.easterEggBadgeVoyagerDesc, s.easterEggBadgeVoyagerHint)
                }
                KeepsakeCard(badge, data.badges[badge], info, s.easterEggBadgeUnlit)
            }
            TextButton(reopen, Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 16.dp)
                .testTag("easter-egg-reopen-ticket")) {
                ChatGlyph(0xe0d2, size = 18, color = MaterialTheme.colorScheme.primary)
                Text(s.easterEggViewTicket, Modifier.padding(start = 8.dp))
            }
        }
    }
}

private class BadgeDetail(val icon: Int, val slot: Int, val title: String, val description: String, val hint: String)

@Composable
private fun KeepsakeCard(id: KeepsakeBadge, timestamp: Long?, info: BadgeDetail, unlit: String) {
    val lit = timestamp != null
    val scheme = MaterialTheme.colorScheme
    val colors = DshThemeTokens.colors
    val dark = scheme.surface.luminance() < .5f
    val bg = if (lit) colors.identity[info.slot] else scheme.surfaceContainerHighest.copy(alpha = .55f)
    val fg = when {
        !lit -> colors.textTertiary
        id == KeepsakeBadge.Stargazer -> if (dark) Color(0xff93c5fd) else Color(0xff1d4ed8)
        else -> colors.onIdentity[info.slot]
    }
    Surface(Modifier.fillMaxWidth().testTag("easter-egg-badge-" + id.wire),
        shape = DshShapeTokens.radiusLg,
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = if (lit) .45f else .30f)),
        color = if (lit) scheme.surfaceContainerLow.copy(alpha = if (dark) .72f else .88f)
            else scheme.surfaceContainerLowest.copy(alpha = if (dark) .36f else .55f)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.matchParentSize()) {
                    val radius = size.minDimension / 2f
                    drawCircle(bg, radius - 1.dp.toPx())
                    if (lit) {
                        drawCircle(fg.copy(alpha = .32f), radius - 1.dp.toPx(), style = Stroke(1.2.dp.toPx()))
                        drawCircle(fg.copy(alpha = .16f), radius - 4.5.dp.toPx(), style = Stroke(.8.dp.toPx()))
                    } else {
                        val inset = 1.5.dp.toPx()
                        repeat(12) {
                            drawArc(fg.copy(alpha = .32f), it * 30f, 15.6f, false, Offset(inset, inset),
                                androidx.compose.ui.geometry.Size(size.width - 2 * inset, size.height - 2 * inset),
                                style = Stroke(1.1.dp.toPx(), cap = StrokeCap.Round))
                        }
                    }
                }
                ChatGlyph(info.icon, size = 21, color = if (lit) fg else fg.copy(alpha = .55f))
            }
            Column(Modifier.padding(start = 14.dp).weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(info.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold, color = if (lit) scheme.onSurface else scheme.onSurfaceVariant)
                    Text(timestamp?.let(::echoDate) ?: unlit, Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.labelSmall, color = fg)
                }
                Text(if (lit) info.description else info.hint, Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = if (lit) scheme.onSurfaceVariant else colors.textTertiary)
            }
        }
    }
}
