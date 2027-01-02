package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey

class DshThemeAndComponentsTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun translucentSurfaceKeepsItsCentreClearOfShadowsAndOpaqueFallbacks() {
        val tint = mutableStateOf(Color.Transparent)
        rule.setContent {
            DshTheme(darkTheme = true) {
                val style = DshThemeTokens.surfaces.chrome.copy(
                    fill = tint.value, fallbackFill = Color.Black, blurSigmaDp = 0f,
                )
                Box(Modifier.size(96.dp).testTag("wall").background(Color.White),
                    contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Box(Modifier.size(60.dp).dshGlassSurface(CircleShape, style, blurEnabled = false))
                }
            }
        }
        fun centre() = rule.onNodeWithTag("wall").captureToImage().toPixelMap().let {
            it[it.width / 2, it.height / 2]
        }
        assertEquals(1f, centre().red, .02f)
        rule.runOnIdle { tint.value = Color.Red.copy(alpha = .50f) }
        assertEquals(1f, centre().red, .02f)
        assertEquals(.50f, centre().green, .02f)
    }

    @Test
    fun narrowSettingsRowStacksOnlyLongValuesAndKeepsLabelsReadableAtLargeFontScale() {
        val longValue = "Gemini Pro · High"
        var value by mutableStateOf(longValue)
        var clicks = 0
        rule.setContent {
            DshTheme(darkTheme = true, themePack = ThemePack.PAPER) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.8f)) {
                    Column(Modifier.width(272.dp)) {
                        DshSettingsRow(
                            "规划模型", Modifier.testTag("model"), subtitle = "Planner",
                            leading = { Text("A") }, value = value, onClick = { clicks++ },
                        )
                    }
                }
            }
        }

        fun readableBounds(text: String): Rect {
            val node = rule.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            // GetTextLayoutResult can lay out the paragraph at the parent's maximum
            // width. Compare actual line extents with the visible node instead.
            val visible = node.fetchSemanticsNode().boundsInRoot
            assertTrue(text, (0 until layout.lineCount).all {
                layout.getLineRight(it) - layout.getLineLeft(it) <= visible.width + 1f &&
                    layout.getLineBottom(it) <= visible.height + 1f
            })
            assertTrue(text, layout.getLineEnd(layout.lineCount - 1) == text.length)
            assertTrue(text, (0 until layout.lineCount).none(layout::isLineEllipsized))
            return visible
        }
        assertTrue(readableBounds("规划模型").bottom <= readableBounds("Planner").top)
        assertTrue(readableBounds("Planner").bottom < readableBounds(longValue).top)
        rule.onNodeWithTag("model").performClick()
        rule.runOnIdle {
            assertEquals(1, clicks)
            value = "OK"
        }
        assertTrue(readableBounds("规划模型").right < readableBounds("OK").left)
        assertTrue(readableBounds("OK").top < readableBounds("Planner").bottom)
    }

    @Test
    fun darkThemeSettingsSectionProvidesOnSurfaceContentColor() {
        var observed: androidx.compose.ui.graphics.Color? = null
        var expected: androidx.compose.ui.graphics.Color? = null
        rule.setContent {
            DshTheme(darkTheme = true) {
                expected = MaterialTheme.colorScheme.onSurface
                DshSettingsSection(title = "Group") {
                    observed = androidx.compose.material3.LocalContentColor.current
                    Text("Label")
                }
            }
        }
        assertEquals(expected, observed)
        assertTrue(observed != androidx.compose.ui.graphics.Color.Black)
    }

    @Test
    fun dshThemeProvidesLightDarkAndThemePackTokens() {
        var darkObserved: Boolean? = null
        var packObserved: String? = null
        var lightPrimary: Long? = null
        var darkPrimary: Long? = null

        rule.setContent {
            var dark by remember { mutableStateOf(false) }
            var pack by remember { mutableStateOf<ThemePack?>(null) }
            DshTheme(darkTheme = dark, themePack = pack) {
                darkObserved = DshThemeTokens.isDark
                packObserved = DshThemeTokens.style.packId
                if (dark) {
                    darkPrimary = MaterialTheme.colorScheme.primary.value.toLong()
                } else {
                    lightPrimary = MaterialTheme.colorScheme.primary.value.toLong()
                }
                Button(onClick = {
                    dark = true
                    pack = ThemePack.PAPER
                }) {
                    Text("Switch")
                }
            }
        }

        assertEquals(false, darkObserved)
        assertEquals(null, packObserved)
        rule.onNodeWithText("Switch").performClick()
        rule.waitForIdle()
        assertEquals(true, darkObserved)
        assertEquals("paper", packObserved)
        assertTrue(lightPrimary != darkPrimary)
    }

    @Test
    fun confirmDialogInvokesConfirmAndDismiss() {
        var confirmed = 0
        var dismissed = 0

        rule.setContent {
            DshTheme(darkTheme = false) {
                DshConfirmDialog(
                    title = "Delete item",
                    message = "This cannot be undone.",
                    confirmLabel = "Delete",
                    dismissLabel = "Cancel",
                    destructive = true,
                    onConfirm = { confirmed++ },
                    onDismiss = { dismissed++ },
                )
            }
        }

        rule.onNodeWithText("Delete item").assertIsDisplayed()
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(1, confirmed)
        assertEquals(1, dismissed)
    }

    @Test
    fun holdToConfirmDialogRejectsEarlyReleaseAndConfirmsAfterHold() {
        var confirmed = 0

        rule.mainClock.autoAdvance = false
        rule.setContent {
            DshTheme(darkTheme = true) {
                DshHoldToConfirmDialog(
                    title = "Reset runtime",
                    message = "Hold to confirm reset.",
                    confirmLabel = "Hold to reset",
                    holdingLabel = "Keep holding",
                    dismissLabel = "Cancel",
                    holdDurationMs = 1000L,
                    onConfirm = { confirmed++ },
                    onDismiss = {},
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithText("Hold to confirm reset.").assertIsDisplayed()
        assertTrue(
            rule.onNodeWithText("Hold to confirm reset.").fetchSemanticsNode().size.height > 0,
        )

        val button = rule.onNodeWithTag("dsh_hold_confirm_button")
        button.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(300L)
        button.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(250L)
        assertEquals(0, confirmed)

        button.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(1100L)
        assertEquals(1, confirmed)
        button.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(200L)
        assertEquals(1, confirmed)
        rule.mainClock.autoAdvance = true
    }

    @Test
    fun bundledFontUsesTheStandaloneAssetPath() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val font = DshBundledFontLoader.loadBundledTypeface(assets, FontResolver.FAMILY_NOTO_SANS_SC)
        if (android.os.Build.VERSION.SDK_INT >= 28) assertEquals(400, font.weight)
        val bundled = DshBundledFontLoader.loadBundledFontFamily(assets, FontResolver.FAMILY_JETBRAINS_MONO)
        assertTrue(bundled != null)
        rule.setContent {
            DshTheme(darkTheme = false) {
                val style = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodyMedium)
                assertEquals(bundled, style.fontFamily)
            }
        }
    }

    @Test
    fun secretInputIsMaskedAndEmptyAfterStateRestoration() {
        val state = StateRestorationTester(rule)
        state.setContent {
            DshTheme(darkTheme = false) {
                DshSecretInputDialog("Key", "Save", "Cancel", "Show", "Hide", {}, {})
            }
        }
        rule.onNodeWithContentDescription("Show").performClick()
        rule.onNodeWithTag("dsh_secret_input").performTextInput("temporary")
        state.emulateSavedInstanceStateRestore()
        rule.onNodeWithContentDescription("Show").assertIsDisplayed()
        rule.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun secretInputDialogTogglesVisibilityAndValidatesEmptyInput() {
        var submitted: String? = null

        rule.setContent {
            DshTheme(darkTheme = false) {
                DshSecretInputDialog(
                    title = "API Key",
                    confirmLabel = "Save",
                    dismissLabel = "Cancel",
                    showSecretContentDescription = "Show secret",
                    hideSecretContentDescription = "Hide secret",
                    onConfirm = { submitted = it },
                    onDismiss = {},
                )
            }
        }

        rule.onNodeWithText("Save").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Show secret").performClick()
        rule.onNodeWithContentDescription("Hide secret").assertIsDisplayed()
        rule.onNodeWithTag("dsh_secret_input").performTextInput("sk-123")
        rule.onNodeWithText("Save").assertIsEnabled().performClick()
        assertEquals("sk-123", submitted)
    }

    @Test
    fun multilineTextDialogRespectsMaxLength() {
        var submitted: String? = null

        rule.setContent {
            DshTheme(darkTheme = false) {
                DshMultilineTextDialog(
                    title = "Notes",
                    confirmLabel = "Apply",
                    dismissLabel = "Cancel",
                    maxLength = 5,
                    onConfirm = { submitted = it },
                    onDismiss = {},
                )
            }
        }

        rule.onNodeWithTag("dsh_multiline_input").performTextInput("abcdefgh")
        rule.onNodeWithText("5/5").assertIsDisplayed()
        rule.onNodeWithText("Apply").performClick()
        assertEquals("abcde", submitted)
    }

    @Test
    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    fun bottomSheetAndSettingsScaffoldRenderAndToggle() {
        var toggled by mutableStateOf(false)
        var sheetVisible by mutableStateOf(false)
        var backClicks by mutableIntStateOf(0)

        rule.setContent {
            DshTheme(darkTheme = false) {
                DshSettingsScaffold(
                    title = "Appearance",
                    onNavigateBack = { backClicks++ },
                    backContentDescription = "Back",
                ) {
                    item {
                        DshSettingsSection(title = "Display") {
                            DshSettingsSwitchRow(
                                title = "Glass blur",
                                checked = toggled,
                                onCheckedChange = { toggled = it },
                            )
                            DshSettingsDivider()
                            DshSettingsValueRow(
                                title = "Theme pack",
                                value = "Paper",
                                onClick = { sheetVisible = true },
                            )
                        }
                    }
                }
                if (sheetVisible) {
                    DshBottomSheet(
                        onDismissRequest = { sheetVisible = false },
                        title = "Choose theme",
                        showDragHandle = false,
                        closeContentDescription = "Close",
                    ) {
                        DshSheetGroup(title = "Built-in") {
                            DshSettingsRow(title = "Paper & Ink", onClick = { sheetVisible = false })
                        }
                    }
                }
            }
        }

        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backClicks)

        assertFalse(toggled)
        rule.onNodeWithText("Glass blur").performClick()
        assertTrue(toggled)

        rule.onNodeWithText("Theme pack").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Choose theme").assertIsDisplayed()
        rule.onNodeWithText("Paper & Ink").performClick()
        rule.waitForIdle()
        assertFalse(sheetVisible)
    }

    @Test
    fun settingsScaffoldShowsLargeTitleThenRevealsCompactTitleOnScroll() {
        val listState = androidx.compose.foundation.lazy.LazyListState()
        rule.setContent {
            DshTheme(darkTheme = false) {
                DshSettingsScaffold(title = "Appearance", listState = listState) {
                    item { DshSettingsSection { DshSettingsRow("Theme pack") } }
                    items(25) { idx -> DshSettingsSection { DshSettingsRow("Row $idx") } }
                }
            }
        }
        rule.onNodeWithText("Appearance").assertIsDisplayed()
        rule.onNodeWithTag("dsh-settings-compact-title").assertDoesNotExist()
        rule.runOnIdle { listState.requestScrollToItem(2) }
        rule.waitForIdle()
        rule.onNodeWithTag("dsh-settings-compact-title").assertIsDisplayed()
    }

    @Test
    fun squircleShapeCreatesValidContinuousOutlinesOnAndroid() {
        val density = androidx.compose.ui.unit.Density(2f)
        val squircle = DshShapeTokens.cornerShape(20f, style = ThemeCornerStyle.squircle)
        val normal = squircle.createOutline(
            androidx.compose.ui.geometry.Size(120f, 80f),
            androidx.compose.ui.unit.LayoutDirection.Ltr,
            density,
        )
        assertTrue(normal is androidx.compose.ui.graphics.Outline.Generic)

        val tail = DshShapeTokens.cornerShape(20f, 20f, 4f, 20f, style = ThemeCornerStyle.squircle)
        val rtl = tail.createOutline(
            androidx.compose.ui.geometry.Size(36f, 28f),
            androidx.compose.ui.unit.LayoutDirection.Rtl,
            density,
        )
        assertTrue(rtl is androidx.compose.ui.graphics.Outline.Generic)
    }

    @Test
    fun settingsSwitchRowExposesSingleToggleNodeAndTogglesOptimistically() {
        var value by mutableStateOf(true)
        rule.setContent {
            DshTheme(darkTheme = false) {
                DshSettingsSection {
                    DshSettingsSwitchRow(
                        title = "Optimistic blur",
                        checked = value,
                        onCheckedChange = { value = it },
                        modifier = Modifier.testTag("flutter-switch-row"),
                    )
                }
            }
        }
        rule.onNodeWithTag("flutter-switch-row").assertIsOn().assertHasClickAction()
        // Child Switch does not publish a second merged toggle node; switch count is 1.
        assertEquals(1, rule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        rule.onNodeWithTag("flutter-switch-row").performClick()
        rule.onNodeWithTag("flutter-switch-row").assertIsOff()
        assertFalse(value)
    }

    @Test
    fun disabledSettingsRowHasDisabledSemanticsAndIgnoresClicks() {
        var enabled by mutableStateOf(false)
        var clicks = 0

        rule.setContent {
            DshTheme(darkTheme = false) {
                Column {
                    DshSettingsRow(
                        title = "Locked setting",
                        modifier = Modifier.testTag("disabled_row"),
                        enabled = enabled,
                        onClick = { clicks++ },
                    )
                    DshSettingsRow(
                        title = "Locked static row",
                        modifier = Modifier.testTag("disabled_static_row"),
                        enabled = false,
                    )
                }
            }
        }

        val row = rule.onNodeWithTag("disabled_row")
        row.assertIsNotEnabled()
        row.performTouchInput { click() }
        rule.onNodeWithTag("disabled_static_row").assertIsNotEnabled()
        rule.waitForIdle()
        assertEquals(0, clicks)

        enabled = true
        rule.waitForIdle()
        row.assertIsEnabled().performClick()
        assertEquals(1, clicks)

        enabled = false
        rule.waitForIdle()
        row.assertIsNotEnabled()
        row.performTouchInput { click() }
        rule.waitForIdle()
        assertEquals(1, clicks)
    }
}
