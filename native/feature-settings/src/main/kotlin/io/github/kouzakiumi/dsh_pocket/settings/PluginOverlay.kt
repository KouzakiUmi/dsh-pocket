package io.github.kouzakiumi.dsh_pocket.settings

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.view.MotionEvent
import android.webkit.WebView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.LocalHostUiConfig
import io.github.kouzakiumi.dsh_pocket.chat.LocalHostUiReady
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

private const val OVERLAY_PREFS = "plugins.seats.overlays"
private val overlayEdit = Mutex()
private val overlayRevision = mutableLongStateOf(0L)

private fun overlayPreferences(raw: String?): JsonObject =
    runCatching { raw?.let { Json.parseToJsonElement(it) as? JsonObject } }.getOrNull() ?: JsonObject(emptyMap())

internal fun overlaySettings(raw: String?, owner: String): Map<String, Boolean> =
    overlayPreferences(raw).nested(owner).mapNotNull { (pkg, flag) -> flag.presetFlag()?.let { pkg to it } }.toMap()

internal fun updatedOverlays(raw: String?, owner: String, pkg: String, enabled: Boolean): String {
    val all = overlayPreferences(raw)
    val here = JsonObject(all.nested(owner) + (pkg to JsonPrimitive(enabled)))
    return JsonObject(all + (owner to here)).toString()
}

internal suspend fun saveOverlay(
    prefs: FlutterSharedPrefsStore, owner: String, pkg: String, enabled: Boolean, live: () -> Boolean,
) = overlayEdit.withLock {
    withContext(Dispatchers.IO) {
        val raw = updatedOverlays(prefs.string(OVERLAY_PREFS), owner, pkg, enabled)
        check(live() && prefs.putString(OVERLAY_PREFS, raw))
    }
    overlayRevision.longValue++
    Unit
}

@Composable
internal fun localOverlays(owner: String): Map<String, Boolean>? {
    val context = LocalContext.current
    val revision = overlayRevision.longValue
    var settings by remember(owner) { mutableStateOf<Map<String, Boolean>?>(null) }
    LaunchedEffect(owner, revision) {
        settings = try {
            withContext(Dispatchers.IO) {
                overlaySettings(FlutterSharedPrefsStore(context).string(OVERLAY_PREFS), owner)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) { emptyMap() }
    }
    return settings
}

internal fun PluginSeats.overlayEnabled(pkg: String, saved: Map<String, Boolean>, restored: Boolean) =
    when (this[OVERLAY, pkg]) {
        "island" -> true
        null -> restored && saved[pkg] == true
        else -> false
    }

/** The web runtime reports CSS pixel boxes [left, top, width, height] for this document. */
internal fun JsonObject.overlayRects(): List<Rect>? {
    val raw = this["rects"] as? JsonArray ?: return null
    if (raw.size > 16) return null
    return buildList {
        for (item in raw) {
            if (item !is JsonArray || item.size != 4) return null
            val (x, y, w, h) = item.map {
                val n = (it as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
                if (!n.isFinite()) return null
                n.coerceIn(-100_000.0, 100_000.0).toFloat()
            }
            if (w > 0 && h > 0) add(Rect(x, y, x + w, y + h))
        }
    }
}

/** Decline DOWN before Chromium sees it. AndroidView's pointer interop then leaves the gesture to
 * the chat below. A document that hasn't reported any regions never receives chat taps. */
internal class PluginOverlayView(context: Context) : WebView(context) {
    var regions = emptyList<Rect>()
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            val scale = resources.displayMetrics.density
            val x = event.getX(event.actionIndex) / scale
            val y = event.getY(event.actionIndex) / scale
            if (regions.none { x >= it.left && x < it.right && y >= it.top && y < it.bottom }) return false
        }
        return super.dispatchTouchEvent(event)
    }
}

// The original island budget gives pages and panels priority over overlays.
internal val foregroundPluginViews = mutableStateMapOf<Any, Unit>()
internal fun pluginViewLimit(lowRam: Boolean, bytes: Long) = when {
    lowRam || bytes < 5_905_580_032L -> 1 // 5.5 GiB
    bytes < 10_200_547_328L -> 2 // 9.5 GiB
    else -> 3
}

@Suppress("DEPRECATION")
@Composable
private fun overlayCapacity(): Int {
    val app = LocalContext.current.applicationContext
    val limit = remember(app) {
        val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memory = ActivityManager.MemoryInfo()
        manager?.getMemoryInfo(memory)
        pluginViewLimit(manager?.isLowRamDevice != false, memory.totalMem)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var active by remember(lifecycle) { mutableStateOf(false) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            active = true
            try { awaitCancellation() } finally { active = false }
        }
    }
    DisposableEffect(app) {
        val watcher = object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            override fun onLowMemory() { active = false }
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) active = false
            }
        }
        app.registerComponentCallbacks(watcher)
        onDispose { app.unregisterComponentCallbacks(watcher) }
    }
    return if (active) (limit - foregroundPluginViews.size).coerceAtLeast(0) else 0
}

/** Mounted only on the chat surface, under native drawers and outside approval/question prompts. */
@Composable
fun PluginOverlayLayer() {
    val extensions = LocalConversationExtensions.current ?: return
    val views = PluginWebHost.views ?: return
    val runtime = extensions.runtime
    val owner = runtime.scope.preferenceHost ?: return
    val ui = LocalHostUiConfig.current
    if (ui.host != owner || !runtime.host.live() || extensions.overlays.isEmpty() ||
        runtime.prompt != null || runtime.openPanel != null) return
    val seats = ui.pluginSeats(owner)
    val saved = localOverlays(owner) ?: return
    val restored = LocalHostUiReady.current
    val enabled = extensions.overlays.filter { seats.overlayEnabled(it.pkg, saved, restored) }
    if (enabled.isEmpty()) return
    val capacity = overlayCapacity()
    val failed = remember(extensions, enabled) { mutableStateMapOf<PluginIsland, Unit>() }
    for (spec in enabled.filterNot { it in failed }.take(capacity)) key(runtime, spec) {
        Box(Modifier.fillMaxSize().testTag("plugin-overlay|" + spec.pkg + "|" + spec.cell)) {
            PluginWebFrame(runtime.web, views, null, null, runtime.scope.local, runtime.strings,
                runtime.host::live, island = spec, onIslandFailure = { failed[spec] = Unit })
        }
    }
}
