package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.res.AssetManager
import android.graphics.Typeface

/** Shared loader for the application's bundled fonts, including VF defaults. */
object NativeBundledFont {
    const val NOTO_SANS_SC = "NotoSansSC"
    const val NOTO_SANS_SC_FILE = "assets/fonts/NotoSansSC-VF.ttf"

    fun load(assets: AssetManager, family: String, assetPath: (String) -> String): Typeface {
        val file = when (family) {
            "DshIcons" -> "assets/fonts/DshIcons.ttf"
            NOTO_SANS_SC -> NOTO_SANS_SC_FILE
            "JetBrainsMono" -> "assets/fonts/JetBrainsMono-Regular.ttf"
            "MapleMonoNF" -> "assets/fonts/MapleMono-NF-CN-Regular.ttf"
            else -> throw IllegalArgumentException("Unknown font family: $family")
        }
        val builder = Typeface.Builder(assets, assetPath(file))
        if (family == NOTO_SANS_SC) {
            // This bundled VF's fvar default is 100, not the UI's regular 400.
            builder.setFontVariationSettings("'wght' 400").setWeight(400)
        }
        return checkNotNull(builder.build())
    }
}
