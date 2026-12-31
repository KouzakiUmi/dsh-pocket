package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.chat.ChatPreferences
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatPreferences
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ThemeStudioSheetTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.of(L10nLocale.En)
    private val temp = Files.createTempDirectory(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.toPath(),
        "studio-test-").toFile()
    private val library = LocalThemeLibrary(temp)
    private val work = library.edit(ThemePack.PAPER)
    private val draft = ThemeStudioDraft(ThemePack.PAPER, false, emptySet(), s)
    private var saved: ThemePack? = null

    @Test fun studioChoicesKeepTheirSelectionWhenSwitchingBetweenRoundAndBeveledPacks() {
        val value = androidx.compose.runtime.mutableStateOf(ThemeCornerStyle.round)
        val options = listOf(ThemeCornerStyle.round to "Round", ThemeCornerStyle.bevel to "Bevel")
        compose.setContent {
            val pack = ThemePack.PAPER.copy(shapes = ThemeShapeSpec(cornerStyle = value.value))
            DshTheme(false, themePack = pack) {
                Choices("Corners", value.value, options) { value.value = it }
            }
        }
        compose.onNodeWithText("Round").assertIsSelected()
        compose.onNodeWithText("Bevel").performClick().assertIsSelected()
        compose.onNodeWithText("Round").performClick().assertIsSelected()
    }

    @Test fun replyFontSwitchHasOneToggleTargetAndUpdatesTheDraftFromTheLabel() {
        compose.setContent {
            DshTheme(false, themePack = draft.pack) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    StudioFields(draft, StudioSection.Typography, dark = false, open = true, toggle = {}, pick = {})
                }
            }
        }
        val row = compose.onNodeWithText("Use the reply font for replies")
        row.performScrollTo().assertIsOn().performClick().assertIsOff()
        compose.runOnIdle { assertFalse(draft.pack.components.useReadingFontForReply) }
        row.performClick().assertIsOn()
        compose.runOnIdle { assertTrue(draft.pack.components.useReadingFontForReply) }
    }

    @Test fun modePreviewSelectsImmediatelyButCannotOverrideALiveHostSetting() {
        val mode = androidx.compose.runtime.mutableStateOf(
            io.github.kouzakiumi.dsh_pocket.core.platform.storage.ThemeModePreference.LIGHT)
        val enabled = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent { DshTheme(false) {
            AppearanceModes(s, mode.value, enabled.value, DshAccent.MIST, ThemePack.PAPER) { mode.value = it }
        } }
        compose.onNodeWithTag("appearance-mode-light").assertIsSelected()
        compose.onNodeWithTag("appearance-mode-dark").performClick().assertIsSelected()
        compose.onNodeWithTag("appearance-mode-system").performClick().assertIsSelected()
        compose.runOnIdle { enabled.value = false }
        compose.onNodeWithTag("appearance-mode-light").assertIsNotEnabled()
        compose.onNodeWithTag("appearance-mode-system").assertIsSelected()
    }

    private fun show() {
        compose.setContent { DshTheme(darkTheme = false) {
            ThemeStudioSheet(draft, library, work, blur = true, onClose = {}) { data, replacing ->
                assertNull(replacing)
                saved = data
            }
        } }
    }

    @After fun cleanup() {
        work.close()
        temp.deleteRecursively()
    }

    @Test fun releasingAnUpwardDragKeepsTheFieldAtTheFingerAndTheHeaderFixed() {
        show()
        val list = compose.onNodeWithTag("theme-studio-fields")
        val field = compose.onNodeWithTag("theme-studio-id")
        val header = compose.onNodeWithTag("theme-studio-undo")
        val headerBounds = header.assertIsDisplayed().getUnclippedBoundsInRoot()
        val viewport = list.getUnclippedBoundsInRoot()
        val before = field.assertIsDisplayed().getUnclippedBoundsInRoot()
        list.performTouchInput {
            // Start in the list gutter, away from the single-line editor's horizontal scroller.
            val start = Offset(10.dp.toPx(), centerY)
            down(start)
            for (step in 1..4) moveTo(start - Offset(0f, (step * 14).dp.toPx()), 32L)
            moveTo(start - Offset(0f, 56.dp.toPx() + 1f), 200L)
            advanceEventTime(80)
        }
        val held = field.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(before.top - held.top > 24.dp)
        list.performTouchInput { up() }
        repeat(4) {
            compose.mainClock.advanceTimeBy(96L)
            assertEquals(headerBounds, header.getUnclippedBoundsInRoot())
            assertEquals(viewport, list.getUnclippedBoundsInRoot())
            assertEquals(held, field.getUnclippedBoundsInRoot())
        }
    }

    @Test fun draggingBeyondEitherEndOfTheFieldsKeepsTheSheetAndDraftInPlace() {
        show()
        val list = compose.onNodeWithTag("theme-studio-fields")
        val header = compose.onNodeWithTag("theme-studio-undo")
        val original = header.assertIsDisplayed().getUnclippedBoundsInRoot()
        compose.runOnIdle { draft.name("In progress") }
        fun pullPastEdge(direction: Float) {
            list.performTouchInput {
                val span = centerY * direction
                val start = Offset(10.dp.toPx(), centerY - span / 2)
                down(start)
                for (step in 1..5) moveTo(start + Offset(0f, span * step / 5), 20L)
            }
            assertEquals(original, header.getUnclippedBoundsInRoot())
            list.performTouchInput { up() }
            compose.waitForIdle()
            assertEquals(original, header.assertIsDisplayed().getUnclippedBoundsInRoot())
            compose.onNodeWithText(s.botsDiscardTitle).assertDoesNotExist()
        }
        pullPastEdge(1f)
        list.performScrollToIndex(StudioSection.Empty.ordinal)
        compose.onNodeWithTag("theme-studio-more-empty").performScrollTo().assertIsDisplayed()
        pullPastEdge(-1f)
        compose.onNodeWithTag("theme-studio-save").assertIsDisplayed()
        compose.runOnIdle { assertEquals("In progress", draft.pack.name) }
    }

    @Test fun sectionJumpReleasesTheEditorInsteadOfPullingTheOldFieldBackIntoView() {
        show()
        val field = compose.onNodeWithTag("theme-studio-name")
        field.performClick().performTextReplacement("From the keyboard")
        compose.onNodeWithTag("theme-studio-jump-colors").performScrollTo().performClick()
        val accent = compose.onNodeWithTag("theme-color-accent")
        accent.assertIsDisplayed()
        compose.mainClock.advanceTimeBy(500)
        accent.assertIsDisplayed()
        compose.runOnIdle { assertEquals("From the keyboard", draft.pack.name) }
    }

    @Test fun materialPreviewTracksOpacityInPlaceAndPersistsBothTintAndPill() {
        val editor = ThemeStudioDraft(ThemePack.TERMINAL_NOIR, false, emptySet(), s)
        val sections = mutableStateMapOf<StudioSection, Boolean>()
        compose.setContent {
            DshTheme(true, themePack = ThemePack.TERMINAL_NOIR, blurEnabled = false) {
                StudioEditorBody(editor, work.dir, false, sections, true, {},
                    Modifier.fillMaxWidth().requiredHeight(610.dp))
            }
        }
        compose.onNodeWithTag("theme-studio-preview-dark").assertIsOn()
        compose.onNodeWithTag("theme-studio-jump-surfaces").performScrollTo().performClick()
        val preview = compose.onNodeWithTag("theme-studio-preview")
        val fields = compose.onNodeWithTag("theme-studio-fields")
        fun tune(id: String, value: Float) {
            val tag = "theme-studio-$id"
            fields.performScrollToNode(hasTestTag(tag))
            compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        }
        tune("pill-opacity", 0f)
        val bounds = preview.getUnclippedBoundsInRoot()
        val clear = preview.captureToImage().asAndroidBitmap()
        tune("pill-opacity", 1f)
        val opaque = preview.captureToImage().asAndroidBitmap()
        assertEquals(bounds, preview.getUnclippedBoundsInRoot())
        // Inspect the quick actions above the composer. A changed label outside the
        // preview or the active undo button cannot make this pass.
        assertTrue((clear.height * 3 / 5 until clear.height).any { y ->
            (0 until clear.width * 2 / 3).any { x -> clear.getPixel(x, y) != opaque.getPixel(x, y) }
        })
        tune("chrome-tint", .25f)
        tune("composer-tint", .56f)
        preview.performClick()
        compose.onNodeWithTag("theme-studio-preview-full").assertIsDisplayed().performClick()
        preview.assertIsDisplayed()
        val data = compose.runOnIdle { editor.forSave }
        assertEquals(1.0, data.surfaces.pillOpacity)
        assertEquals(.25f, Color(requireNotNull(data.palette.dark.chromeFill)).alpha, .005f)
        assertEquals(.56f, Color(requireNotNull(data.palette.dark.composerFill)).alpha, .005f)
        assertEquals(ThemePack.TERMINAL_NOIR.palette.light, data.palette.light)
        val id = library.save(work, data, null) { true }
        val restored = requireNotNull(library.selected(id))
        assertEquals(data.palette, restored.palette)
        assertEquals(data.surfaces, restored.surfaces)
        assertEquals(data.components, restored.components)
    }

    @Test fun changingImeSpaceAcross420dpKeepsTheSameListHeightAndScrollAnchor() {
        val inset = mutableStateOf(39.dp)
        val expanded = mutableStateMapOf<StudioSection, Boolean>()
        compose.setContent {
            DshTheme(false) {
                // Drive the exact constraints delivered by imePadding, independent of the device IME.
                val light = inset.value >= 64.dp
                CompositionLocalProvider(LocalChatPreferences provides ChatPreferences(
                    animations = !light, textScale = if (light) 1.5f else 1f,
                )) {
                    StudioEditorBody(draft, work.dir, false, expanded, true, {},
                        Modifier.fillMaxWidth().requiredHeight(460.dp).padding(bottom = inset.value),
                        lightweight = light)
                }
            }
        }
        val list = compose.onNodeWithTag("theme-studio-fields")
        list.performScrollToIndex(StudioSection.Colors.ordinal)
        val anchor = compose.onNodeWithTag("theme-color-accent")
        val before = list.getUnclippedBoundsInRoot()
        val relative = anchor.getUnclippedBoundsInRoot().top - before.top
        // Cross the preview-controls threshold (96dp), then completely hide and restore the art.
        for (bottom in listOf(40, 41, 42, 63, 64, 65, 159, 160, 159, 64, 41, 40, 39)) {
            compose.runOnIdle { inset.value = bottom.dp }
            val now = list.getUnclippedBoundsInRoot()
            assertEquals((before.bottom - before.top).value, (now.bottom - now.top).value, 1f)
            assertEquals(before.top.value + 39 - bottom, now.top.value, 1f)
            assertEquals(relative.value, (anchor.getUnclippedBoundsInRoot().top - now.top).value, 1f)
        }
    }

    @Test fun allSevenPackPatternsPaintTilesAtTheReferenceSpacing() {
        val periods = mapOf(
            ThemeBackdropPattern.grid to 48, ThemeBackdropPattern.dots to 48,
            ThemeBackdropPattern.lines to 56, ThemeBackdropPattern.diagonal to 32,
            ThemeBackdropPattern.grain to 1, ThemeBackdropPattern.cross to 48, ThemeBackdropPattern.waves to 64,
        )
        assertEquals(ThemeBackdropPattern.entries.toSet() - ThemeBackdropPattern.none, periods.keys)
        for ((kind, period) in periods) {
            assertEquals(period, themePatternPeriod(kind, 1.0, 2f))
            assertEquals(period * 2, themePatternPeriod(kind, 2.0, 2f))
            val tile = patternTile(kind, period, 2f).asAndroidBitmap()
            val pixels = IntArray(tile.width * tile.height)
            tile.getPixels(pixels, 0, tile.width, 0, 0, tile.width, tile.height)
            assertTrue(kind.name, pixels.any { it ushr 24 != 0 })
            assertTrue(kind.name, pixels.any { it ushr 24 != 255 })
            if (kind == ThemeBackdropPattern.grain) {
                assertTrue(tile.sameAs(patternTile(kind, period, 2f).asAndroidBitmap()))
            }
        }
    }

    @Test fun transparentAndUnresolvedAssetsDoNotSuppressThePageBackground() {
        val choices = arrayOfNulls<Boolean>(6)
        compose.setContent {
            val dotted = ThemeSurfaceSpec(pattern = ThemeBackdropPattern.dots)
            val image = ThemeSurfaceSpec(backdropImage = "paper.png")
            for ((index, pair) in listOf(
                dotted to null, dotted.copy(patternOpacity = 0.0) to null,
                image to null, image to work.dir.path, image.copy(backdropOpacity = 0.0) to work.dir.path,
                image.copy(backdropImage = "../paper.png") to work.dir.path,
            ).withIndex()) {
                val (surface, folder) = pair
                DshTheme(false, themePack = ThemePack.PAPER.copy(surfaces = surface, folderPath = folder)) {
                    val present = hasThemeBackdrop()
                    androidx.compose.runtime.SideEffect { choices[index] = present }
                }
            }
        }
        compose.runOnIdle { assertEquals(listOf(true, false, false, true, false, false), choices.toList()) }
    }

    @Test fun brokenJpegLeavesThePreviousAssetsAndDraftUntouched() {
        val before = work.dir.listFiles().orEmpty().map { it.name }.toSet()
        val broken = byteArrayOf(-1, -40, -1, 0)
        assertTrue(runCatching { library.pick(work, broken.inputStream(), "broken.jpg", font = false) }.isFailure)
        assertEquals(before, work.dir.listFiles().orEmpty().map { it.name }.toSet())
        assertFalse(draft.dirty)
    }

    @Test fun jpegPickUsesContentAndSavesACompatibleUprightWebp() {
        val photo = temp.resolve("camera.jpg")
        val bitmap = android.graphics.Bitmap.createBitmap(60, 40, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            photo.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it)) }
        } finally { bitmap.recycle() }
        android.media.ExifInterface(photo.path).apply {
            setAttribute(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val name = photo.inputStream().use { library.pick(work, it, "photo.png", font = false) }
        assertEquals("photo.webp", name)
        assertEquals(ThemeArtwork(".webp", 40, 60), inspectThemeArtwork(work.dir.resolve(name).inputStream()))
        draft.asset(StudioAsset.Background, name, picked = true)
        val id = library.save(work, draft.forSave, null) { true }
        assertEquals(name, library.selected(id)?.surfaces?.backdropImage)
    }

    @Test fun randomAndTemplateChangesAreReversibleBeforeSave() {
        show()
        val original = draft.pack
        compose.onNodeWithTag("theme-studio-undo").assertIsNotEnabled()
        compose.onNodeWithTag("theme-studio-randomize").performScrollTo().performClick()
        compose.runOnIdle { assertNotEquals(original, draft.pack) }
        compose.onNodeWithTag("theme-studio-undo").performScrollTo().performClick()
        compose.runOnIdle { assertFalse(draft.dirty) }
        compose.onNodeWithTag("theme-studio-redo").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertTrue(draft.dirty) }
        compose.onNodeWithTag("theme-studio-redo").assertIsNotEnabled()
        compose.onNodeWithTag("theme-studio-undo").performScrollTo().performClick()
        compose.onNodeWithTag("theme-studio-template").performScrollTo().performClick()
        compose.onNodeWithTag("theme-studio-template-blank-canvas").performClick()
        compose.runOnIdle {
            assertEquals(original.id, draft.pack.id)
            assertEquals(ThemePaletteSpec(), draft.pack.palette)
        }
        val save = compose.onNodeWithTag("theme-studio-save")
        val start = save.assertIsDisplayed().getUnclippedBoundsInRoot()
        compose.onNodeWithTag("theme-studio-fields").performScrollToIndex(StudioSection.Empty.ordinal)
        compose.onNodeWithTag("theme-studio-more-empty").performScrollTo().assertIsDisplayed()
        assertEquals(start, save.assertIsDisplayed().getUnclippedBoundsInRoot())
        save.performClick()
        compose.runOnIdle { assertEquals(draft.forSave, requireNotNull(saved)) }
    }

    @Test fun discardJsonLeavesTheOuterDraftAndItsHistoryIntact() {
        draft.name("Outer draft")
        show()
        compose.onNodeWithTag("theme-studio-json").performScrollTo().performClick()
        compose.onNodeWithTag("theme-studio-json-text").performTextReplacement("{")
        compose.onNodeWithTag("theme-studio-json-cancel").performClick()
        compose.onNodeWithText(s.botsDiscard).performClick()
        compose.onNodeWithTag("theme-studio-json-text").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("Outer draft", draft.pack.name)
            assertTrue(draft.canUndo)
            assertNull(saved)
        }
    }

    @Test fun jsonApplyWaitsForTheLastValidatedTextAndPreservesAdvancedValues() {
        show()
        compose.onNodeWithTag("theme-studio-json").performScrollTo().performClick()
        val input = compose.onNodeWithTag("theme-studio-json-text")
        input.performTextReplacement("""{"schema":1,"id":"invalid","name":"Invalid","unknown":1}""")
        compose.onNodeWithTag("theme-studio-json-cancel").performClick()
        compose.onNodeWithText(s.botsKeepEditing).performClick()
        input.assertTextContains("invalid", substring = true)
        val apply = compose.onNodeWithTag("theme-studio-json-apply")
        apply.assertIsNotEnabled()
        assertNull(saved)
        input.performTextReplacement("""{"schema":1,"id":"good","name":"Reader","shapes":{"turnGap":31}}""")
        compose.waitUntil(5000) {
            compose.onAllNodes(hasTestTag("theme-studio-json-apply") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        apply.performClick()
        compose.runOnIdle {
            assertEquals("good", draft.pack.id)
            assertEquals(31.0, draft.pack.shapes.turnGap, 0.0)
        }
        compose.onNodeWithTag("theme-studio-name").performTextReplacement("New reader")
        compose.runOnIdle {
            assertEquals("New reader", draft.pack.name)
            assertEquals(31.0, draft.pack.shapes.turnGap, 0.0)
        }
    }
}
