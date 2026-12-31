package io.github.kouzakiumi.dsh_pocket.settings

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.design.ThemePack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.wallpaperSampleAnswer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.wallpaperSampleTitle
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WallpaperSettingsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun reducedMotionVideoProtectsThePosterAndRespectsManualDimming() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val poster = File.createTempFile("wallpaper-poster-", ".png", cache)
        val clip = File.createTempFile("wallpaper-clip-", ".mp4", cache)
        try {
            val bitmap = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(android.graphics.Color.rgb(64, 32, 32))
                poster.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            // No playable clip: this must only show and sample its cover.
            val item = WallpaperMedia(MediaSlot.Wallpaper, clip, 80, 80, poster = poster, dim = 0f)
            val tone = mutableStateOf(0f)
            val ready = AtomicBoolean()
            rule.setContent {
                DshTheme(darkTheme = true) {
                    Box(Modifier.size(192.dp).testTag("test-poster")) {
                        WallpaperSurface(
                            item.copy(dim = tone.value), reducedMotion = true, lightweight = true,
                            onReady = { ready.set(true) }, onFailure = { error("Failed to load cover") },
                        )
                    }
                }
            }
            rule.waitUntil(10_000) {
                ready.get() && rule.onAllNodes(hasTestTag("wallpaper-guard-mask")).fetchSemanticsNodes().isNotEmpty()
            }
            fun centerRed(): Float {
                val pixels = rule.onNodeWithTag("test-poster").captureToImage().toPixelMap()
                return pixels[pixels.width / 2, pixels.height / 2].red
            }
            val original = centerRed()
            assertEquals(64f / 255f, original, .025f)
            rule.runOnIdle { tone.value = .8f }
            assertTrue(centerRed() < original - .06f)
            rule.runOnIdle { tone.value = 0f }
            assertEquals(original, centerRed(), .01f)
        } finally {
            poster.delete()
            clip.delete()
        }
    }

    @Test fun terminalNoirGuardKeepsTheWallpaperVisibleAndSwitchingOffRestoresItsColors() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("wallpaper-guard-", ".png", cache)
        try {
            val side = 128
            val colors = IntArray(side * side) {
                if (it % side < side / 2) android.graphics.Color.RED else android.graphics.Color.CYAN
            }
            val bitmap = Bitmap.createBitmap(colors, side, side, Bitmap.Config.ARGB_8888)
            try {
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            val original = file.readBytes()
            val media = WallpaperMedia(MediaSlot.Wallpaper, file, side, side, blur = 0f, dim = 0f, lighten = 0f)
            val guard = mutableStateOf(false)
            val ready = AtomicBoolean()
            rule.setContent {
                DshTheme(darkTheme = true, themePack = ThemePack.TERMINAL_NOIR) {
                    Box(Modifier.size(192.dp).testTag("test-wallpaper")) {
                        WallpaperSurface(
                            media.copy(guard = guard.value), reducedMotion = false, lightweight = false,
                            onReady = { ready.set(true) }, onFailure = { error("Failed to decode test wallpaper") },
                        )
                    }
                }
            }
            fun sample(): Pair<Color, Color> {
                val pixels = rule.onNodeWithTag("test-wallpaper").assertIsDisplayed().captureToImage().toPixelMap()
                return pixels[pixels.width / 4, pixels.height / 2] to pixels[3 * pixels.width / 4, pixels.height / 2]
            }
            fun assertOriginal() {
                rule.onNodeWithTag("wallpaper-guard-mask").assertDoesNotExist()
                val (red, cyan) = sample()
                for ((expected, pixel) in listOf(Color.Red to red, Color.Cyan to cyan)) {
                    assertEquals(expected.red, pixel.red, .03f)
                    assertEquals(expected.green, pixel.green, .03f)
                    assertEquals(expected.blue, pixel.blue, .03f)
                }
            }
            rule.waitUntil(10_000) { ready.get() }
            assertOriginal()
            rule.runOnIdle { guard.value = true }
            // The temporary uniform tint also preserves colors. Wait for the actual mask.
            rule.waitUntil(10_000) {
                rule.onAllNodes(hasTestTag("wallpaper-guard-mask")).fetchSemanticsNodes().isNotEmpty()
            }
            val (red, cyan) = sample()
            assertTrue("Left half lost its red hue: $red", red.red > red.green + .08f)
            assertTrue("Right half lost its cyan hue: $cyan", cyan.green > cyan.red + .08f)
            assertTrue("Bright half was not dimmed: $cyan", cyan.green < .85f)
            rule.runOnIdle { guard.value = false }
            assertOriginal()
            assertArrayEquals(original, file.readBytes())
        } finally {
            file.delete()
        }
    }

    @Test fun wallpaperAndLaunchModesShowDefaultAndCustomMiniPhoneChoices() {
        val strings = L10n.forTag("en")
        rule.setContent {
            DshTheme(darkTheme = true) {
                WallpaperSettings(strings = strings, initialPage = "wallpaper", onBack = {})
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasTestTag("media-choice-default")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("media-choice-default").assertIsDisplayed().assertIsSelected()
        rule.onNodeWithTag("media-choice-custom").assertIsDisplayed()
        rule.onNodeWithTag("media-pick").assertIsDisplayed()
    }

    @Test fun launchScreenModeRendersSideBySideChoices() {
        val strings = L10n.forTag("en")
        rule.setContent {
            DshTheme(darkTheme = false) {
                WallpaperSettings(strings = strings, initialPage = "launch-screen", onBack = {})
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasTestTag("media-choice-default")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("media-choice-default").assertIsDisplayed().assertIsSelected()
        rule.onNodeWithTag("media-choice-custom").assertIsDisplayed()
    }

    private fun withCustomWallpaper(
        content: @Composable (L10n) -> Unit, darkTheme: Boolean = false, verify: (L10n) -> Unit,
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val slot = MediaSlot.Wallpaper
        val prefs = WallpaperFiles(context, slot).prefs
        val previous = prefs.string(slot.key)
        val folder = context.filesDir.canonicalFile.resolve(slot.folder)
        check(folder.isDirectory || folder.mkdirs())
        val file = File.createTempFile("appearance-", ".png", folder)
        val visible = mutableStateOf(true)
        try {
            val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(android.graphics.Color.BLUE)
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            check(prefs.putString(slot.key, WallpaperMedia(slot, file, 24, 24, guard = false).encode()))
            val strings = L10n.forTag("en")
            rule.setContent { DshTheme(darkTheme) { if (visible.value) content(strings) } }
            rule.waitUntil(5_000) {
                rule.onAllNodes(hasTestTag("media-choice-custom") and isSelected()).fetchSemanticsNodes().isNotEmpty()
            }
            verify(strings)
            rule.runOnIdle { visible.value = false }
            rule.waitForIdle()
        } finally {
            if (previous == null) prefs.remove(slot.key) else prefs.putString(slot.key, previous)
            file.delete()
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun checkPreviewWindow(darkIcons: Boolean) {
        val node = rule.onNodeWithTag("media-preview-full").assertIsDisplayed().fetchSemanticsNode()
        rule.runOnIdle {
            val view = (node.root as ViewRootForTest).view
            val window = (view.parent as DialogWindowProvider).window
            val bars = WindowCompat.getInsetsController(window, window.decorView)
            assertEquals(darkIcons, bars.isAppearanceLightStatusBars)
            assertEquals(darkIcons, bars.isAppearanceLightNavigationBars)
        }
    }

    @Test fun standalonePreviewAndCropReturnToTheSameAdjustmentInsteadOfThePageTitle() {
        withCustomWallpaper({ strings ->
            Box(Modifier.height(360.dp)) {
                WallpaperSettings(strings, "wallpaper", reducedMotion = true, lightweight = true, onBack = {})
            }
        }, darkTheme = true) { strings ->
            fun roundTrip(tag: String, cancel: Boolean = false) {
                val entry = rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
                val before = entry.getUnclippedBoundsInRoot()
                entry.performClick()
                checkPreviewWindow(darkIcons = false)
                assertEquals(before, entry.getUnclippedBoundsInRoot())
                if (cancel) rule.onNodeWithText(strings.commonCancel).performClick()
                else rule.onNodeWithTag("media-preview-done").performClick()
                rule.onNodeWithTag("media-preview-full").assertDoesNotExist()
                assertEquals(before, entry.assertIsDisplayed().getUnclippedBoundsInRoot())
            }
            roundTrip("media-preview")
            roundTrip("media-frame", cancel = true)
            roundTrip("media-frame")
            rule.onNodeWithTag("media-choice-default").performScrollTo().performClick()
            rule.waitUntil(5_000) {
                rule.onAllNodes(hasTestTag("media-choice-default") and isSelected() and isEnabled())
                    .fetchSemanticsNodes().isNotEmpty()
            }
            roundTrip("media-preview")
        }
    }

    @Test fun customPreviewPreservesItsSectionHeightAndSurvivesLazyItemDisposal() {
        val state = LazyListState()
        withCustomWallpaper({ strings ->
            val rows = rememberWallpaperRows(strings, "wallpaper", reducedMotion = true, lightweight = true)
            LazyColumn(Modifier.height(360.dp), state = state) {
                item { rows() }
                items(12) { Spacer(Modifier.height(120.dp)) }
            }
        }) {
            val section = rule.onNodeWithTag("appearance-wallpaper-inline")
            val preview = rule.onNodeWithTag("media-preview").performScrollTo()
            val before = section.getUnclippedBoundsInRoot()
            preview.performClick()
            checkPreviewWindow(darkIcons = true)
            assertEquals(before, section.getUnclippedBoundsInRoot())
            rule.runOnIdle { state.requestScrollToItem(9) }
            section.assertDoesNotExist()
            rule.onNodeWithTag("media-preview-done").assertIsDisplayed().performClick()
            rule.runOnIdle { state.requestScrollToItem(0) }
            rule.onNodeWithTag("media-choice-custom").assertIsSelected()
            val after = section.getUnclippedBoundsInRoot()
            assertEquals((before.bottom - before.top).value, (after.bottom - after.top).value, .01f)
        }
        rule.onNodeWithTag("appearance-wallpaper-inline").assertDoesNotExist()
    }

    @Test fun inlineLaunchShowsDefaultBrandPreviewAndInlineControlsWithoutJumpRows() {
        val strings = L10n.forTag("en")
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column(
                    modifier = androidx.compose.ui.Modifier.verticalScroll(
                        androidx.compose.foundation.rememberScrollState(),
                    ),
                ) {
                    WallpaperInlineSection(strings = strings, initialPage = "launch-screen", reducedMotion = true, lightweight = true)
                }
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasTestTag("media-choice-default")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("media-choice-default").assertIsDisplayed().assertIsSelected()
        rule.onNodeWithTag("media-choice-custom").assertIsDisplayed()
        // Preview entry is always available even when launch screen is on its default look.
        rule.onNodeWithTag("media-preview").performScrollTo().assertIsDisplayed().performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasTestTag("launch-preview-default")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("launch-preview-default").assertIsDisplayed()
        rule.onNodeWithTag("media-preview-done").performClick()
        rule.onNodeWithTag("launch-preview-default").assertDoesNotExist()
        rule.onNodeWithTag("media-pick").performScrollTo().assertIsDisplayed()
    }

    @Test fun inlineWallpaperPreviewShowsSampleChatHeader() {
        val strings = L10n.forTag("en")
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column(
                    modifier = androidx.compose.ui.Modifier.verticalScroll(
                        androidx.compose.foundation.rememberScrollState(),
                    ),
                ) {
                    WallpaperInlineSection(strings = strings, initialPage = "wallpaper", reducedMotion = true, lightweight = true)
                }
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasTestTag("media-preview")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("media-preview").performScrollTo().performClick()
        rule.waitUntil(5_000) {
            listOf(strings.wallpaperSampleTitle, strings.wallpaperSampleAnswer).all { text ->
                rule.onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().isNotEmpty()
            }
        }
        rule.onNodeWithText(strings.wallpaperSampleAnswer).assertExists()
        rule.onNodeWithTag("media-preview-done").performClick()
    }
}
