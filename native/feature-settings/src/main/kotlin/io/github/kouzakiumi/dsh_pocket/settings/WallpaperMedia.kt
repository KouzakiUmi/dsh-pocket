package io.github.kouzakiumi.dsh_pocket.settings

import java.io.File
import kotlinx.serialization.json.*
import kotlin.math.max
import kotlin.math.min

internal const val CLIP_LIMIT = 30 * 1024 * 1024

internal enum class MediaSlot(val folder: String, val key: String, val pictureLimit: Int) {
    Wallpaper("wallpaper", "wallpaper_custom", 15 * 1024 * 1024),
    Launch("launch", "launch_custom", 8 * 1024 * 1024),
}

/** Shared fields in the two existing FlutterSharedPreferences JSON records. */
internal data class WallpaperMedia(
    val slot: MediaSlot,
    val file: File,
    val width: Int,
    val height: Int,
    val edge: Int? = null,
    val animated: Boolean = false,
    val poster: File? = null,
    val durationMs: Long? = null,
    val audio: Boolean = false,
    val on: Boolean = true,
    val play: Boolean = true,
    val zoom: Float = 1f,
    val alignX: Float = 0f,
    val alignY: Float = 0f,
    val center: Boolean = false,
    val backdrop: String = "auto",
    val sound: Boolean = true,
    val volume: Float = 0f,
    val blur: Float = .3f,
    val lighten: Float = .2f,
    val dim: Float = .2f,
    val guard: Boolean = true,
) {
    val launch get() = slot == MediaSlot.Launch
    val video get() = poster != null
    val files get() = listOfNotNull(file, poster)

    fun encode() = buildJsonObject {
        put("path", file.path)
        put("width", width)
        put("height", height)
        put("on", on)
        edge?.let { put("edge", it.toLong() and 0xffffffffL) }
        poster?.let { put("poster", it.path) }
        if (audio) put("audio", true)
        put("zoom", zoom)
        put("alignX", alignX)
        put("alignY", alignY)
        if (launch) {
            put("kind", when { video -> "video"; animated -> "animation"; else -> "image" })
            put("fit", if (center) "center" else "fill")
            put("backdrop", backdrop)
            put("bytes", file.length())
            durationMs?.let { put("durationMs", it) }
            put("sound", sound)
        } else {
            put("animated", animated)
            put("play", play)
            put("volume", volume)
            put("blur", blur)
            put("lighten", lighten)
            put("dim", dim)
            put("guard", guard)
        }
    }.toString()

    /** Scale a viewport-sized image or TextureView about its centre, then pan over the spare area. */
    fun frame(w: Float, h: Float): WallpaperFrame {
        if (w <= 0f || h <= 0f) return WallpaperFrame(1f, 1f, 0f, 0f)
        val ratio = if (center) min(w / width, h / height) else max(w / width, h / height) * zoom
        val dx = width * ratio - w
        val dy = height * ratio - h
        return WallpaperFrame(width * ratio / w, height * ratio / h,
            if (center || dx <= 0f || alignX == 0f) 0f else -.5f * dx * alignX,
            if (center || dy <= 0f || alignY == 0f) 0f else -.5f * dy * alignY)
    }
}

internal data class WallpaperFrame(val scaleX: Float, val scaleY: Float, val x: Float, val y: Float)

/** Reject foreign paths, escaped names and symlinks before either playback or cleanup. */
internal fun ownedMediaFile(directory: File, path: String): File {
    val input = File(path)
    require(input.isAbsolute && input.name !in listOf("", ".", ".."))
    val local = File(directory, input.name)
    require(input.parentFile?.canonicalFile == directory && local.canonicalFile == local && local.isFile)
    return local
}

internal fun decodeWallpaper(directory: File, slot: MediaSlot, raw: String): WallpaperMedia {
    val json = Json.parseToJsonElement(raw).jsonObject
    fun value(key: String) = json[key] as? JsonPrimitive
    fun fraction(name: String, default: Float, low: Float = 0f, high: Float = 1f) =
        value(name)?.floatOrNull?.takeIf { it.isFinite() }?.coerceIn(low, high) ?: default
    val launch = slot == MediaSlot.Launch
    val kind = value("kind")?.contentOrNull
    val file = ownedMediaFile(directory, requireNotNull(value("path")?.contentOrNull))
    val poster = value("poster")?.contentOrNull?.let { ownedMediaFile(directory, it) }
    if (launch) {
        require(kind in listOf("video", "animation", "image"))
        require((kind == "video") == (poster != null))
    }
    val width = requireNotNull(value("width")?.intOrNull)
    val height = requireNotNull(value("height")?.intOrNull)
    require(width in 1..16384 && height in 1..16384)
    require(file.length() in 1L..(if (poster == null) slot.pictureLimit else CLIP_LIMIT).toLong())
    return WallpaperMedia(
        slot, file, width, height, value("edge")?.longOrNull?.toInt(),
        animated = if (launch) kind == "animation" else value("animated")?.booleanOrNull == true,
        poster = poster, durationMs = value("durationMs")?.longOrNull,
        audio = value("audio")?.booleanOrNull == true,
        on = value("on")?.booleanOrNull != false,
        play = launch || value("play")?.booleanOrNull != false,
        zoom = fraction("zoom", 1f, 1f, 5f),
        alignX = fraction("alignX", 0f, -1f), alignY = fraction("alignY", 0f, -1f),
        center = launch && value("fit")?.content == "center",
        backdrop = value("backdrop")?.contentOrNull ?: "auto",
        sound = value("sound")?.booleanOrNull != false,
        volume = fraction("volume", 0f), blur = fraction("blur", .3f),
        lighten = fraction("lighten", .2f), dim = fraction("dim", .2f),
        guard = value("guard")?.booleanOrNull != false,
    )
}
