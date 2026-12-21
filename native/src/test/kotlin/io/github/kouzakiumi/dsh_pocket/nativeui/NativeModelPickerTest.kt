package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.*
import org.junit.Test

class NativeModelPickerTest {
    private val darkColors = mapOf(
        "surface" to 0xFF18181BL,
        "primary" to 0xFF60A5FAL,
        "text" to 0xFFF4F4F5L,
        "muted" to 0xFFA1A1AAL,
        "outline" to 0xFF3F3F46L,
    )

    private fun payload(
        revision: Number = 1,
        models: List<Any?> = listOf(
            mapOf("id" to "gemini-2.5-pro", "label" to "Gemini 2.5 Pro", "description" to "Default model"),
            mapOf("id" to "claude-sonnet-4", "label" to "Claude Sonnet 4"),
        ),
        current: String? = "gemini-2.5-pro",
        enabled: Boolean = true,
        colors: Any? = darkColors,
    ): Map<String, Any?> = mapOf(
        "revision" to revision,
        "models" to models,
        "current" to current,
        "enabled" to enabled,
        "colors" to colors,
    )

    @Test fun parsesPayloadAndLongArgbColors() {
        val state = ModelPickerLogic.parse(payload(revision = 3L))
        assertEquals(3, state.revision)
        assertEquals("gemini-2.5-pro", state.current)
        assertTrue(state.enabled)
        assertEquals(2, state.models.size)
        assertEquals("Default model", state.models[0].description)
        assertNull(state.models[1].description)
        assertEquals(0xFF18181B.toInt(), state.colors.surface)
        assertEquals(0xFF60A5FA.toInt(), state.colors.primary)
        assertEquals(0xFFF4F4F5.toInt(), state.colors.text)
        assertEquals(0xFFA1A1AA.toInt(), state.colors.muted)
        assertEquals(0xFF3F3F46.toInt(), state.colors.outline)
    }

    @Test fun handlesMalformedEntriesDuplicatesAndFallbackLabels() {
        val state = ModelPickerLogic.parse(
            payload(
                models = listOf(
                    null,
                    "bad-entry",
                    mapOf("id" to "   ", "label" to "Blank ID"),
                    mapOf("id" to "m1", "label" to "  First Label  ", "description" to "   "),
                    mapOf("id" to "m1", "label" to "Duplicate"),
                    mapOf("id" to "m2", "label" to ""),
                    mapOf("id" to "m3", "label" to "Long ".repeat(40).trim(), "description" to "Desc ".repeat(30).trim()),
                ),
                current = "",
                colors = null,
            ),
        )
        assertNull(state.current)
        assertEquals(ModelPickerColors.DEFAULT, state.colors)
        assertEquals(listOf("m1", "m2", "m3"), state.models.map { it.id })
        assertEquals("First Label", state.models[0].label)
        assertNull(state.models[0].description)
        assertEquals("m2", state.models[1].label)
        assertTrue(state.models[2].label.startsWith("Long "))
        assertTrue(ModelPickerLogic.rowContentDescription(state.models[2]).contains(", Desc "))
        assertEquals("m2", ModelPickerLogic.rowContentDescription(state.models[1]))
    }

    @Test fun duplicateLabelsAndSubtitlesDisambiguateSameNameModels() {
        val state = ModelPickerLogic.parse(
            payload(
                models = listOf(
                    mapOf("id" to "claude-sonnet-4-20250514", "label" to "Claude Sonnet 4"),
                    mapOf("id" to "claude-sonnet-4-5-20250929", "label" to "Claude Sonnet 4", "description" to "Latest"),
                    mapOf("id" to "gemini-2.5-pro", "label" to "Gemini 2.5 Pro", "description" to "Default model"),
                ),
            ),
        )
        assertEquals(setOf("Claude Sonnet 4"), ModelPickerLogic.duplicateLabels(state.catalog))
        assertEquals("claude-sonnet-4-20250514", ModelPickerLogic.rowSubtitle(state.models[0], duplicateLabel = true))
        assertEquals("Latest · claude-sonnet-4-5-20250929", ModelPickerLogic.rowSubtitle(state.models[1], duplicateLabel = true))
        assertEquals("Default model", ModelPickerLogic.rowSubtitle(state.models[2], duplicateLabel = false))
        assertNull(ModelPickerLogic.rowSubtitle(state.models[0], duplicateLabel = false))
        assertTrue(ModelPickerLogic.duplicateLabels(emptyList()).isEmpty())
    }

    @Test fun duplicateDetectionUsesTheCatalogNotTheFilteredSlice() {
        val initial = ModelPickerLogic.parse(
            payload(
                models = listOf(
                    mapOf("id" to "m-a", "label" to "Same Name"),
                    mapOf("id" to "m-b", "label" to "Same Name"),
                    mapOf("id" to "m-c", "label" to "Unique"),
                ),
            ),
        )
        val delta = (payload(revision = 2) - "models") + ("baseRevision" to 1)
        val filtered = ModelPickerLogic.parse(delta + ("visible" to intArrayOf(2)), initial)
        assertEquals(setOf("Same Name"), ModelPickerLogic.duplicateLabels(filtered.catalog))
        assertTrue(ModelPickerLogic.duplicateLabels(filtered.models).isEmpty())
    }

    @Test fun contentDescriptionCarriesDescriptionAndFullIdentifier() {
        val item = ModelPickerItem(id = "gemini-2.5-pro", label = "Gemini 2.5 Pro", description = "Default model")
        assertEquals("Gemini 2.5 Pro, Default model, gemini-2.5-pro", ModelPickerLogic.rowContentDescription(item))
        assertEquals("Gemini 2.5 Pro, gemini-2.5-pro", ModelPickerLogic.rowContentDescription(item.copy(description = null)))
        assertEquals("m2", ModelPickerLogic.rowContentDescription(ModelPickerItem(id = "m2", label = "m2", description = null)))
        val longLabel = "Long ".repeat(40).trim()
        val long = ModelPickerItem(id = "long-id", label = longLabel, description = null)
        assertEquals("$longLabel, long-id", ModelPickerLogic.rowContentDescription(long))
    }

    @Test fun redrawGuardsIgnoreStaleRevisionsAndIdenticalStates() {
        val first = ModelPickerLogic.parse(payload(revision = 5))
        assertTrue(ModelPickerLogic.shouldApply(hasRendered = false, current = ModelPickerState(), next = first))

        val same = ModelPickerLogic.parse(payload(revision = 5))
        assertFalse(ModelPickerLogic.shouldApply(hasRendered = true, current = first, next = same))

        val stale = ModelPickerLogic.parse(payload(revision = 4, current = "claude-sonnet-4"))
        assertFalse(ModelPickerLogic.shouldApply(hasRendered = true, current = first, next = stale))

        val updatedSameRevision = ModelPickerLogic.parse(payload(revision = 5, enabled = false))
        assertTrue(ModelPickerLogic.shouldApply(hasRendered = true, current = first, next = updatedSameRevision))

        val newer = ModelPickerLogic.parse(payload(revision = 6, current = "claude-sonnet-4"))
        assertTrue(ModelPickerLogic.shouldApply(hasRendered = true, current = first, next = newer))
    }

    @Test fun pickTargetRespectsEnabledDisposedAndBounds() {
        val enabledState = ModelPickerLogic.parse(payload(revision = 9, enabled = true))
        val disabledState = enabledState.copy(enabled = false)

        val id = "claude-sonnet-4"
        assertEquals(9 to id, ModelPickerLogic.pickTarget(false, enabledState, 1, 9, id))
        assertNull(ModelPickerLogic.pickTarget(true, enabledState, 1, 9, id))
        assertNull(ModelPickerLogic.pickTarget(false, disabledState, 1, 9, id))
        assertNull(ModelPickerLogic.pickTarget(false, enabledState, -1, 9, id))
        assertNull(ModelPickerLogic.pickTarget(false, enabledState, 2, 9, id))
        assertNull(ModelPickerLogic.pickTarget(false, enabledState, 1, 8, id))
        assertNull(ModelPickerLogic.pickTarget(false, enabledState, 1, 9, "other"))
        assertNull(ModelPickerLogic.pickTarget(false, enabledState, 0, 9, "gemini-2.5-pro"))

        assertTrue(ModelPickerLogic.isSelected(enabledState, enabledState.models[0]))
        assertFalse(ModelPickerLogic.isSelected(enabledState, enabledState.models[1]))
    }

    @Test fun filteredRendersReferToTheOriginalCatalogAndCanClearTheFilter() {
        val initial = ModelPickerLogic.parse(payload())
        val delta = (payload(revision = 2) - "models") + ("baseRevision" to 1)
        val filtered = ModelPickerLogic.parse(delta + ("visible" to intArrayOf(1)), initial)
        assertSame(initial.catalog, filtered.catalog)
        assertSame(initial.models[1], filtered.models.single())
        assertEquals(2 to "claude-sonnet-4", ModelPickerLogic.pickTarget(false, filtered, 0, 2, "claude-sonnet-4"))
        val cleared = ModelPickerLogic.parse((payload(revision = 3) - "models") + ("baseRevision" to 2), filtered)
        assertSame(initial.catalog, cleared.models)
        val replaced = ModelPickerLogic.parse(
            payload(revision = 4, models = listOf(mapOf("id" to "new"))) + ("visible" to intArrayOf(0)),
            cleared,
        )
        assertEquals("new", replaced.models.single().id)
    }

    @Test fun deltasRequireTheRightViewStateAndValidIndices() {
        val initial = ModelPickerLogic.parse(payload())
        val delta = (payload(revision = 2) - "models") + ("baseRevision" to 1)
        assertThrows(IllegalArgumentException::class.java) { ModelPickerLogic.parse(delta) }
        assertThrows(IllegalArgumentException::class.java) {
            ModelPickerLogic.parse(delta + ("baseRevision" to 0), initial)
        }
        assertThrows(IndexOutOfBoundsException::class.java) {
            ModelPickerLogic.parse(delta + ("visible" to intArrayOf(2)), initial)
        }
    }

    @Test fun heightAndAlphaHelpersMatchHostSpec() {
        assertEquals(0, ModelPickerLogic.preferredHeightDp(-1))
        assertEquals(68, ModelPickerLogic.preferredHeightDp(1))
        assertEquals(340, ModelPickerLogic.preferredHeightDp(5))
        assertEquals(340, ModelPickerLogic.preferredHeightDp(12))

        assertEquals(0x1A60A5FA, ModelPickerLogic.withAlpha(0xFF60A5FA.toInt(), 0x1A))
        assertEquals(0x0060A5FA, ModelPickerLogic.withAlpha(0xFF60A5FA.toInt(), -5))
        assertEquals(0xFF60A5FA.toInt(), ModelPickerLogic.withAlpha(0x0060A5FA, 300))
    }

    @Test fun textScaleParsingAndLargeFontSizing() {
        assertEquals(1f, ModelPickerLogic.parseTextScale(null))
        assertEquals(1f, ModelPickerLogic.parseTextScale(Double.NaN))
        assertEquals(1f, ModelPickerLogic.parseTextScale(Double.POSITIVE_INFINITY))
        assertEquals(0.8f, ModelPickerLogic.parseTextScale(0.2))
        assertEquals(3.0f, ModelPickerLogic.parseTextScale(5.0))
        assertEquals(1.5f, ModelPickerLogic.parseTextScale(1.5))

        assertFalse(ModelPickerLogic.isLargeText(1.0f))
        assertFalse(ModelPickerLogic.isLargeText(1.375f))
        assertTrue(ModelPickerLogic.isLargeText(1.5f))
        assertTrue(ModelPickerLogic.isLargeText(2.0f))

        assertEquals(68, ModelPickerLogic.rowHeightDp(1.0f))
        assertEquals(68, ModelPickerLogic.rowHeightDp(1.3f))
        assertEquals(125, ModelPickerLogic.rowHeightDp(1.5f))
        assertEquals(160, ModelPickerLogic.rowHeightDp(2.0f))
        assertEquals(320, ModelPickerLogic.preferredHeightDp(2, 2.0f))
        assertEquals(400, ModelPickerLogic.preferredHeightDp(3, 2.0f))

        val normal = ModelPickerLogic.parse(payload(revision = 1) + ("textScale" to 1.0))
        val large = ModelPickerLogic.parse(payload(revision = 2) + ("textScale" to 2.0))
        assertEquals(1.0f, normal.textScale)
        assertEquals(2.0f, large.textScale)
        assertTrue(ModelPickerLogic.shouldApply(hasRendered = true, current = normal, next = large))
    }

    @Test fun reuseVisibleKeepsTheFilteredModelsReferenceAndAppliesControlUpdates() {
        val initial = ModelPickerLogic.parse(payload())
        val filtered = ModelPickerLogic.parse(
            (payload(revision = 2) - "models") + ("baseRevision" to 1) + ("visible" to intArrayOf(1)),
            initial,
        )
        val reuse = (payload(revision = 3, current = "claude-sonnet-4", enabled = false) - "models") +
            ("baseRevision" to 2) + ("reuseVisible" to true)
        val next = ModelPickerLogic.parse(reuse, filtered)
        // The acknowledged delta reuses the exact filtered list, not a rebuilt copy.
        assertSame(filtered.models, next.models)
        assertSame(filtered.catalog, next.catalog)
        assertEquals(3, next.revision)
        assertEquals("claude-sonnet-4", next.current)
        assertFalse(next.enabled)
        assertEquals(listOf("claude-sonnet-4"), next.models.map { it.id })
        assertTrue(ModelPickerLogic.isSelected(next, next.models.single()))
        assertNull(ModelPickerLogic.pickTarget(false, next, 0, 3, "claude-sonnet-4"))
    }

    @Test fun omittingReuseVisibleResetsTheVisibleSliceToTheCatalog() {
        val initial = ModelPickerLogic.parse(payload())
        val filtered = ModelPickerLogic.parse(
            (payload(revision = 2) - "models") + ("baseRevision" to 1) + ("visible" to intArrayOf(1)),
            initial,
        )
        assertEquals(1, filtered.models.size)
        // Without the field a delta resets the slice back to the full catalog.
        val reset = ModelPickerLogic.parse((payload(revision = 3) - "models") + ("baseRevision" to 2), filtered)
        assertSame(initial.catalog, reset.catalog)
        assertSame(reset.catalog, reset.models)
        assertEquals(2, reset.models.size)
    }

    @Test fun reuseVisibleRejectsFullCatalogVisibleSliceAndStaleBase() {
        val initial = ModelPickerLogic.parse(payload())
        val filtered = ModelPickerLogic.parse(
            (payload(revision = 2) - "models") + ("baseRevision" to 1) + ("visible" to intArrayOf(1)),
            initial,
        )
        val reuse = (payload(revision = 3) - "models") + ("baseRevision" to 2) + ("reuseVisible" to true)
        assertThrows(IllegalArgumentException::class.java) {
            ModelPickerLogic.parse(reuse + ("models" to listOf(mapOf("id" to "x"))), filtered)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ModelPickerLogic.parse(reuse + ("visible" to intArrayOf(0)), filtered)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ModelPickerLogic.parse((reuse - "baseRevision") + ("baseRevision" to 1), filtered)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ModelPickerLogic.parse((reuse - "revision") + ("revision" to 2), filtered)
        }
        assertThrows(IllegalArgumentException::class.java) { ModelPickerLogic.parse(reuse) }
    }
}
