package io.github.kouzakiumi.dsh_pocket.settings

import android.os.Build
import android.view.Window
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.dshContrastRatio

/** Only the owner of a full window may update its system bars. Theme swatches and
 * the Studio's nested dark/light previews must never change the enclosing window. */
@Composable
fun ThemeWindowBars(window: Window) {
    val surfaces = DshThemeTokens.surfaces
    val page = MaterialTheme.colorScheme.background
    val top = surfaces.backdropTop.compositeOver(page)
    val bottom = surfaces.backdropBottom.compositeOver(page)
    val controller = remember(window) { WindowCompat.getInsetsController(window, window.decorView) }
    SideEffect {
        controller.isAppearanceLightStatusBars = prefersDarkIcons(top)
        controller.isAppearanceLightNavigationBars = prefersDarkIcons(bottom)
        // On 26–28 edge-to-edge installs a fixed button-bar scrim from the OS theme.
        // Newer systems retain their own gesture and three-button contrast protection.
        if (Build.VERSION.SDK_INT < 29) {
            @Suppress("DEPRECATION")
            window.navigationBarColor = bottom.toArgb()
        }
    }
}

private fun prefersDarkIcons(background: Color) =
    dshContrastRatio(background, Color.Black) >= dshContrastRatio(background, Color.White)
