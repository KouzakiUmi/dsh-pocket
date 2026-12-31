package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class ThemeStudioDraftTest {
    private val s = L10n.of(L10nLocale.En)
    private val original = ThemePack.PAPER.copy(id = "user-test", folderPath = "/test", author = "Author")
    private fun editor(edit: Boolean = true) = ThemeStudioDraft(original, edit, setOf("test", "test-custom"), s)

    @Test fun remixKeepsTheLookButNoAttributionAndEditDoesNotReplaceOtherThemes() {
        val c = editor(false)
        assertEquals("test-custom-2", c.pack.id)
        assertNull(c.pack.author)
        assertFalse(c.dirty)
        c.update { it.copy(id = "test") }
        assertNotNull(c.error())
        c.undo()
        assertFalse(c.dirty)
        val editing = editor()
        assertEquals("test", editing.pack.id)
        assertSame(original, editing.replacing)
        editing.name("New")
        assertNull(editing.pack.titleZh)
        editing.titles("编辑", "Edited")
        editing.name("Other")
        assertEquals("Edited", editing.pack.titleEn)
        editing.update { it.copy(id = "test-custom") }
        assertNull(editing.replacing)
        assertNotNull(editing.error())
        editing.update { it.copy(id = "extra") }
        assertNull(editing.error())
    }

    @Test fun previewControlEditsRetainOtherFieldsAndUndoTheWholeTemplate() {
        val c = editor()
        val start = c.pack
        c.applyTemplate(ThemeStudioDraft.blank)
        assertEquals("Author", c.pack.author)
        assertEquals("test", c.pack.id)
        c.backdrop(10, false)
        assertEquals(10, c.pack.palette.light.backdropBottom)
        c.colors(false) { it.copy(backdropBottom = 20, primary = 30) }
        c.backdrop(40, false)
        assertEquals(20, c.pack.palette.light.backdropBottom)
        c.bubble(0xff123456.toInt(), true)
        assertEquals(0xfff7f7f7.toInt(), c.pack.palette.dark.onUserBubble)
        c.seed(0xffa14732.toInt())
        assertNull(c.pack.palette.light.primary)
        c.harmonize()
        assertEquals(ThemeColorOverrides(), c.pack.palette.dark)
        c.randomize(Random(42))
        assertNull(c.error())
        while (c.canUndo) c.undo()
        assertEquals(start, c.pack)
        repeat(40) { c.name("Edit $it") }
        repeat(31) { c.undo() }
        assertEquals("Edit 9", c.pack.name)
        assertFalse(c.canUndo)
    }

    @Test fun changingMaterialReleasesStarterStylesButPreservesCustomTintsAndUndo() {
        for (starter in listOf(ThemePack.PAPER, ThemePack.TERMINAL_NOIR)) {
            val draft = ThemeStudioDraft(starter, false, emptySet(), s)
            draft.name("Remix")
            val original = draft.pack
            assertTrue(draft.hasFixedControls)
            draft.preset(ThemeSurfacePreset.glass)
            assertFalse(draft.hasFixedControls)
            assertEquals(original.name, draft.pack.name)
            assertEquals(original.id, draft.pack.id)
            assertEquals(original.shapes.cornerStyle, draft.pack.shapes.cornerStyle)
            draft.undo()
            assertEquals(original, draft.pack)

            draft.colors(true) { it.copy(composerFill = 0x40664321, chromeFill = 0x00123456) }
            val edited = draft.pack
            draft.preset(ThemeSurfacePreset.glass)
            assertTrue(draft.hasFixedControls)
            assertEquals(edited.palette, draft.pack.palette)
            val changed = draft.pack
            draft.followMaterial()
            assertFalse(draft.hasFixedControls)
            draft.undo()
            assertEquals(changed, draft.pack)
            val restored = requireNotNull(checkThemeJson(draft.json()).pack)
            assertEquals(changed.palette, restored.palette)
            assertEquals(changed.components, restored.components)
        }
    }

    @Test fun liveSurfaceTuningRecordsOneUndoPerDragEvenWhenTheThumbMovesManyTimes() {
        val draft = editor()
        val before = draft.pack
        val id = Any()
        for (index in 1..90) {
            val opacity = index / 100.0
            draft.slide(id) { draft.update { it.copy(surfaces = it.surfaces.copy(pillOpacity = opacity)) } }
            assertEquals(opacity, draft.pack.surfaces.pillOpacity)
        }
        draft.endSlide()
        val first = draft.pack
        draft.slide(id) { draft.update { it.copy(surfaces = it.surfaces.copy(pillOpacity = .15)) } }
        draft.endSlide()
        draft.undo()
        assertEquals(first, draft.pack)
        draft.undo()
        assertEquals(before, draft.pack)
        assertFalse(draft.canUndo)
    }

    @Test fun jsonChecksSchemaKeepsEditedIdentityAndBlocksMissingResources() {
        val c = editor()
        assertNull(checkThemeJson("""{"schema":1,"id":"valid","name":"OK","bad":1}""").pack)
        assertNull(checkThemeJson("[").pack)
        val template = ThemeStudioDraft.blank.copy(surfaces = ThemeSurfaceSpec(backdropImage = "backdrop.png"))
        c.replace(requireNotNull(checkThemeJson(ThemePackParser.encodeToString(template)).pack))
        assertEquals("test", c.pack.id)
        assertTrue(c.error().orEmpty().contains("backdrop.png"))
        c.asset(StudioAsset.Background, "backdrop.png", picked = true)
        assertNull(c.error())
        c.undo()
        assertTrue("backdrop.png" in c.missing)
        c.asset(StudioAsset.Background, null)
        c.asset(StudioAsset.Reading, "serif")
        assertEquals("serif", c.pack.typography.headingFont)
        assertTrue(c.pack.components.useReadingFontForReply)
        assertTrue(c.pack.emptyState.useReadingFontForGreeting)
        c.asset(StudioAsset.Hero, "hero.webp", picked = true)
        c.update { it.copy(emptyState = it.emptyState.copy(heroStyle = ThemeHeroStyle.hidden)) }
        assertNull(c.forSave.emptyState.heroImage)
        assertEquals("😀😀", "😀😀abc".runes(2))
    }
}
