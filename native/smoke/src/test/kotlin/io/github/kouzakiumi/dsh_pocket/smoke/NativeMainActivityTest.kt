package io.github.kouzakiumi.dsh_pocket.smoke

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class NativeMainActivityTest {
    @get:Rule val compose = createAndroidComposeRule<NativeMainActivity>()

    @Test fun typedRouteCanChangeAppearanceWithoutFlutter() {
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasTestTag("theme-mode")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("theme-mode").performClick()
        compose.onNodeWithTag("mode-dark").performClick().assertIsSelected()
        compose.onNodeWithTag("mode-light").performClick().assertIsSelected()
    }
}
