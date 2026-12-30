package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.github.kouzakiumi.dsh_pocket.core.design.DshAccent
import io.github.kouzakiumi.dsh_pocket.core.design.DshColors
import io.github.kouzakiumi.dsh_pocket.core.design.DshPalette
import io.github.kouzakiumi.dsh_pocket.core.design.ThemePack
import io.github.kouzakiumi.dsh_pocket.core.design.applyThemePackColors
import io.github.kouzakiumi.dsh_pocket.core.design.applyThemePackScheme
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
import kotlin.math.roundToInt

class WallpaperMediaTest {
    @Test fun staticWallpapersAndLaunchPicturesNeverEnterThePlaybackLifecycle() {
        for (slot in listOf(MediaSlot.Wallpaper, MediaSlot.Launch)) {
            val image = WallpaperMedia(slot, File("picture.png"), 200, 400)
            assertTrue(image.play)
            assertFalse(image.motionEnabled(false, false))
            val animation = image.copy(animated = true)
            val clip = image.copy(file = File("clip.mp4"), poster = image.file)
            for (moving in listOf(animation, clip)) {
                assertTrue(moving.motionEnabled(false, false))
                assertFalse(moving.motionEnabled(true, false))
                assertFalse(moving.motionEnabled(false, true))
                assertFalse(moving.copy(play = false).motionEnabled(false, false))
            }
        }
    }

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
        assertEquals(0.80f, wallpaperVeilAlpha(dark = true, tone = 1f, guard = true, livePlay = true), 0.001f)
        assertEquals(1f, wallpaperVeilAlpha(dark = true, tone = 1f, guard = false, livePlay = false), 0.001f)
        assertEquals(0.30f, wallpaperVeilAlpha(dark = false, tone = 0.30f, guard = false, livePlay = false), 0.001f)
    }

    @Test fun protectedWallpaperKeepsImageDetailEvenWhenTheTargetIsUnreachable() {
        for (dark in listOf(false, true)) {
            val impossible = if (dark) 0.0 else 1.0
            val veil = if (dark) 0xff10171b.toInt() else 0xffeeeeee.toInt()
            val grid = wallpaperVeilAlphaGrid(
                intArrayOf(0xffaaaaaa.toInt(), 0xff121212.toInt()), 2, 1, 1, dark, impossible, impossible,
                0, 0, veil, veil, user = 0.2, lift = if (dark) 1.0 else 0.0,
            )
            assertTrue(grid.all { it in .2f..0.8f })
            assertEquals(.8f, wallpaperVeilAlpha(dark, 1f, guard = true, livePlay = false), .001f)
        }
    }

    @Test fun guardedBodyAndCaptionsMeetTheBackdropBoundInEveryBuiltinTheme() {
        for (pack in ThemePack.BUILT_INS) for (dark in listOf(false, true)) {
            val accent = DshAccent.fromThemePack(pack)
            val base = if (dark) DshPalette.darkScheme(accent) else DshPalette.lightScheme(accent)
            val scheme = applyThemePackScheme(base, pack, dark)
            val colors = applyThemePackColors(DshColors.forAccent(dark, accent), pack, dark)
            val bound = wallpaperTextBound(scheme.onSurfaceVariant.luminance().toDouble(), dark)
            val highContrast = if (dark) Color.White else Color.Black
            assertEquals(highContrast, wallpaperInk(highContrast, dark, bound))
            assertEquals(highContrast, wallpaperInk(highContrast.copy(alpha = 0f), dark, bound))
            for (color in listOf(scheme.onSurface, scheme.onSurfaceVariant, colors.textTertiary, Color.Gray)) {
                val ink = wallpaperInk(color, dark, bound)
                val ratio = (ink.luminance().toDouble() + .05) / (bound + .05)
                val contrast = if (dark) ratio else 1 / ratio
                assertTrue("${pack.id} dark=$dark ink=$ink contrast=$contrast", contrast >= 4.59)
            }
        }
    }

    @Test fun spatialVeilProtectsDarkTextOnBrightWallpaperMoreThanDarkWallpaper() {
        val width = 240; val height = 240; val cell = 8
        val pixels = IntArray(width * height) { index ->
            val x = (index % width)
            val y = (index / width)
            val bright = x in 80 until 160 && y in 80 until 160
            if (bright) 0xffeeeeee.toInt() else 0xff111111.toInt()
        }
        val grid = wallpaperVeilAlphaGrid(
            pixels = pixels, width = width, height = height, cellPx = cell, dark = true,
            bound = wallpaperVeilBound(0.45, true),
            edgeBound = wallpaperVeilBound(0.45, true),
            topPx = 0, bottomPx = 0, veilTopArgb = 0xff1b1c1e.toInt(), veilBottomArgb = 0xff141517.toInt(),
            user = 0.1, lift = 0.0, spread = 6,
        )
        val cols = width / cell
        val brightCenter = grid[15 * cols + 15]
        val darkCorner = grid[0]
        assertTrue("bright cell needs real veil, got $brightCenter", brightCenter > 0.5f)
        assertTrue("dark area not over-veiled: $darkCorner", darkCorner < 0.4f)
        assertTrue("user floor respected: $darkCorner", darkCorner >= 0.1f - 0.002f)
        assertTrue("dark area should stay less veiled than bright area: $darkCorner vs $brightCenter", darkCorner < brightCenter)
        for (a in grid) assertTrue(a in 0f..1f)
        val mask = wallpaperVeilMaskArgb(0xff1b1c1e.toInt(), 0xff141517.toInt(), grid, cols, height / cell)
        assertEquals(grid.size, mask.size)
        assertEquals(((brightCenter * 255f).roundToInt()).coerceIn(0, 255), (mask[15 * cols + 15] ushr 24) and 0xff)
    }

    @Test fun scatteredHighlightsDoNotEraseAlreadyBlurredDetailsOrWeakenProtectionOverText() {
        val side = 64
        val cols = side / 2
        for (dark in listOf(true, false)) {
            val base = if (dark) 0xff101010.toInt() else 0xffefefef.toInt()
            val spot = if (dark) 0xffefefef.toInt() else 0xff101010.toInt()
            val samples = IntArray(side * side) {
                val x = it % side
                val y = it / side
                if (x in 24..39 && y in 24..39 || x % 8 == 2 && y % 8 == 2) spot else base
            }
            val original = samples.copyOf()
            val bound = if (dark) .11 else .46
            fun mask(radius: Int) = wallpaperVeilAlphaGrid(
                wallpaperVisiblePixels(samples, side, side, radius), side, side, 2,
                dark, bound, bound, 0, 0, base, base, user = .12,
            )
            val sharp = mask(0)
            val soft = mask(1)
            assertTrue(sharp[cols + 1] > .55f)
            assertEquals(.12f, soft[cols + 1], .001f)
            assertTrue(soft[cols * 16 + 16] in .55f..0.8f)
            assertTrue(soft.all { it in .12f..0.8f })
            assertArrayEquals(original, samples)
            assertSame(samples, wallpaperVisiblePixels(samples, side, side, 0))
        }
    }

    @Test fun spatialVeilUsesStricterEdgeBoundNearBarsAndSmoothsIsolatedSpikes() {
        val width = 320; val height = 320; val cell = 8
        val white = IntArray(width * height) { 0xffffffff.toInt() }
        val grid = wallpaperVeilAlphaGrid(
            pixels = white, width = width, height = height, cellPx = cell, dark = true,
            bound = 0.25, edgeBound = 0.06, topPx = 24, bottomPx = 24,
            veilTopArgb = 0xff18191b.toInt(), veilBottomArgb = 0xff121315.toInt(),
            user = 0.0, lift = 0.0, spread = 6,
        )
        val cols = width / cell
        val topRowAlpha = grid[0]
        val middleAlpha = grid[20 * cols + 20]
        assertTrue("top edge needs stricter alpha than center: $topRowAlpha vs $middleAlpha", topRowAlpha > middleAlpha)

        // Light theme inverts direction (dark wallpaper needs light veil) and smoothing removes sharp single-cell spikes.
        val spikePixels = IntArray(64 * 64) { 0xffffffff.toInt() }.also { arr ->
            // dark one-pixel noise block inside bright picture
            for (y in 30 until 32) for (x in 30 until 32) arr[y * 64 + x] = 0xff000000.toInt()
        }
        val lightGrid = wallpaperVeilAlphaGrid(
            pixels = spikePixels, width = 64, height = 64, cellPx = 8, dark = false,
            bound = 0.45, edgeBound = 0.45, topPx = 0, bottomPx = 0,
            veilTopArgb = 0xfff7f8fc.toInt(), veilBottomArgb = 0xffffffff.toInt(),
            user = 0.0, lift = 0.0, spread = 6,
        )
        assertTrue(lightGrid.all { it in 0f..1f })
        var maxStep = 0f
        for (y in 0 until 8) for (x in 0 until 8) {
            val a = lightGrid[y * 8 + x]
            if (x < 7) maxStep = maxOf(maxStep, kotlin.math.abs(a - lightGrid[y * 8 + x + 1]))
            if (y < 7) maxStep = maxOf(maxStep, kotlin.math.abs(a - lightGrid[(y + 1) * 8 + x]))
        }
        assertTrue("two box blurs keep adjacent cell step small, max=$maxStep", maxStep < 0.2f)
    }

    @Test fun veilBoundAndDeepenedVeilColorsFollowDarkAndLightTargets() {
        assertTrue(wallpaperVeilBound(0.5, dark = true) < wallpaperVeilBound(0.5, dark = false))
        val (top, bottom) = wallpaperVeilColors(dark = true, backdropTopArgb = 0xffffffff.toInt(), backdropBottomArgb = 0xfff0f0f0.toInt())
        // Dark veil deepens toward black, so lifted luminance stays well below raw white.
        assertTrue(top != 0xffffffff.toInt())
        assertEquals((top ushr 24) and 0xff, 255)
        assertEquals((bottom ushr 24) and 0xff, 255)
    }
}
