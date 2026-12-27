package io.github.kouzakiumi.dsh_pocket.settings

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WallpaperMediaTest {
    @Test fun importedLaunchSizeRoundsUpSmallFilesAndShowsOneDecimalBelowTenMegabytes() {
        assertEquals("1 KB", launchMediaSize(1))
        assertEquals("2 KB", launchMediaSize(1025))
        assertEquals("1.5 MB", launchMediaSize(1536L * 1024))
        assertEquals("11 MB", launchMediaSize(10752L * 1024))
    }

    @get:Rule val folder = TemporaryFolder()

    @Test fun legacyRecordsPreserveModeAndUseTheSameCropInBothOrientations() {
        val dir = folder.newFolder("wallpaper").canonicalFile
        val file = File(dir, "custom-1.png").apply { writeBytes(byteArrayOf(1)) }
        val old = buildJsonObject {
            put("path", file.path)
            put("width", 800)
            put("height", 400)
            put("on", false)
            put("alignX", 4)
            put("volume", 2)
        }
        val item = decodeWallpaper(dir, MediaSlot.Wallpaper, old.toString())
        assertFalse(item.on)
        assertEquals(1f, item.volume, 0f)
        assertEquals(WallpaperFrame(4f, 1f, -150f, 0f), item.frame(100f, 200f))
        assertEquals(WallpaperFrame(1f, 1f, 0f, 0f), item.frame(200f, 100f))
        assertEquals(item, decodeWallpaper(dir, item.slot, item.encode()))
        val centered = item.copy(slot = MediaSlot.Launch, center = true, zoom = 2f)
        assertEquals(WallpaperFrame(1f, .25f, 0f, 0f), centered.frame(100f, 200f))
        assertEquals(JsonPrimitive("image"), Json.parseToJsonElement(centered.encode()).jsonObject["kind"])
    }

    @Test fun importsUseFileHeadersAndSavedPathsStayInTheirOwnFolder() {
        val dir = folder.newFolder("launch").canonicalFile
        val other = folder.newFile("private.png")
        assertTrue(runCatching { ownedMediaFile(dir, other.path) }.isFailure)
        assertTrue(runCatching { ownedMediaFile(dir, "https://example.org/photo.jpg") }.isFailure)
        assertNull(wallpaperFormat("<svg/>".toByteArray()))
        assertEquals("gif", wallpaperFormat("GIF89a".toByteArray()))
        assertEquals("mp4", wallpaperFormat("0000ftypisom".toByteArray()))
    }

    @Test fun livePlayingWallpaperUsesToneWithoutExtraGuardVeil() {
        assertEquals(0.58f, wallpaperVeilAlpha(dark = false, tone = 0f, guard = true, livePlay = false), 0.001f)
        assertEquals(0.54f, wallpaperVeilAlpha(dark = true, tone = 0f, guard = true, livePlay = false), 0.001f)
        assertEquals(0.0f, wallpaperVeilAlpha(dark = false, tone = 0f, guard = true, livePlay = true), 0.001f)
        assertEquals(0.25f, wallpaperVeilAlpha(dark = true, tone = 0.25f, guard = true, livePlay = true), 0.001f)
        assertEquals(0.30f, wallpaperVeilAlpha(dark = false, tone = 0.30f, guard = false, livePlay = false), 0.001f)
    }
}
