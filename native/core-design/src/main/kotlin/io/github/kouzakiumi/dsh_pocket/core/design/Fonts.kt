package io.github.kouzakiumi.dsh_pocket.core.design

import android.content.res.AssetManager
import android.graphics.Typeface as AndroidTypeface
import android.os.Build
import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import java.io.File

/**
 * User UI font preference matching `UiFontChoice` persistence values.
 * [followTheme] defers font family selection to the active [ThemePack].
 */
enum class UiFontChoice(val prefValue: String) {
    followTheme("followTheme"),
    system("system"),
    sourceHan("sourceHan");

    companion object {
        fun fromPref(value: String?): UiFontChoice =
            values().firstOrNull { it.prefValue == value } ?: followTheme
    }
}

/**
 * User monospace font preference matching `MonoFontChoice` persistence values.
 * [followTheme] defers code font selection to the active [ThemePack].
 */
enum class MonoFontChoice(val prefValue: String) {
    followTheme("followTheme"),
    jetBrains("jetBrains"),
    maple("maple"),
    system("system");

    companion object {
        fun fromPref(value: String?): MonoFontChoice =
            values().firstOrNull { it.prefValue == value } ?: followTheme
    }
}

/** Active user font choices. Defaults to following the theme pack for both roles. */
@Immutable
data class FontConfig(
    val uiFont: UiFontChoice = UiFontChoice.followTheme,
    val monoFont: MonoFontChoice = MonoFontChoice.followTheme,
)

/**
 * Pure descriptor for a resolved font family so resolution, priority, and picker previews
 * can be verified cleanly on JVM tests without loading Android Typefaces.
 */
sealed interface FontDescriptor {
    /** System default sans-serif. */
    data object SystemSans : FontDescriptor

    /** System serif. */
    data object Serif : FontDescriptor

    /** System monospace. */
    data object SystemMono : FontDescriptor

    /** A bundled or named family (e.g., `NotoSansSC`, `JetBrainsMono`, `MapleMonoNF`). */
    data class Named(val family: String) : FontDescriptor

    /** A custom font file bundled inside a theme pack. */
    data class ThemePackFont(
        val packId: String,
        val fileName: String,
        val assetRevision: Int,
        val loadedFamily: String? = null,
    ) : FontDescriptor
}

/**
 * Resolved text metrics after combining [FontConfig] and [ThemePack.typography].
 * Explicit user choices override the font family only; non-family pack metrics stay intact.
 */
data class ResolvedTextRole(
    val descriptor: FontDescriptor,
    val sizeMultiplier: Double = 1.0,
    val lineHeight: Double? = null,
    val letterSpacingSp: Double? = null,
    val fontWeight: Int? = null,
    val disableLigatures: Boolean = false,
)

/**
 * Priority resolver implementing the `followTheme` contract:
 * 1. Explicit user choice (`system`, `sourceHan`, `jetBrains`, `maple`) always wins over pack fonts.
 * 2. Under `followTheme`, the active pack's role (`uiFont`, `readingFont`, `headingFont`, `codeFont`) wins.
 * 3. Non-family metrics (scale, line height, letter spacing, heading weight) always apply from the pack.
 * 4. Picker preview helpers always reflect the pack role independently of the user's current choice.
 */
object FontResolver {
    const val FAMILY_NOTO_SANS_SC = "NotoSansSC"
    const val FAMILY_JETBRAINS_MONO = "JetBrainsMono"
    const val FAMILY_MAPLE_MONO_NF = "MapleMonoNF"
    const val FAMILY_DSH_ICONS = "DshIcons"
    const val MONO_DISABLE_LIGATURES = "'calt' 0, 'liga' 0"

    fun explicitUiDescriptor(choice: UiFontChoice): FontDescriptor? = when (choice) {
        UiFontChoice.followTheme -> null
        UiFontChoice.system -> FontDescriptor.SystemSans
        UiFontChoice.sourceHan -> FontDescriptor.Named(FAMILY_NOTO_SANS_SC)
    }

    fun explicitMonoDescriptor(choice: MonoFontChoice): FontDescriptor? = when (choice) {
        MonoFontChoice.followTheme -> null
        MonoFontChoice.jetBrains -> FontDescriptor.Named(FAMILY_JETBRAINS_MONO)
        MonoFontChoice.maple -> FontDescriptor.Named(FAMILY_MAPLE_MONO_NF)
        MonoFontChoice.system -> FontDescriptor.SystemMono
    }

    fun resolvePackRole(
        role: String,
        pack: ThemePack?,
        loadedFonts: Map<String, String> = emptyMap(),
    ): FontDescriptor = when (role) {
        "system" -> FontDescriptor.SystemSans
        "serif" -> FontDescriptor.Serif
        "mono", "monospace" -> FontDescriptor.SystemMono
        "JetBrainsMono" -> FontDescriptor.Named(FAMILY_JETBRAINS_MONO)
        else -> {
            if (pack != null && ThemeTypographySpec.isCustomFontAsset(role)) {
                FontDescriptor.ThemePackFont(
                    packId = pack.id,
                    fileName = role,
                    assetRevision = pack.assetRevision,
                    loadedFamily = loadedFonts[role],
                )
            } else {
                loadedFonts[role]?.let { FontDescriptor.Named(it) } ?: FontDescriptor.SystemSans
            }
        }
    }

    fun resolvePackCodeRole(
        role: String,
        pack: ThemePack?,
        loadedFonts: Map<String, String> = emptyMap(),
    ): FontDescriptor = when (role) {
        "mono", "monospace" -> FontDescriptor.SystemMono
        "JetBrainsMono" -> FontDescriptor.Named(FAMILY_JETBRAINS_MONO)
        else -> {
            if (pack != null && ThemeTypographySpec.isCustomFontAsset(role)) {
                FontDescriptor.ThemePackFont(
                    packId = pack.id,
                    fileName = role,
                    assetRevision = pack.assetRevision,
                    loadedFamily = loadedFonts[role],
                )
            } else {
                FontDescriptor.Named(FAMILY_JETBRAINS_MONO)
            }
        }
    }

    fun resolveUi(
        config: FontConfig,
        pack: ThemePack?,
        loadedFonts: Map<String, String> = emptyMap(),
        roleOverride: String? = null,
    ): FontDescriptor {
        explicitUiDescriptor(config.uiFont)?.let { return it }
        val role = roleOverride ?: pack?.typography?.uiFont ?: "system"
        return resolvePackRole(role, pack, loadedFonts)
    }

    fun resolveReading(
        config: FontConfig,
        pack: ThemePack?,
        loadedFonts: Map<String, String> = emptyMap(),
    ): ResolvedTextRole {
        val spec = pack?.typography ?: ThemeTypographySpec()
        val descriptor = explicitUiDescriptor(config.uiFont)
            ?: resolvePackRole(spec.readingFont, pack, loadedFonts)
        return ResolvedTextRole(
            descriptor = descriptor,
            sizeMultiplier = spec.readingScale,
            lineHeight = if (pack != null) spec.readingLineHeight else null,
            letterSpacingSp = spec.readingLetterSpacing.takeIf { it != 0.0 },
        )
    }

    fun resolveHeading(
        config: FontConfig,
        pack: ThemePack?,
        loadedFonts: Map<String, String> = emptyMap(),
    ): ResolvedTextRole {
        val spec = pack?.typography ?: ThemeTypographySpec()
        val descriptor = explicitUiDescriptor(config.uiFont)
            ?: resolvePackRole(spec.headingFont, pack, loadedFonts)
        return ResolvedTextRole(
            descriptor = descriptor,
            sizeMultiplier = spec.headingScale,
            letterSpacingSp = spec.headingLetterSpacing.takeIf { it != 0.0 },
            fontWeight = spec.headingWeight,
        )
    }

    fun resolveHeaderTitle(
        config: FontConfig,
        pack: ThemePack?,
        loadedFonts: Map<String, String> = emptyMap(),
    ): ResolvedTextRole {
        val headerRole = pack?.components?.headerTitleFont ?: ThemeHeaderTitleFont.ui
        return when (headerRole) {
            ThemeHeaderTitleFont.ui -> ResolvedTextRole(
                descriptor = explicitUiDescriptor(config.uiFont) ?: FontDescriptor.SystemSans,
            )
            ThemeHeaderTitleFont.heading -> ResolvedTextRole(
                descriptor = resolveUi(config, pack, loadedFonts, roleOverride = pack?.typography?.headingFont),
            )
            ThemeHeaderTitleFont.code -> resolveCode(config, pack, loadedFonts, applyScale = false)
        }
    }

    fun resolveCode(
        config: FontConfig,
        pack: ThemePack?,
        loadedFonts: Map<String, String> = emptyMap(),
        applyScale: Boolean = true,
    ): ResolvedTextRole {
        val spec = pack?.typography ?: ThemeTypographySpec()
        val descriptor = explicitMonoDescriptor(config.monoFont)
            ?: resolvePackCodeRole(spec.codeFont, pack, loadedFonts)
        return ResolvedTextRole(
            descriptor = descriptor,
            sizeMultiplier = if (applyScale) spec.codeScale else 1.0,
            disableLigatures = true,
        )
    }

    /** Always previews the pack's UI font role regardless of the active user choice. */
    fun previewPackUi(
        pack: ThemePack?,
        loadedFonts: Map<String, String> = emptyMap(),
    ): FontDescriptor = resolvePackRole(pack?.typography?.uiFont ?: "system", pack, loadedFonts)

    /** Always previews the pack's code font role regardless of the active user choice. */
    fun previewPackMono(
        pack: ThemePack?,
        loadedFonts: Map<String, String> = emptyMap(),
    ): FontDescriptor = resolvePackCodeRole(pack?.typography?.codeFont ?: "JetBrainsMono", pack, loadedFonts)
}

/** Loads bundled app fonts and theme-pack disk font files safely across API 26+. */
object DshBundledFontLoader {
    private const val NOTO_SANS_SC_FILE = "assets/fonts/NotoSansSC-VF.ttf"
    private const val DSH_ICONS_FILE = "assets/fonts/DshIcons.ttf"
    private const val JETBRAINS_MONO_FILE = "assets/fonts/JetBrainsMono-Regular.ttf"
    private const val MAPLE_MONO_FILE = "assets/fonts/MapleMono-NF-CN-Regular.ttf"

    private val familyCache = HashMap<String, FontFamily>()

    /**
     * Loads a bundled application font family from [assets].
     * Uses `setFontVariationSettings("'wght' 400")` on API 26+ and `setWeight(400)` on API 28+
     * because the bundled Noto Sans SC variable font defaults to weight 100.
     */
    fun loadBundledTypeface(
        assets: AssetManager,
        family: String,
        assetPath: (String) -> String = { it },
    ): AndroidTypeface {
        val file = when (family) {
            FontResolver.FAMILY_DSH_ICONS -> DSH_ICONS_FILE
            FontResolver.FAMILY_NOTO_SANS_SC -> NOTO_SANS_SC_FILE
            FontResolver.FAMILY_JETBRAINS_MONO -> JETBRAINS_MONO_FILE
            FontResolver.FAMILY_MAPLE_MONO_NF -> MAPLE_MONO_FILE
            else -> throw IllegalArgumentException("Unknown bundled font family: $family")
        }
        val builder = AndroidTypeface.Builder(assets, assetPath(file))
        if (family == FontResolver.FAMILY_NOTO_SANS_SC) {
            builder.setFontVariationSettings("'wght' 400")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                builder.setWeight(400)
            }
        }
        return checkNotNull(builder.build()) { "Failed to load bundled font: $family" }
    }

    /** Loads a validated theme-pack font file from disk, or returns null on failure. */
    fun loadDiskFontFamily(file: File): FontFamily? {
        if (!file.isFile || !file.canRead()) return null
        return try {
            val typeface = AndroidTypeface.createFromFile(file) ?: return null
            FontFamily(androidx.compose.ui.text.font.Typeface(typeface))
        } catch (_: RuntimeException) {
            null
        }
    }

    @Synchronized
    fun loadBundledFontFamily(
        assets: AssetManager,
        family: String,
        assetPath: (String) -> String = { it },
    ): FontFamily? {
        familyCache[family]?.let { return it }
        return try {
            val typeface = loadBundledTypeface(assets, family, assetPath)
            FontFamily(androidx.compose.ui.text.font.Typeface(typeface)).also { familyCache[family] = it }
        } catch (_: RuntimeException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** Resolves a [FontDescriptor] to a Compose [FontFamily] using optional preloaded families. */
    fun resolveComposeFamily(
        descriptor: FontDescriptor,
        families: Map<String, FontFamily> = emptyMap(),
        assets: AssetManager? = null,
        packFolderPath: String? = null,
    ): FontFamily = when (descriptor) {
        FontDescriptor.SystemSans -> FontFamily.SansSerif
        FontDescriptor.Serif -> FontFamily.Serif
        FontDescriptor.SystemMono -> FontFamily.Monospace
        is FontDescriptor.Named -> {
            families[descriptor.family]
                ?: assets?.let { loadBundledFontFamily(it, descriptor.family) }
                ?: if (descriptor.family == FontResolver.FAMILY_JETBRAINS_MONO ||
                    descriptor.family == FontResolver.FAMILY_MAPLE_MONO_NF
                ) {
                    FontFamily.Monospace
                } else {
                    FontFamily.SansSerif
                }
        }
        is FontDescriptor.ThemePackFont -> {
            descriptor.loadedFamily?.let { families[it] }
                ?: families[descriptor.fileName]
                ?: packFolderPath?.let { loadDiskFontFamily(File(it, descriptor.fileName)) }
                ?: FontFamily.SansSerif
        }
    }
}

/** Builds the base Material 3 [Typography] matching `AppType.textTheme`. */
fun buildDshTypography(
    fontConfig: FontConfig = FontConfig(),
    pack: ThemePack? = null,
    loadedFonts: Map<String, String> = emptyMap(),
    fontFamilies: Map<String, FontFamily> = emptyMap(),
    assets: AssetManager? = null,
): Typography {
    fun familyFor(descriptor: FontDescriptor): FontFamily =
        DshBundledFontLoader.resolveComposeFamily(
            descriptor = descriptor,
            families = fontFamilies,
            assets = assets,
            packFolderPath = pack?.folderPath,
        )

    val uiFamily = familyFor(FontResolver.resolveUi(fontConfig, pack, loadedFonts))
    val headingRole = FontResolver.resolveHeading(fontConfig, pack, loadedFonts)
    val headingFamily = familyFor(headingRole.descriptor)
    val headingScale = headingRole.sizeMultiplier.toFloat()
    val headingSpacing = headingRole.letterSpacingSp?.toFloat()
    val headingWeight = headingRole.fontWeight?.let { FontWeight(it) }

    fun heading(baseSize: Float, lineHeight: Float, defaultWeight: FontWeight): TextStyle = TextStyle(
        fontFamily = headingFamily,
        fontSize = (baseSize * headingScale).sp,
        lineHeight = (lineHeight * headingScale).sp,
        fontWeight = headingWeight ?: defaultWeight,
        letterSpacing = (headingSpacing ?: 0f).sp,
    )

    fun body(baseSize: Float, lineHeight: Float, weight: FontWeight = FontWeight.Normal, letterSpacing: Float = 0f): TextStyle =
        TextStyle(
            fontFamily = uiFamily,
            fontSize = baseSize.sp,
            lineHeight = lineHeight.sp,
            fontWeight = weight,
            letterSpacing = letterSpacing.sp,
        )

    return Typography(
        displayLarge = heading(36f, 43.2f, FontWeight.Light),
        displayMedium = heading(32f, 38.4f, FontWeight.Light),
        displaySmall = heading(28f, 35f, FontWeight.Light),
        headlineLarge = heading(26f, 33.8f, FontWeight.SemiBold),
        headlineMedium = heading(22f, 28.6f, FontWeight.SemiBold),
        headlineSmall = heading(20f, 27f, FontWeight.SemiBold),
        titleLarge = body(18f, 25.2f, FontWeight.SemiBold),
        titleMedium = body(16f, 23.2f, FontWeight.SemiBold),
        titleSmall = body(14f, 20.3f, FontWeight.SemiBold),
        bodyLarge = body(16f, 26.4f, FontWeight.Normal),
        bodyMedium = body(14f, 21.7f, FontWeight.Normal),
        bodySmall = body(12f, 18f, FontWeight.Normal),
        labelLarge = body(14f, 19.6f, FontWeight.SemiBold, letterSpacing = 0.1f),
        labelMedium = body(12f, 16.2f, FontWeight.SemiBold, letterSpacing = 0.2f),
        labelSmall = body(11f, 14.85f, FontWeight.Normal, letterSpacing = 0.2f),
    )
}
