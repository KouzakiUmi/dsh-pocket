package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal val botColors = listOf("red", "orange", "yellow", "green", "cyan", "blue", "violet", "magenta", "gray", "deepseek")

private val inks = mapOf(
    "deepseek" to (Color(0xFF4D6BFE) to Color(0xFF6A84FF)),
    "charcoal" to (Color(0xFF141416) to Color(0xFFF1F2F4)),
    "graphite" to (Color(0xFF2D2D2D) to Color(0xFFD6D6DA)),
    "rose" to (Color(0xFFEC2F6B) to Color(0xFFFF5A7A)),
    "sky" to (Color(0xFF0AA8D6) to Color(0xFF2EE6E0)),
    "tangerine" to (Color(0xFFFF6900) to Color(0xFFFF8A2E)),
    "cobalt" to (Color(0xFF082DFF) to Color(0xFF5C78FF)),
    "black" to (Color(0xFF000000) to Color(0xFFFFFFFF)),
    "brown" to (Color(0xFFA27952) to Color(0xFF855C36)),
    "red" to (Color(0xFFFF3E51) to Color(0xFFE02135)),
    "orange" to (Color(0xFFFF781C) to Color(0xFFFF6700)),
    "yellow" to (Color(0xFFFFAF38) to Color(0xFFFF9800)),
    "green" to (Color(0xFF00C972) to Color(0xFF009957)),
    "cyan" to (Color(0xFF1CC3B0) to Color(0xFF00A592)),
    "blue" to (Color(0xFF2A92FE) to Color(0xFF0E74E0)),
    "violet" to (Color(0xFFA97EFE) to Color(0xFF804EE0)),
    "magenta" to (Color(0xFFFF5EB1) to Color(0xFFE02A88)),
    "gray" to (Color(0xFF959595) to Color(0xFF777777)),
    "aurora" to (Color(0xFF00B8D4) to Color(0xFF2EE6E0)),
)
private val legacy = mapOf("kimi" to "charcoal", "zai" to "graphite", "minimax" to "rose",
    "stepfun" to "sky", "mimo" to "tangerine", "qwen" to "cobalt")
private val custom = Regex("#[0-9A-Fa-f]{6}")

private fun fnv(id: String) = id.fold(2166136261L.toInt()) { n, ch -> (n xor ch.code) * 16777619 }

internal fun botShape(id: String): BotShape {
    var hash = fnv(id)
    hash = (hash xor (hash ushr 16)) * 0x7feb352d
    hash = (hash xor (hash ushr 15)) * 0x846ca68b.toInt()
    return botShapes[Integer.remainderUnsigned(hash xor (hash ushr 16), botShapes.size)]
}

internal fun JsonObject.botInk(): String {
    textValue("color")?.let { color ->
        if (color in inks || custom.matches(color)) return color
        legacy[color]?.let { return it }
    }
    val t = fnv(textValue("id").orEmpty()) + 1831565813
    val n = (t xor (t ushr 15)) * (1 or t)
    val m = (n + ((n xor (n ushr 7)) * (61 or n))) xor n
    return botColors[(m xor (m ushr 14)) ushr 29]
}

@Composable
internal fun botColor(key: String): Color {
    if (custom.matches(key)) return Color(0xff000000L or key.drop(1).toLong(16))
    val pair = inks.getValue(key)
    return if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) pair.second else pair.first
}

internal fun decodeBotPhoto(image: String?): ByteArray? {
    if (image == null || !image.startsWith("data:") || image.length > 6 * 1024 * 1024) return null
    val comma = image.indexOf(',')
    if (comma < 0 || !image.substring(0, comma).endsWith(";base64")) return null
    return try { Base64.getDecoder().decode(image.substring(comma + 1)).takeIf { it.isNotEmpty() } }
    catch (_: IllegalArgumentException) { null }
}

/** This bounded cache belongs to one login and plugin boot. Never pass a host-provided URL to Coil. */
internal class BotPhotos {
    private val photos = LinkedHashMap<Pair<String, String>, ByteArray>(24, 0.75f, true)
    suspend fun get(client: BotClient, id: String, ref: String?, inline: String?): ByteArray? {
        if (!client.current()) return null
        if (ref == null) return withContext(Dispatchers.Default) { decodeBotPhoto(inline) }
        val key = id to ref
        photos[key]?.let { return it }
        val response = client.call("avatar", buildJsonObject { put("botId", id) }) as? JsonObject ?: return null
        if (response.textValue("ref")?.let { it != ref } == true) return null
        val bytes = withContext(Dispatchers.Default) { decodeBotPhoto(response.textValue("image")) } ?: return null
        if (!client.current()) return null
        photos[key] = bytes
        while (photos.size > 24 || photos.values.sumOf { it.size } > 8 * 1024 * 1024) photos.remove(photos.keys.first())
        return bytes
    }
}

internal val LocalBotPhotos = staticCompositionLocalOf<BotPhotos?> { null }

@Composable
internal fun BotFace(client: BotClient, row: JsonObject, size: Int = 40, working: Boolean = false, mascot: Boolean = true) {
    val id = row.textValue("id").orEmpty()
    val avatar = row["avatar"] as? JsonObject
    val ref = avatar?.textValue("imageRef")
    val inline = avatar?.textValue("image")
    val cache = LocalBotPhotos.current
    val color = botColor(row.botInk())
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        key(client, cache, id, ref, inline) {
            var bytes by remember { mutableStateOf<ByteArray?>(null) }
            var failed by remember { mutableStateOf(false) }
            var ready by remember { mutableStateOf(false) }
            if (cache != null && (ref != null || inline != null)) LaunchedEffect(Unit) {
                try { bytes = cache.get(client, id, ref, inline) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { /* An unavailable photo keeps the stable local face. */ }
            }
            if (!ready || failed) {
                if (mascot) BotMascot(id, color, working) else {
                    val name = row.textValue("name")?.trim().orEmpty().ifEmpty { "?" }
                    Box(Modifier.fillMaxSize().background(color.copy(alpha = 0.18f), CircleShape), Alignment.Center) {
                        Text(String(Character.toChars(name.codePointAt(0))).uppercase(), color = color, fontSize = (size * .42f).sp)
                    }
                }
            }
            if (bytes != null && !failed) AsyncImage(bytes, null, Modifier.fillMaxSize().clip(CircleShape),
                contentScale = ContentScale.Crop, onError = { failed = true }, onSuccess = { ready = true })
            if (working && (ready || !mascot)) Box(Modifier.align(Alignment.BottomEnd)
                .size((size * .28f).coerceIn(8f, 12f).dp).background(MaterialTheme.colorScheme.primary, CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.surface, CircleShape))
        }
    }
}

@Composable
private fun BotMascot(id: String, color: Color, working: Boolean) {
    val shape = remember(id) { botShape(id) }
    val path = remember(shape) { PathParser().parsePathString(shape.path).toPath() }
    val lift = if (working) rememberInfiniteTransition(label = "working").animateFloat(0f, 1f,
        infiniteRepeatable(tween(360, easing = LinearOutSlowInEasing), RepeatMode.Reverse), label = "hop") else null
    val brush = remember(color) { Brush.radialGradient(listOf(lerp(color, Color.White, .64f), color,
        lerp(color, Color.Black, .36f)), center = Offset(35f, 18f), radius = 83f) }
    val ink = if (color.luminance() < .18f) Color.White else Color(0xff161724)
    Canvas(Modifier.fillMaxSize().graphicsLayer { translationY = -(lift?.value ?: 0f) * size.height * .13f }) {
        scale(size.width / 100f, size.height / 100f, Offset.Zero) {
            drawPath(path, brush)
            for (side in listOf(-1f, 1f)) {
                val center = Offset(shape.x + 10f * shape.face * side, shape.y)
                drawLine(ink, center - Offset(0f, 3f), center + Offset(0f, 3f), 6f * shape.face, StrokeCap.Round)
            }
        }
    }
}

internal fun JsonObject.botRow(id: String?) = rows("bots").singleOrNull { id != null && it.textValue("id") == id }
internal fun JsonObject.orderedMembers(team: JsonObject) =
    ids("members").distinct().sortedByDescending { it == textValue("admin") }.mapNotNull { team.botRow(it) }

@Composable
internal fun RoomFace(client: BotClient, room: JsonObject, team: JsonObject, size: Int = 40) {
    val members = room.orderedMembers(team)
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        when (members.size) {
            0 -> ChatGlyph(0xe0c5, size = size / 2)
            1 -> BotFace(client, members.first(), size)
            else -> {
                Box(Modifier.align(Alignment.TopStart)) { BotFace(client, members[0], size * 3 / 5, mascot = false) }
                Box(Modifier.align(Alignment.BottomEnd).background(MaterialTheme.colorScheme.surface, CircleShape)
                    .padding(1.dp)) { BotFace(client, members[1], size * 3 / 5, mascot = false) }
            }
        }
    }
}

@Composable
internal fun BotSwatches(selected: String, pick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        botColors.chunked(5).forEach { group ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                group.forEach { color ->
                    Box(Modifier.size(40.dp).clip(CircleShape).testTag("color-$color")
                        .selectable(selected == color) { pick(color) }.semantics { contentDescription = color }
                        .border(2.dp, if (selected == color) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                        .padding(4.dp).background(botColor(color), CircleShape))
                }
            }
        }
    }
}
