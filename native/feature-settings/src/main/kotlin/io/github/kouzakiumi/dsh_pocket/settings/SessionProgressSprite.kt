package io.github.kouzakiumi.dsh_pocket.settings

import android.animation.ValueAnimator
import android.content.res.AssetManager
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** workStepOf / WhaleTail: the task chooses the pose independently of token throughput. */
internal fun DockActivity.spriteLevel(s: L10n): Int = when (title) {
    s.activityVerbRead, s.activityVerbImage, s.activityVerbSearch, s.activityVerbFind,
    s.activityVerbWebView, s.activityVerbWebSearch -> 3
    s.activityWriting, s.activityVerbRun, s.activityVerbWrite, s.activityVerbEdit, s.activityVerbSubagent -> 4
    s.activityToolCall -> when (detail.substringBefore("  ")) {
        "team_task_create", "team_task_update" -> 2
        else -> 4
    }
    else -> 2
}

internal class ProgressSpriteSheet(
    val image: ImageBitmap, val frameSize: IntSize, val columns: Int, val frames: Int, val frameMs: Int,
) {
    fun origin(frame: Int) = IntOffset(frame % columns * frameSize.width, frame / columns * frameSize.height)
}

/** Load a pose only when first shown. Keep the original four sheets shared across chats. */
internal object ProgressSprites {
    private val cache = mutableMapOf<Int, ProgressSpriteSheet>()

    @Synchronized
    fun load(assets: AssetManager, level: Int): ProgressSpriteSheet = cache.getOrPut(level) {
        val manifest = assets.open("pocket/activity.json").bufferedReader().use { JSONObject(it.readText()) }
        val levels = manifest.getJSONArray("levels")
        val spec = (0 until levels.length()).map { levels.getJSONObject(it) }.single { it.getInt("level") == level }
        val width = manifest.getInt("frameWidth")
        val height = manifest.getInt("frameHeight")
        val columns = manifest.getInt("columns")
        val frames = spec.getInt("frames")
        val frameMs = spec.getInt("frameMs")
        require(width > 0 && height > 0 && columns > 0 && frames > 0 && (frames == 1 || frameMs > 0))
        val image = assets.open("pocket/" + spec.getString("image")).use {
            checkNotNull(BitmapFactory.decodeStream(it)).asImageBitmap()
        }
        require(width * minOf(columns, frames) <= image.width && height * ((frames - 1) / columns + 1) <= image.height)
        ProgressSpriteSheet(image, IntSize(width, height), columns, frames, frameMs)
    }
}

@Composable
internal fun ProgressActivitySprite(activity: DockActivity, s: L10n, reducedMotion: Boolean, speed: Int = 1) {
    val context = LocalContext.current.applicationContext
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val moving = !reducedMotion && ValueAnimator.areAnimatorsEnabled()
    val pose = if (moving) activity.spriteLevel(s) else 1
    val sheet by produceState<ProgressSpriteSheet?>(null, context, pose) {
        value = withContext(Dispatchers.IO) {
            runCatching { ProgressSprites.load(context.assets, pose) }.getOrNull()
        }
    }
    val slow = activity.title == s.commonWaitingApproval || activity.title == s.commonWaitingAnswer ||
        activity.title == s.commonStopping
    val rate = when {
        slow -> 0.6f
        pose == 4 && speed >= 4 -> 1.15f
        else -> 1f
    }
    Crossfade(sheet, Modifier.size(35.dp, 28.dp), animationSpec = tween(if (moving) 160 else 0),
        label = "Umi") { visible ->
        if (visible != null) SpriteFrame(visible, resumed && moving, rate)
    }
}

@Composable
private fun SpriteFrame(sheet: ProgressSpriteSheet, moving: Boolean, rate: Float) {
    var phase by remember(sheet) { mutableFloatStateOf(0f) }
    LaunchedEffect(sheet, moving, rate) {
        if (!moving || sheet.frames == 1) return@LaunchedEffect
        var last = SystemClock.uptimeMillis()
        while (true) {
            delay(32L)
            val now = SystemClock.uptimeMillis()
            phase = (phase + (now - last) * rate / sheet.frameMs) % sheet.frames
            last = now
        }
    }
    // Only this small layer redraws. Add neighbouring frames at complementary weights so
    // transparent edges retain their original ink and no colour tint reaches Umi's face.
    Canvas(Modifier.size(35.dp, 28.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val frame = phase.toInt()
        val blend = phase - frame
        val target = IntSize(size.width.roundToInt(), size.height.roundToInt())
        drawImage(sheet.image, sheet.origin(frame), sheet.frameSize, IntOffset.Zero, target,
            alpha = 1f - blend, filterQuality = FilterQuality.Medium)
        if (blend > 0f) drawImage(sheet.image, sheet.origin((frame + 1) % sheet.frames), sheet.frameSize,
            IntOffset.Zero, target, alpha = blend, blendMode = BlendMode.Plus, filterQuality = FilterQuality.Medium)
    }
}
